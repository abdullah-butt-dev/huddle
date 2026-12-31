# Huddle

Offline classroom rooms for Android. A teacher opens a room, students join with a QR code, a room code or nearby discovery, and everyone can exchange messages and files. No internet, no server, no account.

- Kotlin, Jetpack Compose, Material 3
- Google Nearby Connections (`P2P_STAR`)
- Room, DataStore, coroutines, StateFlow

The technical write-up is in [docs/PROJECT_REPORT.md](docs/PROJECT_REPORT.md).

## Download

[**Get the latest APK**](https://github.com/abdullah-butt-dev/huddle/releases/latest/download/Huddle.apk) and open it on an Android phone. Android asks once for permission to install from your browser.

## Screens

Interface previews of version 1.1.

<p><img src="docs/images/home.png" width="160" alt="home screen"> <img src="docs/images/setup.png" width="160" alt="setup screen"> <img src="docs/images/ready.png" width="160" alt="ready screen"> <img src="docs/images/join.png" width="160" alt="join screen"> <img src="docs/images/teacher.png" width="160" alt="teacher screen"> <img src="docs/images/student.png" width="160" alt="student screen"> </p>

## What to turn on

| Switch | Teacher | Student |
| --- | --- | --- |
| Nearby permission | Required | Required |
| Bluetooth | Required | Required |
| Location | Android 12L and older | Android 12L and older |
| Wi-Fi | Optional, faster files | Optional, faster files |
| Internet | Not needed | Not needed |

Huddle checks these before you host or join. It turns each one on through the system dialog, or opens the exact settings page when Android does not allow that.

## Build

**Android Studio:** open this folder, let Gradle sync, press Run. Use Ladybug (2024.2) or newer with JDK 17 or newer.

**Command line**, with `ANDROID_HOME` set:

```bash
./gradlew :core:test
./gradlew :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`.

**GitHub, no computer setup:** push this folder to a repository. The included workflow runs the tests and builds the APK. Download `huddle-debug-apk` from the finished run in the Actions tab.

The first build needs internet for dependencies. The installed app does not.

## Publish a release

1. Create a signing key once. Keep `huddle.keystore` and its password safe, because updates need the same key.

   ```bash
   keytool -genkeypair -v -keystore huddle.keystore -alias huddle -keyalg RSA -keysize 2048 -validity 10000
   ```

2. Create `keystore.properties` in this folder. Git ignores it.

   ```properties
   storeFile=huddle.keystore
   storePassword=your password
   keyAlias=huddle
   keyPassword=your password
   ```

3. For every new version, raise `versionCode` and `versionName` in `app/build.gradle.kts`, then:

   ```bash
   ./gradlew assembleRelease
   cp app/build/outputs/apk/release/app-release.apk Huddle.apk
   gh release create v1.1.0 Huddle.apk --title "Huddle 1.1.0" --notes "Guided setup and a new chat design"
   ```

## Phone requirements

- Android 8.0 (API 26) or newer
- Google Play services
- Bluetooth on. Keep Wi-Fi switched on too, even with no network, because Nearby can use it for faster transfers
- Android 12L (API 32) and older: the system Location switch must be on

An emulator is not enough. You need at least two physical phones.

## Permissions

| Permission | Android version | Why |
| --- | --- | --- |
| Bluetooth advertise, connect, scan | 12 and newer | Find and connect to phones |
| Nearby Wi-Fi devices | 13 and newer | Faster local transfers |
| Location | 12L and older | Android groups Bluetooth scanning with location. Huddle never reads a position |
| Camera | All | QR scanning only. Optional |
| Notifications | 13 and newer | Shows that a room is live. Optional |

The manifest removes the `INTERNET` permission, so Huddle itself cannot open network connections. Google Play services is a separate app with its own access.

## Try it with two phones

1. Install the APK on both. Turn on airplane mode, then turn Bluetooth and Wi-Fi back on.
2. Phone A: **Create room**, enter names, keep the QR code on screen.
3. Phone B: **Join room**, enter a name, scan the code.
4. Phone A: **Open waiting room**, approve the student, open the chat.
5. Send an announcement from A and an anonymous message from B.
6. Attach a PDF from A and open it on B.
7. Walk B out of range. It should say it is reconnecting. Send a message on each phone, come back, and both should arrive once.
8. End the room on A. B should say so and keep its messages.

The full device checklist is in section 14 of the technical report.

## Project layout

```
core/                 Pure Kotlin. No Android, so it is fast to test
  model/              Room, Member, Message, Delivery
  protocol/           Binary frames, room codes, QR invites, proofs
  rules/              Join policy, delivery states, file rules, reconnect timing
  port/               Interfaces the app implements
  session/            HostSession, StudentSession, Messenger
app/
  nearby/             The only code that touches Nearby Connections
  data/               Room database, DAOs, repositories, DataStore
  files/              Import, verify, store and open files
  permissions/        Version-aware runtime permissions
  device/             Watches Bluetooth, Location, Wi-Fi and permissions
  session/            SessionManager and the foreground service
  qr/                 QR creation and on-device decoding
  ui/                 One package per feature, plus theme and components
```

## Features

| Feature | How it works |
| --- | --- |
| Classroom rooms | Join by QR, six-character code, or nearby list |
| Anonymous messages | Never sent to classmates. The teacher taps to see who wrote it |
| Announcements | Sent to every approved student, with a received count |
| File sharing | Images, PDFs and documents up to 50 MB, with progress and checksum verification |
| Attendance | Connection status is automatic. Present or absent is marked by hand |
| Message recovery | Saved on each phone. Missed messages are sent on reconnect |
| Connection management | Automatic retries, manual retry, duplicate prevention, clear offline states |

## Known limitations

- Range, speed and the number of students one phone can host have not been measured.
- Phones without Google Play services cannot use Huddle.
- The teacher's phone is the hub. If it leaves, live messaging stops. Saved messages stay readable.
- Tap-to-join has no shared secret, so the teacher should compare the four-digit number on both phones.
- Messages are encrypted in transit by Nearby. The local database is not encrypted beyond Android's own storage protection.
- An interrupted file starts again from the beginning.
- The interface is in English only, with text kept in the Compose files.
- Android only.
