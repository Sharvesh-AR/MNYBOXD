# Everyday basics: MNYBOXD 2.19

Status: approved on 2026-12-24. Lines marked *(my call)* were not discussed and can be changed.

## Why

MNYBOXD covers the big things (forecast, trips, card bills) but misses some small ones people
expect every day. 2.19 closes four of them. 2.18 (Note suggestions, Add again, Fix balance) is
finished and committed first.

## Goals

1. **Budget notifications.** When spending takes a budget to 80%, and again at 100%, MNYBOXD sends
   one notification for each.
2. **Lent & borrowed reminders.** A notification the day before a loan is due, and on the day.
3. **From a category to its payments.** Tapping a category row in Insights opens Activity, filtered
   to that category and the dates shown.
4. **Custom dates.** Activity and Insights can both show any range the user picks.

## Not in 2.19

Salary-day months, sharing a bank message, merging and reordering categories, selecting many
transactions, export by period and PDF, more account types, languages, budget carry-over, net worth
over time and tags. They come in later versions, each with its own design.

## Must not happen

* A budget or a loan reminding twice about the same thing.
* A new permission. Alarms stay inexact; there is no SMS, accessibility or listener access.
* A change to any stored amount, or to what counts as spending.

## Approaches

**Remembering what was already sent**
* *In the settings store (picked):* a small set of keys, such as budget + window start + level. No
  database migration and no change to the backup format. A restored phone may remind once more.
* *New database columns, like credit cards use:* tidier next to the data, but needs a migration and
  a backup format change for something that isn't the user's data.

**Custom dates in Insights**
* *A range view of the same screen (picked):* totals, categories, payment methods and places for the
  range. Parts that only make sense for a month (recap, calendar, year) are hidden.
* *A separate report screen:* cleaner code, but one more place to find, showing mostly the same
  things.

## How it behaves

**Budget notifications**
* Overall and category budgets; daily, weekly and monthly. Only the window that contains today.
* Checked whenever transactions or budgets change, so widgets, the tile and repeating transactions
  count too.
* An expense that jumps from under 80% to over 100% sends only the 100% one. *(my call)*
* Going back under the limit and over it again in the same window doesn't send another. *(my call)*
* Budgets already past a level when 2.19 is installed are marked as sent, not announced. *(my call)*
* Tapping it opens Budgets.

**Lent & borrowed reminders**
* Around 9 AM, the same as subscriptions, for loans that have a due date and aren't settled.
* Settling or deleting a loan, or moving its date, takes away a reminder still on screen.
* Tapping it opens that loan.

**Switches**
* One switch for each kind, on by default. *(my call)* Android's own notification settings work too,
  through one channel for each kind.

**Category to payments**
* Tapping a row opens Activity with the category and dates set as ordinary filters, so they can be
  seen and cleared. Tapping a slice of the ring still highlights it. *(my call)*

**Custom dates**
* "Choose dates" sits with the existing date choices and uses MNYBOXD's own calendar.
* Both days are included. Picked the wrong way round, they swap.
* The range is kept when the phone rotates or the app is restored.

## Left to the builder

Wording, layout and where each switch sits, following the screens that exist. Rules go in plain
Kotlin with tests first; each reminder kind follows the subscription reminders' pattern.

## Done when

Tests cover the rules above, the whole suite and lint pass, the README lists the additions, and a
signed APK builds. Publishing waits for the user's word.
