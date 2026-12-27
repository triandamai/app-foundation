# Clean architecture in the apps

## Why
The next app starts from this one, so its features should have a structure people know: clean architecture with MVVM, Koin and Navigation 3. The SDK keeps all logic for syncing and working offline. That doesn't change.

## Today
- Koin 4.2 and Navigation 3 are in use, but wired in one place: `Parts.kt`, `Routes.kt` and `App.kt` know every feature.
- `NotesModel` and the others call the SDK's driver directly, and screens draw generated Protobuf classes. A change to a `.proto` reaches the screens.
- One screen reads up to three states from its model.

## The layers of a feature
```
feature/notes/
  domain/        Note, NoteDraft, NotesRepository (interface), use cases
  data/          SdkNotesRepository, and turning Protobuf classes into ours
  presentation/  NotesViewModel, NotesUiState, NotesScreen, NotesRoute
  di/            notesModule (Koin)
```
- **domain** is plain Kotlin: no Compose, no driver, no Protobuf.
- **data** is the only layer that knows the driver and Protobuf.
- **presentation** only knows domain. A `<Name>ViewModel` has one `StateFlow<<Name>UiState>` and a function per action. A `<Name>Route` gets the view model from Koin. A `<Name>Screen` gets state and callbacks, so tests and pictures need no view model.
- **A use case** exists only where there is a rule or several steps: signing in with Google, signing up when the account exists, adding files, saving a refused change as a new note. The view model calls the repository for the rest. A class that only passes a call on adds nothing.

## Shared parts
- New module `:shared:core`: what several features need, such as `Workspace`, `WorkspaceRepository`, the connection status and `Refused`. Its implementations are in `:shared:driver`.
- `:shared:files` gets the same four layers.
- `Driver` stays the entrance to the SDK. Only data layers use it.

## Koin
Each feature has its own module. The app only lists them. A test checks that everything can be made.

## Navigation 3
- Each feature declares its places as `@Serializable` keys, and its entries in `notesEntries(navigator)`. `App.kt` only joins them.
- `rememberNavBackStack` keeps the place when the system closes the app. The hand-written saver goes away. This adds the `kotlinx-serialization` library.
- Tabs, two panes on wide screens and the animations stay as they are.

## Keeping it that way
- A check in CI fails when `domain` or `presentation` imports the driver or Protobuf, when a feature imports another, or when a view model isn't named `<Name>ViewModel`.
- The generator writes the same four layers and registers one Koin module and one set of entries.
- The Compose skill and `docs/adding-a-feature.md` describe it.

## Approaches
1. **Layers as packages in each feature's module** (chosen). Few files to open, and a check keeps the borders.
2. A Gradle module for each layer. The compiler keeps the borders, but every feature becomes three modules and builds get slower.
3. Keep Protobuf classes in the domain. Less code, but screens keep depending on the wire format, so it isn't clean architecture.

The cost of 1 is one mapping file per feature. The generator writes it.

## Not part of this
The SDK, the server, the website, and how anything looks or behaves. What existing tests check stays the same. Only how they build a screen changes.
