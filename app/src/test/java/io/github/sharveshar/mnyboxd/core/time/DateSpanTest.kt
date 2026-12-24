// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.core.time

import io.github.sharveshar.mnyboxd.ui.common.Formats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class DateSpanTest {
    private fun d(text: String) = LocalDate.parse(text)
    private fun span(a: String, b: String) = DateSpan.of(d(a), d(b))
    private fun label(a: String, b: String) = Formats.span(span(a, b), d("2026-12-24"), MonthStart.FIRST)

    @Test fun `both ends count`() {
        assertEquals(1, span("2026-12-24", "2026-12-24").days)
        assertEquals(24, span("2026-12-01", "2026-12-24").days)
        assertEquals(366, span("2028-01-01", "2028-12-31").days)
        val week = span("2026-12-14", "2026-12-20")
        assertTrue(d("2026-12-14") in week && d("2026-12-20") in week)
        assertFalse(d("2026-12-13") in week || d("2026-12-21") in week)
    }

    @Test fun `picked the wrong way round, the ends swap`() {
        assertEquals(DateSpan(d("2026-12-01"), d("2026-12-24")), span("2026-12-24", "2026-12-01"))
    }

    @Test fun `a month runs from its first day to its last`() {
        assertEquals(span("2028-02-01", "2028-02-29"), DateSpan.month(YearMonth.of(2028, 2)))
    }

    @Test fun `it survives being kept as text, and junk is no span`() {
        val s = span("2025-12-28", "2026-01-03")
        assertEquals(s, DateSpan.parse(s.encode()))
        listOf(null, "", "ALL", "THIS_MONTH", "2026-12-01", "2026-12-01..", "..2026-12-01", "2026-12-01..soon", "2026-02-30..2026-03-01", "2026-12-01..2026-12-02..2026-12-03")
            .forEach { assertNull("$it", DateSpan.parse(it)) }
        // Written the wrong way round, it still reads as the days it covers.
        assertEquals(s, DateSpan.parse("2026-01-03..2025-12-28"))
    }

    @Test fun `it reads the way people say it`() {
        assertEquals("24 Dec", label("2026-12-24", "2026-12-24"))
        assertEquals("1–24 Dec", label("2026-12-01", "2026-12-24"))
        assertEquals("28 Nov – 3 Dec", label("2026-11-28", "2026-12-03"))
        assertEquals("28 Dec 2025 – 3 Jan 2026", label("2025-12-28", "2026-01-03"))
        assertEquals("December 2026", label("2026-12-01", "2026-12-31"))
        assertEquals("February 2028", label("2028-02-01", "2028-02-29"))
        // Another year is always named.
        assertEquals("24 Dec 2025", label("2025-12-24", "2025-12-24"))
        assertEquals("1–24 Dec 2025", label("2025-12-01", "2025-12-24"))
        assertEquals("28 Nov – 3 Dec 2025", label("2025-11-28", "2025-12-03"))
    }
}
