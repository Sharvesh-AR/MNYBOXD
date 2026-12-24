// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.core.time

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class MonthStartTest {
    private fun date(s: String) = LocalDate.parse(s)
    private fun month(s: String) = YearMonth.parse(s)

    @Test fun `every day is in exactly one month, whatever day months start on`() {
        for (day in 1..31) {
            val start = MonthStart(day)
            var d = date("2026-01-01")
            while (!d.isAfter(date("2029-12-31"))) {
                val m = start.monthOf(d)
                assertTrue("$day: $d isn't in $m", d in start.span(m))
                assertFalse("$day: $d is also in the month before", d in start.span(m.minusMonths(1)))
                assertFalse("$day: $d is also in the month after", d in start.span(m.plusMonths(1)))
                d = d.plusDays(1)
            }
            var m = month("2026-01")
            while (m.year < 2030) {
                assertEquals("$day: a gap or an overlap after $m", start.last(m).plusDays(1), start.first(m.plusMonths(1)))
                assertTrue("$day: $m has ${start.days(m)} days", start.days(m) in 28..31)
                assertEquals(start.days(m), start.span(m).days)
                // Named after the calendar month most of its days are in.
                val inName = generateSequence(start.first(m)) { it.plusDays(1) }.take(start.days(m)).count { YearMonth.from(it) == m }
                assertTrue("$day: only $inName of ${start.days(m)} days of $m are in it", inName * 2 >= start.days(m) - 1)
                m = m.plusMonths(1)
            }
        }
    }

    @Test fun `starting on the 1st, months are the calendar's`() {
        assertTrue(MonthStart.FIRST.isCalendar)
        for (m in listOf("2026-02", "2026-12", "2028-02").map(::month)) assertEquals(DateSpan.month(m), MonthStart.FIRST.span(m))
        assertEquals(month("2026-12"), MonthStart.FIRST.monthOf(date("2026-12-31")))
    }

    @Test fun `a salary on the 25th or the 5th`() {
        val late = MonthStart(25)
        assertFalse(late.isCalendar)
        assertEquals(DateSpan(date("2026-11-25"), date("2026-12-24")), late.span(month("2026-12")))
        assertEquals(month("2026-12"), late.monthOf(date("2026-12-24")))
        assertEquals(month("2027-01"), late.monthOf(date("2026-12-25")))
        val early = MonthStart(5)
        assertEquals(DateSpan(date("2026-12-05"), date("2027-01-04")), early.span(month("2026-12")))
        assertEquals(month("2026-11"), early.monthOf(date("2026-12-04")))
        assertEquals(month("2026-12"), early.monthOf(date("2027-01-04")))
    }

    @Test fun `the 31st in shorter months is their last day`() {
        val s = MonthStart(31)
        assertEquals(DateSpan(date("2027-01-31"), date("2027-02-27")), s.span(month("2027-02")))
        assertEquals(DateSpan(date("2027-02-28"), date("2027-03-30")), s.span(month("2027-03")))
        assertEquals(DateSpan(date("2027-04-30"), date("2027-05-30")), s.span(month("2027-05")))
        // A leap year.
        assertEquals(DateSpan(date("2028-01-31"), date("2028-02-28")), s.span(month("2028-02")))
        assertEquals(month("2028-03"), s.monthOf(date("2028-02-29")))
    }

    @Test fun `a year is its twelve months`() {
        assertEquals(DateSpan(date("2026-01-01"), date("2026-12-31")), MonthStart.FIRST.year(2026))
        assertEquals(DateSpan(date("2025-12-25"), date("2026-12-24")), MonthStart(25).year(2026))
        assertEquals(DateSpan(date("2026-01-05"), date("2027-01-04")), MonthStart(5).year(2026))
        assertEquals(2027, MonthStart(25).monthOf(date("2026-12-26")).year)
    }

    @Test fun `a stored day that makes no sense is the 1st`() {
        for (bad in listOf(null, 0, -1, 32)) assertEquals(MonthStart.FIRST, MonthStart.of(bad))
        assertEquals(MonthStart(25), MonthStart.of(25))
    }
}
