// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.insights

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Money expected in (positive) or out (negative) on [date]. */
data class PlannedMove(val date: LocalDate, val name: String, val paise: Long, val kind: Kind) {
    enum class Kind { REPEATING, SUBSCRIPTION, CARD_BILL }
}

/**
 * What's likely to be in the user's bank accounts, cash and wallets at the end of each day.
 * [balances] starts with [today] and has one entry a day. It's arithmetic on what the user has
 * recorded, not a prediction: [startPaise], plus and minus [moves], less [everydayPaise] for each
 * day after today.
 */
data class Forecast(
    val today: LocalDate,
    val startPaise: Long,
    val balances: List<Long>,
    val moves: List<PlannedMove>,
    val everydayPaise: Long,
) {
    val endPaise: Long get() = balances.last()
    val endDate: LocalDate get() = today.plusDays(balances.size - 1L)
    val lowestPaise: Long get() = balances.min()
    /** The first day the balance is at its lowest. */
    val lowestDate: LocalDate get() = today.plusDays(balances.indexOf(lowestPaise).toLong())
    val inPaise: Long get() = moves.filter { it.paise > 0 }.sumOf { it.paise }
    val outPaise: Long get() = -moves.filter { it.paise < 0 }.sumOf { it.paise }

    /**
     * The day to warn about: when the balance falls under [markPaise], or below zero if it's under
     * the mark already. Null when nothing gets worse, and for someone who doesn't keep balances.
     */
    fun warning(markPaise: Long): LocalDate? = when {
        startPaise <= 0 -> null
        startPaise >= markPaise -> firstBelow(0) ?: firstBelow(markPaise)
        else -> firstBelow(0)
    }

    /** The first day that ends with less than [markPaise], or null if none does. */
    fun firstBelow(markPaise: Long): LocalDate? = balances.indexOfFirst { it < markPaise }.takeIf { it >= 0 }?.let { today.plusDays(it.toLong()) }
}

object ForecastMath {
    const val DAYS = 30
    /** Fewer recorded days than this say little about a usual day. */
    const val MIN_HISTORY_DAYS = 14

    fun build(today: LocalDate, startPaise: Long, moves: List<PlannedMove>, everydayPaise: Long, days: Int = DAYS): Forecast {
        val change = LongArray(days + 1)
        val used = moves.map { if (it.date.isBefore(today)) it.copy(date = today) else it }
            .filter { ChronoUnit.DAYS.between(today, it.date) <= days }
            .sortedWith(compareBy<PlannedMove> { it.date }.thenByDescending { it.paise })
        used.forEach { m ->
            val i = ChronoUnit.DAYS.between(today, m.date).toInt()
            change[i] = Math.addExact(change[i], m.paise)
        }
        var balance = startPaise
        val balances = (0..days).map { i ->
            balance = Math.addExact(balance, change[i])
            if (i > 0) balance = Math.subtractExact(balance, everydayPaise)
            balance
        }
        return Forecast(today, startPaise, balances, used, everydayPaise)
    }

    /**
     * The dates from [first] to [last], stepping with [next]. Dates before [today] are one payment
     * that's still waiting, so they count once, today.
     */
    fun dates(first: LocalDate, today: LocalDate, last: LocalDate, next: (LocalDate) -> LocalDate): List<LocalDate> {
        val out = ArrayList<LocalDate>()
        var d = first
        if (d.isBefore(today)) {
            if (!today.isAfter(last)) out += today
            var guard = 0
            while (!d.isAfter(today) && guard++ < 10_000) d = next(d)
        }
        while (!d.isAfter(last)) {
            out += d
            d = next(d)
        }
        return out
    }

    /**
     * Spending on a usual day: the middle one of [daily] (net spend per day, before today). The
     * middle rather than the average, so rent or one big purchase doesn't count as everyday. Null
     * with too little history.
     */
    fun everyday(daily: List<Long>, daysRecorded: Int): Long? {
        if (daysRecorded < MIN_HISTORY_DAYS) return null
        val recent = daily.takeLast(minOf(daysRecorded, daily.size)).map { it.coerceAtLeast(0) }.sorted()
        if (recent.isEmpty()) return null
        val mid = recent.size / 2
        val median = if (recent.size % 2 == 1) recent[mid] else (recent[mid - 1] + recent[mid]) / 2
        return median / 100 * 100
    }
}
