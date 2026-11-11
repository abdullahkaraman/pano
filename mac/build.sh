#!/bin/sh
# Pano.app'i derler ve ad-hoc imzalar. Kullanım: ./build.sh [--install]
set -eu
cd "$(dirname "$0")"
APP=build/Pano.app
VERSION=$(tr -d '[:space:]' < ../VERSION)
case "$VERSION" in
    [0-9]*.[0-9]*.[0-9]*) ;;
    *) echo "VERSION must be X.Y.Z, found: '$VERSION'" >&2; exit 1 ;;
esac
MAJOR=${VERSION%%.*}; REST=${VERSION#*.}; MINOR=${REST%%.*}; PATCH=${REST#*.}
case "$MAJOR$MINOR$PATCH" in *[!0-9]*) echo "VERSION must be X.Y.Z, found: '$VERSION'" >&2; exit 1 ;; esac
if [ "$MINOR" -ge 100 ] || [ "$PATCH" -ge 100 ]; then
    echo "VERSION minor and patch must be below 100, found: '$VERSION'" >&2; exit 1
fi
BUILD=$((MAJOR * 10000 + MINOR * 100 + PATCH))
rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
swiftc -O -target arm64-apple-macos13.0 -o "$APP/Contents/MacOS/Pano" Sources/*.swift
cp Info.plist "$APP/Contents/Info.plist"
cp -R Resources/en.lproj Resources/tr.lproj "$APP/Contents/Resources/"
cp Resources/AppIcon.icns "$APP/Contents/Resources/"
xattr -c "$APP/Contents/Resources/AppIcon.icns"
/usr/libexec/PlistBuddy -c "Set :CFBundleShortVersionString $VERSION" -c "Set :CFBundleVersion $BUILD" "$APP/Contents/Info.plist"
codesign --force --sign - "$APP"
ZIP=build/Pano-mac-$VERSION.zip
rm -f "$ZIP"
ditto -c -k --norsrc --noextattr --keepParent "$APP" "$ZIP"
echo "Hazır: $PWD/$APP"
echo "Sürüm zip'i: $PWD/$ZIP"
if [ "${1:-}" = "--install" ]; then
    pkill -x Pano 2>/dev/null || true
    rm -rf /Applications/Pano.app
    cp -R "$APP" /Applications/
    open /Applications/Pano.app
    echo "Kuruldu: /Applications/Pano.app"
fi
