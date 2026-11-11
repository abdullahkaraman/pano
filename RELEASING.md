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

## Release steps

The version lives in one place, the `VERSION` file (`X.Y.Z`, minor and patch below 100).
Android reads it for `versionName` and derives `versionCode = major*10000 + minor*100 + patch`;
`mac/build.sh` stamps the same values into the app bundle.

1. Bump `VERSION`. Add a section for the new version to `CHANGELOG.md`.
2. Run `scripts/release-build.sh`. It builds the signed APK and the Mac zip, copies them
   to `dist/Pano-android-<version>.apk` and `dist/Pano-mac-<version>.zip`, prints their
   SHA-256, and fails if the APK is signed with the debug key (`apksigner verify
   --print-certs`). The Keychain may ask for access; allow it.
3. Check the printed hashes and the certificate line.
4. Commit (`chore(release): vX.Y.Z`) and tag the commit: `git tag vX.Y.Z`.
5. Push the commit and tag, then create a GitHub release for the tag and upload
   both files from `dist/` at <https://github.com/abdullahkaraman/pano/releases>.
