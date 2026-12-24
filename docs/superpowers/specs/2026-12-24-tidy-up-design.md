# Tidying up: MNYBOXD 2.21

Status: scope approved on 2026-12-24 ("do all these"). Lines marked *(my call)* were not discussed
and can be changed.

## Why

Records get messy: two categories that mean the same thing, a list in an order nobody chose, twenty
imported payments all under "Other". Today a category in use can only be archived, its place in the
list can't be changed, and payments are changed or deleted one by one.

## Goals

1. **Merge a category into another.** Everything filed under it moves, and it's gone.
2. **Put categories in your own order**, used wherever categories are listed.
3. **Change or delete many transactions at once**, from Activity.

## Not in 2.21

Merging an expense category with an income one, sub-categories, changing the amount, date or type of
many at once, selecting in an account's own list (Activity can be filtered by account).

## Must not happen

* Money lost or counted twice. No amount, date or type changes, and only "Move to account" changes a balance.
* A payment, budget, subscription, repeating entry or favourite left pointing at a category that's gone.
* Something changed or deleted that wasn't on screen when the user chose.
* Part of a change saved and the rest not.

## Approaches

**Merging**
* *Move everything, then remove the category (picked):* one database transaction; every total and every
  search is right straight away, and nothing else in the app needs to know a merge happened.
* *Keep the old category and point it at the new one:* undone at any time, but every sum, filter,
  export and widget would have to follow the pointer for ever.

**Selecting**
* *Touch and hold a row, then tap others (picked):* what people know from their messages and photos.
* *A "Select" button on the screen:* easier to discover, but one more thing on a full screen. TalkBack
  gets a "Select" action on each row instead.

## How it behaves

### Merging

* In a category's editor, **Merge into another category** opens a list of the other categories of the same kind that aren't
  archived. Choosing one shows what will happen, with counts: "42 payments, 1 subscription and the
  budget move from Snacks to Food. Snacks is then removed." Nothing changes until **Merge** is tapped there.
* Afterwards the message "Snacks merged into Food" has **Undo**, which puts everything back as it was,
  except entries the user has changed since.
* What moves: transactions (refunds too), subscriptions, repeating entries, favourites.
* Budgets *(my call)*:
  * both have a limit with the same rhythm: they're added up (₹8,000 + ₹2,000 = ₹10,000 a month);
  * only the one that stays has a limit, or the rhythms differ: it keeps its own;
  * only the one that goes has a limit: that limit is removed, as ₹2,000 for Snacks means nothing for all of Food;
  * a limit for one month alone follows the same rules, month by month.
  The confirmation says which of these applies.
* A built-in category can be merged too. If the one that stays has no built-in key, it takes the key
  over, so "lunch 200" by voice still finds it *(my call)*.
* An archived category can be merged into one in use, not the other way round.
* The last category of a kind has nothing to merge into, so Merge isn't shown.

### Order

* Each category in use has a handle. Drag it to move the category; the order is saved when it's let go.
* TalkBack gets "Move up" and "Move down" on each row.
* The order applies wherever all categories are listed. Lists sorted by use or amount stay that way.
* New categories go last. Archived ones have no handle.

### Many at once

* Touch and hold a transaction in Activity: it's selected, and a bar at the top shows how many are
  and what they add up to (money in less money out; transfers count as nothing). Tapping others adds or removes them.
* The bar has close, a bin to delete, **Select all** (everything the list shows now), **Change category**,
  **Set trip** (only if there are trips) and **Move to account**. Back closes it too. Swiping to delete is
  off meanwhile.
* Only what's shown can be selected: changing a filter drops what it hides from the selection.
* **Category** offers the kinds the selection needs. Transfers have none and stay as they are; an
  income category changes only income, an expense category only expenses and refunds.
* **Account** moves the money: the old account's balance and the new one's both change. Transfers and
  anything kept in Lent & borrowed stay as they are. If the payment method doesn't fit the new
  account, it becomes that account's usual one.
* **Delete** asks first, with the count. An expense with refunds stays unless its refunds are selected too.
* Each ends with one message, "12 changed" or "12 changed, 2 left as they were", with **Undo**.
  Undo puts back exactly what was there, except entries changed again or deleted since.

## Checks

* Merge: every table that names a category, budgets in all the cases above, undo, the key.
* Sums before and after: total spending, every balance and net worth are the same after a merge or a
  category change.
* A backup made after a merge can be restored.
* Many at once: refunds, transfers, the Lent & borrowed account, a debit card, 2,000 rows.
* The screens, in pictures: dark and light, and a narrow phone with large text.
