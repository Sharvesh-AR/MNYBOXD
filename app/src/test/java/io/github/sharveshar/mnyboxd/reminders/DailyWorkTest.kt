// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.reminders

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.domain.insights.Insights
import io.github.sharveshar.mnyboxd.domain.insights.SpendRecord
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** The monthly recap: when it's sent, and which month it's about. */
class DailyWorkTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val december = YearMonth.of(2026, 12)

    @Test fun `the recap goes out in a month's first three days, for the month before`() {
        fun sent(start: MonthStart, from: String, days: Long) =
            (0 until days).map { LocalDate.parse(from).plusDays(it) }.mapNotNull { d -> DailyWork.recapMonth(d, start)?.let { d.dayOfMonth to it } }
        assertEquals(listOf(1, 2, 3).map { it to december }, sent(MonthStart.FIRST, "2026-12-05", 40))
        assertEquals(listOf(25, 26, 27).map { it to december }, sent(MonthStart(25), "2026-12-01", 40))
        assertEquals("From the 5th, December ends on 4 January", listOf(5, 6, 7).map { it to december }, sent(MonthStart(5), "2026-12-10", 40))
        assertEquals("The 31st in February", listOf(28 to 2, 1 to 2, 2 to 2), sent(MonthStart(31), "2027-02-10", 40).map { (day, m) -> day to m.monthValue }.take(3))
    }

    @Test fun `it says which days, unless they're the calendar's`() {
        val spent = listOf(SpendRecord(TransactionType.EXPENSE, 500_00, 1, null, LocalDate.parse("2026-12-10").atTime(9, 0).atZone(zone).toInstant().toEpochMilli()))
        fun text(start: MonthStart) = DailyWork.recapText(Insights.monthRecap(spent, december, LocalDate.parse("2027-01-05"), zone, start), december, "Food")
        assertEquals("December: ₹500 spent", text(MonthStart(25)).first)
        assertTrue(text(MonthStart(25)).second, text(MonthStart(25)).second.startsWith("25 Nov – 24 Dec · Most on Food (₹500)"))
        assertFalse(text(MonthStart.FIRST).second.contains("Dec"))
    }
}
