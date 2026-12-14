<div align="center">

<img src="FanaCumik-Mascot-Vector.svg" width="136" alt="Fana Cumik Mascot" />

# Fana Cumik

**Kotlin Multiplatform manga and webtoon reader for Android, Desktop, and Web.**

[![Latest Release](https://img.shields.io/github/v/release/MasFana/FanaCumik-App?display_name=tag&style=for-the-badge&color=FF693C&labelColor=101115)](https://github.com/MasFana/FanaCumik-App/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/MasFana/FanaCumik-App/total?style=for-the-badge&color=25252C&labelColor=101115)](https://github.com/MasFana/FanaCumik-App/releases/latest)
[![CI](https://img.shields.io/github/actions/workflow/status/MasFana/FanaCumik-App/ci.yml?branch=main&style=for-the-badge&label=CI&color=FF693C&labelColor=101115)](https://github.com/MasFana/FanaCumik-App/actions/workflows/ci.yml)
[![License](https://img.shields.io/github/license/MasFana/FanaCumik-App?style=for-the-badge&color=25252C&labelColor=101115)](LICENSE)

[![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin_Multiplatform-2.4-101115?style=flat-square&logo=kotlin&logoColor=FF693C)](https://kotlinlang.org/docs/multiplatform.html)
[![Compose Multiplatform](https://img.shields.io/badge/Compose_Multiplatform-1.12-25252C?style=flat-square&logo=jetpackcompose&logoColor=F4EFE7)](https://www.jetbrains.com/compose-multiplatform/)
[![Android](https://img.shields.io/badge/Android-API_24%2B-101115?style=flat-square&logo=android&logoColor=FF693C)](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-android-release.apk)
[![Desktop JVM](https://img.shields.io/badge/Desktop-Java_21%2B-25252C?style=flat-square&logo=openjdk&logoColor=F4EFE7)](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-desktop.jar)
[![Web](https://img.shields.io/badge/Web-app.fmo.qzz.io-FF693C?style=flat-square&labelColor=101115)](https://app.fmo.qzz.io)

**[Open Web App](https://app.fmo.qzz.io)** · [Download Latest](https://github.com/MasFana/FanaCumik-App/releases/latest) · [Release Showcase](https://masfana.github.io/FanaCumik-App/) · [Direct Redirect](https://masfana.github.io/FanaCumik-App/download/) · [Changelog](CHANGELOG.md)

</div>

---

## Download

All download links below redirect straight to the **latest published GitHub Release** via GitHub's `/releases/latest/download/` endpoint.

| Platform | Package | Requirements | Direct Download |
|---|---|---|---|
| **Android** | Signed Release APK | Android 7.0+ (API 24) | [Download `fana-cumik-android-release.apk`](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-android-release.apk) |
| **Android (Play Bundle)** | Signed Release AAB | Play Console / bundletool | [Download `fana-cumik-android-release.aab`](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-android-release.aab) |
| **Desktop (Cross-Platform)** | Stripped Executable JAR | Java 21+ | [Download `fana-cumik-desktop.jar`](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-desktop.jar) |
| **Desktop (Linux x64)** | Self-Contained App Bundle | Linux x64 (no JDK needed) | [Download `fana-cumik-linux-x64.tar.xz`](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-linux-x64.tar.xz) |
| **Desktop (Linux x64 AppImage)** | Portable AppImage | Linux x64 (no JDK needed) | [Download `fana-cumik-linux-x64.AppImage`](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-linux-x64.AppImage) |
| **Desktop (Windows x64)** | Portable EXE | Windows x64 (no JDK needed) | [Download `fana-cumik-windows-x64.exe`](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-windows-x64.exe) |
| **Web (Browser)** | Cloudflare Pages (`wasmJs`) | Chrome / Edge / Firefox / Safari (WebAssembly) | **[app.fmo.qzz.io](https://app.fmo.qzz.io)** · [fana-cumik-c7t.pages.dev](https://fana-cumik-c7t.pages.dev) |
| **All Releases & Checksums** | `SHA256SUMS.txt` and Notes | All platforms | [Open Latest Release Page](https://github.com/MasFana/FanaCumik-App/releases/latest) |

<details>
<summary>Quick Launch Commands</summary>

```bash
# Desktop executable JAR (Java 21+)
java -jar fana-cumik-desktop.jar

# Desktop Linux x64 portable bundle
tar -xf fana-cumik-linux-x64.tar.xz
"./Fana Cumik/bin/Fana Cumik"

# Desktop Linux x64 AppImage (no install, no JDK)
chmod +x fana-cumik-linux-x64.AppImage
./fana-cumik-linux-x64.AppImage

# Desktop Windows x64 portable EXE (self-extracting, no JDK)
fana-cumik-windows-x64.exe
```

</details>

---

## Screenshots

### Web (Wasm, served from `app.fmo.qzz.io`)

| Web · Phone Width | Web · Reader | Web · Desktop |
| :---: | :---: | :---: |
| <img src="docs/screenshots/web-browse.png" alt="Web browse at phone width" width="180" /> | <img src="docs/screenshots/web-reader.png" alt="Web webtoon reader" width="180" /> | <img src="docs/screenshots/web-desktop.png" alt="Web browse on desktop" width="440" /> |

### Desktop (Browse & Docked Reader)

| Catalog Grid | Webtoon Reader & Chapter Dock |
| :---: | :---: |
| <img src="docs/screenshots/desktop-browse.png" alt="Desktop Catalog Browse" width="520" /> | <img src="docs/screenshots/desktop-reader.png" alt="Desktop Webtoon Reader" width="520" /> |

### Mobile Flow (Sources, Browse, Details, Chapter Selection, Reader, History)

| Sources | Browse | Details | Webtoon Reader | History | Chapter Selection |
| :---: | :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/mobile-sources.png" alt="Mobile Sources" width="190" /> | <img src="docs/screenshots/mobile-browse.png" alt="Mobile Browse" width="190" /> | <img src="docs/screenshots/mobile-details.png" alt="Mobile Manga Details" width="190" /> | <img src="docs/screenshots/mobile-reader.png" alt="Mobile Webtoon Reader" width="190" /> | <img src="docs/screenshots/mobile-history.png" alt="Mobile Reading History" width="190" /> | <img src="docs/screenshots/mobile-details-selection.png" alt="Mobile chapter multi-selection" width="190" /> |

---

## Key Features

- **Two-Step Source Catalog**: Start on `Sources` with a **Continue reading** card, jump into any live source, or search titles with 350 ms debounced input, incremental paging, and an auto-hiding browse header on scroll.
- **HD Long-Strip Webtoon Rendering**:
  - Unlimited chapter-to-chapter scrolling with inline **Chapter Transition Dividers** (glide straight through when `Auto-next` is on, or tap to advance).
  - Tall webtoon strips (such as 900×16000 px scans) are sliced into GPU-safe `<=2048px` **HD `ImageBitmap` tiles** from Coil's disk cache (`BitmapRegionDecoder` on Android, Skia `Surface` on Desktop) to prevent blurry texture downscaling.
- **Paged RTL / LTR & Shared-Bounds Hero**:
  - `WEBTOON`, `PAGED_RTL`, and `PAGED_LTR` modes saved per manga, with `2x` zoom/pan, jump-to-page dialog, and a 220 ms `sharedBounds` title transition without duplicate image decodes.
  - Scroll-driven chrome auto-hide (`48dp` forward hide / `32dp` backward reveal), timed auto-scroll that stops immediately on any pointer or scroll interaction, and true immersive fullscreen on Android & Desktop.
- **Tachiyomi-Style Compacted History & Checkpoints**:
  - SQLite (`reading_history`) persists exact page indices and fractional Webtoon scroll offsets (`2s` periodic + `750ms` settle + background/close flush).
  - History list compacts multiple chapters into one latest-read row per manga with side covers, source badges, and per-manga deletion, while Details keeps per-chapter progress and chapter-aware **`Resume Ch. X`** actions.
- **Bounded Caching & Low Resource Footprint**:
  - Single shared Ktor `HttpClient`, Coil `ImageLoader` (`48 MiB` RAM, configurable `32 to 8192 MB` disk cache with `128 / 256 / 512 / 1024 MB` presets, custom entry, and enable/disable toggle), metadata disk cache (`16 MiB` `metadata-v1`) + `32`-entry RAM LRU, and `7`-day offline/stale fallback on connection/5xx errors.
  - Up to `2` concurrent image jobs (`1` speculative max) on Android, with how far the reader reaches ahead set by **Load ahead** (**Off** for the visible pages only, **1 screen** for a screen above and below, **Full** for two screens below) and **Auto-next chapter** deciding whether it fetches past the chapter on screen.
- **Offline Local Chapter Downloads**: save a whole series or individual chapters to device storage (`Save offline` on any chapter, series-wide button with `completed/total` progress, cancel and retry), delete series or chapter downloads from Details, and read saved pages from disk first so downloaded chapters open without a network.
- **Cache Manager Screen**: storage summary for saved chapters, auto-cached pages, covers, and API data; filterable per-series tree with page thumbnails and sizes; prune unused entries, delete one series' storage, clear auto-cache, clear saved chapters, or clear everything (history and settings survive).
- **DNS-over-HTTPS (Desktop & Android)**: on by default, bypassing ISP DNS hijacking with Cloudflare (`1.1.1.1` / `1.0.0.1`), Google, AdGuard, or custom `https://` endpoints; the browser build keeps the platform resolver.

---

## Reader Controls & Shortcuts

| Action | Gesture / Mouse | Keyboard (Desktop / Hardware) |
|---|---|---|
| Toggle Chrome | Center tap / click | `Tab` (show) · `Escape` (hide / back) |
| Page Turn (Paged) | Left / right tap zones or swipe | `ArrowLeft` / `ArrowRight` (visual direction) |
| Scroll (Webtoon) | Vertical drag / wheel | `PageUp` / `PageDown` / `ArrowUp` / `ArrowDown` |
| Cycle Reader Mode | Settings / Mode | `M` |
| Toggle Fullscreen | Chrome `Full` button | `F` / `F11` |
| Stop Auto-Scroll | Any tap, drag, scroll, or wheel | `Escape` / chapter switch |

---

## Color Palette

| Token | Hex | Swatch | Role |
|---|---|---|---|
| **Night Ink** | `#101115` | ![#101115](https://img.shields.io/badge/-%23101115-101115?style=flat-square) | Dark background, reader canvas, splash & icon backdrop |
| **Paper Ivory** | `#F4EFE7` | ![#F4EFE7](https://img.shields.io/badge/-%23F4EFE7-F4EFE7?style=flat-square) | Light background, dark-mode primary typography & mascot |
| **Ember Orange** | `#FF693C` | ![#FF693C](https://img.shields.io/badge/-%23FF693C-FF693C?style=flat-square) | Primary actions, progress indicators & mascot accents |
| **Panel Charcoal** | `#25252C` | ![#25252C](https://img.shields.io/badge/-%2325252C-25252C?style=flat-square) | Cards, pills, docks, sheets & elevated surfaces |

---

## Architecture

```
MasFana/FanaCumik-App
├── app-shell/                   # App(), back stack, DI graph, splash, transition host
│   ├── src/app/App.kt           # Theme, SharedTransitionLayout, LaunchSplashOverlay
│   ├── src/vm/                  # Navigation ViewModel + AppServices→AppEnvironment adapter
│   ├── src/platform/            # AppServices graph (HTTP, Coil, SQLite, DataStore, cache)
│   ├── src@android|@jvm|@wasmJs # Window, insets, back handling, storage actuals
│   └── composeResources/        # Mascot & shared drawables
├── core/                        # Never depends on feature:* or app-shell
│   ├── model/                   # Manga/Chapter/History/cache/reader data, AppRoute, LoadPhase
│   ├── domain/                  # Repository & platform contracts, policies, dropUnreadHistory
│   ├── designsystem/            # 3-layer tokens, FanaTheme, atoms/molecules, UI wrappers
│   ├── ui/                      # Coil-backed shared components (cover card, cover thumb)
│   ├── network/                 # Ktor client & engines, MangaApi, MangaRepository, DoH
│   └── database/                # SQLite/localStorage history, DataStore settings, cache manager
├── feature/                     # One screen area per module, no feature↔feature deps
│   ├── catalog/                 # Sources, Browse, Details screens + CatalogViewModel
│   ├── reader/                  # Reader screen, image controller, HD tile decoders (per target)
│   ├── history/                 # History screen + HistoryViewModel
│   └── settings/                # Settings sheet, cache manager screen + their ViewModels
├── androidApp/                  # Android launcher, manifest, splash theme, R8 & signing
├── desktopApp/                  # Desktop JVM launcher, window/taskbar icon & Logback
├── webApp/                      # Wasm browser app (ComposeViewport + branded index.html)
├── functions/                   # Cloudflare Pages Functions: /api and /img same-origin proxies
├── docs/                        # GitHub Pages demo showcase, download redirect & screenshots
├── scripts/release.sh           # Stripped & compressed Android + Desktop release packager
├── scripts/build-web.sh         # Wasm bundle + Cloudflare Pages output (dist/web)
└── .github/workflows/           # CI, tagged GitHub Releases & Cloudflare Pages deploy
```

---

## Build & Release from Source

Built with the self-bootstrapping [Kotlin Toolchain](https://kotlin-toolchain.org/) (`./kotlin` / `kotlin.bat`, no separate Gradle install needed) and **Java 21+**.

```bash
# Run every module's unit & integration tests (JVM + Android + Wasm)
./kotlin test
# Or a single module
./kotlin test -m reader
# Tests plus the device check (needs a connected emulator; skipped otherwise)
./kotlin build && ./kotlin check

# Run Desktop app (or with Compose Hot Reload)
./kotlin run -m desktopApp
./kotlin run -m desktopApp --compose-hot-reload

# Build & run Android debug
./kotlin run -m androidApp

# Build the web (wasmJs) bundle into dist/web
./scripts/build-web.sh

# Serve it locally with the same-origin API/image proxy behaviour
npx wrangler pages dev --compatibility-date=2026-12-01
```

### Web Deployment (Cloudflare Pages)

The browser build is deployed to **`https://app.fmo.qzz.io`**. Everything is static except two Pages Functions that proxy catalog requests and cover/page images, because upstream sends no CORS headers:

- `functions/api/[[path]].js` proxies catalog requests for the web build
- `functions/img.js` proxies `?u=<https image url>` (validated, image-only, cached at the edge)

`.github/workflows/deploy-web.yml` deploys `dist/web` on every push to `main`. See [`docs/WEB_DEPLOY.md`](docs/WEB_DEPLOY.md) for project creation, secrets and custom-domain setup.

### Stripped Release Builds

Set `RELEASE_VERSION` (leading `v` is stripped; defaults to `1.0.0`), e.g. `RELEASE_VERSION=1.1.0 ./scripts/release.sh`.

1. Copy `androidApp/keystore.properties.example` to `androidApp/keystore.properties` (gitignored) or generate a keystore:
   ```bash
   ./kotlin tool generate-keystore \
     --properties-file androidApp/keystore.properties \
     --keystore-file androidApp/release.keystore
   ```
2. Run the Linux/Android release packager:
   ```bash
   ./scripts/release.sh
   ```
   Outputs signed, R8-shrunk Android artifacts (`dist/android/fana-cumik-${RELEASE_VERSION}-release.apk` and `.aab`), a stripped/recompressed Desktop fat JAR (`dist/desktop/fana-cumik-${RELEASE_VERSION}.jar`), and a stripped `jlink` + `jpackage` Linux bundle (`dist/desktop/fana-cumik-${RELEASE_VERSION}-linux-x64.tar.xz`) plus AppImage (`dist/desktop/fana-cumik-${RELEASE_VERSION}-linux-x64.AppImage`) when `jlink`/`jpackage` and `appimagetool` are available (`APPIMAGETOOL_BIN` / `REQUIRE_APPIMAGE=1` in CI).
3. Run the Windows portable packager on a Windows host (needs Python, NSIS `makensis`, and `jlink`/`jpackage`):
   ```powershell
   pwsh -File scripts/release-windows.ps1
   ```
   Outputs a stripped Desktop JAR (`dist/desktop/fana-cumik-${RELEASE_VERSION}-windows.jar`) and a self-extracting portable executable at `dist/release/fana-cumik-windows-x64.exe`.
4. `scripts/release.sh` also writes version-neutral assets and `SHA256SUMS.txt` under `dist/release/` (`fana-cumik-android-release.apk`, `fana-cumik-android-release.aab`, `fana-cumik-desktop.jar`, `fana-cumik-linux-x64.tar.xz`, `fana-cumik-linux-x64.AppImage`, `SHA256SUMS.txt`); `scripts/release-windows.ps1` adds `fana-cumik-windows-x64.exe` there. These are the exact names the download table publishes, and `.github/workflows/release.yml` merges both jobs into one `dist/release/` with a unified `SHA256SUMS.txt`.

See [`docs/RELEASE_PLAN.md`](docs/RELEASE_PLAN.md) for the GitHub Release publishing checklist and CI secrets setup.

---

## Release Notes

<details open>
<summary><strong>New in 1.3.0</strong>: one control per setting, load ahead replaces Wi-Fi-only cache</summary>

- **Each numeric setting is one slider with its exact value**: auto-scroll speed and max auto-cache size are preset chips (`1, 2, 3, 5, 8, 12, 20, 30, 60` seconds and `128 / 256 / 512 / 1024 MB`), a slider that follows the current value, and an editable exact value at the end of the row. The preset chips only set that value.
- **Load ahead replaces "auto-cache on Wi-Fi only"**: the single control has three states, **Off** (only the visible pages), **1 screen** (a screen above and below) and **Full** (two screens below).
- **Auto-next chapter decides the end of a chapter**: with it on, the reader fetches the next chapter's page list when the chapter opens and a webtoon appends the next segment when the scroll reaches the bottom; with it off, no level fetches past the chapter on screen.
- **The home screen opens at the top**: the sources list no longer restores the offset it was last scrolled to and the **Continue reading** card is brought into view when it arrives, so it starts where it belongs instead of on the source list.
- **A waiting screen shows its shape**: the source list, a title grid and the history list lay out placeholder rows and covers while they load instead of a spinner in an empty surface, and the two-pixel bar under the header runs for every load, a search on the first keystroke included. Each placeholder is sized like the row or cover it stands in for, so a title grid waits with the columns and the cell size that grid will use on that screen, the details screen waits with its description block, chapters heading, toolbar and header lines, and the history list waits with its bucket header so both its list and the loaded list start at the same offset. The swap to real content fades over 180 ms instead of popping, in the listing, sources and history screens and for the items in the details chapter list, and it is instant when reduce motion is on.
- **Reader sheets wear the canvas colour**: the chapters sheet and the settings sheet are painted `#101115`, and hairline dividers close their sections instead of cards.
- **A chapter row marks read on a left swipe**: swiping a chapter row leftwards toggles it and the row springs back, the hint names the action the row's current state implies (**Mark read** on an unread row, **Mark unread** on a read one), it is painted inside the row's rounded shape, and the same toggle stays available to screen readers.
- **Chapter totals count to the newest chapter**: a chapter a source re-uploads under a second id no longer inflates the total, the details heading keeps every entry, and the reader and the history rows read `Ch. 290/290` instead of `Ch. 290/303`.
- **A search starts at the top of its results**: the grid returns to the first item when the query or the source changes, instead of holding the offset of the list it was left at.
- **A description names its series**: the details description opens with the series title in brackets, so the paragraph says what it describes.
- **History deletes on a left swipe**: the per-row delete button is gone, a left swipe deletes the row, and a screen-reader action keeps the same control.
- **History is read once per app run**: re-entering History no longer shows a fetching state, and only pull-to-refresh or the header refresh button reloads the list.
- **Sources open from the copy on the device**: the source list costs no request on any app start, including after the cache ages out, only the header refresh button fetches, and the list is written to disk even when auto-cache is off.
- **The app does less work to show the same screen**: a chapter page stays decoded when you scroll back to it, opening a series or a chapter no longer waits for the offline index to be written, the History list and the details chapter list do less work on every keystroke and download tick, the splash clears as soon as the home list has sources, and the startup cache pass runs after the window is up instead of in front of it.
- **The shared module is split**: the code now lives under `core/` and `feature/`, so the suite runs with `./kotlin test` and a single area with `./kotlin test -m reader`.
- [1.3.0 release notes](https://masfana.github.io/FanaCumik-App/#release-notes) and the [changelog](CHANGELOG.md)

</details>

<details>
<summary><strong>New in 1.2.4</strong>: offline sources and history, saved chapters reachable</summary>

- **Sources and listings open offline**: the source list and the last titles page are kept on the device, so a cold start with no connection shows the catalog instead of an error screen, and a pull-to-refresh offline answers from that copy.
- **Resume opens the chapter you saved**: a race between the checkpoint and a freshly fetched chapter list tagged the webtoon segment with the newest chapter's index, so a resume, and the checkpoint it then wrote, jumped to the latest chapter.
- **Deleting a history entry updates the list in place**: no re-list, no refresh spinner, and no extra page fetched because the list got shorter.
- **A saved chapter reaches History before it is read**: a chapter downloaded for a series with no reading history now lists that series in History and in the continue-reading card, marked **Saved offline**. An existing checkpoint is never overwritten.
- **History reaches downloads**: the History menu opens the storage screen, where saved chapters can be read or deleted. Deleting a history entry keeps the saved chapter and its metadata.
- **Saved chapters leave no dead history row**: deleting a chapter or a whole saved series, or using **Clear saved** or **Clear all**, drops History rows for chapters that were never read. A chapter you have read keeps its row and progress.
- **The next chapter downloads while you read**: pages past the viewport are fetched into the on-device cache without being drawn, the fetch waits while a visible page is loading, each page reserves its space before it decodes, and a chapter opened straight onto its last page still arms the next one.
- **Auto-scroll keeps playing**: starting playback rebuilds the image plan, so the page it waits on is requested instead of leaving playback parked, and a page that is still decoding no longer makes the button do nothing.
- **Webtoon prefetch follows screen height**: the reader prepares up to three screenfuls ahead. With full prefetch off, PNG, JPEG, WebP, GIF and BMP headers help short panels reserve the right space before they load.
- **Cache cleanup keeps saved chapters and the page on screen**: disk cleanup can clear temporary images when normal eviction falls short. Android can free reusable images without dropping the visible page.
- [1.2.4 release notes](https://masfana.github.io/FanaCumik-App/#release-notes) and the [changelog](CHANGELOG.md)

</details>

<details>
<summary><strong>New in 1.2.3</strong>: auto-Scroll and Chapter Recovery</summary>

- Desktop auto-scroll pauses on pointer release or when the reader window stops, not when it only loses focus.
- The reader keeps three pages loaded ahead of the viewport, so a page is usually decoded before you scroll to it.
- Android and desktop retry stalled chapter requests after dropping idle connections. No app restart or Wi-Fi toggle is needed for this type of stall.

</details>

<details>
<summary><strong>New in 1.2.2</strong>: connections That Survive a Long Read</summary>
- **Long sessions keep their connections**: the 20 s API budget is a coroutine cap, so Ktor no longer builds and abandons a fresh HTTP client (own pool + dispatcher) for every call; keep-alive survives and sockets stop piling up.
- **Switching networks recovers immediately**: Android clears idle connections when the network appears or disappears, so a wifi ↔ mobile handover no longer waits on dead sockets.
- **Cancelled pages come back**: a page whose load was cancelled by a cache clear re-arms automatically instead of spinning until you scroll or restart.

</details>

<details>
<summary><strong>New in 1.2.1</strong>: reliable Resume, No Auto-Scroll Stalls</summary>

- **Resume lands where you left off**: the exact page *and* the in-page scroll offset come back, instead of the chapter reopening at page 1 and overwriting its own checkpoint.
- **Finishing a chapter is remembered**: the completion written at the end is no longer undone by a position capture that was already in flight.
- **Auto-scroll keeps moving**: it holds only inside the last screen of loaded content, asks for the page just past the viewport while playing, and steps in sub-pixel increments.
- **Instant chapter advance**: auto-next switches as soon as the next chapter's page list is known, and a chapter that fails to load offers **Retry next chapter**, which keeps auto-scroll playing.
- **One desktop window at a time**: a second launch exits instead of sharing `history.db`.

</details>

<details>
<summary><strong>New in 1.2.0</strong>: chapter Selection, Ch. X/N History & Cache-First Browsing</summary>

- **Chapter multi-selection**: Select multiple chapters to bulk mark read/unread or download offline.
- **Ch. X/N history & resume**: History rows and the continue card are labelled `Ch. X/N` and resume at the checkpoint you read last.
- **Center-first HD reader**: Center-first HD reader window with a live tile LRU for responsive scrolling.
- **Cache-first details**: Manga details are served from the on-device cache and refetched only on pull-to-refresh.

| Chapter selection | Ch. X/N history | Cache-first details |
|---|---|---|
| <img src="docs/screenshots/mobile-details-selection.png" width="230" alt="Chapter multi-selection with All, Unread, Mark read, Mark unread, Download and Done"> | <img src="docs/screenshots/mobile-history.png" width="230" alt="Reading history rows labelled Ch. X/N"> | <img src="docs/screenshots/mobile-details.png" width="230" alt="Manga details with read state and Save offline"> |

</details>

<details>
<summary><strong>New in 1.1.0</strong>: offline, Cache & DNS</summary>

| Cache manager | DNS over HTTPS | Offline downloads |
|---|---|---|
| <img src="docs/screenshots/android-cache-manager.png" width="230" alt="Cache manager with per-series and per-chapter sizes, maintenance and clear actions"> | <img src="docs/screenshots/android-doh-settings.png" width="230" alt="Custom DNS over HTTPS settings with Cloudflare, Google, AdGuard and custom endpoints"> | <img src="docs/screenshots/android-offline-downloads.png" width="230" alt="Series screen saving chapters offline with saved badges"> |
| Storage summary split into saved chapters, auto images, API cache and disk overhead; per-series and per-chapter sizes; **Clean unused**, **Clear auto-cache**, or clear everything while history and settings survive. | Toggle **Custom DNS (DoH)**, pick Cloudflare, Google, AdGuard, or paste up to four custom `https://` endpoints; falls back to the device resolver when unreachable. | Save a chapter or a whole series (**Saving 4/62 · Cancel** progress) and read it offline; saved chapters are marked in the chapter list and survive cache clears. |

</details>

---

## License

MIT License. See [`LICENSE`](LICENSE).
