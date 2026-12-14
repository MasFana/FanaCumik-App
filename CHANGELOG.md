# Changelog

All notable changes to **Fana Cumik** (`MasFana/FanaCumik-App`) are documented in this file.

## [Unreleased]

## [1.3.0] - 2026-12-13

### Interface
- **The home screen opens at the top**: the sources list no longer restores the offset it was last scrolled to and the **Continue reading** card is brought into view when it arrives, so it starts where it belongs instead of on the source list.
- **A waiting screen shows its shape**: the source list, a title grid and the history list lay out placeholder rows and covers while they load instead of a spinner in an empty surface, and the two-pixel bar under the header runs for every load, a search on the first keystroke included. Each placeholder is sized like the row or cover it stands in for, so a title grid waits with the columns and the cell size that grid will use on that screen, the details screen waits with its description block, chapters heading, toolbar and header lines, and the history list waits with its bucket header so both its list and the loaded list start at the same offset. The swap to real content fades over 180 ms instead of popping, in the listing, sources and history screens and for the items in the details chapter list, and it is instant when reduce motion is on.
- **The reader sheets use the canvas colour**: the chapters sheet and the settings sheet are painted `#101115`, and their sections are closed by hairline dividers instead of cards.
### Settings
- **Each numeric setting is one slider with its exact value**: auto-scroll speed and max auto-cache size are preset chips (speed `1, 2, 3, 5, 8, 12, 20, 30, 60` seconds, cache `128 / 256 / 512 / 1024 MB`), a slider that follows the current value, and an editable exact value at the end of the row. The preset chips only set that value.
- **Each control explains its own state**: **Load ahead** describes only the option that is selected, **Page fit** is disabled and labelled "Paged modes only" while a webtoon is open, and the DNS section lists host names instead of raw endpoint URLs.

### Reader
- **Load ahead replaces "auto-cache on Wi-Fi only"**: the old toggle only stopped the disk cache from being written, the pages were still downloaded, so it saved no data and cost the cache. One **Load ahead** control now sets how far the reader fetches: **Off** only the visible pages, **1 screen** a screen above and below, **Full** two screens below (it was three). The default is **1 screen**. **Auto-next chapter** is what reaches past the chapter on screen: its page list is fetched when the chapter opens instead of in its last three pages, so both levels download and pre-decode the start of the next one from the first page. With Auto-next off, no level fetches the next chapter, and a webtoon appends it when the scroll reaches the bottom instead of ahead of you.

### Catalog & Details
- **A chapter row toggles read state by swipe**: swipe the row leftwards (one direction only) to mark it read or unread, the row springs back, the hint names the action the row's current state implies ("Mark read" on an unread row, "Mark unread" on a read one), the hint is painted inside the row's rounded shape, and the same toggle stays available to screen readers.
- **Chapter totals count to the newest chapter**: the details heading still counts every entry a source publishes, so a series whose chapters are re-uploaded under a second id keeps its full list, while the reader and the history rows count to the newest chapter number, so that series reads `Ch. 290/290` instead of `Ch. 290/303`. A catalog of named chapters falls back to its chapter count.
- **A search starts at the top of its results**: the grid returns to the first item when the query or the source changes, instead of holding the offset of the list it was left at.
- **A description names its series**: the details description opens with the series title in brackets, so the paragraph says what it describes.

### History
- **Swipe left replaces the delete button**: the per-row delete button is gone, and a screen-reader action is kept in its place.
- **The list is read once per app run**: re-entering History no longer shows a fetching state, and only pull-to-refresh and the header refresh button reload it.

### Sources & Offline
- **The source list opens from the copy saved on the device**: no request is made on any app start, including after the cache ages out, and only the header refresh button fetches.
- **The list survives auto-cache being off**: it is written to disk regardless, because the app cannot start without it.
### Performance
- **The app does less work to show the same screen**: a chapter page stays decoded when you scroll back to it, opening a series or a chapter no longer waits for the offline index to be written, the History list and the details chapter list do less work on every keystroke and download tick, the splash clears as soon as the home list has sources, and the startup cache pass runs after the window is up instead of in front of it.

### Release & Build
- **The suite is one module per feature**: the old `shared` module is gone, replaced by `app-shell`, `core/{model,domain,designsystem,ui,network,database}`, `feature/{catalog,reader,history,settings}` and the `androidApp`, `desktopApp` and `webApp` hosts, so `./kotlin test` runs everything, `./kotlin test -m reader` runs one module, and `./kotlin check` runs every module's tests plus the Android device check.

## [1.2.4] - 2026-12-11

### Offline & Cache
- **Sources and listings survive an offline start**: the source list and the last titles page are kept in the on-device cache, and a pull-to-refresh with no network answers from that copy instead of an error screen.
- **The temporary image cache recovers when eviction falls short**: if normal eviction cannot bring disk use under its limit, the app clears temporary images. Saved chapters stay on disk.
### Reading History
- Deleting an entry updates the list in place: no re-list, no refresh spinner, and no extra page fetched because the list got shorter.
- **Resume opens the chapter you saved**: a race between the saved chapter and the freshly fetched chapter list could tag the webtoon segment with the newest chapter's index, so a resume, and the checkpoint it then wrote, jumped to the latest release.
- **A saved chapter reaches History before it is read**: downloading a chapter of a series with no reading history now lists that series in History (and the continue-reading card) at the saved chapter, with a "Saved offline" marker; an existing checkpoint is never overwritten.
- **History reaches the downloads**: the History menu opens the storage screen, where saved chapters can be read or deleted, and deleting a history entry keeps the saved chapter and its metadata.
- Deleting a saved chapter (or a whole saved series) from the storage screen also drops its History row when that entry was never read, so History no longer lists a chapter whose files are gone; the bulk **Clear saved** and **Clear all** actions do the same across the library, and a chapter you have read always keeps its row and progress.
### Reader
- **The next chapter is ready before you reach it**: reading near the end of a chapter fetches the rest of it and the whole next one into the on-device cache without drawing them, so a chapter boundary costs nothing to cross. Only a newer chapter you have not finished is fetched.
- **The prefetch keeps out of the way**: it waits while a visible page is loading and stops when the cache budget is full, so it never competes with what is on screen.
- **A page reserves its space before it decodes**: the placeholder takes its shape from the first bytes of the downloaded file, so pages no longer jump as they appear, and prefetched pages are counted against the cache budget like pages you have read, so the eviction can reclaim them.
- **Opening a chapter at its last page still fills the next one**: a resume straight onto the final page used to skip the download entirely; it now arms it at once, and the fetch starts from the next chapter's first page instead of leaving a gap.
- **Auto-scroll no longer freezes once it starts**: starting playback rebuilds the plan behind the images, so the page just past the viewport is requested and the hold playback waits on resolves. On a metered connection, where nothing is prefetched, it used to stop at the first hold with no way back but a touch of the screen.
- **Auto-scroll starts on a page that is still decoding**: the button only refuses a page that already failed, so a slow page no longer makes the tap do nothing.
- **Webtoon prefetch follows screen height**: the reader prioritizes visible panels and prepares up to three screenfuls below them. Short strips fit more panels into that window than tall pages.
- **Panel placeholders use image dimensions**: when full prefetch is off, the reader measures the same window from PNG, JPEG, WebP, GIF and BMP headers without downloading full images ahead.
- **Android frees reusable images when the app is hidden or memory runs low**: the reader drops cached images and offscreen tiles without discarding the page on screen.

## [1.2.3] - 2026-12-10

### Reader
- Desktop auto-scroll pauses on pointer release or when the reader window stops. Losing focus alone no longer pauses it.
- The reader prefetches three pages past the viewport and downloads two of them at once, so the next page is usually ready before it scrolls into view.

### Network
- Android and desktop drop idle connections after a socket timeout so a stalled chapter request can recover without restarting the app or toggling Wi-Fi. The chapter request retries once within the existing 20-second budget. Image download timeouts are unchanged.

## [1.2.2] - 2026-12-09
### Reader
- **A page cancelled by a cache clear loads again**: the image planner used to leave visible pages on an endless spinner after the cache-clear hook cancelled their jobs, recoverable only by scrolling or restarting the app; it now re-arms the plan for the pages still on screen.
### Network
- **Long reading sessions keep reusing connections**: the 20 s API budget was applied as a per-request engine timeout, and every distinct value made Ktor build a fresh HTTP client with its own dispatcher and connection pool, then abandon it on cache eviction. The budget now caps each attempt as a coroutine, so one client, one pool and keep-alive survive the whole session.
- **Switching networks recovers immediately**: Android drops the idle connection pool when a network appears or disappears, so a wifi ↔ mobile switch no longer leaves dead pooled sockets to time out first.

## [1.2.1] - 2026-12-09

### Reader
- **Resume goes back where you were**: opening a chapter with a saved checkpoint restores the exact page *and* the in-page scroll offset. The first frame drawn before the pages landed used to be captured as a real position, so a chapter reopened at page 1 and its stored checkpoint was overwritten.
- **Finishing a chapter sticks**: the completion written when auto-scroll (or a manual scroll) reaches the end is no longer undone by a position capture that was already in flight, so the read state and the resume point survive.
- **Auto-scroll no longer stops mid-page**: it holds only inside the last screen of loaded content instead of a whole page early, and while playing it asks for the page just past the viewport together with the visible ones, so the hold always resolves.
- **Chapter advance is immediate**: auto-next switches as soon as the next chapter's page list is known instead of waiting up to 35 s for its first image to decode.
- **Failed advance is recoverable**: the end-of-chapter card offers **Retry next chapter** when the next chapter cannot be fetched, and retrying keeps auto-scroll playing instead of restarting paused.
- Auto-scroll advances in sub-pixel steps, so slow speeds no longer jitter between whole pixels.

### Desktop
- **One window at a time**: a second launch reports `Fana Cumik is already running.` and exits instead of sharing `history.db` with the running instance, which let two windows overwrite each other's checkpoints.

### Network
- **DNS-over-HTTPS is on by default** (Desktop & Android), so ISP and captive-portal DNS hijacking is bypassed out of the box; Settings → DNS still turns it off or switches provider.
- DoH providers use IP literals (Cloudflare `1.1.1.1`, Google `8.8.8.8`, AdGuard `94.140.14.14`), so bootstrapping never depends on the resolver being bypassed.
- Configured DoH endpoints are raced with a 4 s per-query budget; a blocked resolver no longer delays every new connection.
- Image downloads get a 120 s request budget (API calls keep their own 20 s) and the idle connection pool holds 24 sockets, fixing cut-off webtoon strips on slow links and repeated TLS handshakes while scrolling.

## [1.2.0] - 2026-12-07

### Reading History
- History rows and the continue-reading card show **`Ch. X/N`** position out of the known chapter total, refreshed with the chapter list when you pull to refresh.
- Continue-reading and the Details primary action resolve the resumed chapter through one shared latest-chapter ordering, so a resume opens the checkpoint you actually read last instead of a re-ordered newest chapter.
- Marking chapters unread now clears their saved reading progress instead of only flipping the read flag.
- Chapter counts in History come from data already on the device; only pull-to-refresh or the refresh button asks the source for them (at most once a minute per series).
- History re-reads its list (and the continue card) when you come back from the reader, so `Ch. X/N` reflects what you just read instead of waiting for a pull.

### Details
- **Chapter multi-selection**: long-press (or the row's "Select chapter" accessibility action) enters a contextual top bar with All / Unread / Mark read / Mark unread / Download / Done; Escape or Back leaves the mode.
- Selected chapters can be saved offline in one action, reusing the existing per-chapter download queue.

### Reader
- **Center-first HD image window**: the reader preloads the visible page's neighbours and keeps a live tile LRU, so jumping pages in webtoon mode shows the target page first instead of a blank frame.
- Fixed tile decode/cancel races that could leave a stale page painted after a fast jump.

### Cache & Performance
- Cache eviction runs in budgeted batches and local page reads are offloaded from the UI path, so browsing no longer hitches while the cache trims.
- The page cache keeps its access timestamp on local rows, so re-reading a chapter keeps its pages newest in the eviction order instead of first out.
- Manga details are served from the on-device cache and refetched only on pull-to-refresh or the refresh button, so navigating between screens no longer re-requests the source.

### Release & Build
- Android `versionCode`/`versionName` are derived from the release tag (`major*10000 + minor*100 + patch`) and a version that is not newer than the last tag is refused.
- The release refuses to sign with a throwaway keystore and verifies the shipped APK certificate fingerprint.
- The R8 mapping is published with every release as `fana-cumik-mapping.zip` so crash traces can be retraced.

## [1.1.0] - 2026-12-04

Offline reading, on-device cache management, an encrypted-DNS resolver, and portable Windows/Linux builds on top of the 1.0.0 reader.

### Web
- **Kotlin/Wasm web build** (`webApp` module) deployed to Cloudflare Pages at **`https://app.fmo.qzz.io`** with the same Sources → Browse → Details → Reader → History flow.
- Same-origin Pages Functions: `/api/*` proxies `https://api.fmo.qzz.io`, `/img?u=` proxies covers and chapter pages (upstream sends no CORS headers).
- Browser persistence via `localStorage`: reading history (compacted per manga) and reader settings; browser Back drives in-app navigation.
- `HistoryStore` / `SettingsStore` contracts extracted from the SQLite/DataStore implementations so Android/JVM and web share the same UI and view model.

### Offline & Cache
- **Offline chapter and series downloads**: save chapters to device storage and read them back with no network connection.
- **Cache manager screen**: sizes for each series, chapter and page, dangling-data prune, clear auto/local/all, and per-series sync.
- **Bounded auto-cache**: FIFO eviction of auto-cached pages and covers before API metadata, against a configurable image cache budget (32 MB to 8 GB, with 128 / 256 / 512 / 1024 MB presets).

### Network
- **DNS-over-HTTPS resolver**: Cloudflare, Google, AdGuard, or custom HTTPS endpoints via OkHttp `CustomDns` on JVM/Android, with in-memory TTL caching, single-flight lookups, and system-resolver fallback.
- **Metered-network awareness**: temporary disk caching can be limited to unmetered networks while saved chapters still download.

### Reader
- **Continuous webtoon segments**: preload the next chapter segment with inline dividers, and auto-next with a bounded wait instead of stalling.
- **Paged RTL/LTR** reading with the page slider and adaptive restore checkpoints, corrected once page sizes are measured.

### Reliability & Performance
- Settings sliders stay responsive while dragging and commit on release.
- Cache sizes load from aggregated indexes instead of rescanning every file; startup skips unchanged chapter manifests.
- History stays fast as it grows, and cover backfill no longer reloads the list.
- Auto-next has a bounded wait instead of stalling, and forcing a refresh no longer cancels other in-flight loads.
- Wasm history retries with bounded backoff when `localStorage` quota is exceeded; the desktop store reopens a dead SQLite handle.
- Download-job tracking is identity-safe, so a cancelled job cannot remove a newer download for the same chapter.

### Packaging
- **Windows x64 portable EXE** (NSIS) and **Linux x64 AppImage** release artifacts.
- Version-neutral release asset names and a unified `SHA256SUMS.txt`.

## [1.0.0] - 2026-12-02

Initial production release for **Android** and **Desktop (JVM)** built with Kotlin Multiplatform and Compose Multiplatform, backed by [`MasFana/FanaCumik-API`](https://github.com/MasFana/FanaCumik-API) (`https://api.fmo.qzz.io`).

### Highlights
- **Multi-Source Browsing & Search**: Browse live manga sources, latest updates, and debounced title search with infinite paging.
- **HD Webtoon & Paged Readers**:
  - Continuous Webtoon mode with unlimited next-chapter transitions, chapter dividers, and **HD vertical slice decoding** (`BitmapRegionDecoder` on Android, Skia `Surface` on Desktop) so tall webtoon strips render crisp without GPU texture downscaling.
  - RTL and LTR paged reader with 2x zoom/pan, jump-to-page, keyboard shortcuts (`Arrow` keys, `PageUp`/`PageDown`, `M`, `F`/`F11`, `Tab`, `Escape`), and responsive chapter sheet/dock.
  - Timed auto-scroll with instant stop on user touch/scroll/wheel.
- **Durable Reading History & Checkpoints**:
  - SQLite-backed reading history compacted to one latest-read entry per manga with side cover thumbnails, source badges, exact fractional scroll-offset restore, per-manga deletion, and chapter-aware **Resume Ch. X** actions.
- **Bounded Caching & Offline Fallback**:
  - Shared Ktor HTTP client, 48 MiB Coil memory cache + 512 MiB image disk cache (`images-v1`), 32-entry RAM LRU + 16 MiB metadata disk cache (`metadata-v1`) with 7-day stale fallback on network/5xx failure.
- **Web**: Browser build on Cloudflare Pages (`app.fmo.qzz.io`).
- **Brand Identity & Stripped Release Packaging**:
  - **Night Ink** (`#101115`), **Paper Ivory** (`#F4EFE7`), **Ember Orange** (`#FF693C`), and **Panel Charcoal** (`#25252C`) palette.
  - Custom mascot launcher icons, Android 12+ splash screen, Desktop window/taskbar icon, R8 shrinking/log stripping on Android, and stripped JVM `app-image` + optimized fat JAR on Desktop.
