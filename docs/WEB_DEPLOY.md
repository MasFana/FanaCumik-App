# Web Deployment — `app.fmo.qzz.io` (Cloudflare Pages)

The browser build is a Kotlin/Wasm Compose app (`webApp` module) shipped through **Cloudflare Pages**, with two Pages Functions that make the upstream API and image CDNs usable from the browser.

---

## Why the proxies exist

`https://api.fmo.qzz.io` and the source CDNs (`cdn.asurascans.com`, ...) send **no** `Access-Control-Allow-Origin` header. A browser `fetch` from `app.fmo.qzz.io` is therefore blocked by CORS. The web build talks to the same origin instead:

| Web app request | Pages Function | Upstream |
|---|---|---|
| `/api/sources`, `/api/sources/asura/latest`, ... | `functions/api/[[path]].js` | `https://api.fmo.qzz.io/*` |
| `/img?u=<https image url>` | `functions/img.js` | the image host itself |

Both are wired automatically:

- `WebAppPlatform.apiOrigin` = `${window.location.origin}/api/`
- `WebAppPlatform.imageProxyUrl` = `${window.location.origin}/img?u=<urlencoded>`, installed through `ImageUrls` and applied at every `ImageRequest` site (covers, reader pages).

`functions/img.js` only accepts `https:` URLs, requires an `image/*` content type, caps payloads at 20 MiB, and caches at the edge (`max-age=31536000, immutable`).

---

## Current deployment

| | |
|---|---|
| Cloudflare account | `REDACTED-ACCOUNT-ID` (REDACTED-ACCOUNT-NAME) — the account that owns `fmo.qzz.io` (zone `REDACTED-ZONE-ID`) |
| Pages project | `fana-cumik` (created) |
| Production URL | <https://fana-cumik-c7t.pages.dev> (`fana-cumik.pages.dev` was already taken) |
| Custom domain | `app.fmo.qzz.io` — attached to the project, `status: pending` until the CNAME exists (see step 3) |
| Deployed | 117 files + `_headers` + Functions bundle |

Deploy/redeploy from the repo root:

```bash
CLOUDFLARE_ACCOUNT_ID=REDACTED-ACCOUNT-ID \
  npx wrangler pages deploy dist/web --project-name=fana-cumik --branch=main --commit-dirty=true
```

## One-time setup

1. **Create the Pages project** (already done): dashboard → *Workers & Pages* → *Create* → *Pages* → *Direct Upload*, name **`fana-cumik`**.
   `wrangler.toml` already pins `name = "fana-cumik"` and `pages_build_output_dir = "dist/web"`.

2. **Add repository secrets** (Settings → Secrets and variables → Actions):

   | Secret | Value |
   |---|---|
   | `CLOUDFLARE_API_TOKEN` | Token with **Cloudflare Pages: Edit** permission |
   | `CLOUDFLARE_ACCOUNT_ID` | Account ID from the Cloudflare dashboard |

3. **Attach the custom domain** (already attached, still pending DNS): Pages project → *Custom domains* → *Set up a domain* → `app.fmo.qzz.io`.

   If the domain sits at `pending` with no DNS record, create it by hand — the record is the only thing Pages is waiting for:

   | Type | Name | Target | Proxy |
   |---|---|---|---|
   | `CNAME` | `app` | `fana-cumik-c7t.pages.dev` | Proxied |

   Needs a token with **Zone → DNS → Edit** (the wrangler OAuth token only carries `zone:read`). Then the certificate issues automatically.

4. Push to `main` (or run the **Deploy Web (Cloudflare Pages)** workflow manually). It runs `./scripts/build-web.sh` and deploys `dist/web`.

---

## Local development

```bash
./scripts/build-web.sh
npx wrangler pages dev --compatibility-date=2026-12-01
```

Wrangler serves `dist/web` **and** the `functions/` directory, so `/api/*` and `/img?u=...` behave exactly like production. The dev server prints its URL (default `http://localhost:8788`).

To iterate on UI only, `./kotlin build -m webApp` is incremental; only the first wasm build is slow.

---

## Output details

`scripts/build-web.sh` copies the Amper release output (`build/tasks/_webApp_buildWasmJsAppWasmJsRelease`) into `dist/web` and appends a `_headers` file:

- cross-origin isolation headers (Skiko canvas stability)
- `Content-Type: application/wasm` + immutable caching for `webApp.wasm`, `skiko.wasm`, `*.mjs`
- `index.html` revalidated on every load

`dist/web` is ~30 MB uncompressed (17 MB of it is `webApp.wasm`); Cloudflare serves it Brotli-compressed.

---

## Known web limitations

- **HD strip tiling re-fetches**: web has no Coil disk cache, so tall webtoon strips are fetched again through `/img` (edge-cached, immutable) and sliced in Skia, the same as Android/Desktop. Source strips above the proxy's 20 MiB cap fall back to the bucketed request size.
- **Storage is `localStorage`**: reading history and reader settings persist per browser (≈5 MB quota), not in SQLite.
- **Image proxy traffic** counts against the Pages Functions quota; edge caching keeps repeat reads free.
- `wrangler pages dev` does not apply the `_headers` file — local runs skip the cross-origin isolation headers (the app still boots).