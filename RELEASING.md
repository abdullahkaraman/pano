# Releasing

> **The Android release key must never change or be lost.** Android only installs an
> update if it is signed with the same key as the installed app. If the key is lost or
> replaced, every installed user must uninstall and reinstall. Back up the keystore file
> and its passwords in at least two safe places, outside this repository.

## The Android signing key

The release key lives in `~/.pano/pano-release.jks` (alias `pano`, PKCS12). Its password
(the same for store and key) is stored in the macOS Keychain as a generic password,
service `pano-release-keystore`, account `pano`. The key file and the Keychain password
are useless without each other: **back them up together**, in at least two safe places
outside this repository. Never commit either of them.

`scripts/release-build.sh` reads the password from the Keychain into environment variables
(`PANO_KEYSTORE_FILE`, `PANO_KEYSTORE_PASSWORD`, `PANO_KEY_ALIAS`, `PANO_KEY_PASSWORD`),
never prints it and never writes it to disk. Without a configured key, `assembleRelease`
signs with the debug key; that APK is fine for testing but must not be published.
(`android/keystore.properties`, git-ignored, is still honoured for manual Gradle builds.)

## Verify downloads

Run these checks in a fresh directory containing only the two downloaded files.
Use macOS and Android SDK Build Tools. Replace the example version as needed.

```sh
v=0.5.0
shasum -a 256 "Pano-android-$v.apk" "Pano-mac-$v.zip"
```

Compare both hashes to the GitHub release asset digests before extracting. Stop
on any failure. Then check the signatures.

```sh
apksigner verify --print-certs "Pano-android-$v.apk"
ditto -x -k "Pano-mac-$v.zip" .
codesign --verify --deep --strict --verbose=2 Pano.app
```

The Android signer certificate SHA-256 since 0.2.0 is
`8cbe8d9fc6f0ab28f2c9ed8bfa7c0ab69c9583219cb13ce962bdc85ac0c9d52f`.
Check it against a previously trusted copy. The Mac signature checks bundle
integrity only. Neither an ad-hoc signature nor a hash from the same download
site establishes the publisher's identity.

## Mac update signing

Sparkle 2.11.1 uses a dedicated EdDSA key in the maintainer’s macOS Keychain under
the account `io.github.abdullahkaraman.pano`. Back it up securely outside the
repository. Keep this key across releases. The public key in `mac/Info.plist` is
pinned by installed clients. A replacement private key will not update them.
The Apple ad-hoc signature alone cannot establish publisher identity on first install.

After `mac/build.sh`, `sh scripts/sign-appcast.sh` checks the archived app and
its public key, then signs and verifies the ZIP and the feed. Publish that exact XML
without editing it. The feed URL follows GitHub's latest stable release.

## Release steps

The version lives in one place, the `VERSION` file (`X.Y.Z`, minor and patch below 100).
Android reads it for `versionName` and derives `versionCode = major*10000 + minor*100 + patch`;
`mac/build.sh` stamps the same values into the app bundle.

1. Bump `VERSION`. Add a section for the new version to `CHANGELOG.md`.
2. Run `scripts/release-build.sh`. It builds the signed APK and the Mac zip, copies them
   to `dist/Pano-android-<version>.apk` and `dist/Pano-mac-<version>.zip`, prints their
   SHA-256, and fails if the APK signer differs from the release certificate (`apksigner verify
   --print-certs`). The Keychain may ask for access; allow it.
   The build also creates `dist/appcast.xml` and prunes older versioned packages
   in `dist/` and `mac/build/` after both platforms pass the release checks.
3. Check the archives and signer as above. Check the Git history and pending
   files for secrets. On a Mac and Android phone, test first approval, refusal,
   sleep and reconnect, forgetting a peer, automatic text filtering, and file
   acceptance and rejection in both directions. Record the results before tagging.
4. Commit (`chore(release): vX.Y.Z`) and tag the commit: `git tag vX.Y.Z`.
5. Push the commit and tag, then create a draft GitHub release for the tag and upload
   the APK, ZIP and `appcast.xml` from `dist/` at <https://github.com/iyigirisim/pano/releases>.
   Publish it as the latest stable release only after all three assets are present.
   Compare the resulting digests with the local files. Never replace previously
   published artifacts under an existing version.
