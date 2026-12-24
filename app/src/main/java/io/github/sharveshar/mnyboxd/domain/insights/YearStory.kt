// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.insights

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * A year looked back on: its twelve months, on whichever day the user's months start. Everything counts from [from], the first day with a record that year, so
 * someone who started in June isn't told they had 150 no-spend days before that.
 */
data class YearStory(
    val year: Int,
    val from: LocalDate,
    /** The last day counted: the year's last, or today while the year is running. */
    val to: LocalDate,
    /** The year's last day. */
    val end: LocalDate,
    val spentPaise: Long,
    val incomePaise: Long,
    val expenseCount: Int,
    /** Whole-percent change on the same days of the year before; null without a full year to compare. */
    val change: Int?,
    /** Net spending January to December. */
    val months: List<Long>,
    /** Largest first. */
    val categories: List<Pair<Long?, Long>>,
    val biggestPaise: Long,
    val biggestCategoryId: Long?,
    val biggestDay: LocalDate?,
    val busiestMonth: YearMonth?,
    /** The complete month with the least spending; null until there are two to choose from. */
    val quietestMonth: YearMonth?,
    val noSpendDays: Int,
    /** The most days in a row with nothing spent. */
    val longestStreak: Int,
) {
    val days: Int get() = (to.toEpochDay() - from.toEpochDay() + 1).toInt()
    val finished: Boolean get() = to == end
    val savedPaise: Long get() = incomePaise - spentPaise
    fun spentIn(m: YearMonth): Long = months[m.monthValue - 1]
}

object YearMath {
    fun range(year: Int, zone: ZoneId, start: MonthStart): TimeRange = TimeRange.span(start.year(year), zone)

    /** The story of [year] up to [today], or null with no spending in it. [records] should cover the year before too. */
    fun story(records: List<SpendRecord>, year: Int, today: LocalDate, zone: ZoneId, start: MonthStart): YearStory? {
        fun day(r: SpendRecord) = Instant.ofEpochMilli(r.occurredAt).atZone(zone).toLocalDate()
        val end = start.year(year).to
        val to = minOf(today, end)
        val dated = records.map { it to day(it) }
        val mine = dated.filter { (_, d) -> start.monthOf(d).year == year && !d.isAfter(to) }
        if (mine.none { it.first.type == TransactionType.EXPENSE }) return null
        val inYear = mine.map { it.first }
        val from = mine.minOf { it.second }
        val days = (to.toEpochDay() - from.toEpochDay() + 1).toInt()
        val daily = Insights.dailyNetSpend(inYear, from, days, zone)
        val months = Insights.monthlyTotals(inYear, (1..12).map { YearMonth.of(year, it) }, zone, start)
        val biggest = mine.filter { it.first.type == TransactionType.EXPENSE }.maxBy { it.first.amountPaise }

        // Only against a year that was recorded from its start.
        val before = dated.filter { (_, d) -> start.monthOf(d).year == year - 1 }
        val comparable = before.isNotEmpty() && start.monthOf(before.minOf { it.second }).monthValue == 1 && start.monthOf(from).monthValue == 1
        val sameDays = before.filter { (_, d) -> !d.isAfter(to.minusYears(1)) }.map { it.first }

        // Complete months: not the one that's running, nor the one recording started part-way through.
        val firstWhole = start.monthOf(from).let { if (from.isBefore(start.first(it).plusDays(3))) it else it.plusMonths(1) }
        val whole = months.filter { !it.month.isBefore(firstWhole) && !start.last(it.month).isAfter(to) }

        var streak = 0
        var longest = 0
        daily.forEach { v -> streak = if (v <= 0) streak + 1 else 0; longest = maxOf(longest, streak) }
        val spent = Insights.netSpend(inYear)
        return YearStory(
            year = year, from = from, to = to, end = end,
            spentPaise = spent,
            incomePaise = Insights.income(inYear),
            expenseCount = inYear.count { it.type == TransactionType.EXPENSE },
            change = if (comparable) Insights.percentChange(spent, Insights.netSpend(sameDays)) else null,
            months = months.map { it.spentPaise },
            categories = Insights.byCategory(inYear),
            biggestPaise = biggest.first.amountPaise,
            biggestCategoryId = biggest.first.categoryId,
            biggestDay = biggest.second,
            busiestMonth = months.filter { it.spentPaise > 0 }.maxByOrNull { it.spentPaise }?.month,
            quietestMonth = if (whole.size >= 2) whole.minBy { it.spentPaise }.month else null,
            noSpendDays = daily.count { it <= 0 },
            longestStreak = longest,
        )
    }
}
