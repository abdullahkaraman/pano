#!/bin/sh
# Both the update archive and its metadata must match the public key in Pano.
set -eu
cd "$(dirname "$0")/.."
version=$(tr -d '[:space:]' < VERSION)
zip="mac/build/Pano-mac-$version.zip"
tools=mac/build/sparkle/bin
account=io.github.abdullahkaraman.pano
dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT
ditto -x -k "$zip" "$dir"
app="$dir/Pano.app"
codesign --verify --deep --strict "$app"
value() { /usr/libexec/PlistBuddy -c "Print :$1" "$app/Contents/Info.plist"; }
test "$(value CFBundleIdentifier)" = "$account"
test "$(value CFBundleShortVersionString)" = "$version"
test "$("$tools/generate_keys" --account "$account" -p)" = "$(value SUPublicEDKey)" || {
    echo "Sparkle key mismatch. Refusing to sign." >&2
    exit 1
}
signature=$("$tools/sign_update" --account "$account" -p "$zip")
"$tools/sign_update" --account "$account" --verify "$zip" "$signature"
build=$(value CFBundleVersion)
minimum=$(value LSMinimumSystemVersion)
length=$(stat -f %z "$zip")
url="https://github.com/iyigirisim/pano/releases/download/v$version/Pano-mac-$version.zip"
cat > "$dir/appcast.xml" <<XML
<?xml version="1.0" encoding="utf-8"?>
<rss version="2.0" xmlns:sparkle="http://www.andymatuschak.org/xml-namespaces/sparkle">
  <channel>
    <title>Pano</title>
    <item>
      <title>Pano $version</title>
      <sparkle:version>$build</sparkle:version>
      <sparkle:shortVersionString>$version</sparkle:shortVersionString>
      <sparkle:minimumSystemVersion>$minimum</sparkle:minimumSystemVersion>
      <enclosure url="$url" length="$length" type="application/octet-stream" sparkle:edSignature="$signature" />
    </item>
  </channel>
</rss>
XML
"$tools/sign_update" --account "$account" "$dir/appcast.xml"
"$tools/sign_update" --account "$account" --verify "$dir/appcast.xml"
mv "$dir/appcast.xml" mac/build/appcast.xml
