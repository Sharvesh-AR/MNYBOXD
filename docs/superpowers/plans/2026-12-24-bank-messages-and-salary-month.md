# Bank messages and salary-day months (MNYBOXD 2.20) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fill Quick Add in from a shared bank message, and let the user's month start on any day.

**Architecture:** A pure reader (`domain/message`) turns text into a `BankMessage`; a second pure step finds the account; `EntryViewModel` puts both into the form it already has. The month is one value type, `MonthStart`, that says which days a `YearMonth` covers. Every sum takes it as a parameter with no default, so the compiler lists each place that has to be told. Screens and repositories get it from one flow on `Repositories`.

**Tech Stack:** Kotlin, Jetpack Compose, Room (database version 10), DataStore; JUnit 4 with Robolectric.

**Spec:** `docs/superpowers/specs/2026-12-24-bank-messages-and-salary-month-design.md`

Paths below are under `app/src/main/java/io/github/sharveshar/mnyboxd/` and, for tests, `app/src/test/java/io/github/sharveshar/mnyboxd/`.
Run tests with `JAVA_HOME=~/.local/android/jdk ANDROID_HOME=~/.local/android/sdk ./gradlew testDebugUnitTest --tests '<pattern>'`.

## Global Constraints

- No new permission: `ManifestPolicyTest` passes unchanged. No new dependency.
- A message is untrusted: at most 2,000 characters are read, it only ever fills in the form, and its text is never written to the database, the settings or a log.
- Money is `Long` paise, never floating point. Amounts are shown with `Money.format`.
- `YearMonth` stays the key for months ("2026-12"). No stored month changes meaning when the start is the 1st.
- With the month starting on the 1st, every figure and label is exactly what 2.19 shows.
- The application ID stays `io.github.sharveshar.spendly`. Users only ever see "MNYBOXD".
- Every new file starts with the project's two SPDX lines. Sample messages in tests are made up: no real person, account or phone number.
- Commit locally. Nothing is pushed or published until the user says so.

## Review Focus

1. A payment message that ends "Never share your OTP": it's a payment, not a one-time password (Task 1).
2. "Avl Bal" or "Avl Limit" before or after the amount: never taken for the amount (Task 1).
3. "Sent from Kotak … To HDFC Life": the bank is Kotak (Task 1).
4. The month starting on the 31st, across February and a leap year: no day is in two months or in none (Task 4).
5. The month's start changed while a budget is already past 80%: no alert (Task 5).

---

### Task 1: Read a bank's message

**Files:** Create `domain/message/BankMessages.kt`, `domain/message/Banks.kt`. Test `domain/message/BankMessagesTest.kt`.

**Interfaces (produces):**
- `enum class MessageKind { PAYMENT, CODE, DECLINED, NOT_YET, UNKNOWN }`, `enum class MessageCard { CREDIT, DEBIT, SOME }`
- `data class BankMessage(kind, type: TransactionType, amountPaise: Long?, place: String, digits: List<String>, bank: String?, card: MessageCard?, channel: PaymentChannel?, date: LocalDate?, time: LocalTime?, cashOut: Boolean, cardPaid: Boolean, refund: Boolean)`
- `BankMessages.read(text: String, today: LocalDate): BankMessage`
- `data class MessageAccount(id: Long, name: String, institution: String, type: AccountType, digits: List<String>)`
- `BankMessages.accountFor(m: BankMessage, accounts: List<MessageAccount>): Long?`
- `object AccountDigits`: `parse(stored: String?): List<String>`, `clean(typed: String): String?` (stored form, `"1234 5678"`), `match(a, b): Boolean` (one ends with the other, three digits or more)

- [ ] **Tests first:** one table of made-up messages in the wording of HDFC, SBI, ICICI, Axis, Kotak, PNB, Canara, Bank of Baroda, Union, IndusInd, IDFC First, Federal, Yes Bank, SBI Card and Amex, each with its expected kind, type, amount, place, digits, bank, channel and date; then one-time passwords, declined, requested and upcoming payments, statements, ATM cash, card bills paid, refunds, email wording, and text that isn't from a bank. Then `accountFor`: by digits, by bank and kind, two that fit (null), known digits that don't match (null), nothing recognised (null).
- [ ] Implement until they pass. Order: cut off the "Not you?" tail; kind; amount (skipping balances, limits and dues); direction from the first verb; digits; place; bank, looked for with the place taken out; date and time.
- [ ] Commit.

### Task 2: Last digits on an account

**Files:** Modify `data/db/Entities.kt`, `data/db/MnyboxdDatabase.kt` (version 10: `ALTER TABLE accounts ADD COLUMN last_digits TEXT`), `data/repo/Repositories.kt`, `data/backup/BackupModels.kt`, `BackupRepository.kt`, `BackupValidator.kt`, `ui/accounts/AccountEditScreen.kt`. Tests: `data/MigrationTest.kt`, `data/BackupTest.kt`, `data/RepositoryTest.kt`.

**Interfaces (produces):** `AccountEntity.lastDigits: String?`, `AccountInput.lastDigits: String? = null`, `BackupAccount.lastDigits: String? = null`, `suspend AccountRepository.learnDigits(id: Long, digits: String)` (adds them, and takes them from any other account; at most four kept).

- [ ] **Tests first:** version 9 to 10 keeps every account; a backup carries the digits, and one without any has no such field; the validator refuses anything but groups of 3 to 6 digits; `learnDigits` adds, moves, doesn't repeat, and drops the oldest past four.
- [ ] Implement. The field is hidden for cash. Commit.

### Task 3: Quick Add from a message

**Files:** Modify `AndroidManifest.xml` (alias `.ShareMessage`, `ACTION_SEND`, `text/plain`), `QuickAddActivity.kt`, `ui/navigation/Routes.kt` (`EntryRoute.message: String = ""`), `ui/entry/EntryViewModel.kt`, `ui/entry/EntryScreen.kt`, `data/prefs/Features.kt` (`BANK_MESSAGES`, on), `ui/settings/FeaturesScreen.kt`, `ui/settings/ShortcutsSection.kt`, `AppContainer.kt`, `data/db/Daos.kt`, `data/repo/TransactionRepository.kt`. Create `shortcut/SharedMessage.kt`. Tests: `ui/BankMessageEntryTest.kt`, `ManifestPolicyTest.kt` (the share target), `shortcut/SharedMessageTest.kt`.

**Interfaces:**
- Consumes: Tasks 1 and 2.
- Produces: `SharedMessage.from(intent: Intent?): String?` (action, type and length checked), `SharedMessage.setOffered(context, on)`, `EntryForm.message: String?`, `EntryForm.messageNotes: List<String>`, `EntryForm.messageDigits: String?`, `TransactionRepository.sameThatDay(type, amountPaise, day): TransactionRow?`.

- [ ] **Tests first:** a shared message fills in amount, account, category, note, date and method; an unknown account stays empty with its note, and Save refuses; saving teaches the digits and the next message finds the account; the same payment twice is pointed out; ATM cash and a card payment become transfers; a one-time password carries its warning; the text isn't in the database afterwards; an intent with another action, another type or no text gives null; switched off, the alias is disabled.
- [ ] Implement, look at pictures of the strip in dark and light, at normal size and on a narrow phone with large text. Commit.

### Task 4: The month's rule, and every sum that uses it

**Files:** Create `core/time/MonthStart.kt`. Modify `domain/insights/BudgetPeriods.kt`, `Insights.kt`, `SafeToSpend.kt`, `Places.kt`, `YearStory.kt`, `ui/budgets/SafeToSpendReport.kt`, `reminders/BudgetAlerts.kt`, `data/repo/TransactionRepository.kt`, `AppContainer.kt`, `data/prefs/PreferencesRepository.kt`. Tests: `core/time/MonthStartTest.kt`, and new cases in `BudgetPeriodsTest`, `InsightsTest`, `PlacesTest`, `ForecastAffordYearTest`, `SafeToSpendTest`.

**Interfaces (produces):**
- `@JvmInline value class MonthStart(val day: Int)` with `first(month)`, `last(month)`, `days(month)`, `span(month): DateSpan`, `range(month, zone): TimeRange`, `monthOf(date): YearMonth`, `isCalendar`, `MonthStart.FIRST`, `MonthStart.of(day: Int?)`
- `TimeRange.month` goes away; `BudgetWindows.of/inMonth/around`, `BudgetMath.view/monthEquivalent`, `Insights.monthRecap/monthlyTotals`, `Places.report/monthly`, `YearMath.range/story`, `SafeToSpendMath.of`, `BudgetBook.safeToSpend`, `safeToSpendRange` and `BudgetAlerts.current` take a `start: MonthStart`
- `Repositories.monthStart: Flow<MonthStart>`; `UserPreferences.monthStart`, `setMonthStart(day)`, which also clears `budgetSeen`

- [ ] **Tests first** for `MonthStart`: for every start from 1 to 31, every day from 2026-01-01 to 2029-12-31 is in exactly one month and the months follow on without a gap; the names (25 → "December" is 25 Nov to 24 Dec; 5 → 5 Dec to 4 Jan); the 31st through February. Then one salary-day case for each sum above.
- [ ] Implement; the existing cases pass with `MonthStart.FIRST`. Commit.

### Task 5: Screens, widgets and notifications

**Files:** Modify `ui/home/HomeViewModel.kt`, `HomeScreen.kt`, `ui/budgets/BudgetsScreen.kt`, `BudgetWords.kt`, `SafeToSpendScreen.kt`, `ui/plan/AffordScreen.kt`, `ui/insights/*`, `ui/transactions/TransactionsViewModel.kt`, `ui/components/Components.kt` (`MonthSwitcher(detail = …)`), `ui/settings/SettingsScreen.kt`, `SettingsViewModel.kt`, `ui/MnyboxdApp.kt`, `widget/WidgetSnapshot.kt`, `reminders/DailyWork.kt`, `AppContainer.kt`. Create `ui/settings/MonthStartPopup.kt`. Tests: `ui/MonthStartUiTest.kt`, and new cases in `BudgetAlertsTest` and the widget test.

- [ ] **Tests first:** with the 25th and spending on 20 Nov, 26 Nov and 24 Dec, Home, Budgets, Insights, the widget and Activity's *This month* all give the same "December"; Insights' category row opens exactly those days; the recap is sent in the month's first three days and names the right month; changing the start sends no alert; the month shown on Insights and Budgets moves on by itself.
- [ ] Implement, look at pictures as in Task 3. Commit.

### Task 6: Ready to release

- [ ] README, `SECURITY.md` (the share target, what's read, what isn't kept), `versionCode = 28`, `versionName = "2.20.0"`.
- [ ] Whole suite, `lintDebug`, `lintRelease`, signed release build, `apksigner verify`. Commit. Ask before publishing.
