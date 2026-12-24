// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.prefs

/**
 * MNYBOXD's optional features, each switched on or off in *Settings → Features*. Switching one off
 * only hides it: nothing it recorded is deleted, and it's all back when it's switched on again.
 * [key] is stored ("feature_<key>"), so it never changes.
 */
enum class Feature(val key: String, val default: Boolean, val title: String, val summary: String) {
    CALCULATOR("calculator", true, "Calculator keys", "+ − × ÷ above the Quick Add keypad, to add up a bill as you type"),
    SPLIT("split", true, "Split with friends", "Share an expense; each friend's part shows in Lent & borrowed until they pay you back"),
    REPEATING("repeating", true, "Repeating transactions", "Salary, rent or SIPs added for you every day, week, month or year"),
    RECEIPTS("receipts", true, "Receipt photos", "Attach photos of a bill to a transaction. Kept only on this phone"),
    CURRENCY("currency", false, "Trips and other currencies", "Spend in dollars, euros and more, with trips that add up what each one cost"),
    CALENDAR("calendar", true, "Spending calendar", "A month of spending by day, with bills and renewals marked, in Insights"),
    PLACES("places", true, "Top places", "Where your money really goes, like Swiggy or tea, from the notes you type. In Insights"),
    FAVOURITES("favourites", true, "Favourites", "Save what you add often, like tea or a bus ticket, and add it with one tap in Quick Add or from a widget"),
    SMART_CATEGORY("smart_category", true, "Smart category", "Picks the category from your note, the way you filed it before. Worked out only on this phone"),
    BANK_MESSAGES("bank_messages", true, "Add from bank messages", "Share a bank's SMS, or text from its email, to MNYBOXD and Quick Add fills itself in. Read only on this phone, never stored"),
    NOTE_SUGGESTIONS("note_suggestions", true, "Note suggestions", "Offers notes you've typed before as you type, so \"sw\" is enough for \"Swiggy\""),
    AFFORD("afford", true, "Can I afford this?", "Check a price against your balance, budgets, goals and what's coming up"),
    FORECAST("forecast", true, "Money forecast", "Your balance over the next 30 days, with a warning on Home before it runs low"),
    YEAR("year", true, "Year recap", "Your year as a story in Insights, ready to share"),
    RECAP("recap", true, "Monthly recap", "A notification when a new month starts, with last month's spending, ready to share"),
    ;

    companion object {
        fun parse(key: String): Feature? = entries.firstOrNull { it.key == key }
    }
}
