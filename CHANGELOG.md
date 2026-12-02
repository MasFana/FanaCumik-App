# Changelog

All notable changes to **Fana Cumik** (`MasFana/FanaCumik-App`) are documented in this file.

## [Unreleased]

### Web
- **Kotlin/Wasm web build** (`webApp` module) deployed to Cloudflare Pages at **`https://app.fmo.qzz.io`** with the same Sources → Browse → Details → Reader → History flow.
- Same-origin Pages Functions: `/api/*` proxies `https://api.fmo.qzz.io`, `/img?u=` proxies covers and chapter pages (upstream sends no CORS headers).
- Browser persistence via `localStorage`: reading history (compacted per manga) and reader settings; browser Back drives in-app navigation.
- `HistoryStore` / `SettingsStore` contracts extracted from the SQLite/DataStore implementations so Android/JVM and web share the same UI and view model.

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
