// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.recurring

import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class RepeatMathTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun `months keep their day, and a short month uses its last day`() {
        assertEquals(d("2027-02-28"), RepeatMath.next(d("2027-01-31"), RepeatEvery.MONTHLY, 1, 31))
        assertEquals(d("2027-03-31"), RepeatMath.next(d("2027-02-28"), RepeatEvery.MONTHLY, 1, 31))
        assertEquals(d("2028-02-29"), RepeatMath.next(d("2028-01-31"), RepeatEvery.MONTHLY, 1, 31))
        assertEquals(d("2027-04-30"), RepeatMath.next(d("2027-01-30"), RepeatEvery.MONTHLY, 3, 30))
        assertEquals(d("2029-02-28"), RepeatMath.next(d("2028-02-29"), RepeatEvery.YEARLY, 1, 29))
    }

    @Test fun `days and weeks`() {
        assertEquals(d("2027-01-02"), RepeatMath.next(d("2027-01-01"), RepeatEvery.DAILY, 1, 1))
        assertEquals(d("2027-01-15"), RepeatMath.next(d("2027-01-01"), RepeatEvery.WEEKLY, 2, 1))
    }

    @Test fun `missed dates are caught up to today, within the end`() {
        val (dates, next) = RepeatMath.dueDates(d("2026-10-01"), d("2026-12-22"), RepeatEvery.MONTHLY, 1, 1, null)
        assertEquals(listOf(d("2026-10-01"), d("2026-11-01"), d("2026-12-01")), dates)
        assertEquals(d("2027-01-01"), next)
        val (ended, after) = RepeatMath.dueDates(d("2026-10-01"), d("2026-12-22"), RepeatEvery.MONTHLY, 1, 1, d("2026-11-15"))
        assertEquals(2, ended.size)
        assertNull("past its end", after)
    }

    @Test fun `catching up stops at a limit`() {
        val (dates, next) = RepeatMath.dueDates(d("2026-01-01"), d("2026-12-31"), RepeatEvery.DAILY, 1, 1, null)
        assertEquals(RepeatMath.MAX_CATCH_UP, dates.size)
        assertEquals(d("2027-01-01"), next)
    }

    @Test fun `words`() {
        assertEquals("Every month on the 1st", RepeatMath.describe(RepeatEvery.MONTHLY, 1, d("2027-01-01")))
        assertEquals("Every 2 weeks on Friday", RepeatMath.describe(RepeatEvery.WEEKLY, 2, d("2027-01-01")))
        assertEquals("Every day", RepeatMath.describe(RepeatEvery.DAILY, 1, d("2027-01-01")))
        assertEquals("Every year on 23 Mar", RepeatMath.describe(RepeatEvery.YEARLY, 1, d("2027-03-23")))
        assertEquals("11th", RepeatMath.ordinal(11))
        assertEquals("22nd", RepeatMath.ordinal(22))
    }
}
