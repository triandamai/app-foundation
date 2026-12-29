# Agent Guide

A base for a product with a Rust backend, native apps for Android, iOS and desktop, and a Svelte website. The full design is in [docs/superpowers/specs](docs/superpowers/specs/2026-12-26-app-foundation-design.md).

## How we work
- **One pull request into staging.** Branch from and target the branch printed by `scripts/pr-base.sh`. Keep related work together rather than stacking branches.
- **Push** means commit, push, and open or update the pull request. Do it only when asked.
- **Green CI.** Fix every failing check at its cause.
- **No AI attribution** in commits, pull requests, comments, tags or release notes. Use Conventional Commits.
- **Report what you saw.** Say what you ran and what you didn't. Anything unseen is "unverified".
- The `ship` skill has the full flow, from branch to release.

## Rules
| Rule | In short |
|---|---|
| [Tests first](plugins/foundation/rules/strict-tdd-no-test-bypass.md) | Failing test, then the fix. Never skip or weaken a test |
| [Client and backend boundary](plugins/foundation/rules/client-backend-boundary.md) | A client branch leaves `backend/` alone and records what it needs |
| [One design system](plugins/foundation/rules/one-design-system.md) | Reuse first, tokens only, presentational components |
| [Design taste](plugins/foundation/rules/design-taste.md) | Less text, three sizes, two weights, one accent |
| [4px spacing](plugins/foundation/rules/4px-spacing-grid.md) | Multiples of 4 on the web and in Compose |
| [Mobile-adaptive components](plugins/foundation/rules/mobile-adaptive-components.md) | Full-width actions and 44px targets in narrow containers |
| [No raw error codes](plugins/foundation/rules/no-raw-error-codes.md) | Plain cause and next step |
| [Final visual gate](plugins/foundation/rules/final-visual-gate.md) | Look at every size and theme before finishing |
| [Workers-compatible](plugins/foundation/rules/workers-compatible.md) | No runtime file reads, no unbounded waits |

Rules and skills are edited in `plugins/foundation/`. `.claude/` and `.agents/` only link to them.

## Generators are optional
Scripts that create code from a template are a shortcut, never a requirement. A feature written by hand is equally valid, and nothing may check whether a generator was used.

## Secrets
No secrets in the repo. Signing files and `.env` are ignored; add new kinds to `.gitignore` before creating them.

## Repo map
| Path | Holds | Status |
|---|---|---|
| `plugins/foundation/` | Rules and skills | Ready |
| `scripts/`, `.githooks/`, `.github/` | Branch flow, checks, CI | Ready |
| `proto/` | Messages shared by every side. See [its guide](proto/README.md) | Ready |
| `backend/` | Rust server, Postgres, Redis, live updates over MQTT. See [adding a feature](docs/adding-a-feature.md) | Ready |
| `infra/` | Postgres, Redis, the broker, storage, a test mailbox and a stand-in for Google, for development. See [deploying](docs/deploying.md) for the rest | Ready |
| `sdk/` | Rust client SDK: works offline and syncs. See [how sync works](docs/how-sync-works.md) and its [skill](plugins/foundation/skills/client-sdk/SKILL.md) | Ready |
| `apps/` | Android, iOS and desktop apps in Compose. See their [skill](plugins/foundation/skills/compose-ui/SKILL.md) | Ready |
| `apps/devtools` | Debug-only inspector. A library on its own, with its own design system. See [its guide](apps/devtools/README.md) | Ready |
| `web/` | Svelte website on Cloudflare Workers. See its [skill](plugins/foundation/skills/svelte-ui/SKILL.md) | Ready |

## Commands
| Command | Does |
|---|---|
| `npm test` | Tests the scripts, rules, skills and guides |
| `scripts/proto new`, `gen`, `check`, `decode` | Creates schemas and generates Rust, Kotlin and TypeScript |
| `npm run test:proto` | Tests that script |
| `scripts/feature new` | Writes a first version of a feature. [Optional](docs/adding-a-feature.md) |
| `docker compose -f infra/compose.yml up -d --wait --build` | Starts what the backend and its tests need |
| `cd backend && cargo test --workspace` | Tests the backend |
| `cd sdk && cargo test --workspace` | Tests the SDK against a real backend and broker |
| `cd backend && cp .env.example .env && cargo run` | Runs the server on port 8090. Emails are at `localhost:8026` |
| `cd apps && ./gradlew desktopTest` | Tests the apps and draws every screen. Needs Java 17, Rust and the Android SDK |
| `cd apps && ./gradlew :desktopApp:run` | Runs the desktop app against the local server |
| `cd web && npm run dev` | Runs the website on port 5180 against the local server. All components are at `/ds` |
| `cd web && npm test && npm run check` | Tests the website's logic, design rules and types |
| `cd web && npm run build && npm run test:e2e` | Tests it in a browser against the running server, and draws every screen |
| `node scripts/tokens.mjs` | Copies the website's colors and sizes to the apps |
| `node --experimental-transform-types scripts/smoke.mjs` | Tries the running server like an app would |
| `node scripts/rename.mjs "Shop Notes" com.acme.shop` | Gives a new project its own name and id |
| `scripts/pr-base.sh` | Prints the staging branch in use |
| `scripts/cut-staging.sh [X.Y.Z] [--dry-run]` | Creates the next staging branch |
| `actionlint` | Checks the workflows |
