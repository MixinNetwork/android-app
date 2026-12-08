#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
ANDROID_ASSETS_OUT="$(cd "$PROJECT_DIR/.." && pwd)/app/src/main/assets/nsh"
IOS_RESOURCES_OUT="$(cd "$PROJECT_DIR/../.." && pwd)/ios-app/Mixin/Resources/nsh"

NSH_BIN="${NSH_BIN:-nsh}"

echo "[nsh-market] Building release bundle with $NSH_BIN ($("$NSH_BIN" --version))..."
"$NSH_BIN" build "$PROJECT_DIR/App.tsx" --release --out "$ANDROID_ASSETS_OUT"
rm -f "$ANDROID_ASSETS_OUT/bundle.js" "$ANDROID_ASSETS_OUT/bundle.js.map"
echo "[nsh-market] Synced Android bundle -> $ANDROID_ASSETS_OUT"

if [[ -d "$(dirname "$IOS_RESOURCES_OUT")" ]]; then
  rm -rf "$IOS_RESOURCES_OUT"
  cp -R "$ANDROID_ASSETS_OUT" "$IOS_RESOURCES_OUT"
  echo "[nsh-market] Synced iOS bundle -> $IOS_RESOURCES_OUT"
fi
