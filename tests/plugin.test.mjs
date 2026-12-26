import assert from 'node:assert/strict';
import { existsSync, lstatSync, readFileSync, readdirSync, readlinkSync, realpathSync } from 'node:fs';
import { dirname, isAbsolute, join, relative } from 'node:path';
import { test } from 'node:test';
import { ROOT, run } from './helpers.mjs';

const PLUGIN = 'plugins/foundation';
const RULES = [
  '4px-spacing-grid',
  'client-backend-boundary',
  'design-taste',
  'final-visual-gate',
  'mobile-adaptive-components',
  'no-raw-error-codes',
  'one-design-system',
  'strict-tdd-no-test-bypass',
  'workers-compatible',
];
const SKILLS = ['attention-to-detail', 'backend-rust', 'client-sdk', 'design-taste', 'final-visual-gate', 'product-design-rules', 'realtime', 'ship'];

/** Folders that later steps create. Remove an entry when its folder arrives. */
const PLANNED = ['web/', 'apps/', 'sdk/'];

const read = (path) => readFileSync(join(ROOT, path), 'utf8');
const list = (path) => readdirSync(join(ROOT, path)).filter((name) => name !== '.DS_Store').sort();
const tracked = () =>
  run('git', ['ls-files', '-co', '--exclude-standard'])
    .stdout.split('\n')
    .filter((path) => path && existsSync(join(ROOT, path)) && lstatSync(join(ROOT, path)).isFile());

test('the plugin holds exactly the expected rules and skills', () => {
  assert.deepEqual(list(`${PLUGIN}/rules`), RULES.map((name) => `${name}.md`));
  assert.deepEqual(list(`${PLUGIN}/skills`), SKILLS);
});

test('every skill is named after its folder and says when to use it', () => {
  for (const name of SKILLS) {
    const header = read(`${PLUGIN}/skills/${name}/SKILL.md`).match(/^---\n([\s\S]*?)\n---\n/)?.[1] ?? '';
    assert.equal(header.match(/^name: (.*)$/m)?.[1], name);
    assert.ok((header.match(/^description: (.+)$/m)?.[1] ?? '').length > 40, `${name} needs a description`);
  }
});

for (const tool of ['.claude', '.agents']) {
  for (const kind of ['rules', 'skills']) {
    test(`${tool}/${kind} links to everything in the plugin`, () => {
      assert.deepEqual(list(`${tool}/${kind}`), list(`${PLUGIN}/${kind}`));
      for (const name of list(`${tool}/${kind}`)) {
        const link = join(ROOT, tool, kind, name);
        assert.ok(lstatSync(link).isSymbolicLink(), `${tool}/${kind}/${name} is a copy, not a link`);
        assert.ok(!isAbsolute(readlinkSync(link)), `${tool}/${kind}/${name} must be a relative link`);
        assert.ok(existsSync(link), `${tool}/${kind}/${name} points at nothing`);
        assert.equal(relative(realpathSync(ROOT), realpathSync(link)), `${PLUGIN}/${kind}/${name}`);
      }
    });
  }
}

test('nothing outside the design records names the project this came from', () => {
  const banned = /\b(nomi|sora|koda|crew|kru|mascot|aura)\b|--nv-/i;
  const found = tracked()
    .filter((path) => !path.startsWith('docs/superpowers/') && path !== 'tests/plugin.test.mjs')
    .flatMap((path) =>
      read(path)
        .split('\n')
        .flatMap((line, i) => (banned.test(line) ? [`${path}:${i + 1}: ${line.trim()}`] : [])),
    );
  assert.deepEqual(found, []);
});

test('every path quoted in a rule or skill exists or is planned', () => {
  const branch = /^(staging|release|feat|fix|origin)\//;
  const missing = tracked()
    .filter((path) => path.startsWith(`${PLUGIN}/`) && path.endsWith('.md'))
    .flatMap((path) => {
      const text = read(path);
      const quoted = [...text.matchAll(/`([\w.@-]+(?:\/[\w.@-]+)*\/?)`/g)].map((m) => m[1]).filter((p) => p.includes('/'));
      const linked = [...text.matchAll(/\]\((?!https?:|#)([^)#]+)[^)]*\)/g)].map((m) => m[1]);
      return [...quoted, ...linked]
        .filter((p) => !branch.test(p) && !PLANNED.some((folder) => p.startsWith(folder)))
        .filter((p) => !existsSync(join(ROOT, p)) && !existsSync(join(ROOT, dirname(path), p)))
        .map((p) => `${path}: ${p}`);
    });
  assert.deepEqual(missing, []);
});

test('the marketplace offers the plugin', () => {
  const plugin = JSON.parse(read(`${PLUGIN}/.claude-plugin/plugin.json`));
  const [entry] = JSON.parse(read('.claude-plugin/marketplace.json')).plugins;
  assert.equal(plugin.name, 'foundation');
  assert.equal(entry.name, plugin.name);
  assert.equal(entry.source, `./${PLUGIN}`);
});
