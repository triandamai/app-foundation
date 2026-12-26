# Foundation

The starting point for a product with a Rust backend, native apps for Android, iOS and desktop, and a Svelte website.

**Now:** the branch flow, checks, design rules and skills work. The backend, SDK, apps and website come next, in the order set out in the [design](docs/superpowers/specs/2026-12-26-app-foundation-design.md).

## Set up
You need Git, Bash and Node 22 or newer.

```bash
git config core.hooksPath .githooks
```

```bash
npm test
```

The same tests run on every pull request.

## Work on something
```bash
scripts/pr-base.sh
```

This prints the staging branch to start from and to open your pull request into. If there isn't one yet, create it with `scripts/cut-staging.sh`.

## Where things are
- [AGENTS.md](AGENTS.md): how we work, the rules, and a map of the repo
- [DESIGN.md](DESIGN.md): color, type, spacing, motion and words
- `plugins/foundation/`: the rules and skills, also installable in other repos
- [Third-party skills](docs/third-party-skills.md): useful ones that aren't included

## Use the rules in another repo
In Claude Code, add this repo as a marketplace and install the plugin:

```
/plugin marketplace add <path or GitHub repo>
/plugin install foundation@foundation
```

The plugin brings the skills. Its rules are plain files, so link or copy them from `plugins/foundation/rules/` into that repo's `.claude/rules/`.
