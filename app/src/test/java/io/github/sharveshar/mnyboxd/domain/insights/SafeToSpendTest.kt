// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.insights

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod.DAILY
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod.MONTHLY
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod.WEEKLY
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.domain.model.TransactionType.EXPENSE
import io.github.sharveshar.mnyboxd.domain.model.TransactionType.INCOME
import io.github.sharveshar.mnyboxd.domain.model.TransactionType.REFUND
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SafeToSpendTest {
    private val zone = ZoneId.of("Asia/Kolkata")

    private fun at(date: LocalDate, hour: Int = 12) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun rec(type: TransactionType, paise: Long, date: LocalDate, category: Long? = 1) = SpendRecord(type, paise, category, null, at(date))

    private fun safe(limit: Long, records: List<SpendRecord>, today: LocalDate, period: BudgetPeriod = MONTHLY, category: Long? = null, start: MonthStart = MonthStart.FIRST) =
        SafeToSpendMath.of(category, period, limit, false, records, today, zone, start)

    @Test fun `the worked example - 30,000 budget, 12,000 spent, 12 days left is 1,500 a day`() {
        // 19 November: 19th to 30th is 12 days, today included.
        val today = LocalDate.of(2026, 11, 19)
        val s = safe(30_000_00, listOf(rec(EXPENSE, 7_000_00, LocalDate.of(2026, 11, 3)), rec(EXPENSE, 5_000_00, today)), today)
        assertEquals(12_000_00, s.spentPaise)
        assertEquals(18_000_00, s.remainingPaise)
        assertEquals(12, s.daysLeft)
        assertEquals(1_500_00, s.dailyPaise)
        assertFalse(s.roundedDown)
        assertFalse(s.lastDay)
    }

    @Test fun `only expenses count - income is ignored and refunds take back what they refund`() {
        val today = LocalDate.of(2026, 11, 19)
        val records = listOf(
            rec(EXPENSE, 10_000_00, today.minusDays(2)),
            rec(INCOME, 50_000_00, today.minusDays(1), category = 15),
            rec(REFUND, 2_000_00, today),
            // Transfers never reach spending records, but even if one did it isn't spending.
            rec(TransactionType.TRANSFER, 9_000_00, today, category = null),
        )
        val s = safe(30_000_00, records, today)
        assertEquals(8_000_00, s.spentPaise)
        assertEquals(22_000_00, s.remainingPaise)
    }

    @Test fun `spending outside the period is left out, so nothing is counted twice`() {
        val today = LocalDate.of(2026, 11, 1)
        val records = listOf(rec(EXPENSE, 4_000_00, LocalDate.of(2026, 10, 31), category = 1), rec(EXPENSE, 1_000_00, today))
        val s = safe(30_000_00, records, today)
        assertEquals(1_000_00, s.spentPaise)
        assertEquals(30, s.daysLeft)
        assertEquals(29_000_00 / 30 / 100 * 100, s.dailyPaise)
    }

    @Test fun `used up and overspent budgets suggest nothing, never a negative amount`() {
        val today = LocalDate.of(2026, 11, 10)
        val exact = safe(10_000_00, listOf(rec(EXPENSE, 10_000_00, today)), today)
        assertEquals(0, exact.remainingPaise)
        assertEquals(0, exact.dailyPaise)
        val over = safe(10_000_00, listOf(rec(EXPENSE, 12_500_00, today)), today)
        assertEquals(-2_500_00, over.remainingPaise)
        assertEquals(0, over.dailyPaise)
        assertEquals(100, over.status.fraction.let { (it * 100).toInt() })
        // More refunded than spent doesn't create extra room.
        val refunds = safe(10_000_00, listOf(rec(REFUND, 500_00, today)), today)
        assertEquals(0, refunds.spentPaise)
        assertEquals(10_000_00, refunds.remainingPaise)
    }

    @Test fun `the last day of the period has the whole remainder`() {
        val last = LocalDate.of(2026, 11, 30)
        val s = safe(30_000_00, listOf(rec(EXPENSE, 29_000_00, last.minusDays(5))), last)
        assertEquals(1, s.daysLeft)
        assertTrue(s.lastDay)
        assertEquals(1_000_00, s.dailyPaise)
    }

    @Test fun `months of every length`() {
        fun daysLeftOnFirst(date: LocalDate) = safe(31_000_00, emptyList(), date).daysLeft
        assertEquals(31, daysLeftOnFirst(LocalDate.of(2026, 12, 1)))
        assertEquals(30, daysLeftOnFirst(LocalDate.of(2026, 11, 1)))
        assertEquals(28, daysLeftOnFirst(LocalDate.of(2027, 2, 1)))
        assertEquals(29, daysLeftOnFirst(LocalDate.of(2028, 2, 1)))
        // 28 February: the last day in 2027, one of two in a leap year.
        assertEquals(1, safe(1_000_00, emptyList(), LocalDate.of(2027, 2, 28)).daysLeft)
        assertEquals(2, safe(1_000_00, emptyList(), LocalDate.of(2028, 2, 28)).daysLeft)
        // ₹28,000 over February 2027's 28 days is exactly ₹1,000 a day.
        assertEquals(1_000_00, safe(28_000_00, emptyList(), LocalDate.of(2027, 2, 1)).dailyPaise)
    }

    @Test fun `weekly and daily budgets use their own period`() {
        // Thursday 26 November 2026: Monday 23 to Sunday 29, so 4 days left.
        val thu = LocalDate.of(2026, 11, 26)
        val records = listOf(rec(EXPENSE, 900_00, LocalDate.of(2026, 11, 22)), rec(EXPENSE, 1_000_00, LocalDate.of(2026, 11, 23)), rec(EXPENSE, 200_00, thu))
        val week = safe(5_000_00, records, thu, WEEKLY)
        assertEquals(1_200_00, week.spentPaise) // Sunday the 22nd belongs to last week.
        assertEquals(4, week.daysLeft)
        assertEquals(950_00, week.dailyPaise)
        assertEquals(1, safe(5_000_00, records, LocalDate.of(2026, 11, 29), WEEKLY).daysLeft)
        // A week that crosses into the next month runs to its Sunday.
        assertEquals(LocalDate.of(2026, 12, 6), safe(5_000_00, emptyList(), LocalDate.of(2026, 11, 30), WEEKLY).lastDate)

        val day = safe(500_00, records, thu, DAILY)
        assertEquals(200_00, day.spentPaise)
        assertEquals(1, day.daysLeft)
        assertEquals(300_00, day.dailyPaise)
    }

    @Test fun `a category budget counts only its own spending`() {
        val today = LocalDate.of(2026, 11, 21)
        val records = listOf(rec(EXPENSE, 2_000_00, today, category = 1), rec(EXPENSE, 5_000_00, today, category = 2))
        val food = safe(6_000_00, records, today, category = 1)
        assertEquals(2_000_00, food.spentPaise)
        assertEquals(10, food.daysLeft)
        assertEquals(400_00, food.dailyPaise)
        assertEquals(7_000_00, safe(30_000_00, records, today).spentPaise)
    }

    @Test fun `the daily figure is rounded down to the rupee`() {
        val today = LocalDate.of(2026, 11, 28) // 3 days left
        val s = safe(1_000_00, emptyList(), today)
        assertEquals(333_00, s.dailyPaise)
        assertTrue(s.roundedDown)
        assertTrue(s.dailyPaise * s.daysLeft <= s.remainingPaise)
        // Under a rupee a day is ₹0, not a fraction.
        assertEquals(0, safe(2_50, emptyList(), today).dailyPaise)
    }

    @Test fun `moving to a new day spreads what's left over fewer days, and a new month starts over`() {
        val records = listOf(rec(EXPENSE, 12_000_00, LocalDate.of(2026, 11, 5)))
        val d19 = safe(30_000_00, records, LocalDate.of(2026, 11, 19))
        val d25 = safe(30_000_00, records, LocalDate.of(2026, 11, 25))
        assertEquals(1_500_00, d19.dailyPaise)
        assertEquals(6, d25.daysLeft)
        assertEquals(3_000_00, d25.dailyPaise)
        val dec1 = safe(30_000_00, records, LocalDate.of(2026, 12, 1))
        assertEquals(0, dec1.spentPaise)
        assertEquals(31, dec1.daysLeft)
    }

    @Test fun `days are local - a late-night expense belongs to the local day`() {
        // 23:30 IST on 30 November is still November in India, though it's 18:00 UTC.
        val late = SpendRecord(EXPENSE, 1_000_00, 1, null, LocalDate.of(2026, 11, 30).atTime(23, 30).atZone(zone).toInstant().toEpochMilli())
        assertEquals(1_000_00, safe(5_000_00, listOf(late), LocalDate.of(2026, 11, 30)).spentPaise)
        assertEquals(0, safe(5_000_00, listOf(late), LocalDate.of(2026, 12, 1)).spentPaise)
    }

    @Test fun `a budget from salary to salary is spread over the days to the next salary`() {
        val today = LocalDate.of(2026, 12, 15)
        val records = listOf(rec(EXPENSE, 5_000_00, LocalDate.of(2026, 11, 24)), rec(EXPENSE, 10_000_00, LocalDate.of(2026, 11, 25)))
        val s = safe(30_000_00, records, today, start = MonthStart(25))
        assertEquals(10_000_00, s.spentPaise)
        assertEquals("15 to 24 December", 10, s.daysLeft)
        assertEquals(2_000_00, s.dailyPaise)
        assertTrue(safe(30_000_00, records, LocalDate.of(2026, 12, 24), start = MonthStart(25)).lastDay)
    }
}
