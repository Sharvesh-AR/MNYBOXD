# MNYBOXD

<sub>Formerly MNYBOXD. Same app, same data: it updates in place.</sub>

**A calm, private expense tracker for Android. Every rupee, accounted for.**

MNYBOXD records spending in seconds, by keypad or voice, and keeps accurate balances across
your bank accounts, cash, UPI, debit cards and credit cards. It works completely offline, has
no account or sign-in, and stores everything in an encrypted database on your phone.

Free. No ads. No tracking. Offline: it goes online only when you tap *Check for updates*.

<h2 align="center">Download</h2>

<p align="center">
  <a href="https://github.com/Sharvesh-AR/MNYBOXD/releases/latest/download/MNYBOXD.apk">
    <img src="docs/badges/available-on-android.svg" height="56" alt="Available on Android: download the MNYBOXD APK">
  </a>
</p>

<p align="center">
  Grab the latest signed APK from the <a href="https://github.com/Sharvesh-AR/MNYBOXD/releases/latest">Releases</a> page.
  Sideloading requires enabling "Install unknown apps" for whichever app you download it with.
</p>

<p>
  <img src="docs/screenshots/01-home.png" width="200" alt="Home dashboard">
  <img src="docs/screenshots/06-quick-add.png" width="200" alt="Quick Add with custom keypad">
  <img src="docs/screenshots/02-activity.png" width="200" alt="Transaction history">
  <img src="docs/screenshots/03-accounts.png" width="200" alt="Accounts and net worth">
</p>
<p>
  <img src="docs/screenshots/04-budgets.png" width="200" alt="Budgets">
  <img src="docs/screenshots/05-insights.png" width="200" alt="Insights">
  <img src="docs/screenshots/07-transaction-detail.png" width="200" alt="Transaction detail">
  <img src="docs/screenshots/08-detail-light.png" width="200" alt="Light theme">
</p>

<sub>Screens are rendered from the real app UI with fictional sample data that exists only in debug
builds (`ScreenshotTest`).</sub>

## Features

**Fast entry**
* **Quick Add**: a sheet that slides up over whatever you were looking at and opens straight
  into the amount. Big digits that appear as you type, Expense / Income / Transfer, your four
  most used categories as tiles (*…* for the rest), then three rows: the account (the one you
  used last), the date, and *Details* (payment method, app and note, folded away until you need
  them). *Add Expense* sits right above the keypad. Double-taps can't create duplicates.
* **Voice entry**: say *"Spent 500 on petrol using PhonePe from SBI"*, *"120 rupees lunch"*,
  *"1500 shopping on ICICI credit card"* or *"80 coffee cash"*. A deterministic on-device parser
  extracts amount, description, category, payment method, app and account. **You always review
  the result before it is saved.**
* **Shortcut Pop-up (optional)**: from outside the app (the Quick Settings tile, home-screen
  widgets, the launcher shortcuts *Add expense* and *Voice expense* and the "Add expense" icon)
  Quick Add opens as a pop-up over the app you're in. Save or close it and you're straight back
  where you were.
* **"Add expense" app icon** (optional): a second icon that opens Quick Add directly, so your
  phone's own gestures can launch it, such as back tap (Pixel *Quick Tap*) or double-pressing
  the side key (Samsung).
* **Home-screen widgets** (four): *Quick Add* (add or speak an expense), *Add income* (opens
  Quick Add on Income), *Monthly overview* (spent this month, budget used and left for today,
  this week or this month, progress bar, last 7 days) and *Spending trend* (the last 7 days, day
  by day, and the highest day). Each adapts to its size (touch and hold to resize), follows the
  app theme or one you choose, and updates when your data changes and just after midnight,
  without polling. Preview them and add them from *Settings → Widgets*. The *Expense + Income*,
  *Account balance* and *Quick stats* widgets were removed in 2.8.
* **Expense Check-in** (*Settings → Notifications*, on by default): at about 7 PM, only on a day
  with no expense recorded yet, one notification asks *Any expenses to add?* with **Add Expense**
  (opens Quick Add) and **No Spending**. Never more than once a day, even after a restart; it checks
  your records just before asking and stays quiet once you've added an expense.
* **Data Safety reminder**: MNYBOXD has no account, so while your records have no up-to-date
  backup, Home reminds you at most once every five days to export one (*Export Backup* opens the
  usual encrypted backup; *Maybe Later* waits five days). Adding records after a backup makes it
  out of date.
* **First-time tour**: five short steps after setup (Skip any time), shown once and never to
  people who already use MNYBOXD. On each fresh launch, Home's wordmark assembles itself in the
  header: *MONEY* becomes *MNYBOXD*.

**Accurate money**
* All amounts are integer paise (`Long`); floating point is never used for money.
* Expenses, income, transfers and refunds, with correct balance effects:
  * UPI from a bank account reduces that bank once ("Google Pay → HDFC → ₹500" is one expense).
  * Debit card payments come out of the linked bank account. Pick *Debit card* as the method
    on a savings or current account, or keep the card as its own account.
  * Credit card purchases increase the card's outstanding; paying the bill is a transfer from
    your bank to the card.
  * Bank-to-bank transfers are neither spending nor income.
  * Refunds reverse the original expense (partial refunds supported, never more than spent).
* Database-level integrity: foreign keys, unique idempotency keys, triggers rejecting invalid
  amounts, and atomic transactions.

**Understand your spending**
* **Home**: where you stand in two seconds. The MNYBOXD name at the top, then your balance (everything in your accounts minus
  what you owe on cards, the same figure as Accounts) in large type, what you spent today, a
  faint line of the month's spending, one big **+** (tap to add, hold to speak), your budget
  (*Today's budget* or *This week's budget* if it's daily or weekly), a *This week* glance (tap
  it for the full recap) and your latest transactions. Pick a month (*November ⌄*) to see that
  month's budget and spending; the bell lists budgets that have passed 80% of their day, week or
  month; the profile icon opens Settings. Tap the balance for the breakdown.
* **Activity**: search notes, categories, accounts or amounts; filter by type, category,
  account and date; grouped by day with daily totals. Swipe a transaction left to delete it,
  with *Undo*.
* **Accounts**: savings, current, cash, wallets, debit and credit cards; net worth, assets and
  card dues; credit limit usage; archive or delete.
* **Budgets**: an overall limit and per-category limits, each **per day, per week or per
  month**, whichever suits how you think about money (₹500 a day for food, ₹700 a week for
  transport, ₹45,000 a month overall). Warnings at 80% and 100% of the day, week or month (also
  shown right after saving an expense that crosses one). Daily budgets start over at midnight;
  weekly ones run Monday to Sunday. While you type, the editor shows what a daily or weekly limit
  comes to over the month. A daily or weekly budget shows what's left *today* or *this week*,
  plus a strip of the month's days or weeks: within budget, close or over. Past months show how
  many days or weeks you stayed within it. A monthly overall budget also shows what's left per
  day for the rest of the month. A monthly limit can apply *Every month* or *Only this month*:
  give a festival month, a trip or a tight month its own amount, and every other month keeps the
  usual one. Months ahead can be planned too; *Use usual* undoes it.
* **Safe to spend** (Home's budget card, and *Budgets*): what you can spend each day for the rest
  of your overall budget's week or month: what's left divided by the days left, today included,
  rounded down to the rupee. A details screen shows every step. Only expenses count (refunds
  take back what they refund); income, transfers and account balances never do. Without an
  overall budget it says so instead of guessing.
* **Savings goals** (*Budgets → Savings goals*): save up for a phone, a trip or a rainy day. Add
  or withdraw money as you set it aside, with a target date and the monthly pace to reach it.
  Goal money is set aside on paper and never moves money between your accounts.
* **Subscriptions** (*Budgets → Subscriptions*): Netflix, phone plans, internet and other bills,
  weekly to yearly, with what's due in the next 30 days and the total per month and per year
  (each converted by how often it's billed). *Mark as paid* keeps a payment history and can open
  Quick Add filled in, so the expense is recorded once, only when you save it. Optional
  reminders at 9 AM, on the day or 1, 3 or 7 days before.
* **Lent & borrowed** (*Budgets → Lent & borrowed*): money you lend or borrow, with partial
  repayments, what's still owed, due dates, search and filters. It's never income or spending.
  Pick an account and each movement is booked as a transfer to a *Lent & borrowed* account, so
  your balance stays right and net worth counts what you're owed.
* **Insights**: swipeable **weekly and monthly recaps** at the top (total spent and how it
  compares with the same days of the week or month before, a bar for each day, your top
  category, biggest expense, busiest day and no-spend days); then monthly
  spent, income, saved and daily average; daily, weekly and 6-month charts; category and
  payment-method breakdowns. The category donut uses six colours chosen to stay distinct for
  colour-blind eyes and on both themes, with smaller categories grouped as *Everything else*.
  Tap a slice or a row to bring it forward and see its amount. All from your real records.
* **Categories**: add your own, with a colour and an icon from a picker grouped the way people
  spend: food and drink, habits (cigarettes, vape, alcohol, beer, wine), getting around, home and
  bills, shopping, health, fun, travel, people and family, money and work.

**Your data, your control**
* Encrypted database (SQLCipher, key protected by Android Keystore).
* Password-encrypted backups and restore (validated, previewed, confirmed, all-or-nothing).
* CSV export for spreadsheets (with a clear "this file is unencrypted" warning).
* **Reset MNYBOXD** (*Settings → Data management*): deletes every transaction, account, budget,
  custom category and setting on the phone. Two separate confirmations: a warning that
  suggests a backup first, then a screen where you type `DELETE EVERYTHING` exactly.
* Optional screenshot blocking (*Hide app contents*).

**Themes**
* **Mono Dark** (default): matte black, white type, soft greys and charcoal surfaces, with colour
  only where it means something (money in, money over budget, chart slices).
* **Mono Light**: the same look inverted, paper white with ink-black type and buttons.
* Or *Match system* (Mono Dark in dark mode, Mono Light otherwise). The app icon follows your
  phone's dark mode too: white bars on black in dark mode, ink bars on white in light mode (with
  Android 13+ *Themed icons* on, it takes your wallpaper colours instead). Each styles every screen,
  sheet, dialog, chart, the dock and the widgets, applied instantly and remembered. Version 2.4
  retired Midnight, AMOLED and Ocean; if you used one, MNYBOXD opens in Mono Dark.

**Design and accessibility**
* **Your dock, your order**: the bottom dock is icons only (screen readers hear each name). Touch
  and hold a tab, slide it along and let go: the other tabs move aside and MNYBOXD remembers
  the order. A tap still just opens the tab. On every tab but Home, a small **+** floats above
  the dock.
* **Bills**: add an expense, income or refund and a bill prints from a slot at the top of the
  screen, line by line with a light tick for each, showing exactly what you entered. It's torn
  off, waits a moment, then flies into the Activity tab. Nothing waits for it: the app works
  underneath, **Add more** opens the next entry straight away, a tap or flick on the bill sends it
  off, and a finger on it keeps it there. Every transaction keeps its bill (the receipt icon on its
  page), always matching the record. Switch printing off in *Settings → Print a bill* to get a
  quick check instead.
* **Money moments**: a transfer runs a line of dots from one account to the other. Back on Home
  the balance rolls to its new value like a fine mechanical counter (only the digits that changed
  move, each on a faint tile; income counts up), the budget bar follows, and the new transaction
  slides into the list. All of it plays only after the transaction is stored and is skipped when
  animations are off.
* **No touch highlight**: nothing flashes grey when you tap. Whatever you touch presses in
  slightly and springs back.
* Origin-aware motion: accounts and transactions morph into their detail screens; dialogs
  expand from the control that opened them and collapse back into it; charts glide to new
  values. Everything respects Android's *Remove animations* setting.
* Haptics on keypad, selection, save, dock moves and errors.
* Screen reader labels for amounts, keypad, charts and rows; dock tabs can be moved with
  screen-reader actions (*Move before / after*); large touch targets; tabular figures for
  aligned amounts.

## Install on your phone

1. On your phone, tap the **Available on Android** badge above (or open
   [Releases](https://github.com/Sharvesh-AR/MNYBOXD/releases/latest)) to download `MNYBOXD.apk`. (Optionally compare its SHA-256 with
   `SHA256SUMS.txt` on the release page.)
2. Open the downloaded file. If Android asks, allow your browser or file manager to
   **install unknown apps** (Settings → Apps → *your browser* → Install unknown apps).
3. Tap **Install**, then **Open**.
4. You can switch the "install unknown apps" permission off again afterwards.

**Updating:** from 2.9, tap *Settings → Check for updates*. MNYBOXD asks GitHub for the latest
release and, if there's a newer one, shows what's new, downloads `MNYBOXD.apk` with a progress
bar and opens Android's installer (the first time, Android asks you to allow MNYBOXD to install
apps). It never checks by itself; once a check has found an update, an arrow on Home brings the
pop-up back. Before installing, the download is checked against the release's `SHA256SUMS.txt`
and must be MNYBOXD signed with the same key. You can still download `MNYBOXD.apk` from the
[Releases](https://github.com/Sharvesh-AR/MNYBOXD/releases/latest) page and install it over the
top. Don't uninstall first: that deletes your records.

Requires Android 8.0 (API 26) or newer. Everything works offline. A few things depend on the
phone:

| Feature | Needs |
|---|---|
| Voice entry | A speech recognition service (for example Google's). On-device recognition is used when the phone has it. |
| Widgets that reshape as you resize them | Android 12 or newer. Older versions pick the closest layout when you resize. |
| *Add to home screen* button in *Settings → Widgets* | A launcher that supports pinning widgets (most do). Otherwise add them from the launcher's widget list. |

Updating keeps your data: every release is signed with the same key, so install the new
`MNYBOXD.apk` over the old one. Don't uninstall first, as that deletes your records.

To install from a computer instead: enable *Developer options → USB debugging*, connect the
phone and run `adb install MNYBOXD.apk`.

`MNYBOXD.apk` declares no accessibility service, notification listener or SMS permission, so
Google Play Protect does not block it when you install it from your browser or file manager.

The optional volume-button shortcut, and with it the separate `MNYBOXD-volume-shortcut.apk`,
was removed in 2.7. If you used that build, install `MNYBOXD.apk` over it as a normal update;
your data stays. To open Quick Add from anywhere, use the Quick Settings tile, a widget or the
"Add expense" icon.

> **Back up regularly.** MNYBOXD has no account and no cloud sync. If you uninstall the app or
> reset your phone, your records are gone unless you made an encrypted backup (*Settings → Data
> management → Export backup*), which you bring back with *Import backup* after reinstalling. On Android 10 and
> newer, the uninstall dialog also offers to keep MNYBOXD's data on the phone; tick it and
> reinstalling brings everything back. Phones whose launcher uses its own uninstall dialog may not
> show that option.

## Build from source

Requirements: JDK 17 or 21, Android SDK with platform 37 (`platforms;android-37.0`) and
build-tools 36.0.0. The Gradle wrapper downloads Gradle 9.9.0 and verifies its checksum.

```bash
git clone <this repository>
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
* Screenshots: `MNYBOXD_SCREENSHOT_DIR=$PWD/docs/screenshots ./gradlew testDebugUnitTest --tests '*ScreenshotTest*'`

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
creating and restoring an encrypted backup; the Quick Settings tile; the "Add expense" app icon;
dragging a dock tab to a new place and restarting the app; every theme; daily, weekly and
monthly budgets (Home, Budgets, the bell and the Monthly overview widget, before and after
midnight and on a Monday); the widget picker (each of the four widgets listed once, with its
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
├── shortcut/          The optional "Add expense" launcher entry
├── MainActivity.kt    Single activity, intent allow-list, shortcuts
└── QuickAddTileService.kt
```

Testing: 158 automated tests (plus opt-in screenshot tests) covering balance rules (including a randomized property test that
checks SQL balances against a reference calculator), validation, paise precision, duplicate
prevention, voice parsing, insights, daily, weekly and monthly budgets (Monday-to-Sunday weeks,
weeks that span two months, past and coming months, alerts on each budget's own day or week),
database constraints and triggers, migrations, encrypted backup round-trip and tamper detection,
CSV injection, the Quick Add form logic (voice pre-fill, edit, refund, process-death restore),
widgets, Compose UI flows (navigation, Quick Add, budgets, validation, empty states,
accessibility labels, Settings → Shortcuts), and the merged manifest (no SMS permission,
notification listener or accessibility service). `./gradlew test` runs the suite.
Each Robolectric test has a 2-minute limit and the test task a 15-minute one, so a hang fails fast in CI.

See [`DEPENDENCIES.md`](DEPENDENCIES.md) for every library, version and licence.

## Security and privacy

* Online only when you tap *Check for updates* (GitHub, nothing sent about you); no accounts,
  no analytics, no ads, no paid services, no API keys.
* Encrypted at rest; Android cloud backup disabled; you choose when and where to export.
* Never asks for passwords, PINs, OTPs, CVVs or card numbers.
* Voice uses your phone's speech service, which may work online on some devices. MNYBOXD tells
  you before first use and never stores audio.

Details and limitations: [`SECURITY.md`](SECURITY.md). Latest review:
[`docs/SECURITY_AUDIT.md`](docs/SECURITY_AUDIT.md).

## Roadmap

* Biometric / PIN app lock
* Recurring transactions
* Custom date range filter and export ranges
* Multiple currencies
* Translations (strings are currently English-only)
* Bundled premium typeface (currently the system font with tabular figures)

## License

MNYBOXD is free software: you can redistribute it and/or modify it under the terms of the
[GNU General Public License v3.0](LICENSE) as published by the Free Software Foundation, either
version 3 of the License, or (at your option) any later version.

It is distributed in the hope that it will be useful, but **without any warranty**; without even
the implied warranty of merchantability or fitness for a particular purpose. See the
[license](LICENSE) for details.

Copyright © 2026 ARS ([Sharvesh-AR](https://github.com/Sharvesh-AR)). Every source file carries
this copyright notice. Third-party libraries keep their own licences, listed in
[`DEPENDENCIES.md`](DEPENDENCIES.md).

**Additional terms** (GPL-3.0 section 7, full text in [`NOTICE`](NOTICE)):
* **Name and logo:** the licence doesn't cover the name *MNYBOXD*, its logo or the app icon. A
  modified or repackaged version must use a different name and icon and must not pose as the
  official app.
* **Attribution:** copies must keep the `NOTICE` file, the copyright notices and the in-app
  credit *Made with ❤️ by ARS*.

## Credits

Made with ❤️ by [**ARS**](https://ar-sharvesh.vercel.app)

<sub>The Android robot is reproduced or modified from work created and shared by Google and used
according to terms described in the Creative Commons 3.0 Attribution License.</sub>
