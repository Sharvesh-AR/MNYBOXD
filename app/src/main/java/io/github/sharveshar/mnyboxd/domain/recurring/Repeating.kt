// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.recurring

import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import java.time.LocalDate
import java.time.YearMonth

/** Dates for repeating transactions. Pure functions; no clock. */
object RepeatMath {
    /** At most this many missed dates are added at once (MNYBOXD unopened for months, say). */
    const val MAX_CATCH_UP = 62
    val INTERVALS = 1..99

    /** [anchorDay] in [month], or the month's last day when it's shorter (31 → 30 or 28/29). */
    fun dayIn(month: YearMonth, anchorDay: Int): LocalDate = month.atDay(anchorDay.coerceIn(1, month.lengthOfMonth()))

    /** The date after [date]: [interval] days, weeks, months or years on, keeping [anchorDay] for months and years. */
    fun next(date: LocalDate, every: RepeatEvery, interval: Int, anchorDay: Int): LocalDate {
        val n = interval.coerceIn(INTERVALS).toLong()
        return when (every) {
            RepeatEvery.DAILY -> date.plusDays(n)
            RepeatEvery.WEEKLY -> date.plusWeeks(n)
            RepeatEvery.MONTHLY -> dayIn(YearMonth.from(date).plusMonths(n), anchorDay)
            RepeatEvery.YEARLY -> dayIn(YearMonth.from(date).plusYears(n), anchorDay)
        }
    }

    /**
     * The dates from [from] up to and including [today] (and not after [end]), oldest first, at
     * most [MAX_CATCH_UP]; and the next date after them, or null when [end] has been passed.
     */
    fun dueDates(from: LocalDate, today: LocalDate, every: RepeatEvery, interval: Int, anchorDay: Int, end: LocalDate?): Pair<List<LocalDate>, LocalDate?> {
        val dates = ArrayList<LocalDate>()
        var d = from
        while (!d.isAfter(today) && (end == null || !d.isAfter(end)) && dates.size < MAX_CATCH_UP) {
            dates += d
            d = next(d, every, interval, anchorDay)
        }
        // Catching up stopped at the cap: skip ahead without adding the rest.
        while (!d.isAfter(today) && (end == null || !d.isAfter(end))) d = next(d, every, interval, anchorDay)
        return dates to d.takeIf { end == null || !it.isAfter(end) }
    }

    /** "Every month on the 1st", "Every 2 weeks on Friday", "Every day". */
    fun describe(every: RepeatEvery, interval: Int, anchor: LocalDate): String {
        val unit = if (interval == 1) every.unit else "$interval ${every.unit}s"
        val on = when (every) {
            RepeatEvery.DAILY -> ""
            RepeatEvery.WEEKLY -> " on " + anchor.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)
            RepeatEvery.MONTHLY -> " on the " + ordinal(anchor.dayOfMonth)
            RepeatEvery.YEARLY -> " on " + anchor.dayOfMonth + " " + anchor.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH)
        }
        return "Every $unit$on"
    }

    fun ordinal(n: Int): String {
        val suffix = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
        return "$n$suffix"
    }

    /** The client_ref of what a rule adds on [date]: one per rule and date, ever. */
    fun ref(ruleId: Long, date: LocalDate) = "recurring:$ruleId:$date"
}
