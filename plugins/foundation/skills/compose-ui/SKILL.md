---
name: compose-ui
description: How the Android, iOS and desktop apps are built with Compose Multiplatform. Use when adding or changing a screen, a model, a shared component or a translation, or touching the apps folder.
---

# Apps in Compose

Read `DESIGN.md` for how things should look. Copy `apps/shared/feature/notes` for how they are built.

## Where things go
| Path | Holds |
|---|---|
| `apps/shared/designsystem` | Everything visual that is shared. Names start with `Ui` |
| `apps/shared/driver` | Typed commands and watches of the SDK, and its status |
| `apps/shared/feature` | One module per feature: models, screens, texts, tests |
| `apps/shared/files` | Attaching, showing and opening files, for any feature |
| `apps/shared/testing` | A pretend server and pictures of screens |
| `apps/shared/app` | Which models exist (`Parts.kt`), every place (`Routes.kt`), what is on screen (`App.kt`) |
| `apps/androidApp`, `apps/iosApp`, `apps/desktopApp` | Only what starts the app on that system |

Features don't depend on each other. What one opens in another goes through `App.kt`.

## Adding a screen
1. Create a module with `foundation.feature` in its `build.gradle.kts`, and add it to `apps/settings.gradle.kts` and `apps/shared/app/build.gradle.kts`.
2. Write its test, then a model and a screen.
3. Add the model to `Parts.kt` and the place to `Routes.kt`. The compiler then shows where `App.kt` needs it.

## Models
- A model has one state as a `StateFlow`. A list that is `null` is loading; an empty list is empty.
- Show what the SDK reports: `driver.orders.watchList(…)`. It reports again after every change, from this device or another, and works offline.
- Rules, sorting, saving and conflicts belong in the SDK. If a model has a timer or compares versions, move that there.
- Commands such as `driver.orders.create(…)` return once the change is saved on this device. They throw `Refused`. Catch it and keep the key in the state. The screen shows `reasonText(key)`, never the key.
- Never show a spinner for a change to a feature that works offline. It is already done.
- What needs the browser, such as signing in with Google, goes through `driver.browser.visit`. It waits until the website sends the person back.
- Don't read again after a command. The watch reports the change.
- What needs a connection answers `offline`, and its text says so. Show it where the button is.
- Hand every change of a text to the SDK as it's typed, in the app's scope, and close it when the screen closes. `NoteModel` shows how. The SDK decides when to save.

## Screens
- A screen takes a model and callbacks such as `onOpen`. It never navigates itself.
- Build from Ui components and `Ui.colors`. There is no Material library, and none may be added.
- Colors and sizes come from `web/src/lib/ui/tokens.css`. Change them there and run `node scripts/tokens.mjs`. Never edit `Tokens.kt`.
- Every text is in two `strings.xml` files, English in `values` and Indonesian in `values-id`.
- Loading, empty, failed, filled and narrow all need a design. Use `UiSkeleton`, `UiEmpty`, `UiNotice` and `UiPage`.
- Put a dialog's or card's buttons in `UiActions`. It stacks them in narrow places.
- An icon button always has a label. A field already reads its own label aloud.

## Files
Add `:shared:files` to the module's `build.gradle.kts`. Give the screen a `FilesModel` for its record, and place `AddFilesButton`, `FileList` and `FilesToast`. `NoteScreen.kt` shows how. The server must allow it first: see `WITH_FILES` in `docs/adding-a-feature.md`.

- `driver.files` chooses and opens files on this device. `driver.fileTransfers` is the SDK. Screens use neither directly.
- On a computer only harmless kinds of files are opened. Anything else is shown in its folder, since opening a program would run it.

## Tests and pictures
`screenTest(Size.Phone, screen = { … }) { … }` runs a screen against `FakeServer`, which reports to watches like the SDK. Call `server.changed()` after changing its data from outside. Wait for loaded text with `seen("…")`.

`pictures("orders", screen = { … })` draws the screen at 320, 390, 820 and 1280 in both themes into the module's build folder under `screens`, and fails if text runs out of its box. **Look at them.** A passing test doesn't mean it looks right.

```bash
cd apps && ./gradlew desktopTest
```

## Running
Start the server first: see the commands in `AGENTS.md`.

| App | How |
|---|---|
| Desktop | `./gradlew :desktopApp:run`. Add `-Papp.folder=second` for another account beside it |
| Android | `./gradlew :androidApp:installDebug` |
| iOS | Open `apps/iosApp/iosApp.xcodeproj`. After changing `project.yml`, run `xcodegen generate` there |

Name, version and addresses are in `apps/gradle.properties` for every app. A release needs `app.serverUrl.release` with an https address, and refuses to build without it.
