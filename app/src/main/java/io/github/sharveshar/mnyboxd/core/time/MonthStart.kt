// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.core.time

import java.time.LocalDate
import java.time.YearMonth

/**
 * The day the user's months start on (Settings → Month starts on, since 2.20): the 1st, or the day
 * the salary arrives. It says which days a month's name covers, and nothing else: budgets and
 * everything stored stay under their month ("2026-12").
 *
 * Starting on the 1st to the 15th, a month is named after the calendar month it starts in; later
 * than that, after the one it ends in, where most of its days are. From the 25th, "December" is
 * 25 Nov to 24 Dec. In a month without that day, its last day stands in.
 */
@JvmInline
value class MonthStart(val day: Int) {
    init { require(day in 1..31) { "Not a day of the month: $day" } }

    val isCalendar: Boolean get() = day == 1

    fun first(month: YearMonth): LocalDate = startIn(month.minusMonths(offset))
    fun last(month: YearMonth): LocalDate = first(month.plusMonths(1)).minusDays(1)
    fun span(month: YearMonth) = DateSpan(first(month), last(month))
    fun days(month: YearMonth): Int = span(month).days

    /** The month [date] is in. */
    fun monthOf(date: LocalDate): YearMonth {
        val calendar = YearMonth.from(date)
        return (if (date.isBefore(startIn(calendar))) calendar.minusMonths(1) else calendar).plusMonths(offset)
    }

    /** January to December of [year], as this month start has them. */
    fun year(year: Int) = DateSpan(first(YearMonth.of(year, 1)), last(YearMonth.of(year, 12)))

    private val offset: Long get() = if (day > 15) 1 else 0
    private fun startIn(calendar: YearMonth): LocalDate = calendar.atDay(minOf(day, calendar.lengthOfMonth()))

    companion object {
        val FIRST = MonthStart(1)

        /** From a stored number; anything that isn't a day is the 1st. */
        fun of(day: Int?): MonthStart = if (day != null && day in 1..31) MonthStart(day) else FIRST
    }
}
