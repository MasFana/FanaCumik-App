# Instructions for Coding Agents

This project uses the [Kotlin Toolchain](https://kotlin-toolchain.org/) (a dedicated build tool for Kotlin) through
the `./kotlin` wrapper.
Run `./kotlin --help` to see the available commands, or `./kotlin <command> --help` to see command-specific options.

## UI Development

Use the Compose Hot Reload MCP server to develop and validate UI changes. It significantly shortens the feedback loop
and is much faster than running the app in an emulator or simulator.
It provides tools for interacting with the app, capturing screenshots, and inspecting the composable semantic tree.
Run `./kotlin compose-hot-reload-mcp-server --help` to learn how to configure the MCP server.
Prefer headless mode when available.
To use MCP server make sure that the app is running in `--compose-hot-reload` mode. Use `./kotlin run --help` to learn
more.

Before making any changes in the UI code, start the app first in the background
(`./kotlin run -m <compose-hot-reloadable-module> --compose-hot-reload`), then immediately call the MCP `status` tool.
Repeat `status` until it reports `connected: true` (the first build can take minutes). `status` is the only readiness
signal: do NOT tail/grep the run log or write sleep loops. If startup fails, check `lastError` in `status` and the MCP
`get_logs` tool.

Once connected, edit the UI and apply changes with MCP `reload` (or `await_reload` if `buildContinuous: true`).
Known limits of that MCP server: `take_screenshot` can hang without answering and wedges the whole DevTools handler for the session (`get_semantic_tree` times out afterwards; only `restart` recovers it) — validate from the semantic tree when that happens, and for pixels capture the screen from the compositor instead: `spectacle -b -n -f -o /tmp/shot.png`, then `magick /tmp/shot.png -crop WxH+X+Y +repage /tmp/crop.png` (window geometry from `list_windows`; the window's content origin sits below the title bar). `grim` and `import -window root` do not work on this Wayland box. A `ModalBottomSheet`'s contents come back as a dialog subtree with its own node ids (the settings sheet is reachable this way, including off-viewport nodes that still carry text, role and `enabled`), but the pixels still need a capture, and a list below the fold cannot be scrolled to — the settings sheet is the exception: it opens expanded, so a tall enough window shows its whole body. To capture an app window that is not focused (without raising it over the user's windows) list the ids with `xprop -root _NET_CLIENT_LIST`, match `_NET_WM_NAME`, then `import -window 0x… /tmp/shot.png`; that captures the window even when it is overlapped. Never click a destructive confirm button while validating on a real profile: a dialog's confirm deletes the user's reading history or offline chapters. Open such a dialog, check it in the tree and a capture, then cancel; exercise the action itself through a test or a re-fetchable cache entry. Gestures are not injectable on this box at all: `xdotool`/`xinput`/`wmctrl` are absent, `ydotool` exists but drives the real pointer through uinput, so it is never used here — this session is shared with the user's own windows and an injected click would land in whatever they have in front, XTest is silently dropped by Xwayland (the app is an X client, `WM_CLASS = com-masfana-fanacumik-MainKt`, yet 6 notches over a `LazyColumn` change 0 pixels), and although KDE's *Remote Control* portal lets java move the pointer and click, its wheel notches never arrive either. So `scroll`/drag-based validation cannot be done here; seed the scroll position in code (and revert) when a specific row has to be shown. With `buildContinuous: false`, a changed root composable is only picked up by `restart`, even when `reload` answered `no changed classes`.

Note on module ownership: a UI change usually belongs to `feature/*` (or `core/designsystem`), and only the module you changed needs a reload — but `app-shell` holds `App()` and the ViewModels, so a change there takes the whole app.

Android framework code cannot run in the module tests: Amper 0.14.1 exposes only `testAndroidDebug`/`Release`, which run on the host JVM against the mockable `android.jar` (`BitmapRegionDecoder`, `BitmapFactory` throw there), and Robolectric is no substitute (its `decodeRegion` returns a blank rect-sized bitmap and ignores `inSampleSize`). Device-only code is tested by the `androidInstrumented` module — a test-only `android/app` declaring `android.app.Instrumentation` — and that module is wired into `./kotlin check` by the `build-plugins` module (`plugin.yaml` registers the task `instrumentedTest` as the check `androidInstrumented`):

```
./kotlin build                  # also produces the test APK
./kotlin check                  # all modules' tests plus the instrumented check
./kotlin do instrumentedTest    # just the device test
```

Amper cannot declare a device test, so `test`/`check` only reach it through that plugin check, and the APK must exist beforehand: a task dependency cannot be inferred because Amper's Android build task declares no output. Without the APK, `adb`, or a connected device the check prints `SKIPPED …` and passes; a failing assertion fails the check (exit 1) with the `hdTilesFailure` payload. A pass needs both `INSTRUMENTATION_CODE: -1` and the `INSTRUMENTATION_RESULT: hdTiles=` payload, and a stale APK fails the check outright (any file under `androidInstrumented/` or `feature/reader/` newer than the APK; `test`/`test@*` source sets are ignored, as they are not in the APK) — so the gate is `./kotlin build && ./kotlin check`, never `check` alone after a code change. Raw fallback: `adb install -r build/tasks/_androidInstrumented_buildAndroidDebug/gradle-project-debug.apk` then `adb shell am instrument -w -r com.masfana.fanacumik.hdtiles.test/.HdTileInstrumentation`.

Copy that module for any new device-only check: run the assertions from `Instrumentation.onCreate` (on API 37 images `start`, and therefore `onStart`, is never delivered), keep `targetPackage` at the test's own package so the app's startup stays out of the way, and remove merged providers the APK has no resources for (`tools:node="remove"`). To boot a device, `./kotlin run -m androidApp` provisions a QEMU emulator (AVD `Resizable_Experimental`, adb :5555 while the run lives) and leaves it running afterwards.

## Architecture
The app is one Kotlin Multiplatform project split into modules. Rule of one-way dependencies:
`androidApp | desktopApp | webApp` → `app-shell` → `feature:*` → `core:*`. Nothing in `core:*` may depend on
`feature:*` or `app-shell`, and no `feature:*` may depend on another `feature:*`.
| Module | Owns |
| --- | --- |
| `core/model` | Data the whole app passes around: `Manga`, `Chapter`, `MangaKey`, `HistoryCheckpoint`, cache/reader models, `AppRoute`, `LoadPhase`, `ReaderSession`, `ImageUrls`, `RepoResult`, timings. No Compose UI, no Ktor. |
| `core/domain` | Contracts and policies: `AppEnvironment`, `*Repository` interfaces, `ChapterPagesSource`/`FlushableHistory`, `expect fun currentTimeMillis()`, checkpoint/reader/url/history policies, `dropUnreadHistory`. |
| `core/designsystem` | Compose-only design system: primitive → semantic → component tokens, `FanaTheme` (`staticCompositionLocalOf`), atoms/molecules, `AppIcons`, platform UI wrappers. Never import Ktor, SQLite, DataStore, Coil or a ViewModel. |
| `core/ui` | Components that need Coil but are shared by more than one feature (`MangaCoverCard`, `SideCoverThumb`). |
| `core/network` | Ktor client + engines, `MangaApi`, `MangaRepository`, DoH config, HTTP helpers. |
| `core/database` | Persistence: SQLite (`jvm`/`android`) and `localStorage` (`wasmJs`) history, DataStore settings, manifest cache, `CacheManager`. |
| `feature/*` | One screen area each: `App.kt`-level state holder (`*ViewModel`, `StateFlow<UiState>` + intents), its screens, and the platform bits only it needs (`feature/reader` owns the image controller and the HD tile `expect`/`actual` decoders). |
| `app-shell` | `App()`, the back stack, the DI graph (`AppServices` → `AppEnvironment`), launch splash, shared-element transition host, and every platform `actual`. |
| `androidInstrumented` | Test-only `android/app` APK hosting `android.app.Instrumentation`, for code that only exists on a device (`BitmapRegionDecoder`). Runs through the `androidInstrumented` check, not through `test`. |
| `build-plugins` | Amper build plugin (`product: jvm/amper-plugin`) that registers the `instrumentedTest` task as the `androidInstrumented` check and as the `instrumentedTest` command, so `./kotlin check` runs the device test. |
Hosts contain only a launcher: `androidApp` a `ComponentActivity`, `desktopApp` the window + single-instance lock, `webApp` the `ComposeViewport`.
Conventions that keep this honest when editing:
- Module name is the directory basename, and module dependencies are path-based: `./kotlin build -m reader`, `- //core/model`.
- Packages keep their historical names (`com.masfana.fanacumik.{data,cache,reader,vm,app,platform,design}`) even inside `core:*`; the directory is the boundary, the package is a label. Modules on the same package see each other without imports.
- Concrete implementations stay `internal`; cross-module access goes through the `core/domain` interfaces plus public ViewModels/state types.
- An `expect` and all of its `actual`s must live in the same module — `feature/reader` therefore owns `ReaderTiles` for every target.
- Tests live in the module that owns the code under test (`<module>/test@jvm/...`); `./kotlin test` runs them all.
- UI work still starts the app through the Compose Hot Reload flow above, but only the module whose UI changed needs reloading.
