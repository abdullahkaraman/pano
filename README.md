# Pano

[Türkçe README](README.tr.md)

Pano shares clipboard text between a Mac and an Android phone over Bluetooth Low Energy.
There is no network, no server and no account. Nothing leaves the two devices.

The interface (menu bar, phone screens, notifications) follows the device language: English or Turkish.

## What it does

- **Mac to phone, automatic.** Text you copy on the Mac lands on the phone's clipboard.
- **Phone to Mac, one tap.** Android does not let background apps read the clipboard, so
  the phone cannot notice a copy by itself. You send it with one tap: the **Pano** Quick
  Settings tile, the **Send to Mac** button in the notification, or **Send to Mac** in
  the share menu.

## What it does not do

- Only plain text, up to 256 KiB. No images, files or rich text.
- Range is about 10 m (Bluetooth LE).
- No clipboard history. Only Mac and Android are supported (no iPhone or Windows).

## Requirements

- Mac: macOS 13 or later. The build in `mac/build.sh` targets Apple silicon (arm64).
- Phone: Android 14 or later with Bluetooth LE.

## Install

### From a release

1. Download `Pano-mac-<version>.zip` and `Pano-android-<version>.apk` from the
   [releases page](https://github.com/abdullahkaraman/pano/releases).
2. **Mac:** unzip and move `Pano.app` to `/Applications`. The app is ad-hoc signed and
   not notarized (notarization needs a paid Apple Developer account), so macOS will
   refuse the first launch. Right-click `Pano.app`, choose **Open**, then **Open** again.
   If that is not offered, try to open it once, then go to **System Settings > Privacy &
   Security** and click **Open Anyway**. Do not turn Gatekeeper off globally. If you
   prefer not to trust a downloaded binary, build from source instead.
3. **Android:** open the APK on the phone and allow installing from your browser or file
   manager when asked.

### Build from source

Mac (needs Xcode command line tools):

```sh
cd mac && ./build.sh --install     # builds, signs ad hoc, copies to /Applications, launches
```

`./build.sh` alone only builds `mac/build/Pano.app` and `mac/build/Pano-mac-<version>.zip`.
Maintainers: `scripts/release-build.sh` builds both signed release artifacts into `dist/`.

Android (needs JDK 17+ and the Android SDK; put its path in `android/local.properties`
as `sdk.dir=...`):

```sh
cd android && ./gradlew installDebug   # phone connected with USB or wireless debugging
```

Or install `android/app/build/outputs/apk/debug/app-debug.apk` by hand.

## First-time setup

1. **Mac:** start Pano. A clipboard icon appears in the menu bar. Allow the Bluetooth
   permission. In the menu, turn on **Launch at login** to launch at login.
2. **Phone:** open Pano, tap **Start**, grant the permissions, then tap **Remove
   battery restriction** and allow it.
3. **Pairing:** on first connection both devices show a Bluetooth pairing prompt.
   Confirm it on both. Pairing is normal operating system bonding, triggered because the
   characteristics require encryption.
4. **Quick Settings tile:** swipe down twice, tap the edit (pencil) button, and drag the
   **Pano** tile into the active area.
5. **Share menu:** in any app, share text and choose **Send to Mac**.

### Battery restriction

Android may stop the background service to save power, and then the Mac cannot reach the
phone. Allow Pano to ignore battery optimization with the button in the app. On Samsung
phones also check **Settings > Battery > Background usage limits** and make sure Pano is
not in "Sleeping apps" or "Deep sleeping apps"; add it to "Never sleeping apps".

## Privacy

- Data goes directly between the Mac and the phone over Bluetooth. Pano requests no internet
  permission.
- On the Mac, clipboard content that password managers mark as concealed, transient or
  auto-generated is never sent.
- The link is encrypted by Bluetooth bonding (LE Secure Connections).

## Known limits

- Text only, at most 256 KiB.
- The Mac app is not notarized; see Install above.
- Samsung and other vendors' battery management can stop the service.
- Some keyboards (for example SwiftKey) keep their own clipboard list and may still
  show an older item there. The system Paste action has the right text.

## Troubleshooting

- **No pairing prompt:** read the status line at the top of the Mac menu bar menu. It
  says what is happening (searching, connecting, pairing failed). Make sure Bluetooth is
  on at both ends and the service is running on the phone.
- **Stuck or failing to connect:** remove (unpair) the other device from Bluetooth
  settings on both the Mac and the phone, then start again so a fresh pairing happens.
- **Mac asks for Bluetooth permission again after a rebuild:** the app is ad-hoc signed,
  so macOS treats every rebuild as a new app. Allow it again.
- **Phone does not receive text:** check that the battery restriction is removed and the
  Pano notification is present.

## Protocol

See [PROTOCOL.md](PROTOCOL.md) (written in Turkish).

## License

MIT, see [LICENSE](LICENSE). Release steps: [RELEASING.md](RELEASING.md).
