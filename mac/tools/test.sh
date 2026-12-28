#!/bin/sh
# Saf Swift dosyalarını küçük bir assert programıyla derleyip çalıştırır.
set -eu
cd "$(dirname "$0")/.."
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
swiftc -target arm64-apple-macos13.0 -o "$OUT/test" \
    Sources/Frames.swift Sources/Records.swift Sources/Names.swift Sources/ClipboardPrivacy.swift \
    Sources/FileEndpoint.swift Sources/IncomingFile.swift Sources/PeerTrust.swift tools/tests/PeerTrustTests.swift tools/tests/main.swift
"$OUT/test"
