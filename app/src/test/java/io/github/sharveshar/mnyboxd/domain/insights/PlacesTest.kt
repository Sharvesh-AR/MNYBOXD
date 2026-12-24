// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.insights

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.core.time.DateSpan
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class PlacesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val december = YearMonth.of(2026, 12)
    private val today = LocalDate.of(2026, 12, 24)
    private val food = 1L
    private val groceries = 2L
    private var n = 0L

    private fun r(note: String, rupees: Long, day: LocalDate = today, category: Long? = food, type: TransactionType = TransactionType.EXPENSE, hour: Int = 12) =
        PlaceRecord(++n, type, rupees * 100, note, category, day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli())

    private fun report(vararg r: PlaceRecord, month: YearMonth = december, on: LocalDate = today, start: MonthStart = MonthStart.FIRST) = Places.report(Places.book(r.toList()), month, on, zone, start)
    private fun PlacesReport.told() = rows.map { Triple(it.place.name, it.spentPaise / 100, it.times) }

    @Test fun `the same note in any spelling is one place, named the way it's usually written`() {
        val got = report(r("swiggy", 100), r("Swiggy", 200), r(" Swiggy! ", 50), r("Swiggy", 10), r("Tea", 15))
        assertEquals(listOf(Triple("Swiggy", 360L, 4), Triple("Tea", 15L, 1)), got.told())
        assertEquals("Tea", report(r("tea", 15)).rows.single().place.name)
        assertEquals("numbers and filler don't make another place", 1, report(r("Uber 2", 100), r("paid for Uber", 90)).rows.size)
    }

    @Test fun `a longer note joins the shorter one it begins with, in the same category only`() {
        assertEquals(listOf(Triple("Swiggy", 550L, 3)), report(r("Swiggy", 100), r("Swiggy dinner", 200), r("Swiggy dinner with Asha", 250)).told())
        assertEquals(setOf("Tea", "Tea powder"), report(r("Tea", 15), r("Tea powder", 200, category = groceries)).rows.map { it.place.name }.toSet())
        assertEquals("no guess without a short note", 2, report(r("Office lunch", 100), r("Office party", 200)).rows.size)
        assertEquals("only whole words, from the start", 3, report(r("Bus", 10), r("Business lunch", 500), r("Late bus", 20)).rows.size)
    }

    @Test fun `spending without a note is counted, not hidden`() {
        val got = report(r("", 300), r("500", 200), r("Tea", 15))
        assertEquals(listOf("Tea"), got.rows.map { it.place.name })
        assertEquals(500_00L, got.unnotedPaise)
        assertEquals(2, got.unnotedTimes)
    }

    @Test fun `a refund takes away from its place without being a visit`() {
        val got = report(r("Amazon", 1_000), r("Amazon", 400, type = TransactionType.REFUND), r("Shoes", 900), r("Shoes", 900, type = TransactionType.REFUND))
        assertEquals("fully refunded places drop out", listOf(Triple("Amazon", 600L, 1)), got.told())
    }

    @Test fun `any run of days has its own places, with nothing to compare them with`() {
        val book = Places.book(listOf(
            r("Tea", 15, LocalDate.of(2026, 12, 9)), r("Tea", 20, LocalDate.of(2026, 12, 10), hour = 0), r("Swiggy", 300, LocalDate.of(2026, 12, 12), hour = 23),
            r("Swiggy", 900, LocalDate.of(2026, 12, 13), hour = 0), r("Shoes", 500, LocalDate.of(2026, 12, 11)), r("Shoes", 500, LocalDate.of(2026, 12, 12), type = TransactionType.REFUND),
        ))
        val got = Places.within(book, TimeRange.span(DateSpan(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 12)), zone))
        assertEquals(listOf(Triple("Swiggy", 300_00L, 1), Triple("Tea", 20_00L, 1)), got.map { Triple(it.place.name, it.spentPaise, it.times) })
        assertTrue(got.all { it.beforePaise == 0L })
    }

    @Test fun `a running month is compared with the same days, a finished one with the whole month`() {
        val rows = arrayOf(
            r("Swiggy", 900, LocalDate.of(2026, 12, 5)), r("Swiggy", 500, LocalDate.of(2026, 11, 24), hour = 23),
            r("Swiggy", 700, LocalDate.of(2026, 11, 25)), r("Swiggy", 50, LocalDate.of(2026, 10, 31)),
        )
        val now = report(*rows)
        assertTrue(now.sameDays)
        assertEquals(500_00L, now.rows.single().beforePaise)
        val later = report(*rows, on = LocalDate.of(2027, 1, 3))
        assertEquals(false, later.sameDays)
        assertEquals(1_200_00L, later.rows.single().beforePaise)
        // The 31st is past the end of November: all of it counts.
        assertEquals(1_200_00L, report(*rows, on = LocalDate.of(2026, 12, 31)).rows.single().beforePaise)
        assertEquals(listOf(0L, 0L, 0L, 50_00L, 1_200_00L, 900_00L), Places.monthly(now.rows.single().place, december, 6, zone, MonthStart.FIRST).map { it.second })
    }

    @Test fun `every rupee is in one place or without a note`() {
        val notes = listOf("Swiggy", "swiggy lunch", "Tea", "", "42", "चाय", "Tea stall", "Uber", "UBER home")
        val all = (0 until 200).map { r(notes[it % notes.size], it + 1L, category = if (it % 5 == 0) groceries else food) }
        val got = report(*all.toTypedArray())
        assertEquals(all.sumOf { it.amountPaise }, got.rows.sumOf { it.spentPaise } + got.unnotedPaise)
        assertEquals(200, got.rows.sumOf { it.times } + got.unnotedTimes)
        assertEquals(got.rows.size, got.rows.map { it.place.key }.toSet().size)
        assertNull(Places.book(all).find("nowhere"))
    }

    @Test fun `places in a month from salary to salary, against as many days of the one before`() {
        val salary = MonthStart(25)
        val rows = arrayOf(
            r("Swiggy", 100, LocalDate.of(2026, 10, 25), hour = 0), r("Swiggy", 40, LocalDate.of(2026, 11, 24), hour = 23),
            r("Swiggy", 300, LocalDate.of(2026, 11, 25), hour = 0), r("Swiggy", 200, LocalDate.of(2026, 12, 24), hour = 23), r("Swiggy", 900, LocalDate.of(2026, 12, 25), hour = 0),
        )
        // The last day of 30, against all 31 days of the month before but its last.
        val now = report(*rows, start = salary)
        assertEquals(Triple("Swiggy", 500L, 2), now.told().single())
        assertTrue(now.sameDays)
        assertEquals(100_00L, now.rows.single().beforePaise)
        val over = report(*rows, on = LocalDate.of(2026, 12, 25), start = salary)
        assertEquals(false, over.sameDays)
        assertEquals(140_00L, over.rows.single().beforePaise)
        assertEquals(listOf(140_00L, 500_00L), Places.monthly(now.rows.single().place, december, 2, zone, salary).map { it.second })
    }
}
