#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

OUT_DIR="$ROOT_DIR/dist/web"

echo "==> Building web (wasmJs) release bundle..."
./kotlin build -m webApp -v release

SRC_DIR="$ROOT_DIR/build/tasks/_webApp_buildWasmJsAppWasmJsRelease"
if [ ! -f "$SRC_DIR/index.html" ]; then
  SRC_DIR="$(dirname "$(find "$ROOT_DIR/build/tasks" -maxdepth 3 -name index.html -path '*webApp*' | head -n 1)")"
fi
if [ ! -f "$SRC_DIR/index.html" ]; then
  echo "Web build output not found" >&2
  exit 1
fi

rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR"
cp -R "$SRC_DIR"/. "$OUT_DIR"/

if command -v wasm-opt >/dev/null 2>&1; then
  echo "==> Optimizing wasm bundles with wasm-opt..."
  for f in "$OUT_DIR"/*.wasm; do
    [ -f "$f" ] || continue
    # --all-features also turns on experimental proposals (compact imports, custom descriptors)
    # that no shipping engine accepts; the node compile below keeps a future feature from shipping.
    if wasm-opt -Oz --all-features --disable-compact-imports --disable-custom-descriptors \
         -o "$f.opt" "$f" 2>/dev/null &&
       node -e 'WebAssembly.compile(require("fs").readFileSync(process.argv[1])).then(() => 0, e => { console.error(e.message); process.exit(1) })' "$f.opt"; then
      mv "$f.opt" "$f"
    else
      rm -f "$f.opt"
      echo "wasm-opt output rejected for $(basename "$f"), keeping original" >&2
    fi
  done
fi

# Skiko/Compose wasm needs cross-origin isolation for stable canvas rendering.
cat > "$OUT_DIR/_headers" <<'EOF'
/*
  Cross-Origin-Opener-Policy: same-origin
  Cross-Origin-Embedder-Policy: require-corp
  X-Content-Type-Options: nosniff
  Referrer-Policy: strict-origin-when-cross-origin
/*.wasm
  Content-Type: application/wasm
  Cache-Control: public, max-age=0, must-revalidate
/*.mjs
  Cache-Control: public, max-age=0, must-revalidate
/*.svg
  Cache-Control: public, max-age=604800
/*.png
  Cache-Control: public, max-age=604800
/index.html
  Cache-Control: public, max-age=0, must-revalidate
EOF

echo "==> Web bundle ready: $OUT_DIR ($(du -sh "$OUT_DIR" | cut -f1))"