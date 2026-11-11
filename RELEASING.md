# Releasing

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

1. Bump `versionCode` and `versionName` in `android/app/build.gradle.kts` and
   `CFBundleShortVersionString` / `CFBundleVersion` in `mac/Info.plist`. Commit.
2. Build the Mac app and zip: `cd mac && ./build.sh` produces `mac/build/Pano-mac.zip`.
3. Build the signed APK: `cd android && ./gradlew assembleRelease` produces
   `android/app/build/outputs/apk/release/app-release.apk`. Check it is signed with
   your release key: `apksigner verify --print-certs app-release.apk`.
4. Tag the commit: `git tag v0.1.0 && git push origin v0.1.0`.
5. Create a GitHub release for the tag and upload `Pano-mac.zip` and the APK
   (for example renamed to `Pano-android.apk`).
