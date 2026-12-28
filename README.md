# Foundation

A production-ready starting point for building a multi-platform product: a **Rust backend**, **native Android, iOS, and desktop apps** (Compose Multiplatform), and a **SvelteKit website** (Cloudflare Workers) — with accounts, workspaces, file attachments, offline-first sync, live updates, and debug-only DevTools already working end to end.

## Why this exists

Every new product spends weeks or months solving the same hard plumbing before the first real feature ships: authentication, workspaces, offline storage, sync retries, real-time updates, shared schemas across languages, design system parity, and release pipelines.

**Foundation** solves that layer once, cleanly, and leaves it modular:

- **No leftover product code** — only a clean `notes` example you can read as a reference or delete.
- **One module per feature** — adding a feature never means editing a giant monolith.
- **No generator lock-in** — scaffolding scripts are optional shortcuts; hand-written code is a first-class citizen.

## Key benefits

| Benefit | What it means for your team |
|---|---|
| **Ship product features on day one** | Auth, workspaces, roles, device management, file uploads, and CI are already built and tested. |
| **True offline-first + real-time** | Apps read and write locally in SQLite first (instant UI, zero spinners), queue writes safely, and stay in sync live over MQTT. |
| **One schema for every platform** | Define messages once in `proto/` and generate type-safe Rust, Kotlin, and TypeScript clients with breaking-change checks in CI. |
| **One design system everywhere** | Color, spacing, and typography tokens live in `web/src/lib/ui/tokens.css` and sync automatically to Compose, with Light/Dark themes and EN/ID localization. |
| **Debug-only DevTools, zero release bloat** | Follow HTTP traffic and MQTT events in one timeline, fake server replies, and inspect preferences and local SQLite tables right inside debug builds — completely stripped at compile time from release builds for security and size. |
| **Safe to retry, safe to evolve** | Idempotent commands, durable Postgres change logs, conflict handling, and tombstones prevent lost edits or resurrected deletes. |

## What's included

- **Accounts & Workspaces**: Email + password, emailed sign-in codes, password reset, Google sign-in, per-device refresh tokens, remote sign-out, personal and shared workspaces, and member roles.
- **Offline-first Rust Client SDK (`sdk/`)**: Shared across Android, iOS, and desktop via UniFFI. Handles local SQLite storage, outbox queueing, conflict detection, drafts, and background file transfers.
- **Live Updates (`infra/`, `backend/`)**: Direct MQTT via EMQX with short-lived, topic-scoped JWTs backed by a Postgres change log so devices catch up seamlessly after going offline.
- **Native Apps (`apps/`)**: Compose Multiplatform for Android, iOS, macOS, Windows, and Linux with MVVM, Koin, Navigation 3, and screenshot tests across phone, tablet, and desktop sizes.
- **Website (`web/`)**: SvelteKit on Cloudflare Workers with httpOnly session cookies, live MQTT over WebSocket, and a `/ds` component showcase.
- **Debug-only DevTools (`apps/devtools`, Rust `devtools` feature)**: Floating inspector (like Chucker / Netfox) available only in debug builds. A library with its own design system, independent of the app ([guide](apps/devtools/README.md)):
  - **Activity**: One timeline of API calls, file transfers and live MQTT messages, with what belongs to the same change joined together. Shows headers with redacted auth tokens, status, latency, size and decoded Protobuf payloads.
  - **Live watcher**: See live messages arrive in a small window while using the app, with the state of the connection and what each message led to.
  - **Mocks**: Fake a server reply (a success, an error or no connection, with a delay) to test the app without touching the backend. They switch off when the app restarts.
  - **Storage**: Sync status, device preferences and the local SQLite tables. Edit, delete, clear or run a query.
- **Engineering Guardrails (`plugins/foundation/`)**: Reusable coding-agent rules and skills for TDD, design consistency, visual verification, and branching/release flow.

## Repository layout

| Folder | Holds |
|---|---|
| `proto/` | Protobuf schemas shared by backend, SDK, apps, and web ([guide](proto/README.md)) |
| `backend/` | Rust HTTP server + worker on Postgres, Redis, and S3-compatible storage |
| `infra/` | Docker Compose stack for local dev (Postgres, Redis, EMQX, storage, mail, Google stand-in) |
| `sdk/` | Rust client SDK: offline SQLite engine, outbox, sync, MQTT, and debug-only DevTools |
| `apps/` | Android, iOS, macOS, Windows, and Linux apps in Compose Multiplatform |
| `web/` | SvelteKit website and web design system on Cloudflare Workers |
| `plugins/foundation/` | Rules and skills for coding agents |

## How to get started

### 1. Prerequisites

Install **Docker**, **Rust**, **Node 24**, and **Java 17**. For mobile builds, also install the **Android SDK** (Android) and **Xcode** (iOS).

### 2. Make it yours

Copy the repo, rename it to your product name and bundle/package ID, and enable the git hooks:

```bash
node scripts/rename.mjs "Shop Notes" com.acme.shop
git config core.hooksPath .githooks
```

This updates user-facing names, app IDs, and store configs while keeping internal code names stable so you can merge upstream improvements later. Replace the app icons in `apps/` and `web/static/` with your own.

### 3. Run the stack locally

Start the local infrastructure (Postgres, Redis, EMQX broker, object storage, and test mailbox):

```bash
docker compose -f infra/compose.yml up -d --wait --build
```

Run the Rust backend (port `8090`):

```bash
cd backend && cp .env.example .env && cargo run
```

Run the website (port `5180`):

```bash
cd web && npm ci && npm run dev
```

- Website: [localhost:5180](http://localhost:5180) (design system showcase at `/ds`)
- Test mailbox (sign-in & reset codes): [localhost:8026](http://localhost:8026)
- Google sign-in uses a local stand-in during development.

Run the desktop app:

```bash
cd apps && ./gradlew :desktopApp:run
```

> Tip: Pass `-Papp.folder=/tmp/second` to run a second desktop instance with its own account and watch live sync between them. Tap the **DevTools** button at the edge in debug builds to follow requests and live updates, fake server replies, and look into preferences and SQLite. Drag it to move it; hold it for more. On a computer it opens in a window of its own, which fades while you use the app.

For mobile, open `apps/` in Android Studio (`./gradlew :androidApp:installDebug`) or `apps/iosApp/iosApp.xcodeproj` in Xcode.

### 4. Add a feature

Write it by hand following [docs/adding-a-feature.md](docs/adding-a-feature.md), or scaffold the boilerplate with the optional generator:

```bash
./scripts/feature new orders --fields "title:text, total:money, paid:bool, note:text?"
```

### 5. Test and ship

```bash
npm test                                    # Repo, architecture, token & release-guard checks
cd backend && cargo test --workspace        # Backend integration tests
cd sdk && cargo test --workspace            # Offline/sync SDK tests
cd apps && ./gradlew desktopTest            # Compose UI & screenshot tests
cd web && npm test && npm run check         # Web unit, lint & type checks
```

Use `scripts/pr-base.sh` to see the active staging branch for pull requests (or `scripts/cut-staging.sh` to create one).

## Learn more

- [Adding a feature](docs/adding-a-feature.md) — manual guide and optional generator
- [How sync works](docs/how-sync-works.md) — retries, live updates, conflicts, and pagination
- [Deploying](docs/deploying.md) — staging/production tags, secrets, and release configuration
- [AGENTS.md](AGENTS.md) — workflow, rules, and complete command reference
- [DESIGN.md](DESIGN.md) — color, typography, spacing, motion, and copy standards
- [Architecture spec](docs/superpowers/specs/2026-12-26-app-foundation-design.md) — full design rationale

## Use the rules and skills in another repo

In Claude Code, add this repo as a marketplace and install the plugin:

```
/plugin marketplace add <path or GitHub repo>
/plugin install foundation@foundation
```

The plugin installs the skills. Its rules are plain markdown files in `plugins/foundation/rules/` that you can link or copy into `.claude/rules/`. See [docs/third-party-skills.md](docs/third-party-skills.md) for recommended external skills.
