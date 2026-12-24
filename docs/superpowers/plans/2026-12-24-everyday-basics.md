# Everyday basics (MNYBOXD 2.19) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Budget notifications, loan reminders, a way from a category to its payments, and custom dates.

**Architecture:** Two new reminder kinds beside the existing ones in `reminders/`, each a set of plain rules plus a `sync` that posts, clears and remembers. Custom dates are one small value type (`DateSpan`) and one pop-up, shared by Activity and Insights. Insights hands Activity a filter the way the recap notification already hands Insights a month.

**Tech Stack:** Kotlin, Jetpack Compose, Room, DataStore, AlarmManager; JUnit 4 with Robolectric.

**Spec:** `docs/superpowers/specs/2026-12-24-everyday-basics-design.md`

Paths below are under `app/src/main/java/io/github/sharveshar/mnyboxd/` and, for tests, `app/src/test/java/io/github/sharveshar/mnyboxd/`.
Run tests with `JAVA_HOME=~/.local/android/jdk ANDROID_HOME=~/.local/android/sdk ./gradlew testDebugUnitTest --tests '<pattern>'`.

## Global Constraints

- No new permission: `ManifestPolicyTest` passes unchanged. Alarms stay inexact.
- No new dependency, no database version change, no backup format change.
- Money is `Long` paise, never floating point. Amounts are shown with `Money.format`.
- The application ID stays `io.github.sharveshar.spendly`. Users only ever see "MNYBOXD".
- Every new file starts with the project's two SPDX lines.
- What was sent is saved before it is posted.
- Commit locally. Nothing is pushed or published until the user says so.

## Review Focus

1. A budget made or changed when spending is already past 80%: no notification, because no spending took it there (Task 1).
2. A new day, week or month: the same budget can warn again (Task 1).
3. A loan partly repaid between its two reminders: the second shows what is left (Task 2).
4. A loan recorded at 6 PM and due tomorrow: nothing at once, one reminder on the day (Task 2).
5. A search or filter left in Activity when a category is opened from Insights: it's cleared, so it can't hide payments (Task 5).

---

### Task 0: Finish 2.18

- [ ] Whole suite, `lintDebug` and `lintRelease` pass on the uncommitted 2.18 work.
- [ ] Commit it by path, leaving out the stray `app/src/main/java/io/github/sharveshar/spendly/`.

### Task 1: Budget notifications

**Files:** Create `reminders/BudgetAlerts.kt`, test `reminders/BudgetAlertsTest.kt`. Modify `data/prefs/PreferencesRepository.kt`, `AppContainer.kt`, `reminders/DailyWork.kt`, `widget/FavouriteAdd.kt`, `ui/home/HomeViewModel.kt`, `ui/settings/SettingsScreen.kt`, `ui/settings/SettingsViewModel.kt`.

**Interfaces (produces):**
- `data class BudgetNow(val categoryId: Long?, val period: BudgetPeriod, val start: LocalDate, val status: BudgetStatus)`
- `data class BudgetSeen(val categoryId: Long?, val period: BudgetPeriod, val start: LocalDate, val limitPaise: Long, val level: BudgetLevel)`, with `BudgetSeen.parse(text: String?): List<BudgetSeen>` and `BudgetSeen.encode(all: List<BudgetSeen>): String`; unreadable lines are skipped
- `BudgetAlerts.current(book: BudgetBook, records: List<SpendRecord>, today: LocalDate, zone: ZoneId): List<BudgetNow>`; Home's bell uses it too
- `BudgetAlerts.plan(now: List<BudgetNow>, seen: List<BudgetSeen>): BudgetPlan(send: List<BudgetNow>, seen: List<BudgetSeen>)`
- `suspend BudgetAlerts.sync(context: Context, repos: Repositories, prefs: PreferencesRepository, now: ZonedDateTime)`, one at a time behind a `Mutex`
- `UserPreferences.budgetAlerts: Boolean = true`, `budgetSeen: String? = null`; `setBudgetAlerts(on)`, `setBudgetSeen(text)`

`plan` compares each budget with what was seen for the same category:

| Seen before | Starting level | Then |
|---|---|---|
| Nothing, or another period | the level now | nothing sent |
| Another start (a new window) | OK | send if the level now is higher |
| Same start, another limit | the level now | nothing sent |
| Same start, same limit | the level seen | send if the level now is higher; never lowered |

- [ ] **Failing tests** (rules): 79% sends nothing, 80% sends a warning, 100% sends used-up; 50% to 120% sends one, used-up; back to 70% and up to 85% sends nothing more; a new week sends again; a new budget or a changed limit already at 90% sends nothing; a removed budget is forgotten; `parse(encode(x)) == x` and junk gives an empty list.
- [ ] **Failing tests** (`sync`, Robolectric): one notification at 80% and one at 100% for the same budget, the second replacing the first; a refund that takes it under 80% removes it; nothing posted when switched off or not allowed, and nothing old announced when switched back on.
- [ ] Implement. Title "Food & Dining budget is 85% used" or "… is used up"; text "₹450 left this week" or "Over by ₹40 today". Channel `budget_alerts`, tag `budget`, id = category id or 0. No `setOnlyAlertOnce`, or the 100% one would be silent. Tapping opens Budgets.
- [ ] Call `sync` from an observer in `AppContainer.start`, and directly after the Favourites widget and the morning job add something, since their process may end at once.
- [ ] Switch "Budget alerts" in Settings → Notifications, worded and behaving like Expense Check-in's.
- [ ] Tests pass. Commit.

### Task 2: Lent & borrowed reminders

**Files:** Create `reminders/LoanReminders.kt`, test `reminders/LoanRemindersTest.kt`. Modify `AndroidManifest.xml`, `data/repo/LoanRepository.kt`, `data/prefs/PreferencesRepository.kt`, `AppContainer.kt`, `MainActivity.kt`, `ui/MnyboxdApp.kt`, the two Settings files.

**Interfaces (produces):**
- `LoanRepository.getAll(): List<LoanRow>` (suspend)
- `data class LoanReminded(val loanId: Long, val due: LocalDate, val daysBefore: Int)` with `parse` and `encode` as in Task 1
- `LoanReminders.dueNow(loans: List<LoanRow>, sent: List<LoanReminded>, now: ZonedDateTime): List<LoanReminded>`, `nextAlarm(loans, sent, now): ZonedDateTime?`, `suspend sync(context, repo, prefs, deliver, now, loans = null)`, `suspend onSystemEvent(context)`; `class LoanReminderReceiver`
- `MainActivity.ACTION_OPEN_LOAN`, `EXTRA_LOAN_ID`; `LaunchRequest.OpenLoan(id: Long)`
- `UserPreferences.loanReminders: Boolean = true`, `loansReminded: String? = null` and their setters

- [ ] **Failing tests:** 9 AM the day before and 9 AM on the day, once each; phone off the day before gives only the one for the day; none once overdue, settled or without a due date; a moved date gets its own two; a settled or deleted loan's reminder leaves the screen; the second shows what is left after a part repayment; recorded at 6 PM and due tomorrow sends nothing until 9 AM; not allowed means not marked as sent; switched off cancels the alarm.
- [ ] Implement on the pattern of `SubscriptionReminders`, using `ReminderTiming.at`. Title "Rahul owes you ₹2,000" or "You owe Priya ₹2,000"; text "Due tomorrow (Fri, 25 Dec)." plus how to record it. Tapping opens the loan.
- [ ] Receiver in the manifest, not exported, with the same four system broadcasts as subscriptions.
- [ ] Switch "Lent & borrowed reminders" under the one from Task 1.
- [ ] Tests pass, `ManifestPolicyTest` included. Commit.

### Task 3: Custom dates in Activity

**Files:** Create `core/time/DateSpan.kt`, `ui/components/DateSpanPopup.kt`, tests `core/time/DateSpanTest.kt` and `ui/DateSpanUiTest.kt`. Modify `ui/common/UiModels.kt`, `ui/transactions/TransactionsViewModel.kt`, `ui/transactions/TransactionsScreen.kt`.

**Interfaces (produces):**
- `data class DateSpan(val from: LocalDate, val to: LocalDate)` with `days: Int`, `encode(): String`, `DateSpan.of(a, b)` (swaps if needed), `DateSpan.month(month: YearMonth)`, `DateSpan.parse(text: String?): DateSpan?`
- `Formats.span(span: DateSpan, today: LocalDate): String`: "24 Dec", "1–24 Dec", "28 Nov – 3 Dec", "28 Dec 2025 – 3 Jan 2026", and "December 2026" for a whole month
- `DateSpanPopup(visible, anchor, initial: DateSpan?, today, onDismiss, onApply: (DateSpan) -> Unit)`
- `DatePreset.CUSTOM("Choose dates")`; `TransactionsUiState.span: DateSpan?`; `TransactionsViewModel.setSpan(span: DateSpan?)`

- [ ] **Failing tests:** the labels above; one day is `days == 1`; reversed ends swap; junk parses to null; in Activity both end days are included and the days either side aren't; Clear removes the span; it survives a new view model on the same `SavedStateHandle`.
- [ ] Implement. Tests pass. Commit.

### Task 4: Custom dates in Insights

**Files:** Modify `ui/insights/InsightsScreen.kt`, `domain/insights/Places.kt`; test `ui/insights/InsightsSpanTest.kt`.

**Interfaces (produces):** `InsightsViewModel.setSpan(span: DateSpan?)`; `val span: StateFlow<SpanInsights?>`, where `SpanInsights` holds the span, spent, income, daily average, categories, payment methods and places.

- [ ] **Failing tests:** totals, categories and methods count only the span, refunds taken off; the daily average divides by the days in the span up to today; recap, year and calendar are hidden while a span is shown; closing it goes back to the month shown before.
- [ ] Implement: a "Choose dates" chip under the title, where it has room on small phones; while a span is on, the chip shows it, a second chip goes back to months, and the month switcher is hidden.
- [ ] Tests pass. Commit.

### Task 5: From a category to its payments

**Files:** Modify `ui/insights/InsightsScreen.kt`, `ui/components/Charts.kt`, `ui/transactions/TransactionsViewModel.kt`, `ui/MnyboxdApp.kt`; test `ui/CategoryToActivityTest.kt`.

**Interfaces (produces):** `data class ActivityFilter(val categoryId: Long, val span: DateSpan)`; `object ActivityRequest { val filter: MutableStateFlow<ActivityFilter?> }`; `InsightsScreen(onCategory: ((Long, DateSpan) -> Unit)? = null)`.

- [ ] **Failing tests:** a row opens Activity with that category and month, and the payments add up to the row's amount, refunds included; an earlier search and filters are cleared first; it works for an archived category; Back returns to Insights; tapping the ring still only highlights.
- [ ] Implement. Tests pass. Commit.

### Task 6: Ready to release

- [ ] README: the four additions, and custom dates off "On the list". `SECURITY.md`: what the new notifications are, if it lists them.
- [ ] `versionCode = 27`, `versionName = "2.19.0"`.
- [ ] Whole suite, `lintDebug`, `lintRelease`, `assembleRelease`; the APK's signature checked with `apksigner`.
- [ ] Look at the new screens with the project's screenshot tests, in dark and light.
- [ ] Commit, then ask the user about publishing.
