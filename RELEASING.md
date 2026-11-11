# Releasing

> **The Android release key must never change or be lost.** Android only installs an
> update if it is signed with the same key as the installed app. If the key is lost or
> replaced, every installed user must uninstall and reinstall. Back up the keystore file
> and its passwords in at least two safe places, outside this repository.

## One-time: create the Android signing key

Run this once and keep the keystore file and its passwords somewhere safe. If you lose
the key, users cannot update the app in place. Never commit it.

```sh
keytool -genkeypair -v -keystore ~/pano-release.jks -alias pano \
  -keyalg RSA -keysize 4096 -validity 10000
```

Then create `android/keystore.properties` (git-ignored):

```properties
storeFile=/absolute/path/to/pano-release.jks
storePassword=...
keyAlias=pano
keyPassword=...
```

Alternatively set the environment variables `PANO_KEYSTORE_FILE`, `PANO_KEYSTORE_PASSWORD`,
`PANO_KEY_ALIAS` and `PANO_KEY_PASSWORD`. If neither is configured, `assembleRelease`
signs with the debug key. That APK is fine for testing but must not be published.

## Release steps

The version lives in one place, the `VERSION` file (`X.Y.Z`, minor and patch below 100).
Android reads it for `versionName` and derives `versionCode = major*10000 + minor*100 + patch`;
`mac/build.sh` stamps the same values into the app bundle.

1. Bump `VERSION`. Add a section for the new version to `CHANGELOG.md`.
2. Build the Mac app and zip: `cd mac && ./build.sh` produces
   `mac/build/Pano-mac-<version>.zip`.
3. Build the signed APK: `cd android && ./gradlew assembleRelease` produces
   `android/app/build/outputs/apk/release/app-release.apk`. Check it is signed with
   your release key: `apksigner verify --print-certs app-release.apk`.
4. Commit (`chore(release): vX.Y.Z`) and tag the commit: `git tag vX.Y.Z`.
5. Push the commit and tag, then create a GitHub release for the tag and upload
   `Pano-mac-<version>.zip` and the release APK (for example renamed to
   `Pano-android-<version>.apk`).
