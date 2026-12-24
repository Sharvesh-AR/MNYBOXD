# Security

MNYBOXD is a personal finance app, so it is designed around one rule: **your financial records
stay on your phone, encrypted, and nothing leaves it unless you explicitly export it.**

This document explains how that is achieved, what MNYBOXD does *not* protect against, and how to
report a problem. It is not a certification: MNYBOXD has had no external audit or penetration
test, and no software is free of vulnerabilities. The latest internal review is in
[`docs/SECURITY_AUDIT.md`](docs/SECURITY_AUDIT.md).

## Reporting a vulnerability

Please **do not open a public issue** for security problems.

* Use GitHub's private reporting: the repository's **Security** tab → **Report a vulnerability**.
* Include the app version (Settings → About), Android version, device, and steps to reproduce.
* Do not include real financial data, backup files or backup passwords in a report.

You can expect an acknowledgement within 7 days. Fixes are released as a new signed APK on the
GitHub Releases page, with the issue described in the release notes once users have had time to
update.

## Architecture at a glance

| Area | Approach |
|---|---|
| Network | Used **only** for MNYBOXD's own updates: a look for a new release when Home is opened (at most every 15 minutes) and every ~6 hours in the background through an inexact, non-waking alarm, to post an "Update MNYBOXD" notification (2.14.1+; once a day while open in 2.13–2.14.0; *Settings → Tell me about updates* switches it off), and when the user taps *Check for updates*. Downloads start only when the user asks. Requests go to GitHub over HTTPS and carry no identifiers or data (GitHub sees the phone's IP address, as any website does); the background look is the same single anonymous request and nothing else runs in the background. A restrictive Network Security Config (cleartext disabled, system CAs only) applies, and the updater refuses any host other than GitHub's. See *In-app updates* below. |
| Accounts / sign-in | None. No server, no cloud sync, no bank or UPI integration. MNYBOXD never moves money. |
| Database | Room on **SQLCipher 4.20.0** (AES-256, per-page HMAC). The whole database file is encrypted. |
| Database key | 256 random bits from `SecureRandom`, wrapped with an **AES-256-GCM key held in Android Keystore** (non-exportable; hardware-backed where the device supports it). Only the wrapped key is written to disk, in `noBackupFilesDir`. Never stored in SharedPreferences, DataStore or source code; never logged. |
| Preferences | Jetpack DataStore holds only non-sensitive UI settings (theme, last used account id/payment method, onboarding flags), and, if automatic backup is on, its password encrypted with a Keystore key (see below). |
| Backups | Android Auto Backup and device-to-device transfer are **disabled** for all app data. Users create password-encrypted backup files, by hand or with the optional automatic backup, in a folder they pick. |
| Uninstalling | `hasFragileUserData` makes Android's uninstall dialog offer to keep the app's data (Android 10+). Kept data stays encrypted on the phone, and only MNYBOXD reinstalled with the same signing key can open it. If the user doesn't keep it, everything is deleted. |
| Exports | Encrypted backup (`.mnyboxd`) or plain CSV (with an explicit warning). Files are written only to locations the user picks with the Storage Access Framework. |
| Logging | The app never logs. R8 strips `Log.v/d/i` calls from libraries in release builds. No crash-reporting or analytics SDK is included. |
| Debug tooling | Sample-data tools exist only in the `debug` source set and are not compiled into release builds. Release builds are not debuggable. |

## Data storage and encryption

### What is stored

Accounts (name, optional institution, type, opening balance, optional credit limit, colour),
categories, budgets and transactions (amount, date, category, account, payment method/app,
optional note, and since 2.15 an optional trip and amount in another currency), savings goals,
subscriptions, money lent and borrowed (with the friends' shares of a split bill), repeating
transactions, trips with the exchange rates the user typed, and receipt photos (see below).
Money is stored as integer **paise** (`Long`), never floating point.

### What is never stored or requested

Passwords, UPI PINs, OTPs, CVVs, card numbers (full or partial), bank logins, or any identity
information. The account form explicitly tells users not to enter such data. MNYBOXD's own app-lock
PIN is kept only as a salted hash (see *App lock*).

### Database encryption details

* SQLCipher is opened with a raw 256-bit key (`x'…'` form), so no weak passphrase or
  key-derivation shortcut is involved.
* The Keystore wrapping key uses `AES/GCM/NoPadding` with Keystore-generated random IVs and
  associated data that binds the ciphertext to its purpose.
* The wrapped key file is written atomically (temp file + `fsync` + rename).
* If the Keystore key becomes unavailable (some device resets do this) the data cannot be
  decrypted. MNYBOXD **never deletes data automatically**: it shows a recovery screen and only
  erases after the user types `ERASE`. Restoring an encrypted backup is the recovery path.
* Integrity rules are also enforced inside SQLite: foreign keys (`RESTRICT`), a unique
  idempotency key per transaction (prevents duplicate saves), and triggers that reject
  non-positive or out-of-range amounts, malformed transfers and debit-card-funded rows.
* All queries are Room-generated with bound parameters; search text is escaped for `LIKE`.
  No SQL is built by string concatenation.

### Automatic backup (2.16+, off by default)

* Writes the same encrypted file as *Export backup*, every day or week, to one folder the user picks with
  the Storage Access Framework. MNYBOXD has access to that folder only, and needs no storage permission.
* The password has to be available without the user, so it is stored encrypted with its own
  **AES-256-GCM key in Android Keystore** (non-exportable). It is never written in plain text, shown or
  included in a backup. Someone who controls the unlocked phone's system could use that key, as they
  could the database key. Turning automatic backup off or resetting MNYBOXD deletes the key.
* Each file is read back and compared before an older one is deleted. Only files MNYBOXD recorded
  making are ever deleted, and a phone with no transactions is never backed up over good files.
* If a sync app copies the folder online, that app's own rules apply; the files stay encrypted.

### Encrypted backup format

```
"MNYBOXDB" | version | kdf id | PBKDF2 iterations (u32) | salt (16 B) | nonce (12 B) | AES-256-GCM ciphertext + tag
```

* Backups made before 2.7.1 begin with the app's earlier eight-byte signature instead and still
  restore; the rest of the format is identical.
* Key derivation: PBKDF2-HMAC-SHA256, 600,000 iterations, fresh random salt per export.
* Encryption: AES-256-GCM with a fresh random 96-bit nonce; the entire header is authenticated
  as associated data, so any modification of header or payload is detected.
* Payload: GZIP-compressed JSON of plain data classes (no polymorphism, no class names), so
  decoding cannot instantiate arbitrary types.
* Import is bounded (64 MB file, 256 MB decompressed, iteration count 100k–10M) to resist
  malformed or hostile files, and is a single file, so there is no archive extraction or path
  traversal surface.
* Every record is validated (schema version, ids, references, enums, amounts, transaction shape,
  refund totals) **before** anything is written. The user then sees a summary and must confirm
  "Replace my data". The replacement runs in one database transaction and rolls back fully on
  any error.
* Passwords are held as `CharArray` and zeroed after use where the platform allows.

Only standard platform cryptography (`javax.crypto`, Android Keystore) and SQLCipher are used.
No custom algorithms.

## Permissions

| Permission | Why | When |
|---|---|---|
| `RECORD_AUDIO` | Voice expense entry via Android's `SpeechRecognizer`. | Requested only when the user first taps the microphone, after an in-app explanation. Everything works if it is denied. |
| `INTERNET` | MNYBOXD's own updates (2.9+). | Reads the latest release from `api.github.com` when Home is opened (at most every 15 minutes) and every ~6 hours in the background for the update notification (2.14.1+; once a day while open before; can be switched off) and when the user taps *Check for updates*. Downloads the APK from GitHub only when the user asks. |
| `REQUEST_INSTALL_PACKAGES` | Handing a downloaded update to Android's installer. | Android asks the user to allow it once ("Install unknown apps"); the installer then asks again before installing. Only MNYBOXD's own update is ever offered. |
| `POST_NOTIFICATIONS` | Expense Check-in (2.10+); reminders for subscriptions (2.11+), credit cards (2.14+) and money lent or borrowed (2.19+); repeating transactions and the monthly recap (2.15+); a warning when an automatic backup couldn't be written (2.16+); budget alerts (2.19+). | Expense Check-in: at most one notification a day, about 7 PM, only on a day with no expense recorded. Repeating transactions: what was added that morning, or what waits for a yes. Monthly recap: once, early in the month. Lent & borrowed: about 9 AM the day before a loan is due, and again on the day. Budget alerts: once when a budget reaches 80%, and once when it's used up. All of it is worked out on the phone. Each kind has its own Android notification channel, so any one of them can be switched off in the phone's settings; most also have a switch in MNYBOXD. Android 13+ asks once; Settings never prompts again after a refusal. |
| `RECEIVE_BOOT_COMPLETED` | Expense Check-in; the morning run (2.15+); the reminders above that wait for a day. | Sets the inexact alarms again after the phone restarts. No exact-alarm permission. |
| `USE_BIOMETRIC` | App lock (2.15+). | Lets the user unlock with fingerprint or face through Android's own `BiometricPrompt`, if they switch it on. MNYBOXD never sees biometric data. A normal permission: no prompt. |

Library-declared: `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` is a signature-level permission
added by AndroidX Core to protect its own runtime receivers; it grants nothing to other apps.

MNYBOXD does **not** request location, contacts, SMS, phone, camera, storage, overlay, exact-alarm or
device-admin permissions. A receipt photo is taken by the phone's camera app (`ACTION_IMAGE_CAPTURE`,
which needs no permission) or picked with Android's photo picker, which hands over only the photos chosen.

### App lock (2.15+)

* Optional, off by default. The PIN (4–8 digits, easy ones refused) is never stored: only a salted
  PBKDF2-HMAC-SHA256 hash (120,000 rounds, 16-byte random salt), compared in constant time, in
  DataStore. After 5 wrong PINs MNYBOXD waits 30 seconds, doubling up to 15 minutes, and the wait
  survives restarts.
* Fingerprint or face (`BIOMETRIC_WEAK`, Android 10+) through the system `BiometricPrompt`.
  *Forgot PIN?* asks for the phone's own screen lock (`KeyguardManager`) and then lets the user set
  a new PIN; it never resets data.
* While locked, MNYBOXD's content is not drawn and is hidden from accessibility services; Quick Add
  (tile, widgets, shortcuts) is locked too. The lock applies again after the chosen time away
  (straight away, 30 seconds, 1 or 5 minutes), and always after 10 minutes in the camera,
  photo picker or file picker that MNYBOXD opened itself.
* The lock is a privacy screen, not encryption: the data is already encrypted at rest (see below).

### Receipt photos (2.15+)

Kept in MNYBOXD's private files (`files/receipts`), unreadable to other apps, and never in
Android's backups. Each is shrunk to at most 1600 px and re-encoded as JPEG, which drops EXIF
metadata such as GPS location and camera details. Photos are included in the encrypted backup
(newest first, up to 30 MB), deleted with their transaction (tidied when MNYBOXD opens) and by
*Reset MNYBOXD*. A photo the camera app takes is written to `cache/camera` through the
`FileProvider` and deleted once copied.

### CSV import (2.15+)

The file is read only after the user picks it (Storage Access Framework), up to 5 MB, entirely on
the phone. Nothing is added until the user taps *Import*; every row is checked by the same rules as
a typed transaction.

### In-app updates

The updater is the only code that goes online. It looks for a new release in three cases: when the
user taps *Settings → Check for updates* (or the arrow on Home); by itself each time Home is
opened, at most every 15 minutes (since 2.14.1; once a day in 2.13–2.14.0); and, since 2.14.1,
about every 6 hours in the background through an inexact, non-waking alarm (`UpdateCheckReceiver`,
not exported). If there's a newer version, Home shows the update pop-up (then not again for that
version for three days), and the background check posts one "Update MNYBOXD" notification per
version, which opens the pop-up. Failed checks are silent. *Settings → Tell me about updates*
switches all automatic checks off. The APK is downloaded and installed only when the user taps to
do so.

It fetches `https://api.github.com/repos/Sharvesh-AR/MNYBOXD/releases/latest`
(no token, no identifiers beyond a fixed `User-Agent`), and accepts `MNYBOXD.apk`,
`SHA256SUMS.txt` and an optional picture only from this repository's release downloads.
Redirects are followed manually and only to GitHub's hosts (`github.com`, `*.githubusercontent.com`).
Before the installer is opened, the download must match the SHA-256 in the release's
`SHA256SUMS.txt`, and be the package `io.github.sharveshar.spendly`, newer than the installed
version and signed with the same certificate as the installed app. Android itself also refuses an
update signed with a different key. The file lives in the app's cache (`cache/updates`), is shared
with the installer through a non-exported `FileProvider` with a one-off read grant, and is deleted
on the next start.

### No accessibility service, notification listener or SMS permission

Google Play Protect's
[enhanced fraud protection](https://developers.google.com/android/play-protect/warning-dev-guidance)
blocks installing any app that declares an accessibility service, a notification listener,
`RECEIVE_SMS` or `READ_SMS` from a browser, messaging app or file manager in the markets where it
is active, India among them ("App blocked to protect your device"). The check looks only at the
declaration, not at what the service can do. MNYBOXD declares none of the four. `ManifestPolicyTest`
checks the merged manifest so none can arrive by accident, including from a library, and CI checks
the release APK with `aapt2`.

Versions up to 2.6 offered an optional volume-button shortcut as an accessibility service, in a
separate `MNYBOXD-volume-shortcut.apk` build. It was removed in 2.7, together with that build;
installing 2.7 over it removes the service.

### Messages the user shares

Since 2.20 the user can share a bank's SMS, or text from its email, to MNYBOXD, and Quick Add opens
filled in. It needs no permission: MNYBOXD gets the text of the one message shared, and only then.

* Any app can send text this way, so it is treated as untrusted. Only plain text is taken, cut to a
  fixed length, and nothing in it is opened, followed or run. It can only fill in a form: nothing is
  saved until the user checks it and taps save, and App lock is asked first when it's on.
* It is read on the phone, by fixed rules in `domain/message`. Nothing is sent anywhere.
* The message is shown while Quick Add is open and is never written to the database, a backup or a
  log. What's saved is what is on the form. A message with a one-time password, or about a payment that
  failed, is recognised, and Quick Add says above the form that nothing has been paid.
* To find the right account next time, the account's **last digits** (3 to 6 of them, as the bank prints
  them) are kept with the account when the user saves. They can be seen, changed and removed on the
  account's page. A whole card number typed there is cut to its last four before it's stored.

### Exported components

| Component | Exported | Protection |
|---|---|---|
| `MainActivity` | Yes (launcher, through an alias) | Only the app's fixed custom actions are honoured (open Quick Add, voice entry or a tab). Extras are ignored except a positive account, subscription or loan id, which only opens that page; data is ignored. Nothing is ever saved without user confirmation. |
| `QuickAddActivity` | Yes (also through an alias) | Quick Add pop-up for shortcuts and widgets. Honours only add, speak and add income, and text shared through `ShareMessage` (next row); other extras and data are ignored. |
| `ShareMessage` (2.20+), an alias of `QuickAddActivity` | Yes | Puts MNYBOXD in the share sheet for plain text (`ACTION_SEND`, `text/plain`), so the user can share a bank's message. See [Messages the user shares](#messages-the-user-shares). Switched off with *Settings → Features → Add from bank messages*, which disables the alias. |
| `QuickAddTileService` | Yes | Requires `BIND_QUICK_SETTINGS_TILE` (system only). Uses an immutable `PendingIntent`. |
| `QuickAddLauncherActivity` | Only through its alias, which is **disabled by default** | Optional "Add expense" app-list entry the user can switch on in Settings. No UI; ignores its intent and opens Quick Add. Own empty task affinity. |
| `androidx.profileinstaller.ProfileInstallReceiver` | Yes (library) | Requires `android.permission.DUMP` (system/shell only). |
| Room `MultiInstanceInvalidationService`, AndroidX Startup provider | No | Not exported. |
| `FavouritesWidget` (2.16+) | Yes | Home-screen widget, like the others: receives only the system's widget broadcasts. |
| `FavouriteAddReceiver` (2.16+) | No | A tap on the Favourites widget, through MNYBOXD's own immutable PendingIntent. Adds that favourite; refuses while App lock is on. |
| `AutoBackupJob` (2.16+) | No | Runs the automatic backup. Requires `android.permission.BIND_JOB_SERVICE` (system only). |
| `ExpenseCheckInReceiver` | No | Expense Check-in's alarm and No Spending button (MNYBOXD's own immutable PendingIntents), and the restart, app-update and time-zone broadcasts after which the alarm is set again. |
| `SubscriptionReminderReceiver` (2.11+), `LoanReminderReceiver` (2.19+) | No | The payment and Lent & borrowed reminders: each one's own alarm (an immutable PendingIntent), and the restart, app-update and time broadcasts after which it is set again. |
| `CardReminderReceiver` (2.14+) | No | The same for credit card bills, plus *Mark as paid* on a reminder: MNYBOXD's own immutable PendingIntent, for one card and one statement. |
| `WidgetRefreshReceiver` | No | Redraws the widgets just after midnight, from MNYBOXD's own alarm. |
| `DailyWorkReceiver` (2.15+) | No | The 7 AM morning run (repeating transactions, monthly recap) from MNYBOXD's own immutable PendingIntent, and the restart, app-update and time broadcasts after which the alarm is set again. |
| `FileProvider` (`<package>.updates`) | No | Grants one-off access to three cache folders only: a downloaded update (`cache/updates`) for Android's installer, an empty file in `cache/camera` for the camera app to write a receipt photo into, and the recap picture the user chose to share (`cache/shared`). |

The other three activity aliases keep the entry-point names from before the app was renamed (listed in
`StableNames.kt`), so the home-screen icon, the "Add expense" setting and pinned shortcuts survive
the update. An alias adds no entry point of its own: it opens the activity it names.

## Voice input and privacy

* Speech is turned into text by the device's speech recognition service through the public
  `SpeechRecognizer` API. MNYBOXD prefers the **on-device recognizer** (Android 12+) when
  available.
* Depending on the device and its settings, the system speech service (for example Google's)
  **may process audio online**. MNYBOXD states this before first use and never assumes
  on-device processing.
* MNYBOXD never records, stores or uploads audio itself; audio buffers are ignored.
* The recognized text is parsed **locally** by a deterministic parser. No AI or cloud API is
  used. The result only pre-fills the form; the user always reviews and taps Save.

## Screen privacy

Settings → Privacy → *Hide app contents* sets `FLAG_SECURE`, which blocks screenshots and hides
MNYBOXD's contents in the recent-apps switcher. It is off by default.

## External links

The About and Settings screens show a credit link to the developer's website. Tapping it hands
the URL to the user's browser with a standard `ACTION_VIEW` intent; MNYBOXD itself sends nothing.

## Dependency audit process

1. Use only free, maintained, permissively licensed libraries (see [`DEPENDENCIES.md`](DEPENDENCIES.md)).
   No ads, analytics, crash reporting, or network SDKs.
2. Pick the latest **stable** versions from official repositories, not blindly the newest
   pre-release, and verify compatibility by building and running the full test suite.
3. `gradle/verification-metadata.xml` pins SHA-256 checksums for every artifact Gradle
   resolves; the Gradle wrapper distribution is pinned by checksum too.
4. Check resolved runtime dependencies against [OSV.dev](https://osv.dev) before each release:
   generate the classpath with
   `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` and query the OSV batch
   API (or run `osv-scanner`). Native code bundled in SQLCipher is checked separately
   (SQLite version via the library's strings).
5. Run Android Lint on debug and release builds (`./gradlew lintDebug lintRelease`); the build
   fails on lint errors.
6. Inspect the release APK: signature (`apksigner verify`), merged manifest, permissions,
   exported components, and that it is not debuggable. `MNYBOXD.apk` must declare no
   `BIND_ACCESSIBILITY_SERVICE` or `BIND_NOTIFICATION_LISTENER_SERVICE` service and no SMS permission.
7. CI pins every GitHub Action to a full commit SHA and runs with read-only permissions, except
   the tag-triggered release job.

When updating dependencies, regenerate checksums with
`./gradlew --write-verification-metadata sha256 clean test lintDebug lintRelease assembleRelease bundleRelease`
and review the diff before committing.

## Known limitations

* **App lock is optional.** Until you switch it on, anyone who can unlock your phone can open MNYBOXD.
  Use a strong device lock too.
* **Key loss means data loss.** If Android Keystore loses the key (some factory resets or OEM
  issues) or the app is uninstalled without keeping its data, local data is unrecoverable. Keep
  encrypted backups.
* **Backup strength depends on your password.** PBKDF2 (600k iterations) slows guessing but is
  not memory-hard. Use a long, unique passphrase.
* **CSV exports are plain text.** Treat them like a bank statement.
* **Speech services may be online.** See *Voice input and privacy*.
* **Rooted or compromised devices** are out of scope: malware with root can read app memory and
  may misuse Keystore keys while the device is unlocked.
* **Memory hygiene is best-effort.** Kotlin/JVM strings (notes, typed passwords in text fields)
  cannot be reliably wiped from memory.
* **No anti-tamper or obfuscation guarantees.** R8 shrinking is enabled for size, not as a
  security control.
