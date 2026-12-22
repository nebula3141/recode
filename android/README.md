# ReCode for Android

ReCode on your phone: an inbox of what needs you, chat with your Claude Code sessions, allow or deny what Claude asks, review its changes, queue tasks, and browse, start, resume, fork or stop sessions on your PC. Sessions open in a terminal can continue in the Claude app through Remote Control.

The app talks only to ReCode on your own PC, over your Wi-Fi or Tailscale. See [Phone access](../README.md#phone-access-android) in the main README for how pairing and security work.

Requires Android 11 (API 30) or newer.

## Pair

1. On the PC: ReCode → Settings → Phone access → turn on **Let paired phones connect**, then click **Pair a phone**.
2. On the phone: open ReCode and tap **Scan pairing code**. If the camera can't be used, click **Copy link** in the PC's pairing dialog, get the link onto the phone (for example with a shared clipboard), and tap **Paste the pairing link**.
3. Check the PC name, then tap **Pair**.

To reach the PC away from home, install Tailscale on both and sign in to the same tailnet. The pairing code already includes the PC's Tailscale name and address, and the app tries every address it knows.

## Approve and reply

Turn on **Phones can approve and reply** on the PC (Settings → Phone access). It needs a screen lock on the phone. Notifications cover the PC the app is currently showing; if you pair with several, switch at the top of the Inbox. Only sessions started by ReCode can be answered from here.

## Updates

Settings → Updates checks ReCode's GitHub releases (once a day, or when you tap it). A download is installed only if its SHA-256 matches the release's `SHA256SUMS.txt`, it is newer, and it is signed with the same key as the installed app. Android then asks you to confirm.

## Build

You need JDK 17 or newer (21 recommended) and the Android SDK with platform **android-37.2** (`sdkmanager "platforms;android-37.2"`). Point Gradle at the SDK with `ANDROID_HOME` or a `local.properties` file containing `sdk.dir=...`.

```powershell
cd android
.\gradlew.bat assembleDebug        # app\build\outputs\apk\debug\app-debug.apk
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

### Release build

Release builds are minified and shrunk (about 4 MB). To sign them, create a keystore once:

```powershell
keytool -genkeypair -v -keystore recode-release.jks -alias recode -keyalg EC -groupname secp256r1 -validity 10000
```

and put `android/keystore.properties` next to this file (both are ignored by git, never commit them):

```properties
storeFile=recode-release.jks
storePassword=...
keyAlias=recode
keyPassword=...
```

Then `.\gradlew.bat assembleRelease` writes `app\build\outputs\apk\release\app-release.apk`. Without `keystore.properties` you get `app-release-unsigned.apk`, which Android won't install. Keep the keystore safe: updates must be signed with the same key.

## How it's secured on the phone

- **Pinned TLS 1.3.** The app trusts only the PC's own key, whose SHA-256 fingerprint comes from the pairing QR code. System certificate authorities are not used for the PC connection, and plain HTTP is disabled app-wide.
- **Encrypted pairing.** The PC address list, key fingerprint and this phone's access key are encrypted with AES-256-GCM, using a key that never leaves the Android Keystore.
- **No backups.** App data is excluded from cloud backup and device-to-device transfer, so the access key can't be restored to another phone.
- **App lock** (on by default when the phone has a screen lock). Fingerprint, face or the screen lock is asked for when the app opens and after 2 minutes in the background.
- **Hide from screenshots** (optional) keeps transcripts out of screenshots, screen recordings and the app switcher.
- **Approvals** are signed by a second key in the Android Keystore that only works right after your fingerprint, face or screen lock, once per request. The signature covers the request's id and contents, your decision and your answers. Other apps can't draw over the approval screen (Android 12+).
- **Notifications** say only "Claude needs you" while the phone is locked. Turning them on keeps one connection to the PC open in the background, with a silent ongoing notification.
- If the PC removes the phone, the app deletes its pairing at once and says so. If the PC makes a new certificate, the app refuses to connect (the key no longer matches) until you pair again.

## Layout

```
app/src/main/java/io/github/nebula3141/recode/
  App.kt            app start: notification channels, connection setup
  MainActivity.kt   single activity: app lock, screenshot protection, links from notifications
  Net.kt            pairing-link parsing, pinned OkHttp client, API calls, live-update stream
  Repo.kt           connection state, reconnects with backoff, live state shared by all screens
  Store.kt          Keystore-encrypted pairing storage, preferences
  Models.kt         JSON models for the PC's API
  ApproveKey.kt     the per-PC signing key for approvals
  Updater.kt        checks, verifies and installs new versions
  Glances.kt        home-screen widget and Quick Settings tile
  Images.kt         shrinks pictures before sending
  Notifier.kt       notifications: needs you, finished, cost, updates
  WatchService.kt   foreground service that keeps the connection while notifications are on
  ui/               Compose screens: pairing, inbox, chat, changes, approvals, tasks, usage,
                    sessions, projects, timeline, insights, sharing, settings
```

## Testing against demo data

`node scripts/demo-data.js <folder>` (from the repo root) writes a fictional `.claude` folder. Run ReCode with `CLAUDE_CONFIG_DIR=<folder>\.claude` and a separate `RECODE_USER_DATA` folder, turn on phone access, and pair a phone or an emulator. An emulator reaches the PC through the PC's own LAN address from the pairing code, so no extra setup is needed.
