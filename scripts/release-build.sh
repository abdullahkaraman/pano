#!/bin/sh
# Release build: signed Android APK + Mac zip into dist/. Usage: scripts/release-build.sh
# The keystore password is read from the macOS Keychain (service pano-release-keystore,
# account pano) into environment variables only. It is never printed or written to disk.
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

VERSION=$(tr -d '[:space:]' < VERSION)
KEYSTORE="$HOME/.pano/pano-release.jks"
[ -f "$KEYSTORE" ] || { echo "Missing release keystore: $KEYSTORE" >&2; exit 1; }

PASSWORD=$(security find-generic-password -s pano-release-keystore -a pano -w) || {
    echo "Could not read the keystore password from the Keychain (service pano-release-keystore, account pano)." >&2
    exit 1
}
[ -n "$PASSWORD" ] || { echo "Keychain returned an empty password." >&2; exit 1; }

# Absolute path: build.gradle.kts resolves it with rootProject.file(...), which keeps absolute paths as is.
export PANO_KEYSTORE_FILE="$KEYSTORE"
export PANO_KEYSTORE_PASSWORD="$PASSWORD"
export PANO_KEY_ALIAS=pano
export PANO_KEY_PASSWORD="$PASSWORD"
unset PASSWORD

(cd android && ./gradlew clean assembleRelease)
mac/build.sh

APK_SRC=android/app/build/outputs/apk/release/app-release.apk
ZIP_SRC=mac/build/Pano-mac-$VERSION.zip
[ -f "$APK_SRC" ] || { echo "Missing $APK_SRC" >&2; exit 1; }
[ -f "$ZIP_SRC" ] || { echo "Missing $ZIP_SRC" >&2; exit 1; }

# Verify the APK is signed with the release key, not the debug key.
BT_DIR=$(ls -d "$HOME"/Library/Android/sdk/build-tools/*/ 2>/dev/null | sort -V | tail -n 1)
APKSIGNER="${BT_DIR}apksigner"
[ -x "$APKSIGNER" ] || { echo "apksigner not found under ~/Library/Android/sdk/build-tools/" >&2; exit 1; }
CERTS=$("$APKSIGNER" verify --print-certs "$APK_SRC") || { echo "apksigner verification failed" >&2; exit 1; }
echo "$CERTS" | grep -i 'certificate DN' || true
if echo "$CERTS" | grep -qi 'Android Debug'; then
    echo "APK is signed with the DEBUG key. Refusing to produce a release." >&2
    exit 1
fi

mkdir -p dist
APK=dist/Pano-android-$VERSION.apk
ZIP=dist/Pano-mac-$VERSION.zip
cp "$APK_SRC" "$APK"
cp "$ZIP_SRC" "$ZIP"

echo "Release signature OK."
shasum -a 256 "$APK" "$ZIP"
