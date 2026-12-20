# ReCode for Android

ReCode on your phone: browse, search and read your Claude Code sessions, see what's running and what needs you, and start, resume, fork or stop sessions on your PC. Sessions started with Remote Control open in the Claude app on the phone, so you can keep chatting from there.

The app talks only to ReCode on your own PC, over your Wi-Fi or Tailscale. See [Phone access](../README.md#phone-access-android) in the main README for how pairing and security work.

Requires Android 11 (API 30) or newer.

## Pair

1. On the PC: ReCode → Settings → Phone access → turn on **Let paired phones connect**, then click **Pair a phone**.
2. On the phone: open ReCode and tap **Scan pairing code**. If the camera can't be used, click **Copy link** in the PC's pairing dialog, get the link onto the phone (for example with a shared clipboard), and tap **Paste the pairing link**.
3. Check the PC name, then tap **Pair**.

To reach the PC away from home, install Tailscale on both and sign in to the same tailnet. The pairing code already includes the PC's Tailscale name and address, and the app tries every address it knows.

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
- **Notifications** show only "Claude needs you" on a locked screen. Turning them on keeps one connection to the PC open in the background, with a silent ongoing notification.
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
  Notifier.kt       "needs you" / "finished" notifications
  WatchService.kt   foreground service that keeps the connection while notifications are on
  ui/               Compose screens: pairing, home, sessions, session detail, running,
                    projects, timeline, insights, prompt history, launch options, settings
```

## Testing against demo data

`node scripts/demo-data.js <folder>` (from the repo root) writes a fictional `.claude` folder. Run ReCode with `CLAUDE_CONFIG_DIR=<folder>\.claude` and a separate `RECODE_USER_DATA` folder, turn on phone access, and pair a phone or an emulator. An emulator reaches the PC through the PC's own LAN address from the pairing code, so no extra setup is needed.
