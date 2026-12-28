# Pano

[Türkçe README](README.tr.md)

Pano shares clipboard text between a Mac and an Android phone over Bluetooth Low Energy, and
files over your local Wi-Fi or your VPN. Clipboard text and shared files go directly
between your devices. No account is needed. Updates come from GitHub.

The interface (menu bar, phone screens, notifications) follows the device language: English or Turkish.

## What it does

- **Mac to phone, automatic.** Text you copy on the Mac lands on the phone's clipboard.
- **Phone to Mac, one tap.** Android does not let background apps read the clipboard, so
  the phone cannot notice a copy by itself. You send it with one tap: the **Pano** Quick
  Settings tile, the **Send to Mac** button in the notification, or **Send to Mac** in
  the share menu.
- **Files, both ways.** On the Mac, start dragging files and drop them on the box that
  appears at the top of the screen, or choose **Send file…** in the menu. On the phone, share one or more files and choose **Send to Mac**.
  Received files are saved to Downloads, without a prompt on the receiving side. On the
  phone, photos and videos go to a **Pano** album in the gallery instead.

## What it does not do

- Clipboard sharing is plain text only, up to 256 KiB. No copied images or rich text.
- Files need both devices on the same Wi-Fi (or the Mac on the phone's hotspot), or on the
  same device-to-device VPN such as Tailscale. No folders,
  no resuming an interrupted transfer.
- Range is about 10 m (Bluetooth LE), also for starting a file transfer.
- No clipboard history. Only Mac and Android are supported (no iPhone or Windows).

## Requirements

- Mac: macOS 13 or later. The build in `mac/build.sh` targets Apple silicon (arm64).
- Phone: Android 14 or later with Bluetooth LE.

## Install

### From a release

1. Download `Pano-mac-<version>.zip` and `Pano-android-<version>.apk` from the
   [releases page](https://github.com/iyigirisim/pano/releases). Before opening either
   file, compare its `shasum -a 256` output with the SHA-256 shown on GitHub. Stop if
   they differ. This checks the download against GitHub's copy. The Mac ad-hoc
   signature does not authenticate the publisher.
2. **Mac:** unzip and move `Pano.app` to `/Applications`. The app is ad-hoc signed and
   not notarized (notarization needs a paid Apple Developer account), so macOS will
   refuse the first launch. Right-click `Pano.app`, choose **Open**, then **Open** again.
   If that is not offered, try to open it once, then go to **System Settings > Privacy &
   Security** and click **Open Anyway**. Do not turn Gatekeeper off globally. If you
   prefer not to trust a downloaded binary, build from source instead.
3. **Android:** open the APK on the phone and allow installing from your browser or file
   manager when asked. If Android rejects an update, keep your installed app and
   verify the signing certificate. See [release checks](RELEASING.md#verify-downloads).

### Build from source

Mac (needs Xcode command line tools):

```sh
cd mac && ./build.sh --install     # builds, signs ad hoc, copies to /Applications, launches
```

`./build.sh` downloads and checks Sparkle 2.11.1 on first build, then produces
`mac/build/Pano.app` and `mac/build/Pano-mac-<version>.zip`.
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
   Check that the pairing codes match if shown. Confirm on both. Then open Pano on
   Android to approve your Mac. Allow your phone in the Mac prompt when it reconnects.
   Only approve a connection you initiated. Each app remembers one device, even after
   restart. A previous Bluetooth pairing alone does not grant access after upgrading.
4. **Quick Settings tile:** swipe down twice, tap the edit (pencil) button, and drag the
   **Pano** tile into the active area.
5. **Share menu:** in any app, share text or files and choose **Send to Mac**.
6. **First file:** macOS may ask to allow local network access, the Downloads folder and
   notifications. Allow them, and send the file again if the first try failed meanwhile.

### Battery restriction

Android may stop the background service to save power, and then the Mac cannot reach the
phone. Allow Pano to ignore battery optimization with the button in the app. On Samsung
phones also check **Settings > Battery > Background usage limits** and make sure Pano is
not in "Sleeping apps" or "Deep sleeping apps"; add it to "Never sleeping apps".

## Updates

Install 0.5.0 or later once on each device. Older versions have no updater.
Each app checks the latest stable GitHub release about once a day by default.
GitHub and its download servers receive ordinary HTTPS request data such as
your IP address. No clipboard text, shared files or paired device IDs are sent.

- **Mac** uses Sparkle to check the signed feed, download and verify updates and
  offer installation. Use **Check for updates…** or turn off **Automatic updates**
  in the menu bar. macOS may ask for Bluetooth permission again after an update.
- **Android** checks automatically on unmetered networks even when sharing is stopped.
  Manual checks can use mobile data. It verifies
  the APK size, SHA-256, package name, version and signing certificate before saving
  to Downloads. Tap the notification and open the APK to install. A later successful
  check removes obsolete updater downloads. Use the **Auto-update** switch in the header.
  To check manually, tap the info icon, then **Updates** and **Check now**. Debug builds cannot install a
  release signed with a different key.

To avoid automatic internet requests, disable updates on **both** devices.

## Privacy

**Version note.** Releases through 0.3.0 lack the in-app device approvals, text
pattern filter and incoming file restrictions described here. Use both updated
apps together. On older builds, turn off automatic sending before copying secrets.

- Clipboard text goes directly between the Mac and the phone over
  Bluetooth.
- File bytes go over the local network, or over your VPN when the devices share no Wi-Fi. They
  are always encrypted (AES-256-GCM) with a new key for each file. The key travels over the encrypted Bluetooth link.
- The Android app requests the internet permission because Android requires it for any network
  connection, including one to a Mac on the same Wi-Fi. Updates also use this permission.
- On the Mac, clipboard content that password managers mark as concealed, transient or
  auto-generated is never sent.
- The Mac checks clipboard text locally for common API keys, access tokens and private
  key formats. A match skips the entire text, including when you choose **Send clipboard now**.
  The filter can miss secrets or flag sample code. It does not scan files or text from the phone.
- Update both apps for these controls. Pano uses the encrypted Bluetooth connection
  and remembers the system device identifier on each side. To switch devices, forget
  the old device in Pano on both ends, reopen the apps and repeat setup. Remove the
  Bluetooth pairing in system settings too if you no longer trust a device.

## Known limits

- Clipboard text is at most 256 KiB.
- Each receiver accepts up to two files at once, each up to 1 GiB. Automatic saving
  is limited to the [listed extensions](PROTOCOL.md#dosya-kabulü). Android 0.4.2+
  accepts APKs from your approved Mac. Tap the notification to open Downloads,
  then open the APK yourself to start installation. Mac receivers reject APKs.
  Hidden files, other installers, scripts and archives remain excluded. The extension check cannot verify
  file contents. Only open files you expected.
- Guest or office Wi-Fi networks that isolate devices from each other, and some VPNs, block
  file transfers.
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
- **Files do not go through:** check that both devices are on the same Wi-Fi or VPN, that both run
  the same Pano version, and that Pano is allowed under **System Settings > Privacy &
  Security > Local Network** on the Mac (macOS 15 or later).

## Protocol

See [PROTOCOL.md](PROTOCOL.md) (written in Turkish).

## License

MIT, see [LICENSE](LICENSE). Release steps: [RELEASING.md](RELEASING.md).
