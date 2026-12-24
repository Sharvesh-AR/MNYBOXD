# Developing MNYBOXD

Building, releasing and finding your way around the code. For what the app does, see the
[README](../README.md); for how it protects data, [SECURITY.md](../SECURITY.md).

## Build from source

Requirements: JDK 17 or 21, Android SDK with platform 37 (`platforms;android-37.0`) and
build-tools 36.0.0. The Gradle wrapper downloads Gradle 9.9.0 and verifies its checksum.

```bash
git clone https://github.com/Sharvesh-AR/MNYBOXD.git
cd MNYBOXD
echo "sdk.dir=$ANDROID_HOME" > local.properties     # if ANDROID_HOME isn't set for Gradle
./gradlew clean test lintDebug lintRelease assembleRelease
```

* The Android package ID is still `io.github.sharveshar.spendly`, the app's first name, so every
  update installs over the last and keeps its data. `StableNames.kt` lists the few names that
  keep it, and why.
* Debug build (installs side by side as "io.github.sharveshar.spendly.debug"):
  `./gradlew installDebug`
* Signed release APK: `app/build/outputs/apk/release/app-release.apk`
  (if signing isn't configured, Gradle produces `app-release-unsigned.apk` instead).
* Google Play bundle: `./gradlew bundleRelease` → `app/build/outputs/bundle/release/`.
* README pictures (needs Python with Pillow), drawn from the real app with sample data that exists
  only in debug builds:

  ```bash
  MNYBOXD_SCREENSHOT_DIR=/tmp/shots ./gradlew testDebugUnitTest --tests '*.ScreenshotTest'
  python3 tools/readme_images.py /tmp/shots
  ```

### Release signing

Signing credentials are **never** stored in the repository. Gradle reads them from environment
variables or from your user-level `~/.gradle/gradle.properties`:

```properties
MNYBOXD_KEYSTORE_FILE=/absolute/path/to/mnyboxd-release.p12
MNYBOXD_KEYSTORE_PASSWORD=...
MNYBOXD_KEY_ALIAS=mnyboxd
MNYBOXD_KEY_PASSWORD=...
```

Create a keystore once (keep it **and** its password safe; you need the same key for every
future update):

```bash
keytool -genkeypair -v -storetype PKCS12 -keystore ~/mnyboxd-release.p12 \
  -alias mnyboxd -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=MNYBOXD"
chmod 600 ~/mnyboxd-release.p12
```

### Publish a release on GitHub

The workflow in `.github/workflows/android.yml` tests, lints and (when secrets exist) builds and
verifies signed APKs on every push. Pushing a tag `vX.Y.Z` that matches `versionName` publishes
a GitHub Release with `MNYBOXD.apk` and its SHA-256 sum. The asset name never changes, so the
README badge (`releases/latest/download/MNYBOXD.apk`) always downloads the newest version.

1. Add repository secrets (Settings → Secrets and variables → Actions):
   * `MNYBOXD_KEYSTORE_BASE64`: output of `base64 -w0 ~/mnyboxd-release.p12`
   * `MNYBOXD_KEYSTORE_PASSWORD`, `MNYBOXD_KEY_ALIAS`, `MNYBOXD_KEY_PASSWORD`
2. Bump `versionCode` and `versionName` in `app/build.gradle.kts`, commit and push.
3. Tag and push: `git tag v1.0.0 && git push origin v1.0.0`.

Without signing secrets the workflow still tests and lints, but never creates a release.

Prefer to publish manually? Build locally, then:

```bash
cp app/build/outputs/apk/release/app-release.apk MNYBOXD.apk
sha256sum MNYBOXD.apk > SHA256SUMS.txt
gh release create vX.Y.Z MNYBOXD.apk SHA256SUMS.txt --generate-notes
```

### Before publishing a release: device check

Automated tests run on the JVM (Robolectric). Before each public release, download `MNYBOXD.apk`
on a real phone and install it from the browser or file manager (this is the path Play Protect
checks), then check: first launch and onboarding; adding an expense, income, transfer and
refund; the bill printing (also from a widget, and with it switched off) and balances on Accounts; voice entry (allow and deny the microphone);
a real bank SMS shared to MNYBOXD from the messages app (also with App lock on, and with *Add from bank messages* off, when MNYBOXD isn't in the share sheet);
dragging categories into another order (slowly, quickly, and past the bottom of the screen), then merging one into another and tapping Undo;
holding a transaction in Activity, choosing a few more, and each of the changes in the bar, with Undo;
*Month starts on* set to the 25th and back (Home, Budgets, Insights, Activity's *This month* and the Monthly overview widget agree);
creating and restoring an encrypted backup; automatic backup (set it up, find the file in the folder, restore it with the
password, then leave MNYBOXD closed overnight and check for the next one); a favourite from Quick Add and from its widget, with App lock off and on; the update pop-up
(it should open by itself on an older version, and install); the Quick Settings tile; the "Add expense" app icon;
dragging a dock tab to a new place and restarting the app; every theme; daily, weekly and
monthly budgets (Home, Budgets, the bell and the Monthly overview widget, before and after
midnight and on a Monday); the widget picker (each of the five widgets listed once, with its
picture); adding, resizing, tapping and removing each widget; uninstalling with "keep app data"
ticked and reinstalling; opening and closing Quick Add repeatedly; rotating the phone; and a
large font size. Finally install it over
the previous release, and over a `MNYBOXD-volume-shortcut.apk` install, and confirm your data
and budgets are still there.

## Technology

Kotlin 2.4 · Jetpack Compose (Material 3) · MVVM with repositories · Room 2.8 on SQLCipher 4.20 ·
Coroutines/Flow · DataStore · Navigation Compose (type-safe) · kotlinx.serialization ·
Android `SpeechRecognizer` · Gradle Kotlin DSL with version catalog · AGP 9.5 · minSdk 26,
targetSdk 37.

```
app/src/main/java/io/github/sharveshar/mnyboxd/
├── core/money/        Money: paise parsing/formatting, keypad input
├── domain/            Pure Kotlin rules: ledger & validation, insights & budgets, voice parser
├── data/              Room entities/DAOs, SQLCipher key manager, repositories, backup, prefs
├── ui/                Compose screens, components, motion, theme, navigation
├── reminders/         Expense Check-in, subscription reminders, the backup reminder
├── update/            The in-app updater: GitHub releases, the daily check, APK verification
├── widget/            Home-screen widgets
├── shortcut/          The optional "Add expense" launcher entry
├── MainActivity.kt    Single activity, intent allow-list, shortcuts
└── QuickAddTileService.kt
```

## Tests

More than 300 automated tests (plus opt-in screenshot tests) cover balance rules (including a
randomized property test that checks SQL balances against a reference calculator), validation,
paise precision, duplicate prevention, voice parsing, insights, daily, weekly and monthly budgets,
Safe to spend, savings goals, subscriptions and their reminders, lent and borrowed money, bills,
database constraints, triggers and migrations, encrypted backup round-trip and tamper detection,
CSV injection, the updater's rules, widgets, Compose UI flows, and the merged manifest (no SMS
permission, notification listener or accessibility service). `./gradlew test` runs the suite on the
JVM. Each Robolectric test has a 2-minute limit and the test task a 15-minute one, so a hang fails
fast in CI. Tests never go online unless `MNYBOXD_NETWORK_TESTS=1` is set.

See [`DEPENDENCIES.md`](../DEPENDENCIES.md) for every library, version and licence.

## Installing from a computer

Enable *Developer options → USB debugging*, connect the phone and run `adb install MNYBOXD.apk`.

## Older builds

The optional volume-button shortcut, and with it the separate `MNYBOXD-volume-shortcut.apk`, was
removed in 2.7. Installing `MNYBOXD.apk` over it is a normal update and keeps the data.
