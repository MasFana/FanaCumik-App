$ErrorActionPreference = "Stop"

$RootDir = Split-Path -Parent $PSScriptRoot
Set-Location $RootDir

$Version = if ($env:RELEASE_VERSION) { $env:RELEASE_VERSION } else { "1.0.0" }
$Version = $Version -replace '^v', ''
$AppVersion = ($Version -replace '-.*$', '')
$AppName = "Fana Cumik"

$DistDesktop = Join-Path $RootDir "dist\desktop"
$DistRelease = Join-Path $RootDir "dist\release"
New-Item -ItemType Directory -Force -Path $DistDesktop, $DistRelease | Out-Null

Write-Host "==> [1/4] Packaging Desktop release executable JAR..."
& .\kotlin.bat package -m desktopApp -v release -f executable-jar
if ($LASTEXITCODE -ne 0) {
    throw "kotlin.bat package failed with exit code $LASTEXITCODE"
}

$RawJar = Join-Path $RootDir "build\tasks\_desktopApp_executableJarJvm\desktopApp-jvm-executable.jar"
$OptJar = Join-Path $DistDesktop "fana-cumik-$Version-windows.jar"
$IconPng = Join-Path $RootDir "desktopApp\resources\icon.png"

$PythonCmd = Get-Command python -ErrorAction SilentlyContinue
if (-not $PythonCmd) {
    $PythonCmd = Get-Command python3 -ErrorAction SilentlyContinue
}
if (-not $PythonCmd) {
    throw "Python is required but was not found on PATH."
}

$Makensis = Get-Command makensis.exe -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source -First 1
if (-not $Makensis) {
    $DefaultMakensis = "C:\Program Files (x86)\NSIS\makensis.exe"
    if (Test-Path $DefaultMakensis) {
        $Makensis = $DefaultMakensis
    } else {
        throw "makensis.exe was not found on PATH or at $DefaultMakensis"
    }
}

$WorkDir = Join-Path ([System.IO.Path]::GetTempPath()) ("fana-cumik-win-" + [System.Guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Force -Path $WorkDir | Out-Null

try {
    $Icon256Png = Join-Path $WorkDir "icon-256.png"
    $IconIco = Join-Path $WorkDir "icon.ico"

    Write-Host "==> [2/4] Stripping Desktop JAR and generating Windows icon..."
    Add-Type -AssemblyName System.Drawing
    $SrcImg = [System.Drawing.Image]::FromFile($IconPng)
    $Bmp = New-Object System.Drawing.Bitmap(256, 256)
    $Gfx = [System.Drawing.Graphics]::FromImage($Bmp)
    try {
        $Gfx.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
        $Gfx.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
        $Gfx.DrawImage($SrcImg, (New-Object System.Drawing.Rectangle(0, 0, 256, 256)), 0, 0, $SrcImg.Width, $SrcImg.Height, [System.Drawing.GraphicsUnit]::Pixel)
        $Bmp.Save($Icon256Png, [System.Drawing.Imaging.ImageFormat]::Png)
    }
    finally {
        $Gfx.Dispose()
        $Bmp.Dispose()
        $SrcImg.Dispose()
    }
    @'
import io
import struct
import sys
import zipfile

raw_jar, out_jar, icon_png, icon_ico = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]

keep_sqlite_prefix = "natives/windows_x64/"
drop_suffixes = ("INDEX.LIST", ".SF", ".DSA", ".RSA")
drop_prefixes = ("META-INF/LICENSE", "META-INF/NOTICE", "META-INF/AL2.0", "META-INF/LGPL2.1")

def should_drop(name: str, is_sqlite_jar: bool) -> bool:
    if name == "DebugProbesKt.bin" or name.endswith("/DebugProbesKt.bin"):
        return True
    if any(name.endswith(s) for s in drop_suffixes):
        return True
    if any(name.startswith(p) for p in drop_prefixes):
        return True
    if is_sqlite_jar and name.startswith("natives/") and not name.startswith(keep_sqlite_prefix):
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

with open(icon_png, "rb") as f:
    png_data = f.read()
if png_data[:8] != b"\x89PNG\r\n\x1a\n":
    raise ValueError("icon.png is not a valid PNG")
width, height = struct.unpack(">II", png_data[16:24])
bw = 0 if width >= 256 else width
bh = 0 if height >= 256 else height
icondir = struct.pack("<HHH", 0, 1, 1)
entry = struct.pack("<BBBBHHII", bw, bh, 0, 0, 1, 32, len(png_data), 22)
with open(icon_ico, "wb") as f:
    f.write(icondir + entry + png_data)
'@ | & $PythonCmd.Source - $RawJar $OptJar $Icon256Png $IconIco
    if ($LASTEXITCODE -ne 0) {
        throw "Python JAR strip / icon generation failed with exit code $LASTEXITCODE"
    }

    Write-Host "==> [3/4] Creating slim JRE and Windows app-image..."
    $InputDir = Join-Path $WorkDir "jpackage_input"
    $RuntimeDir = Join-Path $WorkDir "slim_jre"
    $AppImgDir = Join-Path $DistDesktop "app-image-win"
    New-Item -ItemType Directory -Force -Path $InputDir | Out-Null
    Copy-Item -Force $OptJar (Join-Path $InputDir "fana-cumik.jar")
    if (Test-Path $AppImgDir) {
        Remove-Item -Recurse -Force $AppImgDir
    }

    & jlink `
        --add-modules java.base,java.desktop,java.logging,java.management,java.naming,java.net.http,java.sql,jdk.crypto.ec,jdk.unsupported `
        --strip-debug `
        --no-header-files `
        --no-man-pages `
        --compress=zip-9 `
        --output $RuntimeDir
    if ($LASTEXITCODE -ne 0) {
        throw "jlink failed with exit code $LASTEXITCODE"
    }

    & jpackage `
        --type app-image `
        --name $AppName `
        --app-version $AppVersion `
        --vendor "masfana" `
        --input $InputDir `
        --main-jar fana-cumik.jar `
        --main-class org.springframework.boot.loader.launch.JarLauncher `
        --runtime-image $RuntimeDir `
        --icon $IconIco `
        --java-options "-XX:MaxRAMPercentage=50 -XX:+UseG1GC" `
        --dest $AppImgDir
    if ($LASTEXITCODE -ne 0) {
        throw "jpackage failed with exit code $LASTEXITCODE"
    }

    Write-Host "==> [4/4] Building portable Windows executable via NSIS..."
    $ExeOut = Join-Path $DistRelease "fana-cumik-windows-x64.exe"
    $NsiPath = Join-Path $WorkDir "installer.nsi"
    $NsiTemplate = @'
Unicode True
Name "Fana Cumik"
SilentInstall silent
RequestExecutionLevel user
Icon "__ICON_ICO__"
OutFile "__EXE_OUT__"
InstallDir "$LOCALAPPDATA\Fana Cumik\portable-__VERSION__"

Section "Main"
    IfFileExists "$INSTDIR\Fana Cumik.exe" launch
    SetOutPath "$INSTDIR"
    File /r "__APP_IMG_DIR__\Fana Cumik\*.*"
launch:
    Exec '"$INSTDIR\Fana Cumik.exe"'
SectionEnd
'@
    $NsiContent = $NsiTemplate
    $NsiContent = $NsiContent.Replace("__ICON_ICO__", $IconIco)
    $NsiContent = $NsiContent.Replace("__EXE_OUT__", $ExeOut)
    $NsiContent = $NsiContent.Replace("__VERSION__", $Version)
    $NsiContent = $NsiContent.Replace("__APP_IMG_DIR__", $AppImgDir)
    Set-Content -Path $NsiPath -Value $NsiContent -Encoding UTF8

    & $Makensis $NsiPath
    if ($LASTEXITCODE -ne 0) {
        throw "makensis failed with exit code $LASTEXITCODE"
    }

    Write-Host "==> Windows release artifact:"
    Get-Item $ExeOut | Format-Table Name, Length, LastWriteTime
}
finally {
    Remove-Item -Recurse -Force $WorkDir -ErrorAction SilentlyContinue
}
