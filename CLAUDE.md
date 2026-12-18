# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

"Launcher minimalista": a single-module Android home-screen launcher (`:app`, package `com.valen.launcher`) built to reduce phone use: clock + favorites home, text app search, widgets page, and countdown pauses before opening distracting apps. Kotlin + Jetpack Compose (foundation only, no Material components), Room, DataStore Preferences. minSdk 34, compile/target SDK 37, AGP 9.4, Gradle 9.8. GPL-3.0.

All user-facing text (UI strings, toasts, error messages, README) is in Spanish (rioplatense voseo: "deslizá", "podés"). Strings are mostly hardcoded in Kotlin, not in resources. Code comments and identifiers are in English.

## Commands

```
./gradlew assembleRelease   # APK: app/build/outputs/apk/release/launcher-minimalista-release.apk
./gradlew assembleDebug
./gradlew installRelease    # install on connected device/emulator
```

- Use `release` for real testing; Compose `debug` builds are much slower. Release is minified (R8) and signed with the local debug key so it installs over a debug build and keeps data. `gradle.properties` raises JVM memory because R8 needs it.
- There are no tests and no lint configuration.
- CI: `.github/workflows/build.yml` runs `assembleRelease` on every push (except Markdown-only ones) and uploads the APK. It signs with the `DEBUG_KEYSTORE_BASE64` secret when present, otherwise with a throwaway key.
- Room schemas are exported to `app/schemas/` via KSP (`room.schemaLocation`); commit the new JSON when the DB version changes.

## Architecture

Single activity, single ViewModel, all source in `app/src/main/java/com/valen/launcher/` (flat, no packages).

- **`MainActivity`**: hosts Compose and owns everything that needs an Activity: home-role request (`RoleManager`), the widget pick/bind/configure flow (including the legacy `onActivityResult` request codes 42/43 that `AppWidgetHost` requires), backup file pickers, the sequential widget-restore queue after import, and wallpaper blur (`window.setBackgroundBlurRadius`). Lifecycle hooks matter: `onPause`/`onStop` cancel pending pauses/blocked-access and bump `homeRequest` (which makes the UI return to Home); `onResume` refreshes apps, usage and "still open" sessions.
- **`LauncherModel`** (`AndroidViewModel`): the state and policy center. Holds the installed app list (`LauncherApps` + callback), DataStore preferences as a `StateFlow`, Room DB (`launcher.db`), the `AppWidgetHost`, the interruption (pause) state machine, "still open" sessions (cleared on `ACTION_SCREEN_OFF`), blocked-app access deadline (10 min), and JSON backup export/import. `launch()` is the single gate that decides whether an app may open; UI code must go through it rather than starting activities directly.
- **`LauncherScreen.kt`**: the large root composable. Navigation is a local `Screen` enum state, not a nav library. Home and Widgets pages form a wrap-around carousel driven by `Motion` (`ring`: even = home, odd = widgets); the app-search sheet is a second `Motion` (`sheet`). Also contains search ranking (`matchRank`), settings, help, hidden-apps access and lock confirmation panels.
- **`ForegroundProtection`**: optional `AccessibilityService`. Watches only `TYPE_WINDOW_STATE_CHANGED` package names; sends the user Home when a locked app comes to foreground, or a protected app is opened from Android Settings. `LauncherModel.launch` calls `ForegroundProtection.authorize(pkg)` before opening a locked app to grant a short session. Also provides lock screen / quick settings global actions.
- Other files: `Interruption.kt` (pause model + `WaitPanel`, `defaultProgression` delays), `History.kt` (Room entities `LaunchEvent`, DAO, `LauncherDatabase`, migrations), `Widgets.kt` (`Widget` entity on a 4-column grid, sizing, panel/editor), `Statistics.kt` (aggregates + `UsageStatsManager` estimates), `FavoritesFan.kt` (the "fan" style: rays from the corner), `FanFavorites.kt` (the "curve" style: thumb trace), `LetterRail.kt`, `Theme.kt` (`Palette` list + `LocalPalette`), `ManagementUi.kt` (settings row primitives), `Motion.kt` (page drag/settle animation).

### Persistence conventions

- **Settings are all string-valued DataStore keys** in the `launcher` store; booleans are `"on"`/absent. Per-app friction is a single ordered `AppLevel` per package (`level:<pkg>` = `pause`/`hidden`/`locked`, absent = free; each level implies the lower ones), defined in `AppLevel.kt`. The pre-1.2 switches (`hidden:`, `lock-foreground:`, `protect-foreground:`, `restricted:`) are converted by a DataStore migration and again on backup import. Aliases are `alias:<componentId>`. Favorites are a JSON array of flattened `ComponentName`s. Keeping everything a string is what lets backup export/import dump and restore the whole store generically, so don't introduce non-string preference types.
- **Room** holds launch history (`LaunchEvent`, outcomes `opened`/`cancelled`/`resumed`/`failed`; pause count per day is derived from `opened` rows) and widget placement. Schema changes need a version bump, an explicit `Migration` added in `LauncherModel`'s `databaseBuilder`, and updating backup export/import if the data should survive reinstall.
- Backup format is `launcher-minimalista-backup`, version `backupVersion` in `LauncherModel.kt`; bump it on incompatible changes (import rejects newer versions). Widget ids cannot carry across installs, so import returns missing widgets for the activity to re-bind.

### Invariants enforced in the model

- A hidden app cannot be a favorite or have widgets on the panel; `setLevel`/`addWidget` reject these. A locked app only leaves that level through `unlock()` (after the 10-minute wait), which drops it to Pause.
- Widget DB writes go through the `widgetPolicy` mutex and `withTransaction`, with first-free-slot placement on the 4-column grid.
- `refreshWidgetUpdates()` re-calls `startListening()` after interactions because the system can drop the host callback on large RemoteViews bursts.
