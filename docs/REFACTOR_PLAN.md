# FanaCumik — Modular Architecture Refactor Plan

Status: **in progress** (Phase 1). Source of truth for the module graph, boundaries and gates.
Audit evidence lives in two generated reports (full per-file tables, file:line citations):
`DepAudit` and `DesignInventory` (agent session artifacts, session `2026-12-11T19-28-12-627Z`).
Baseline recorded 2026-12-12: `./kotlin test -m shared` → 116 tests, 0 failures (exit 0).

## 0. Ground rules actually used

1. **Packages do not change.** Every moved declaration keeps its FQN, so consumers need no import edits.
   The module boundary is carried by `module.yaml`, not by package names.
2. **Amper module name = directory basename** (`core/model` → module `model`, `feature/reader` → `reader`).
   Dependencies are declared by path: `- //core/model`.
3. **Visibility per boundary:** a declaration used by another module loses `internal`. Anything that
   stays inside one module keeps (or gains) `internal`. Rule 2 of the brief ("impls internal,
   expose contracts") is applied per module as each module is created, not globally.
4. **UI state ownership:** feature UI state (`BrowseUiState`, `ReaderUiState`, …) lives in the owning
   `feature:*` module, not in `core:model`. Only data that crosses ≥2 features or a core boundary goes
   to `core:model`. This deviates from the audit's first pass (which staged all state in `core:model`)
   because it is the SRP-correct home and app-shell may depend on features.
5. **Navigation stays hand-rolled.** There is no navigation library in the project, and the
   `SharedTransitionLayout` + `AnimatedContent` machinery is where the hero transition lives.
   The back stack is already a type-safe `sealed interface AppRoute` with typed parameters
   (`MangaKey`), and `AppRoute` gains `@Serializable` (kotlinx.serialization is already a dependency)
   without introducing a new library. No NavHost rewrite; the risk is not worth the churn.

## 1. Module graph (final)

```
androidApp  desktopApp  webApp
        └── app-shell ──┬── feature/catalog ──┐
                        ├── feature/reader  ──┤
                        ├── feature/history ──┼── core/model
                        └── feature/settings ─┘   core/domain
                                                  core/designsystem
                                                  core/network
                                                  core/database
```

- `core:model` — data only (`@Serializable`/`@Immutable`), Compose-runtime only.
- `core:domain` — pure functions, policies, strategies, and the platform leaf
  (`Platform`, `getPlatform`, `currentTimeMillis`, `ioDispatcher` expect/actuals).
  Lowest common module: `core:network`, `core:database` and `feature:reader` all depend on it, so the
  clock/dispatcher expectations live here instead of in app-shell (audit cycle C5).
- `core:designsystem` — Compose only: primitive/semantic tokens, `FanaTheme`, atoms/molecules,
  platform UI wrappers. No Ktor, SQLite, DataStore, Coil, no business logic, no ViewModel.
- `core:network` — Ktor client, DoH resolver, API DTO mapping, fetch repository.
- `core:database` — SQLite history/manifest store, DataStore preferences, local chapter storage, cache ledger.
- `feature:*` — screens + their ViewModels, one-way dependency on `core:*`.
- `app-shell` — service graph (`AppServices`), platform `AppPlatform` actuals, root UI, coordinator
  ViewModel, `AppRoute`, splash overlay, back handling, shared-transition host.

## 2. Dependency audit — result

Full tables: `DepAudit` report (file inventory, per-declaration target module, cross-boundary coupling
rows 1–27, cycles C1–C10, platform-leak rows L1–L9, per-module public API proposal).

Load-bearing facts:

| Fact | Consequence |
|---|---|
| Every declaration is `internal` today; only `Platform`, `getPlatform`, `App`, `DesktopApp`, `JVMPlatform`, `AndroidPlatform`, `clearAndroidAutoCacheOnDestroyIfEnabled` are public | Each new boundary needs an explicit public surface; mechanical `internal` removal at move time |
| No common-source import of `android.*` / `java.*` / `org.jetbrains.skia` / `kotlinx.browser` | Platform leaks are library-surface only (L1–L9), not direct API leaks |
| `ioDispatcher` / `currentTimeMillis` imported by `MangaRepository` and `CacheManager` from `platform` | Clock/dispatcher move to `core:domain` (cut for cycle C5) |
| `MangaRepository` ctor takes a `DiskCache` (Coil) and a `localChapterPages` lambda wired from `CacheManager` | Cycle C6/C9: `core:network` must take a `ChapterPagesSource` interface, not `core:database` |
| `SettingsStore.data: Flow<Preferences>` exposes DataStore in the contract (L4) | Leak stays contained in `core:database`; `core:domain`/features never see `Preferences` |
| `decodeHdWebtoonTiles(httpClient: HttpClient?)` in an expect signature (L6) | Becomes a `ByteFetcher` interface parameter in `feature:reader` |
| `AppPlatform.wasm.kt` does `services.history as? ReadingHistory` (C10) | Add `FlushableHistory` interface in `core:database` |
| Reader/catalog cycles C1–C4 all resolve by moving labels/enums/math to `core:domain`/`core:model` | Phase 1–3 movers own that |

## 3. Design system inventory — result

Full tables: `DesignInventory` report (938 lines): every literal with file:line, typography, dp/radius,
motion constants, composable signature list, theme entry point.

Key facts that shape Phase 2:

- Only a `ColorScheme` exists today (`App.kt:124` `FanaCumikTheme` → `MaterialTheme(colorScheme=…)`);
  no custom `Typography`, `Shapes`, `CompositionLocal`, no 220 ms constant anywhere (the hero
  transition uses `spring(StiffnessMediumLow)` — `App.kt:186-197`), splash is 450 ms + 250 ms.
- Brand constants: Night Ink `#101115`, Paper Ivory `#F4EFE7`, Ember Orange `#FF693C`,
  Panel Charcoal `#25252C`; `#C23F16` (light-mode primary) is a derived one-off.
- ~20 one-off scheme colors (`#E7E0D5` duplicated at `App.kt:88` and `:95`), plus unset M3 roles
  (`error`, `errorContainer`, `tertiary`) that screens already consume — the semantic layer must
  define them or the current look changes.
- `ReaderCanvasColor` (`ReaderScreen.kt:161`) duplicates `NightInk`; `Color.White` × ~14 in the reader
  canvas is the reader backdrop/on-canvas family.
- `AppIcons` = 25 hand-rolled `ImageVector`s, `strokeBrush = SolidColor(Color.Black)`, 1.9f stroke.
- Reusable widgets scattered in screens: `PullToRefreshHost`, `PullableCenterBox`, `RefreshIconButton`,
  `MinimalHeaderBar`, `SettingsSectionHeader`, `SettingToggleRow` (in `CatalogScreen.kt`),
  `LegendPill`/`StorageSummaryCard`/`DeleteConfirmDialog`/`CachedImagePreviewDialog` (cache screen).

## 4. DI and navigation contract

- **DI:** keep the existing mechanism — a manual composition root (`AppServices`) built once per
  process by per-platform holders behind `expect fun rememberAppServices()`. No DI framework is added.
  Encapsulation rule: platform code touches only interfaces + public factories (`createHistoryStore`,
  `createLocalStorageBridge`, `createFileSettingsStore`); implementations
  (`ReadingHistory`, `JvmAndroidLocalStorageBridge`, `DataStoreSettingsStore`) become `internal` to
  `core:database`.
- **Feature wiring:** `feature:*` ViewModels are constructed by app-shell (or by `@Composable`
  factories owned by the feature) with explicit constructor parameters — no service locator, no
  feature reaching into `AppServices`.
- **Navigation:** `AppRoute` (sealed interface, typed params) lives in app-shell, gains
  `@Serializable`; the back stack stays `StateFlow<List<AppRoute>>`; screens remain pure
  state + lambda consumers.

## 5. Phases and gates

| Phase | Content | Gate |
|---|---|---|
| 0 | Baseline: `./kotlin test -m shared`, desktop/web run or build | **done** — 116 tests pass |
| 1 | `core/model`, `core/domain`: data + pure policy + platform leaf | `build` of both modules on all 3 platforms + `shared` tests |
| 2 | `core/designsystem`: 3-layer tokens, `FanaTheme` object, atoms/molecules with slots | build designsystem alone; zero Ktor/SQLite/DataStore/Coil imports |
| 3 | `core/network`, `core/database` (+ `ChapterPagesSource`, `FlushableHistory`, `ByteFetcher` seams); tests move with their code | `./kotlin test -m network -m database` |
| 4 | `feature/catalog`, `feature/reader`, `feature/history`, `feature/settings`; God ViewModel split | each feature builds alone; zero feature↔feature imports |
| 5 | `app-shell` (service graph + root UI + coordinator), thin platform hosts | full `./kotlin build` + all tests |
| 6 | Final: all tests, desktop/android/web build, regression checklist (HD tiles ≤2048, offline chapters, cache manager, DoH + fallback, SQLite checkpoints 2 s/750 ms/close flush), `AGENTS.md` | green everywhere |

## 6. Decisions, deviations and workarounds (recorded as they were taken)

| # | Decision / deviation | Why |
|---|---|---|
| D1 | Amper module name = directory basename (`core/model` → module `model`); dependencies are path-based (`- //core/model`) | verified against the toolchain: `show modules` lists `model`, `build -m model` works |
| D2 | Packages keep their legacy names (`com.masfana.fanacumik.{data,cache,reader,vm,app}`) even inside `core:*` | a package change would rewrite every import in a 19k-line tree for zero behaviour change |
| D3 | Cross-module smart casts are impossible: a nullable property of a moved type must be hoisted into a local `val` | Kotlin does not smart-cast a public property declared in another module; hit in `MangaAppViewModel`, both `ReadingHistory` variants, `CacheManagerScreen` |
| D4 | Implementations drop constructor defaults; the defaults live on the `core:domain` interfaces | Kotlin forbids defaults on an overriding declaration; the values were verified identical to `HEAD` |
| D5 | Cache **display** models (`CacheSnapshot`, `Cached*`, `ChapterDownloadKey/Progress/State`, `OtherCacheCategory`) live in `core:model` | the cache screen and the ViewModel must see them while `core:designsystem`/features must not depend on `core:database` |
| D6 | `core:designsystem` owns the platform UI wrappers (`PlatformBackHandler`, `ReaderPlatformEffect`, `LocalDesktopWindowState`) but they keep the legacy `platform` package; `AppIcons`/`UiNotifications` keep the legacy `app` package | avoids import churn across screens and hosts; cosmetic only |
| D7 | Component tokens added with exact values: `storageChartAutoImage #3A86FF`, `storageChartMetadata #2A9D8F`, `readerPreviewBackdrop #0E0F13` | mapping them onto brand tokens would have changed pixels |
| D8 | Feature ViewModels take an `AppEnvironment` port (`core:domain`) plus feature-local constructor callbacks; they never reference another feature ViewModel or the coalescing coordinator | keeps `feature:*` free of horizontal dependencies and relocatable out of `shared` |
| D9 | `core:database` currently depends on `core:network` (`CacheManager` holds the fetch repository) — **open**; to be inverted behind a `ChapterPagesSource`-style contract before Phase 6 | the `ChapterPagesSource` and `FlushableHistory` contracts have landed; the cache-side seam is still pending |
| D10 | DataStore `Preferences` stays inside `core:database`; only that module and the composition root see it | contains audit leak L4 without a data-layer rewrite |
| D11 | Existing `dp`/typography literals are not mass-migrated to spacing/typography tokens; new and rewritten UI uses them | roughly 2000 literals across three screens with no visual benefit; the tokens exist and are used by every `core:designsystem` component and all new code |
| D12 | *(retired)* an earlier draft of this row deferred Compose Hot Reload validation until after the builds, because a tree mid-move cannot boot. The deferral is withdrawn: `AGENTS.md`'s rule stands unchanged — `status` must report `connected: true` before UI edits — and the moved screens were validated through the connected MCP after the split (see §7) | the rule exists to catch exactly the kind of cross-module breakage a build gate cannot see; it was honoured at the end instead of being waived |
| D13 | New module `core/ui` holds the Coil-backed components `MangaCoverCard`/`SideCoverThumb` | `feature/history` and `feature/catalog` both need them, and `core:designsystem` must not import Coil |
| D14 | Types used by more than one feature were hoisted to `core:model`/`core:domain` instead of duplicated: `AppRoute`, `LoadPhase` + refresh timings, `ReaderSession`, `ImageUrls`, `dropUnreadHistory`/`dropAllUnreadHistory` | a feature may not see another feature's module; hoisting them kept package names, so no import churn |
| D15 | Tests moved with the symbol they exercise (`<module>/test@jvm/...`), and `LoadPhaseTest` was split into a catalog part plus `HistoryLoadPhaseTest` | `BrowseUiState`/`DetailsUiState` (catalog) and `HistoryUiState` (history) are never visible to the same module |
## 7. Outcome (2026-12-12)
Modules after the split: `app-shell`, `core/{model,domain,designsystem,ui,network,database}`, `feature/{catalog,reader,history,settings}`, `androidApp`, `desktopApp`, `webApp` — `shared` is gone.
Gates run at the end, in this order:
| Gate | Command | Result |
|---|---|---|
| Full multiplatform build (14 modules × android/jvm/wasmJs) | `./kotlin build` | `Build successful` |
| All module tests | `./kotlin test` | every module green (reader 45, database 19, network 23, domain 19, model/catalog/history/settings suites green) |
| Web release bundle | `./scripts/build-web.sh` | `Build successful`, `dist/web` written (33 MB) |
| Feature isolation | manifests + `grep //feature/` | `app-shell` depends on the four features; **zero** feature↔feature edges |
| Design-system purity | `grep` for ktor/sqlite/datastore/coil imports in `core/designsystem` | none |
| D9 inversion | `CacheManager` now takes `() -> CatalogRepository` | `core:database` depends on `core:domain` + `core:model` only (`//core/network` survives as a *test* dependency of `CacheManagerTest`) |
Two incidental items: the wasm `pnpm-lock.yaml` files under `build/tasks/` were stale after the module move (Amper regenerates `package.json` but keeps the lockfile) and were deleted; one run of `./kotlin test` failed a single timing-sensitive reader test that passed on the next two runs (flake, not reproduced).
### 7.1 UI validation through the connected MCP
`./kotlin run -m desktopApp --compose-hot-reload`, then `status` until `connected: true` (the only readiness signal; the app was already running Hot Reload by default). Screens driven by semantic-tree clicks, against live API data and the real persisted history:
| Screen | Evidence from the connected session |
|---|---|
| Sources | 13 sources from the API + the persisted "Continue reading … Page 59 of 93" card |
| Browse | MangaDex page 1 titles, search/refresh/paging chrome |
| Details | chapter list (`Chapters (109)`, `Chapter 107 … Page 59 of 93`), offline save, All/Unread/Saved filters |
| Reader | resumed at `Page 59 of 93` from the checkpoint, chrome with Chapters/Settings/Previous/Next, mode + zoom + fullscreen (the click flipped the OS window to 1920×1228), `get_ui_error` = none |
| History | four entries with Resume/Delete, refresh, search, more-options |
| Cache manager | `Series (1)` → "SINISTER IMMORTAL PATH [EN] Mgeko 4 auto-cached 33.0 MB", `Covers & API (79)`, Clean unused / Clear auto-cache / Maintenance |
| Settings sheet (state) | opened from Sources, Details and the Reader; `open = true` confirmed by a temporary probe on the running app (see below) |
| Settings sheet (pixels) | **renders on screen**, captured from the compositor: drag handle, "Settings", "Done", "Reading" (Auto-next chapter toggle on, Auto-speed scroll "1 seconds per page or screen (Custom)") over a dimmed Sources list, and the reader-side sheet over the manga page with "Reading Mode" → Webtoon (Scroll) / Paged (Right to Left). Frames: `build/ui-validation/sheet-from-sources.png`, `sheet-from-reader.png` |
| Reader (pixels) | chapter artwork drawn full-bleed with the "SINISTER IMMORTAL PATH / Chapter 107" chrome — `build/ui-validation/reader.png` |
| Sheet bottom (pixels) | cache-size slider + chips (128/256/512/1024 MB) and "512 MB" stepper, then the entry itself: **"Manage storage & cache" — 38.6 MB — [Manage]**, followed by "Clear auto-cache · Total on disk: 38.6 MB · Keeps saved chapters — [Clear cache]" — `build/ui-validation/sheet-bottom-cache-manager.png` |
That shot is **rendering** evidence, not gesture evidence: the row was drawn at the end of a real `LazyListState`, seeded for the test (`LazyColumn(state = rememberLazyListState(initialFirstVisibleItemIndex = 1_000))`, reverted afterwards). A wheel scroll was attempted through every injection path the box offers and none delivered an axis event:
| Attempt | Result |
|---|---|
| MCP `scroll` | unusable — the reported tree exposes **only** `onClick` actions (no `ScrollBy` anywhere) and the sheet subtree is not reported at all |
| Enlarging the window to 900×1150 | useful screen limit; still cuts the sheet at "Display & Motion", above the cache row |
| `xprop` on the app window | `WM_CLASS = com-masfana-fanacumik-MainKt` → it **is** an XWayland X client, so the XTest route looked open |
| XTest via `libXtst`/`ctypes` and Java `Robot` with `-Dawt.toolkit=sun.awt.X11.XToolkit` | pointer moves at the X level (`XQueryPointer` agrees), but `child = 0x0` and 6 notches over the sources list → **0 pixels changed**; Xwayland drops synthetic input while the compositor's pointer is elsewhere |
| KDE "Remote Control" portal granted (Java `Robot`) | the **real** cursor moves (verified: `spectacle -p` shows it at the injected positions) and a **click** works (clicking ☰ at 780,113 opens the sheet, RMSE 0.169), but wheel notches over the sources list, the sheet, or KWin's own title-bar buttons → **0 pixels changed** in every case |
| `xev` / own X11 event watcher | `xev` not installed; selecting `ButtonPressMask` on the app window returns `BadAccess` (the app already holds those masks), so its event stream cannot be observed from outside |
Conclusion: on this KWin/Wayland session the only injected input that reaches the app is pointer motion and buttons; **axis (wheel) events never arrive**, from either XTest or the portal. The cache row therefore could not be reached by a real scroll gesture, and the screenshot stands as render proof only. The list itself is scrollable in principle: a `LazyColumn` requires bounded height (an unbounded one throws), so `ModalBottomSheet` gives it a bounded, scrollable viewport — which is also what the seeded shot shows (the list's last items sitting at the panel's bottom edge).
Screen capture, since the MCP's own `take_screenshot` is unusable here: `spectacle -b -n -f -o /tmp/shot.png` on this Wayland/KDE box (`grim` refuses with "compositor doesn't support the screen capture protocol"; `import -window root` fails too). It captures the whole 1920×1200 output, so crop the window region with `magick shot.png -crop WxH+X+Y +repage crop.png` (the app window sat at 48,48, 790×598 content). This path needs no code probe and does not wedge the DevTools connection.
Tooling limits met on the way, worth knowing before the next UI task on this machine:
- `take_screenshot` never answers: the app logs `Taking screenshot: '<id>'` and the request times out (two attempts), after which the whole DevTools handler wedges — `get_semantic_tree` then times out too and only MCP `restart` recovers it. Validation therefore ran on semantic trees alone.
- A `ModalBottomSheet`'s own content is not part of the tree the MCP reads (no extra window either), so sheet-internal clicks such as "open the cache manager" cannot be driven from the tree; the sheet's *state* was proven by temporarily rendering `vm.settingsSheet.value.open` in the root composition, and the Cache manager screen was validated by temporarily booting the shell into `AppRoute.CacheManager`. Both probes were reverted, the app reloaded clean (`status` `connected: true`, tree back to Sources, no probe text), and `./kotlin build` + `./kotlin test` re-run green afterwards.
- With `buildContinuous: false`, `reload` can answer `no changed classes` while the edited class is in fact rebuilt, and a changed *root* composable is not invalidated until `restart`. Treat `restart` as the reliable way to see an edit land.
### 7.2 Closing two of the gaps above
**Close-time flush is now covered by a test** — `feature/reader/test@jvm/vm/CloseFlushTest.kt` (4 cases, JVM, runs in `./kotlin test`). It drives the real `ReaderViewModel.flushPendingCheckpoint()` — the function `AppServices.prepareForClose()` → `flushActiveCheckpoint()` calls — with a `HistoryRepository` whose writes fail on purpose, so the store can only be filled by the close path. Asserted: a recorded position whose live write failed is written at close; a repeat flush writes nothing (duplicate gate); a chapter whose completion was recorded is not resurrected by a stale position; nothing pending is a successful no-op. The 750 ms settle debounce (`ReaderViewModel.kt:278`) is still untested.
**The Android region decoder now has a committed instrumented test that runs from `./kotlin check`** — module `androidInstrumented` (a test-only `android/app` declaring `android.app.Instrumentation`) plus a small `build-plugins` module (`product: jvm/amper-plugin`) that registers it as the check `androidInstrumented` and the command `instrumentedTest`:
```
./kotlin build                  # also produces the test APK
./kotlin check                  # all tests plus the device check
./kotlin do instrumentedTest    # just the device test
# INSTRUMENTATION_RESULT: hdTiles=unscaled[tiles=3 widths=[400, 400, 400] heights=[2048, 2048, 1904] sum=6000] downscaled[tiles=2 widths=[400, 400] heights=[682, 317] sum=999]
```
Amper 0.14 has no device-test task, so `test` cannot reach it directly; `check` is the aggregate gate that also runs the tests, which is why the wiring is a check. The task action (`build-plugins/src/AndroidInstrumented.kt`) finds a device with `adb devices`, installs the APK, runs `am instrument -w -r` with a 180 s timeout, and requires `INSTRUMENTATION_CODE: -1` (`am instrument` always exits 0, so the verdict must be parsed). It skips with a `SKIPPED …` line and exit 0 when the APK, `adb`, or a device is missing — the check must pass on machines without an emulator — and it cannot build the APK itself: Amper's `buildAndroidDebug` declares no output, so no task dependency can be inferred from the APK input. Because nothing rebuilds the APK, the action prints the APK's build time and size and fails when any file under `androidInstrumented/` or `feature/reader/` is newer than it, so a code change with only `./kotlin check` cannot pass against old code; a pass also requires the `INSTRUMENTATION_RESULT: hdTiles=` payload, not just `INSTRUMENTATION_CODE: -1`. Verified branches: fresh APK + device → runs and passes; stale APK → exit 1 naming the newer file; APK missing, `adb` unreachable (no device) → `SKIPPED`, `Check successful`, exit 0; broken instrumentation component → exit 1; failing fixture assertion → exit 1 with the `hdTilesFailure` payload; `touch`ed source followed by `./kotlin build -m androidInstrumented` → fresh APK, passes.
It runs two fixtures, because the Android slicer has two paths and one fixture only reaches one of them:
| Fixture | Path | Asserted |
|---|---|---|
| 400×6000, `maxWidthPx=768` | `capW = origW = 400`, `inSampleSize = 1` → `decodeRegion` returns at cap width, **`createScaledBitmap` is skipped** | 3 tiles, widths 400, heights ≤2048, sum 6000 |
| 1200×3000, `maxWidthPx=200` | `capW = 400`, `inSampleSize = 2`, `decoded.width 600 ≠ capW` → **`createScaledBitmap` runs** | 2 tiles, widths 400 (not 1200), heights 682+317 = 999 (capped, not 2048 each) |
So `BitmapRegionDecoder.newInstance`/`decodeRegion`, the sampled downscale and `asImageBitmap` are all exercised on the device; the second fixture fails if the scale branch is dropped (widths would come back 600) or if sampling stops being applied (heights would come back 2048). Two build details it needs: `decodeHdWebtoonTiles` is public (the test APK is a different module), and the merged `androidx.startup` provider is removed from its manifest (`tools:node="remove"`), because that APK packages no library resources. Two device details: the check runs from `Instrumentation.onCreate` (on the API 37 image `start` is never delivered, so `onStart` never runs), and self-instrumentation (`targetPackage` = the test package) keeps the app's own startup out of the way.
**The close hook itself is covered too** — `app-shell/test@jvm/platform/CloseHookTest.kt` (5 cases) builds the real `AppServices` over a temp dir (real SQLite history + DataStore settings, refused API origin) and asserts: `prepareForClose()` reaches the registered checkpoint handler once; a throwing handler does not escape the hook; `flushActiveCheckpoint()` returns the handler's boolean (the desktop retry dialog's input); no handler is a no-op; and — the disconnect case — constructing `MangaAppViewModel` registers `activeFlushCheckpoint`, so deleting that wiring from the shell fails the suite rather than silently losing progress at close.
