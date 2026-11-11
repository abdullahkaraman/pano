#!/bin/sh
# Pano.app'i derler ve ad-hoc imzalar. Kullanım: ./build.sh [--install]
set -eu
cd "$(dirname "$0")"
APP=build/Pano.app
rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS"
swiftc -O -target arm64-apple-macos13.0 -o "$APP/Contents/MacOS/Pano" Sources/*.swift
cp Info.plist "$APP/Contents/Info.plist"
codesign --force --sign - "$APP"
ZIP=build/Pano-mac.zip
rm -f "$ZIP"
ditto -c -k --keepParent "$APP" "$ZIP"
echo "Hazır: $PWD/$APP"
echo "Sürüm zip'i: $PWD/$ZIP"
if [ "${1:-}" = "--install" ]; then
    pkill -x Pano 2>/dev/null || true
    rm -rf /Applications/Pano.app
    cp -R "$APP" /Applications/
    open /Applications/Pano.app
    echo "Kuruldu: /Applications/Pano.app"
fi
