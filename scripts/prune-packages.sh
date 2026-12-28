#!/bin/sh
# Only Pano artifacts older than the verified release. Never traverse subdirectories.
set -eu
cd "$(dirname "$0")/.."
version=$(tr -d '[:space:]' < VERSION)
test -s "dist/Pano-android-$version.apk"
test -s "dist/Pano-mac-$version.zip"
test -s dist/appcast.xml
for file in dist/Pano-android-*.apk dist/Pano-mac-*.zip mac/build/Pano-mac-*.zip; do
    [ -f "$file" ] || continue
    name=${file##*/}
    if awk -v current="$version" -v name="$name" '
        function code(v, a) { split(v,a,/[.]/); return a[1]*10000+a[2]*100+a[3] }
        BEGIN {
            sub(/^Pano-(android|mac)-/, "", name)
            sub(/[.](apk|zip)$/, "", name)
            if (name !~ /^[0-9]+[.][0-9][0-9]?[.][0-9][0-9]?$/) exit 1
            exit !(code(name) < code(current))
        }'; then
        rm -f "$file"
    fi
done
