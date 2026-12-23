# Bank messages and salary-day months: MNYBOXD 2.20

Status: scope approved on 2026-12-24 ("do all these"). Lines marked *(my call)* were not discussed
and can be changed.

## Why

Two everyday gaps. Typing an expense the bank has already described in a message is double work, and
MNYBOXD can't read messages by itself: an app that asks for SMS access is blocked from installing in
India. And many people's month doesn't start on the 1st; it starts when the salary arrives.

## Goals

1. **Add from a bank message.** Share a bank's message to MNYBOXD and Quick Add opens over the
   messages app with the amount, account, place, date and payment method filled in.
2. **A month that starts on any day.** One setting. Budgets, Home, Insights, widgets, alerts and
   recaps all follow it.

## Not in 2.20

Reading messages automatically, several messages at once, amounts in other currencies, a "last
working day" month, putting settings into backups. The eight later items keep their place in the
roadmap.

## Must not happen

* Anything saved without a tap on Save.
* A new permission, or the message's text being stored or sent anywhere.
* Money recorded in the wrong account without the user being told it needs a look.
* Two screens giving different totals for the same month name.
* A change to anything already recorded when the month's first day is changed.

## What I found out

* From January 2027, HDFC and ICICI stop sending SMS for payments of ₹500 or less, and Canara for
  debits of ₹200 or less. Email alerts stay. So any shared text has to work, not only an SMS.
* Banks change their wording every few months. The reader therefore looks for the parts every
  message has (a verb, a currency amount, the account's last digits) and doesn't match whole
  templates bank by bank.

## Approaches

**Reading the message**
* *Look for the parts, whatever the bank (picked):* works for banks nobody listed and survives small
  wording changes; now and then it misses the place, which the user can type.
* *One template per bank:* exact while it lasts, but breaks silently whenever a bank edits a message.

**Knowing the account**
* *Last digits kept with the account (picked):* messages name accounts as "XX1234". The user can type
  the digits; MNYBOXD also learns them the first time a message is saved. One new optional column.
* *Bank name only:* no new column, but two accounts at one bank can never be told apart.

**Salary-day months**
* *Months keep their names; one rule says which days a name covers (picked):* budgets set for a single
  month and everything else stored as "2026-12" stay as they are, and switching back is lossless.
* *Store a start and end date per month:* allows irregular months, but needs a migration of budgets
  and a screen to manage them.

## How it behaves

### Add from a bank message

* In the messages app: hold a message, *Share*, *MNYBOXD*. Selected text from an email works the same.
* Quick Add shows a strip with the message (never stored) and "Check the details, then save."
* **Kinds.** Spent or sent is an expense. Received or credited is income. Cash from an ATM is a
  transfer to Cash, and cash paid in is one from Cash. A payment received on a credit card is a
  transfer to that card. When a message names two of the user's own accounts, it's a transfer
  between them and not spending. *(my call)*
* **Not a payment yet.** For a one-time password, a declined payment, a request or a reminder, the
  strip says so in a warning colour. What was found is still filled in, in case the reading is wrong.
  *(my call)*
* **Account.** By last digits first, then by bank and kind of card or account when only one fits.
  Otherwise it's left empty with "Choose the account ending 1234", and Save asks for it. It is never
  quietly set to the last account used. *(my call)*
* **Learning.** Saving ties the message's digits to the account that was chosen. If they belonged to
  another account, they move. *(my call)*
* **Place.** Tidied for a note: "SWIGGY LIMITED" becomes "Swiggy", "zomato-order@paytm" becomes
  "Zomato". Phone numbers and meaningless IDs are left out. The category is then guessed the usual way.
* **Date.** The message's, never in the future. With no date, now.
* **Twice?** If the same amount is already recorded that day, the strip says which entry it is.
  Saving is still allowed. *(my call)*
* A message shared while the pop-up is still open replaces what's in it. *(my call)*
* **Switch.** Settings → Features → "Add from bank messages", on by default. Off takes MNYBOXD out of
  the share sheet.
* App lock applies as it does to every other way of adding.

### Account's last digits

* Optional, in the account editor: 3 to 6 digits, several allowed (an account number and its debit
  card). Never a whole number: longer ones are cut to the last 4. *(my call)*
* Included in backups. Left out of a backup when no account has any, so older versions can read it.

### A month that starts on another day

* Settings → *Month starts on*: the 1st to the 31st. In a shorter month its last day stands in.
* **Names.** A month is named after the calendar month most of its days are in: starting on the 1st
  to the 15th, the one it starts in; later, the one it ends in. With the 25th, "December" is
  25 Nov – 24 Dec. *(my call)*
* Whenever the month isn't a calendar month, its dates are shown with its name.
* Follow it: monthly budgets, Safe to spend, Can I afford this?, Home, Insights, Top places, the
  spending calendar, widgets, budget alerts, the monthly recap, Activity's *This month*, *Last month*,
  *Last 3 months* and *This year*, and the year recap, whose year is its twelve months. *(my call)*
* Don't follow it: weeks, trips, goals, subscriptions, repeating transactions and card billing cycles,
  which have dates of their own.
* Changing it sends no budget alerts for what was already spent. *(my call)*

## Left to the builder

Exact wording, how the calendar marks where one calendar month ends and the next begins, and which
order the reader tries its rules in.
