#!/usr/bin/env bash
# Rebuild the web app bundle and copy the runtime files into the Android assets folder.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

npm run build-web

WWW="android/app/src/main/assets/www"
rm -rf "$WWW"
mkdir -p "$WWW/dist"
cp index.html favicon.png icon_full.png icon_maskable.png manifest.webmanifest "$WWW/"
cp -r assets css font lib content icons "$WWW/"
cp dist/bundle.js "$WWW/dist/bundle.js"
echo "Android web assets updated in $WWW"
