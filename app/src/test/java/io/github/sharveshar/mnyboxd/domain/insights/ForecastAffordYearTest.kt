// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.insights

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class ForecastAffordYearTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 23)
    private fun move(day: Long, paise: Long) = PlannedMove(today.plusDays(day), "x", paise, PlannedMove.Kind.REPEATING)

    @Test fun `a forecast adds what comes in and takes off what goes out, on its day`() {
        val f = ForecastMath.build(today, 10_000, listOf(move(5, -8_000), move(9, 50_000)), everydayPaise = 0)
        assertEquals(31, f.balances.size)
        assertEquals(10_000L, f.balances[4])
        assertEquals(2_000L, f.balances[5])
        assertEquals(52_000L, f.endPaise)
        assertEquals(2_000L to today.plusDays(5), f.lowestPaise to f.lowestDate)
        assertEquals(today.plusDays(5), f.firstBelow(5_000))
        assertNull(f.firstBelow(2_000))
        assertEquals(50_000L to 8_000L, f.inPaise to f.outPaise)
    }

    @Test fun `everyday spending starts tomorrow, and overdue or far-off moves are handled`() {
        val f = ForecastMath.build(today, 10_000, listOf(move(-3, -1_000), move(31, -9_999), move(30, 500)), everydayPaise = 100)
        assertEquals(9_000L, f.balances[0])
        assertEquals(8_900L, f.balances[1])
        assertEquals(9_000L - 3_000 + 500, f.endPaise)
        assertEquals(2, f.moves.size)
    }

    @Test fun `a missed date counts once, today, and the schedule carries on`() {
        val weekly = ForecastMath.dates(today.minusDays(16), today, today.plusDays(14)) { it.plusWeeks(1) }
        assertEquals(listOf(today, today.plusDays(5), today.plusDays(12)), weekly)
        assertEquals(listOf(today, today.plusDays(7)), ForecastMath.dates(today, today, today.plusDays(7)) { it.plusWeeks(1) })
    }

    @Test fun `a usual day is the middle one, so rent doesn't count, and needs two weeks`() {
        val days = List(29) { 300_00L } + 15_000_00L
        assertEquals(300_00L, ForecastMath.everyday(days, 30))
        assertNull(ForecastMath.everyday(days, 13))
    }

    @Test fun `home warns only when things get worse, never someone who keeps no balance`() {
        fun warn(start: Long, vararg m: PlannedMove) = ForecastMath.build(today, start, m.toList(), 0).warning(1_000)
        assertEquals(today.plusDays(4), warn(5_000, move(4, -4_500)))
        assertNull(warn(5_000, move(4, -4_000)))
        assertNull("Already under the mark", warn(800, move(4, -100)))
        assertEquals(today.plusDays(4), warn(800, move(4, -900)))
        assertNull(warn(0, move(4, -900)))
    }

    private fun budget(limit: Long, spent: Long) =
        SafeToSpend(null, BudgetPeriod.MONTHLY, false, limit, spent, BudgetWindows.of(BudgetPeriod.MONTHLY, today, MonthStart.FIRST), today)

    private fun check(price: Long, cash: Long = 100_000, aside: Long = 0, moves: List<PlannedMove> = emptyList(), mark: Long = 0, budget: SafeToSpend? = null, category: SafeToSpend? = null) =
        Affordability(price, cash, aside, ForecastMath.build(today, cash, moves, 0), mark, budget, category)

    @Test fun `affordable when money, budget and the month ahead all hold`() {
        val a = check(30_000, budget = budget(200_000, 80_000))
        assertEquals(Afford.YES, a.answer)
        assertEquals(90_000L, a.budgetAfter!!.remainingPaise)
        assertEquals(9, a.budgetAfter!!.daysLeft)
        assertEquals(10_000L, a.budgetAfter!!.dailyPaise)
    }

    @Test fun `more than there is means no, and the exact amount is fine`() {
        assertEquals(Afford.NO, check(100_001).answer)
        assertEquals(Afford.YES, check(100_000).answer)
    }

    @Test fun `each thing it would break is a reason to be careful`() {
        assertEquals(listOf(AffordReason.RUNS_OUT), check(30_000, moves = listOf(move(4, -80_000))).reasons)
        assertEquals(listOf(AffordReason.RUNS_LOW), check(30_000, moves = listOf(move(4, -60_000)), mark = 20_000).reasons)
        assertEquals(listOf(AffordReason.OVER_BUDGET, AffordReason.OVER_CATEGORY), check(30_000, budget = budget(50_000, 30_000), category = budget(20_000, 0)).reasons)
        assertEquals(listOf(AffordReason.USES_SAVINGS), check(30_000, aside = 80_000).reasons)
        assertEquals(Afford.CAREFUL, check(30_000, aside = 80_000).answer)
    }

    private fun rec(type: TransactionType, paise: Long, date: String, cat: Long? = 1) =
        SpendRecord(type, paise, cat, null, LocalDate.parse(date).atTime(12, 0).atZone(zone).toInstant().toEpochMilli())

    @Test fun `a year counts from its first record and compares only with a whole year`() {
        val r = listOf(
            rec(TransactionType.EXPENSE, 500, "2026-10-01"),
            rec(TransactionType.EXPENSE, 9_000, "2026-10-04", cat = 2),
            rec(TransactionType.REFUND, 1_000, "2026-10-04", cat = 2),
            rec(TransactionType.EXPENSE, 700, "2026-11-10"),
            rec(TransactionType.INCOME, 20_000, "2026-11-11"),
            rec(TransactionType.EXPENSE, 50, "2026-12-20"),
            rec(TransactionType.EXPENSE, 99_999, "2026-12-30"), // still to come
            rec(TransactionType.EXPENSE, 4_000, "2025-06-01"),
        )
        val y = YearMath.story(r, 2026, today, zone, MonthStart.FIRST)!!
        assertEquals(LocalDate.of(2026, 10, 1) to today, y.from to y.to)
        assertEquals(9_250L, y.spentPaise)
        assertEquals(10_750L, y.savedPaise)
        assertEquals(listOf<Pair<Long?, Long>>(2L to 8_000L, 1L to 1_250L), y.categories)
        assertEquals(9_000L to LocalDate.of(2026, 10, 4), y.biggestPaise to y.biggestDay)
        assertEquals(YearMonth.of(2026, 10), y.busiestMonth)
        assertEquals("December isn't over, so it can't be the quietest", YearMonth.of(2026, 11), y.quietestMonth)
        assertEquals(84 - 4, y.noSpendDays)
        assertEquals("11 Nov to 19 Dec", 39, y.longestStreak)
        assertNull(y.change)
        assertNull(YearMath.story(r, 2024, today, zone, MonthStart.FIRST))
    }

    @Test fun `a year is compared with the same days of the year before`() {
        val r = listOf(
            rec(TransactionType.EXPENSE, 1_000, "2025-01-05"), rec(TransactionType.EXPENSE, 5_000, "2025-12-28"),
            rec(TransactionType.EXPENSE, 1_500, "2026-01-05"),
        )
        assertEquals(50, YearMath.story(r, 2026, today, zone, MonthStart.FIRST)!!.change)
    }

    @Test fun `a year of salary months runs from salary to salary`() {
        val salary = MonthStart(25)
        val r = listOf(
            rec(TransactionType.EXPENSE, 400, "2024-12-26"), rec(TransactionType.EXPENSE, 100, "2025-12-24"),
            rec(TransactionType.EXPENSE, 1_000, "2025-12-25"), rec(TransactionType.EXPENSE, 200, "2026-06-10"), rec(TransactionType.EXPENSE, 50, "2026-12-24"),
            rec(TransactionType.EXPENSE, 7_000, "2026-12-25"),
        )
        val y = YearMath.story(r, 2026, LocalDate.parse("2026-12-24"), zone, salary)!!
        assertEquals(LocalDate.parse("2025-12-25") to LocalDate.parse("2026-12-24"), y.from to y.to)
        assertEquals("the 24th is its last day", true, y.finished)
        assertEquals(1_250L, y.spentPaise)
        assertEquals(1_000L, y.spentIn(YearMonth.of(2026, 1)))
        assertEquals(50L, y.spentIn(YearMonth.of(2026, 12)))
        assertEquals("against 500 the year before", 150, y.change)
        // A day later it's 2027 already.
        assertEquals(7_000L, YearMath.story(r, 2027, LocalDate.parse("2026-12-25"), zone, salary)!!.spentPaise)
        assertEquals(LocalDate.parse("2026-12-24").plusDays(1), LocalDate.ofInstant(java.time.Instant.ofEpochMilli(YearMath.range(2026, zone, salary).endMillis), zone))
    }
}
