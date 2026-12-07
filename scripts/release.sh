#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

VERSION="${RELEASE_VERSION:-1.0.0}"
VERSION="${VERSION#v}"
APP_VERSION="${VERSION%%-*}"
APP_NAME="Fana Cumik"
# The release tag is the source of truth for the Android versionCode/versionName.
"$ROOT_DIR/scripts/set-android-version.sh" "v${VERSION}"
DIST_ANDROID="$ROOT_DIR/dist/android"
DIST_DESKTOP="$ROOT_DIR/dist/desktop"

mkdir -p "$DIST_ANDROID" "$DIST_DESKTOP"

echo "==> [1/4] Building Android release APK & AAB..."
./kotlin build -m androidApp -v release
./kotlin package -m androidApp -v release -f aab

cp "build/tasks/_androidApp_buildAndroidRelease/gradle-project-release.apk" \
   "$DIST_ANDROID/fana-cumik-${VERSION}-release.apk"
cp "build/tasks/_androidApp_bundleAndroid/gradle-project-release.aab" \
   "$DIST_ANDROID/fana-cumik-${VERSION}-release.aab"
MAPPING_SRC="build/tasks/_androidApp_buildAndroidRelease/gradle-project/build/_androidApp/outputs/mapping/release/mapping.txt"
if [ ! -f "$MAPPING_SRC" ]; then
  echo "ERROR: R8 mapping.txt not found at $MAPPING_SRC; cannot release without a symbolication map" >&2
  exit 1
fi
# Zipped: the raw map is tens of MB and ReTrace reads a zip directly.
python3 - "$MAPPING_SRC" "$DIST_ANDROID/fana-cumik-${VERSION}-mapping.zip" <<'PY'
import sys, zipfile
src, out = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    z.write(src, "mapping.txt")
PY

echo "==> [2/4] Packaging Desktop release executable JAR..."
./kotlin package -m desktopApp -v release -f executable-jar
RAW_JAR="build/tasks/_desktopApp_executableJarJvm/desktopApp-jvm-executable.jar"
OPT_JAR="$DIST_DESKTOP/fana-cumik-${VERSION}.jar"

echo "==> [3/4] Stripping & recompressing Desktop JAR..."
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

python3 - "$RAW_JAR" "$OPT_JAR" "$WORK_DIR" <<'PY'
import io, os, platform, subprocess, sys, zipfile

raw_jar, out_jar, work_dir = sys.argv[1], sys.argv[2], sys.argv[3]
host_sys = platform.system().lower()
host_arch = platform.machine().lower()
if host_sys == "linux" and host_arch in ("x86_64", "amd64"):
    keep_sqlite_prefix = "natives/linux_x64/"
elif host_sys == "linux" and host_arch in ("aarch64", "arm64"):
    keep_sqlite_prefix = "natives/linux_arm64/"
else:
    keep_sqlite_prefix = None

strip_bin = subprocess.run(["which", "strip"], capture_output=True, text=True).stdout.strip()
drop_suffixes = ("INDEX.LIST", ".SF", ".DSA", ".RSA")
drop_prefixes = ("META-INF/LICENSE", "META-INF/NOTICE", "META-INF/AL2.0", "META-INF/LGPL2.1")

def should_drop(name: str, is_sqlite_jar: bool) -> bool:
    if name == "DebugProbesKt.bin" or name.endswith("/DebugProbesKt.bin"):
        return True
    if any(name.endswith(s) for s in drop_suffixes):
        return True
    if any(name.startswith(p) for p in drop_prefixes):
        return True
    if is_sqlite_jar and keep_sqlite_prefix and name.startswith("natives/") and not name.startswith(keep_sqlite_prefix):
        return True
    return False

def process_inner_jar(jar_name: str, raw_bytes: bytes) -> bytes:
    is_sqlite = "sqlite-bundled" in jar_name
    buf = io.BytesIO()
    with zipfile.ZipFile(io.BytesIO(raw_bytes), "r") as zin, \
         zipfile.ZipFile(buf, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zout:
        for info in zin.infolist():
            if info.is_dir() or should_drop(info.filename, is_sqlite):
                continue
            data = zin.read(info.filename)
            if strip_bin and info.filename.endswith(".so"):
                tmp_so = os.path.join(work_dir, os.path.basename(info.filename))
                with open(tmp_so, "wb") as f:
                    f.write(data)
                subprocess.run([strip_bin, "--strip-unneeded", tmp_so], check=False)
                with open(tmp_so, "rb") as f:
                    data = f.read()
                os.remove(tmp_so)
            new_info = zipfile.ZipInfo(info.filename, date_time=(1980, 1, 1, 0, 0, 0))
            new_info.external_attr = info.external_attr
            zout.writestr(new_info, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    return buf.getvalue()

with zipfile.ZipFile(raw_jar, "r") as zin, \
     zipfile.ZipFile(out_jar, "w") as zout:
    for info in zin.infolist():
        if info.is_dir():
            continue
        data = zin.read(info.filename)
        if info.filename.startswith("BOOT-INF/lib/") and info.filename.endswith(".jar"):
            opt_bytes = process_inner_jar(info.filename, data)
            # Spring Boot JarLauncher requires nested jars in BOOT-INF/lib/ to be ZIP_STORED
            new_info = zipfile.ZipInfo(info.filename, date_time=(1980, 1, 1, 0, 0, 0))
            new_info.external_attr = info.external_attr
            zout.writestr(new_info, opt_bytes, compress_type=zipfile.ZIP_STORED)
        else:
            new_info = zipfile.ZipInfo(info.filename, date_time=(1980, 1, 1, 0, 0, 0))
            new_info.external_attr = info.external_attr
            zout.writestr(new_info, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
PY

if command -v jlink >/dev/null 2>&1 && command -v jpackage >/dev/null 2>&1; then
  echo "==> [4/4] Creating stripped native Desktop app-image & .tar.xz..."
  INPUT_DIR="$WORK_DIR/jpackage_input"
  RUNTIME_DIR="$WORK_DIR/slim_jre"
  APP_IMG_DIR="$DIST_DESKTOP/app-image"
  mkdir -p "$INPUT_DIR"
  cp "$OPT_JAR" "$INPUT_DIR/fana-cumik.jar"
  rm -rf "$APP_IMG_DIR"

  jlink \
    --add-modules java.base,java.desktop,java.logging,java.management,java.naming,java.net.http,java.sql,jdk.crypto.ec,jdk.unsupported \
    --strip-debug \
    --no-header-files \
    --no-man-pages \
    --compress=zip-9 \
    --output "$RUNTIME_DIR"

  jpackage \
    --type app-image \
    --name "$APP_NAME" \
    --app-version "$APP_VERSION" \
    --vendor "masfana" \
    --input "$INPUT_DIR" \
    --main-jar fana-cumik.jar \
    --main-class org.springframework.boot.loader.launch.JarLauncher \
    --runtime-image "$RUNTIME_DIR" \
    --icon "$ROOT_DIR/desktopApp/resources/icon.png" \
    --java-options "-XX:MaxRAMPercentage=50 -XX:+UseG1GC" \
    --dest "$APP_IMG_DIR"

  if command -v strip >/dev/null 2>&1; then
    find "$APP_IMG_DIR" -type f -name "*.so*" -exec strip --strip-unneeded {} + 2>/dev/null || true
  fi

  TAR_OUT="$DIST_DESKTOP/fana-cumik-${VERSION}-linux-x64.tar.xz"
  tar -C "$APP_IMG_DIR" -cf - "$APP_NAME" | xz -9 -T0 > "$TAR_OUT"

  APPIMAGE_OUT="$DIST_DESKTOP/fana-cumik-${VERSION}-linux-x64.AppImage"
  APPIMAGETOOL="${APPIMAGETOOL_BIN:-}"
  if [ -z "$APPIMAGETOOL" ] && command -v appimagetool >/dev/null 2>&1; then
    APPIMAGETOOL="$(command -v appimagetool)"
  fi

  if [ -n "$APPIMAGETOOL" ] && command -v "$APPIMAGETOOL" >/dev/null 2>&1; then
    echo "==> Building Linux x64 AppImage..."
    APPDIR="$WORK_DIR/AppDir"
    rm -rf "$APPDIR"
    mkdir -p "$APPDIR/usr"
    cp -a "$APP_IMG_DIR/$APP_NAME/." "$APPDIR/usr/"

    cat > "$APPDIR/AppRun" <<'EOF'
#!/usr/bin/env sh
HERE="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
exec "$HERE/usr/bin/Fana Cumik" "$@"
EOF
    chmod +x "$APPDIR/AppRun"

    cat > "$APPDIR/fana-cumik.desktop" <<'EOF'
[Desktop Entry]
Type=Application
Name=Fana Cumik
Exec="Fana Cumik"
Icon=fana-cumik
Categories=Graphics;Viewer;
Terminal=false
EOF

    cp "$ROOT_DIR/desktopApp/resources/icon.png" "$APPDIR/fana-cumik.png"
    cp "$ROOT_DIR/desktopApp/resources/icon.png" "$APPDIR/.DirIcon"

    ARCH=x86_64 APPIMAGE_EXTRACT_AND_RUN=1 "$APPIMAGETOOL" "$APPDIR" "$APPIMAGE_OUT"
  elif [ "${REQUIRE_APPIMAGE:-0}" = "1" ]; then
    echo "ERROR: appimagetool is required (REQUIRE_APPIMAGE=1) but was not found or is not executable." >&2
    exit 1
  fi
elif [ "${REQUIRE_APPIMAGE:-0}" = "1" ]; then
  echo "ERROR: jlink and jpackage are required for AppImage build (REQUIRE_APPIMAGE=1)." >&2
  exit 1
fi

DIST_RELEASE="$ROOT_DIR/dist/release"
rm -rf "$DIST_RELEASE"
mkdir -p "$DIST_RELEASE"
cp "$DIST_ANDROID/fana-cumik-${VERSION}-release.apk" "$DIST_RELEASE/fana-cumik-android-release.apk"
cp "$DIST_ANDROID/fana-cumik-${VERSION}-release.aab" "$DIST_RELEASE/fana-cumik-android-release.aab"
cp "$DIST_ANDROID/fana-cumik-${VERSION}-mapping.zip" "$DIST_RELEASE/fana-cumik-mapping.zip"
cp "$OPT_JAR" "$DIST_RELEASE/fana-cumik-desktop.jar"
if [ -f "$DIST_DESKTOP/fana-cumik-${VERSION}-linux-x64.tar.xz" ]; then
  cp "$DIST_DESKTOP/fana-cumik-${VERSION}-linux-x64.tar.xz" "$DIST_RELEASE/fana-cumik-linux-x64.tar.xz"
fi
if [ -f "$DIST_DESKTOP/fana-cumik-${VERSION}-linux-x64.AppImage" ]; then
  cp "$DIST_DESKTOP/fana-cumik-${VERSION}-linux-x64.AppImage" "$DIST_RELEASE/fana-cumik-linux-x64.AppImage"
fi
(cd "$DIST_RELEASE" && sha256sum fana-cumik-* > SHA256SUMS.txt)

echo "==> Release artifacts:"
ls -lh "$DIST_ANDROID" "$DIST_DESKTOP" "$DIST_RELEASE"
