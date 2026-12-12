# GitHub Release Plan — `MasFana/FanaCumik-App`

Checklist and release workflow for publishing **`MasFana/FanaCumik-App`** alongside [`MasFana/FanaCumik-API`](https://github.com/MasFana/FanaCumik-API).

---

## 1. Repository & Remote Setup

1. Create repository **`MasFana/FanaCumik-App`** on GitHub (public or private):
   ```bash
   gh repo create MasFana/FanaCumik-App --public --source=. --remote=origin
   ```
   Or attach an existing remote:
   ```bash
   git remote add origin https://github.com/MasFana/FanaCumik-App.git
   ```
2. Verify secrets and keystores are **not** tracked (`androidApp/keystore.properties`, `*.keystore`, `dist/` are in `.gitignore`):
   ```bash
   git status
   ```
3. Commit and push `main`:
   ```bash
   git add -A
   git commit -m "feat: Fana Cumik v1.0.0 Android & Desktop reader"
   git push -u origin main
   ```

---

## 2. GitHub Secrets & Pages Configuration

### A. Android Signing Secrets (`Settings → Secrets and variables → Actions`)

Add these 4 repository secrets so `.github/workflows/release.yml` signs every tagged APK/AAB with your consistent upload/release key:

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | `base64 -w 0 androidApp/release.keystore` |
| `ANDROID_KEYSTORE_PASSWORD` | Your keystore password |
| `ANDROID_KEY_ALIAS` | `fanacumik` |
| `ANDROID_KEY_PASSWORD` | Your key password |
| `ANDROID_CERT_SHA256` | Certificate fingerprint of that keystore: `keytool -list -v -keystore androidApp/release.keystore -alias fanacumik` → the `SHA256:` value |

> `ANDROID_KEYSTORE_BASE64` is required: the workflow fails instead of generating a temporary key, because a different key per release breaks in-place updates. `ANDROID_CERT_SHA256` makes CI verify the shipped APK carries that certificate.

### A2. Cloudflare Pages secrets (web build → `app.fmo.qzz.io`)

| Secret | Value |
|---|---|
| `CLOUDFLARE_API_TOKEN` | Token with **Cloudflare Pages: Edit** |
| `CLOUDFLARE_ACCOUNT_ID` | Cloudflare account ID |

Deployment details: [`WEB_DEPLOY.md`](WEB_DEPLOY.md).

### B. GitHub Pages (`Settings → Pages`)

1. Set **Source** = `Deploy from a branch`.
2. Select branch **`main`** and folder **`/docs`**.
3. Published URLs:
   - Showcase & Screenshots: `https://masfana.github.io/FanaCumik-App/`
   - Instant Latest Release Redirect: `https://masfana.github.io/FanaCumik-App/download/`
   - Direct Platform Redirects:
     - `?target=android` → `fana-cumik-android-release.apk`
     - `?target=aab` → `fana-cumik-android-release.aab`
     - `?target=jar` → `fana-cumik-desktop.jar`
     - `?target=linux` → `fana-cumik-linux-x64.tar.xz`

---

## 3. Release Asset Naming Contract

To guarantee `https://github.com/MasFana/FanaCumik-App/releases/latest/download/<asset>` works permanently across all future versions (`v1.0.0`, `v1.0.1`, ...), every release uploads **version-neutral asset names** alongside `SHA256SUMS.txt`:

- `fana-cumik-android-release.apk`
- `fana-cumik-android-release.aab`
- `fana-cumik-desktop.jar`
- `fana-cumik-linux-x64.AppImage`
- `fana-cumik-windows-x64.exe`
- `fana-cumik-linux-x64.tar.xz`
- `fana-cumik-mapping.zip` (R8 map, for retracing crash traces)
- `SHA256SUMS.txt`

`./scripts/release.sh` automatically populates both `dist/{android,desktop}/` (versioned) and `dist/release/` (version-neutral + `SHA256SUMS.txt`).

---

## 4. Publishing a Release

### Option A — Automated via Git Tag (Recommended)

```bash
git tag -a v1.0.0 -m "Fana Cumik v1.0.0"
git push origin v1.0.0
```
`.github/workflows/release.yml` runs `./kotlin test`, executes `./scripts/release.sh`, and creates the GitHub Release with screenshots and `CHANGELOG.md` highlights.
The tag is the version: `scripts/set-android-version.sh` writes `versionCode` (`major*10000 + minor*100 + patch`) and `versionName` into `androidApp/module.yaml` before the Android build, and refuses a version that is not newer than the latest tag.
`./scripts/release-notes.sh v1.2.0` renders the release page notes from the `CHANGELOG.md` section for that tag.

### Option B — Manual Local Publish via `gh` CLI

```bash
./kotlin test
./scripts/release.sh
gh release create v1.0.0 dist/release/* \
  --repo MasFana/FanaCumik-App \
  --title "Fana Cumik v1.0.0" \
  --notes-file CHANGELOG.md
```
`./scripts/release-notes.sh v1.2.0` renders the release page notes from the `CHANGELOG.md` section for that tag.

---

## 5. Post-Release Verification

1. Open `https://github.com/MasFana/FanaCumik-App/releases/latest` and confirm all 8 assets + screenshots render properly.
2. Test `curl -IL https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-android-release.apk` resolves with HTTP `302` → `200`.
3. Confirm [`MasFana/FanaCumik-API`](https://github.com/MasFana/FanaCumik-API) README link to `MasFana/FanaCumik-App` resolves cleanly.
