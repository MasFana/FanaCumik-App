#!/usr/bin/env bash
set -euo pipefail

if [[ $# -lt 1 || -z "${1}" ]]; then
  echo "Usage: $0 <tag>" >&2
  exit 1
fi

TAG="$1"
VERSION="${TAG#v}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
CHANGELOG="${REPO_ROOT}/CHANGELOG.md"

SECTION_BODY=""
if [[ -f "${CHANGELOG}" ]]; then
  SECTION_BODY="$(awk -v ver="${VERSION}" '
    index($0, "## [" ver "]") == 1 { in_sec = 1; next }
    in_sec && /^## \[/ { exit }
    in_sec { print }
  ' "${CHANGELOG}" | sed -e :a -e '/^\n*$/{$d;N;ba' -e '}' | sed '/./,$!d')"
fi

if [[ -z "${SECTION_BODY}" ]]; then
  SECTION_BODY="_See [CHANGELOG.md](https://github.com/MasFana/FanaCumik-App/blob/main/CHANGELOG.md)._"
fi

cat <<'EOF'
## Fana Cumik Release

Kotlin Multiplatform manga and webtoon reader for **Android** and **Desktop**, backed by [`MasFana/FanaCumik-API`](https://github.com/MasFana/FanaCumik-API).

EOF

printf '## What'\''s new in %s\n\n%s\n\n' "${VERSION}" "${SECTION_BODY}"

cat <<'EOF'
### Direct Latest Downloads
- **Android APK (API 24+):** [`fana-cumik-android-release.apk`](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-android-release.apk)
- **Android App Bundle:** [`fana-cumik-android-release.aab`](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-android-release.aab)
- **Android obfuscation map (retrace crash traces):** [`fana-cumik-mapping.zip`](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-mapping.zip) — `retrace -verbose fana-cumik-mapping.zip trace.txt`
- **Desktop JAR (Java 21+):** [`fana-cumik-desktop.jar`](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-desktop.jar)
- **Desktop Linux x64 AppImage:** [`fana-cumik-linux-x64.AppImage`](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-linux-x64.AppImage)
- **Desktop Linux x64 Bundle:** [`fana-cumik-linux-x64.tar.xz`](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-linux-x64.tar.xz)
- **Desktop Windows x64 Portable:** [`fana-cumik-windows-x64.exe`](https://github.com/MasFana/FanaCumik-App/releases/latest/download/fana-cumik-windows-x64.exe)

### Screenshot Demo
| Desktop Browse | Desktop Webtoon Reader |
| :---: | :---: |
| ![Desktop Browse](https://raw.githubusercontent.com/MasFana/FanaCumik-App/main/docs/screenshots/desktop-browse.png) | ![Desktop Reader](https://raw.githubusercontent.com/MasFana/FanaCumik-App/main/docs/screenshots/desktop-reader.png) |

| Sources | Browse | Details | Chapter selection | Reader | History |
| :---: | :---: | :---: | :---: | :---: | :---: |
| ![Sources](https://raw.githubusercontent.com/MasFana/FanaCumik-App/main/docs/screenshots/mobile-sources.png) | ![Browse](https://raw.githubusercontent.com/MasFana/FanaCumik-App/main/docs/screenshots/mobile-browse.png) | ![Details](https://raw.githubusercontent.com/MasFana/FanaCumik-App/main/docs/screenshots/mobile-details.png) | ![Chapter selection](https://raw.githubusercontent.com/MasFana/FanaCumik-App/main/docs/screenshots/mobile-details-selection.png) | ![Reader](https://raw.githubusercontent.com/MasFana/FanaCumik-App/main/docs/screenshots/mobile-reader.png) | ![History](https://raw.githubusercontent.com/MasFana/FanaCumik-App/main/docs/screenshots/mobile-history.png) |

See [`CHANGELOG.md`](https://github.com/MasFana/FanaCumik-App/blob/main/CHANGELOG.md) for full details and [`SHA256SUMS.txt`](https://github.com/MasFana/FanaCumik-App/releases/latest/download/SHA256SUMS.txt) for checksums.
EOF
