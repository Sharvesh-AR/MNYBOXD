// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.core.time

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** A run of days, both ends included. [from] is never after [to]; [of] puts them in order. */
data class DateSpan(val from: LocalDate, val to: LocalDate) {
    init { require(!to.isBefore(from)) { "A span can't end before it starts" } }

    val days: Int get() = ChronoUnit.DAYS.between(from, to).toInt() + 1

    /** The month these days are exactly, or null. */
    val wholeMonth: YearMonth? get() = YearMonth.from(from).takeIf { this == month(it) }

    operator fun contains(date: LocalDate) = !date.isBefore(from) && !date.isAfter(to)

    /** As text for saved state: "2026-12-01..2026-12-24". */
    fun encode(): String = "$from$SEPARATOR$to"

    companion object {
        private const val SEPARATOR = ".."

        /** The days from one to the other, whichever comes first. */
        fun of(a: LocalDate, b: LocalDate) = if (b.isBefore(a)) DateSpan(b, a) else DateSpan(a, b)

        fun month(month: YearMonth) = DateSpan(month.atDay(1), month.atEndOfMonth())

        /** Reads [encode]'s text; anything else is null. */
        fun parse(text: String?): DateSpan? {
            val ends = text?.split(SEPARATOR)?.takeIf { it.size == 2 } ?: return null
            return runCatching { of(LocalDate.parse(ends[0]), LocalDate.parse(ends[1])) }.getOrNull()
        }
    }
}
