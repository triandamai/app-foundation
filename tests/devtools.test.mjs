// Guarantees DevTools is strictly debug-only and never compiled into release builds.
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';

const ROOT = join(import.meta.dirname, '..');
const read = (rel) => readFileSync(join(ROOT, rel), 'utf8');

test('Rust SDK keeps the devtools feature off by default', () => {
  const engineCargo = read('sdk/crates/engine/Cargo.toml');
  const sdkCargo = read('sdk/crates/sdk/Cargo.toml');
  assert.match(engineCargo, /^\[features\]\s*\ndefault = \[\]\s*\ndevtools = /m);
  assert.match(sdkCargo, /^\[features\]\s*\ndefault = \[\]\s*\ndevtools = \["foundation-engine\/devtools"\]/m);
  assert.match(read('sdk/crates/engine/src/lib.rs'), /#\[cfg\(feature = "devtools"\)\]\s*\nmod devtools;/);
});

test('Gradle passes --features devtools to Cargo only in debug builds', () => {
  const sdkGradle = read('apps/shared/sdk/build.gradle.kts');
  assert.match(sdkGradle, /val rustRelease = .*buildsRelease\(\)/);
  const guarded = sdkGradle.match(/if \(rustRelease\) add\("--release"\) else addAll\(listOf\("--features", "devtools"\)\)/g) ?? [];
  assert.equal(guarded.length, 2, 'both host/iOS and Android cargo builds must gate devtools behind !rustRelease');
  const totalDevtoolsFeature = sdkGradle.match(/"devtools"/g) ?? [];
  assert.equal(totalDevtoolsFeature.length, 4, 'devtools should only appear in the two guarded branches and two input properties');
});

test('App module excludes :shared:devtools and uses no-op releaseMain in release builds', () => {
  const appGradle = read('apps/shared/app/build.gradle.kts');
  assert.match(appGradle, /val includeDevTools = !buildsRelease\(\) && !providers\.gradleProperty\("app\.release"\)/);
  assert.match(appGradle, /if \(includeDevTools\) implementation\(projects\.shared\.devtools\)/);
  assert.match(appGradle, /src\/debugMain\/kotlin.*src\/releaseMain\/kotlin/);

  const releaseStub = read('apps/shared/app/src/releaseMain/kotlin/app/foundation/app/DevToolsEntry.kt');
  assert.doesNotMatch(releaseStub, /app\.foundation\.devtools/);
  assert.match(releaseStub, /fun devToolsModules\(\): List<Module> = emptyList\(\)/);
  assert.match(releaseStub, /fun DevToolsOverlay\(\) = Unit/);
});

test('DevTools module follows Compose architecture and translation borders', () => {
  const dir = join(ROOT, 'apps/shared/devtools/src/commonMain/kotlin/app/foundation/devtools');
  const files = readdirSync(dir).filter((f) => f.endsWith('.kt'));
  for (const file of files) {
    const text = readFileSync(join(dir, file), 'utf8');
    assert.doesNotMatch(text, /^import androidx\.compose\.material/m, `${file} must not use Material`);
    if (/@Composable/.test(text)) {
      assert.doesNotMatch(text, /^import app\.foundation\.(driver|proto|sdk)\./m, `${file} must not import driver/proto/sdk`);
    }
  }

  const en = [...read('apps/shared/devtools/src/commonMain/composeResources/values/strings.xml').matchAll(/name="([^"]+)"/g)].map((m) => m[1]).sort();
  const id = [...read('apps/shared/devtools/src/commonMain/composeResources/values-id/strings.xml').matchAll(/name="([^"]+)"/g)].map((m) => m[1]).sort();
  assert.deepEqual(en, id, 'English and Indonesian DevTools strings must match');
});
