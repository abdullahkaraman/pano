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
unset PANO_KEYSTORE_PASSWORD PANO_KEY_PASSWORD
mac/build.sh
sh scripts/sign-appcast.sh

APK_SRC=android/app/build/outputs/apk/release/app-release.apk
ZIP_SRC=mac/build/Pano-mac-$VERSION.zip
[ -f "$APK_SRC" ] || { echo "Missing $APK_SRC" >&2; exit 1; }
[ -f "$ZIP_SRC" ] || { echo "Missing $ZIP_SRC" >&2; exit 1; }

# An update must match the certificate on installed copies.
BT_DIR=$(ls -d "$HOME"/Library/Android/sdk/build-tools/*/ 2>/dev/null | sort -V | tail -n 1)
APKSIGNER="${BT_DIR}apksigner"
[ -x "$APKSIGNER" ] || { echo "apksigner not found under ~/Library/Android/sdk/build-tools/" >&2; exit 1; }
CERTS=$("$APKSIGNER" verify --print-certs "$APK_SRC") || { echo "apksigner verification failed" >&2; exit 1; }
EXPECTED=8cbe8d9fc6f0ab28f2c9ed8bfa7c0ab69c9583219cb13ce962bdc85ac0c9d52f
if [ "$(printf '%s\n' "$CERTS" | awk '/certificate SHA-256 digest:/ {print $NF}' | sort -u)" != "$EXPECTED" ]; then
    echo "Unexpected APK signing certificate. Refusing to produce a release." >&2
    exit 1
fi

mkdir -p dist
APK=dist/Pano-android-$VERSION.apk
ZIP=dist/Pano-mac-$VERSION.zip
cp "$APK_SRC" "$APK"
cp "$ZIP_SRC" "$ZIP"
cp mac/build/appcast.xml dist/appcast.xml

echo "Release signature OK."
shasum -a 256 "$APK" "$ZIP" dist/appcast.xml
sh scripts/prune-packages.sh
