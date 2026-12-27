# How the apps and the server stay in sync

What happens between the client SDK and the backend. The website works differently: it asks the server directly, and uses the same signals to know when to ask again.

## Two channels
| Channel | Carries | If it fails |
|---|---|---|
| HTTPS | All data: `POST /api/{feature}/{Method}` with a Protobuf body, a bearer token and an `x-command-id` header | The SDK keeps the work and tries again |
| MQTT | A signal that something changed: only a number, never content | Nothing is lost. The SDK asks the server what it missed |

```
Screen → SDK → SQLite → outbox → HTTPS → Postgres
               (shown at once)             │ same transaction
                                      change log, outbox
                                           │
Other device's SDK ← MQTT "42" ← broker ← worker
        └─ HTTPS "what changed after 41?" → server
```

## Sending a change
1. The SDK saves the change and a queued command in one SQLite transaction. The screen shows it at that moment.
2. Commands go out one at a time, in the order they were made.
3. A command keeps its id through every attempt and through restarts of the app.

### Why nothing runs twice
- `once` on the server stores the command id in the same transaction as the change. A repeat gets the stored answer, also when the first answer got lost on the way back.
- Answers are kept for 30 days.
- The same id with other content is refused with `command_reused`.
- The device makes the ids of records (UUIDv7), so making one offline and sending it twice gives one record.
- Signing in and commands that send email don't go through `once`. They are made harmless to repeat in other ways.

### What an answer does to the command
| The server answers | The SDK |
|---|---|
| Success | Stores the server's copy and reports `DONE`. A later edit of the same record is moved onto the new version |
| Not reachable, busy or too many requests | Keeps the command, and tries again after 0.5 seconds, then longer, up to 60 |
| An internal error | The same, but after 10 attempts it counts as refused, so it can't block the rest forever |
| The session ended | Signs out |
| Any other refusal | Drops it and the later commands for that record, shows the server's copy, and keeps the person's text as a problem |

## Hearing about changes
1. `changes::record` gives each change the workspace's next number. The number goes into the change log and into an outbox, in the transaction that makes the change. They can't disagree.
2. A worker passes the newest number of each workspace to the broker. If the broker is away, signals wait up to a day.
3. A device listens to `workspace/{id}/events` and to its own person's topic. The token for that lasts 15 minutes, and allows listening to those topics and nothing else.
4. A signal wakes the sync. It never says what changed, because it can't be trusted that far: see the [realtime skill](../plugins/foundation/skills/realtime/SKILL.md).

The SDK also looks without a signal: whenever MQTT connects, every 10 minutes while it's connected, and every minute while it isn't. When the app goes to the background on a phone, syncing and listening pause.

## Catching up
The device remembers the last number it has read in each workspace, and asks `realtime/Changes` for what came after it. The answer lists which records changed, not their content. The SDK then calls `Get` for those with a newer version than it has, and stores the records and the new number in one transaction.

The log goes back 30 days. A new device, or one that was away longer, is told to reload: it downloads the whole workspace with `List`. Unsent changes stay.

Sending comes first, then fetching. One task does both, so they never get in each other's way.

## When two people change the same thing
- Each record has a `version` that goes up with every change.
- The device keeps two copies: what the server has, and what the person sees. They differ only while there are unsent changes.
- An edit says which version it was based on. If someone else changed the record since, the server refuses it with `version_conflict`. An open note then offers "Keep mine" and "Use theirs".
- **Deleting wins over editing.** The row stays as an empty marker with its version, so an old change can't bring the record back.
- A deleted record can be restored for 30 days. After that its content is erased, and only the marker stays.

## Pages
| Request | At most | The next page starts after |
|---|---|---|
| `realtime/Changes` | 500 changes | The last number |
| `Get` | 200 ids. The SDK splits longer lists | Doesn't apply |
| `List` | 200 records, newest first | The last id |

Starting after the last id instead of at a page number means that new records don't cause skips or repeats.

**A limit to know about:** pages exist only between the SDK and the server. The SDK keeps the whole workspace on the device and gives a screen the full list. That suits thousands of records. A feature that keeps growing, such as years of chat, needs its own way: pages between the SDK and the screen, and older records fetched when someone scrolls to them.

One request can hold 1 MB, so files don't fit in a message.

## Where it is in the code
| Part | SDK, in `sdk/crates/engine/src` | Server |
|---|---|---|
| Requests and tokens | `server.rs` | `backend/crates/server/src/http.rs` |
| Queue and records | `store.rs` | `backend/crates/core/src/commands.rs` |
| Sending and catching up | `sync.rs` | `backend/crates/realtime/src/service.rs` |
| Signals | `link.rs` | `backend/crates/core/src/changes.rs`, `outbox.rs` |
| What screens watch | `watching.rs` | Doesn't apply |
