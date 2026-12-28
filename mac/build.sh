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
SDK="$PWD/build/sparkle"
ARCHIVE=build/Sparkle-2.11.1.tar.xz
mkdir -p build
if [ ! -f "$ARCHIVE" ]; then
    curl -fsSL --proto '=https' --proto-redir '=https' --retry 2 --max-time 180 \
        -o "$ARCHIVE.tmp" https://github.com/sparkle-project/Sparkle/releases/download/2.11.1/Sparkle-2.11.1.tar.xz
    mv "$ARCHIVE.tmp" "$ARCHIVE"
fi
echo "d1ab0b72bb04127d1bc3c530a65521a69399149c772d18937e4b5a18a73ade98  $ARCHIVE" | shasum -a 256 -c -
rm -rf "$SDK"
mkdir "$SDK"
tar -xf "$ARCHIVE" -C "$SDK" ./Sparkle.framework ./LICENSE ./bin
codesign --verify --deep --strict "$SDK/Sparkle.framework"
rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources" "$APP/Contents/Frameworks"
swiftc -O -target arm64-apple-macos13.0 -F "$SDK" -framework Sparkle \
    -Xlinker -rpath -Xlinker @executable_path/../Frameworks -o "$APP/Contents/MacOS/Pano" Sources/*.swift
ditto "$SDK/Sparkle.framework" "$APP/Contents/Frameworks/Sparkle.framework"
cp "$SDK/LICENSE" "$APP/Contents/Resources/Sparkle-LICENSE.txt"
cp Info.plist "$APP/Contents/Info.plist"
cp -R Resources/en.lproj Resources/tr.lproj "$APP/Contents/Resources/"
cp Resources/AppIcon.icns "$APP/Contents/Resources/"
xattr -c "$APP/Contents/Resources/AppIcon.icns"
/usr/libexec/PlistBuddy -c "Set :CFBundleShortVersionString $VERSION" -c "Set :CFBundleVersion $BUILD" "$APP/Contents/Info.plist"
codesign --force --sign - "$APP"
codesign --verify --deep --strict "$APP"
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
