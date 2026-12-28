# Foundation

The starting point for a product with a Rust backend, native apps for Android, iOS and desktop, and a Svelte website. Accounts, workspaces, roles and an example feature, `notes`, already work on all of them, offline and live.

| Folder | Holds |
|---|---|
| `proto/` | The messages every side shares |
| `backend/` | Server in Rust, on Postgres and Redis |
| `infra/` | Everything the server needs for development, including the MQTT broker for live updates |
| `sdk/` | Client in Rust that works offline and syncs. The apps are built on it |
| `apps/` | Android, iOS, macOS, Windows and Linux in Compose Multiplatform |
| `web/` | Website in Svelte, on Cloudflare Workers |
| `plugins/foundation/` | Rules and skills for coding agents |

## Make it yours
Copy the repo, then give it a name and an id:

```bash
node scripts/rename.mjs "Shop Notes" com.acme.shop
```

```bash
git config core.hooksPath .githooks
```

This changes what people, app stores and servers see. Names inside the code stay the same, so you can still merge later improvements from this repo. Replace the icons in `apps/` and `web/static/` yourself.

## Run it
You need Docker, Rust, Node 24 and Java 17. The apps also need the Android SDK, and Xcode for iOS.

```bash
docker compose -f infra/compose.yml up -d --wait --build
```

```bash
cd backend && cp .env.example .env && cargo run
```

```bash
cd web && npm ci && npm run dev
```

The website is at [localhost:5180](http://localhost:5180). Emails, with the codes for signing in, arrive at [localhost:8026](http://localhost:8026). Signing in with Google goes to a stand-in that believes whoever you say you are.

```bash
cd apps && ./gradlew :desktopApp:run
```

For Android and iOS, open `apps/` in Android Studio or `apps/iosApp/iosApp.xcodeproj` in Xcode.

## Work on it
- [Adding a feature](docs/adding-a-feature.md), by hand or with the optional script
- [How sync works](docs/how-sync-works.md): retries, live updates, conflicts and pages
- [Deploying](docs/deploying.md): tags, secrets and settings
- [AGENTS.md](AGENTS.md): how we work, the rules and every command
- [DESIGN.md](DESIGN.md): color, type, spacing, motion and words
- [The design](docs/superpowers/specs/2026-12-26-app-foundation-design.md): why it is built like this

`scripts/pr-base.sh` prints the staging branch to start from and to open your pull request into. If there isn't one yet, create it with `scripts/cut-staging.sh`.

## Use the rules in another repo
In Claude Code, add this repo as a marketplace and install the plugin:

```
/plugin marketplace add <path or GitHub repo>
/plugin install foundation@foundation
```

The plugin brings the skills. Its rules are plain files, so link or copy them from `plugins/foundation/rules/` into that repo's `.claude/rules/`. [Third-party skills](docs/third-party-skills.md) lists useful ones that aren't included.
