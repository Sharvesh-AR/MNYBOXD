// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.widget

import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.domain.insights.BudgetWindows
import io.github.sharveshar.mnyboxd.domain.insights.Insights
import io.github.sharveshar.mnyboxd.domain.insights.SpendRecord
import io.github.sharveshar.mnyboxd.domain.insights.TimeRange
import io.github.sharveshar.mnyboxd.domain.insights.range
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Everything the home-screen widgets show, computed from the database with the app's own rules
 * (the same net-spend and income calculations as the dashboard). Widgets never store
 * their own copy of financial data: they render a fresh snapshot each time they update.
 */
data class WidgetSnapshot(
    val today: LocalDate,
    val spentMonthPaise: Long,
    val incomeMonthPaise: Long,
    val spentTodayPaise: Long,
    /** The overall budget's limit, or null if none is set. */
    val budgetPaise: Long?,
    /** Net spending for each of the last 7 days, oldest first, ending today. */
    val week: List<Long>,
    val hasAnyTransactions: Boolean,
    /** How often the overall budget starts over. */
    val budgetPeriod: BudgetPeriod = BudgetPeriod.MONTHLY,
    /** Net spending in the overall budget's current day, week or month (never below zero). */
    val budgetSpentPaise: Long = maxOf(0L, spentMonthPaise),
    /** The first few favourites, for the Favourites widget. */
    val favourites: List<WidgetFavourite> = emptyList(),
    /** App lock is on: a favourite opens Quick Add (and its lock) instead of adding straight away. */
    val locked: Boolean = false,
    /** The day the user's months start on. */
    val start: MonthStart = MonthStart.FIRST,
) {
    /** "Spent in December", or "Spent since 25 Nov" when months don't start on the 1st: there's no room for the name and the dates. */
    val spentLabel: String get() = start.monthOf(today).let { m -> if (start.isCalendar) "Spent in ${m.format(MONTH)}" else "Spent since ${start.first(m).format(DAY_MONTH)}" }
    val budgetRemainingPaise: Long? get() = budgetPaise?.let { it - budgetSpentPaise }
    val budgetFraction: Float? get() = budgetPaise?.takeIf { it > 0 }?.let { (budgetSpentPaise.toDouble() / it).toFloat().coerceAtLeast(0f) }
    val budgetPercent: Int? get() = budgetFraction?.let { (it * 100).toInt() }
    val weekTotalPaise: Long get() = week.sum()
    val weekDays: List<LocalDate> get() = (6 downTo 0).map { today.minusDays(it.toLong()) }

    /** Index into [week] of the biggest spending day, or null when nothing was spent. */
    val highestDayIndex: Int? get() = week.indices.maxByOrNull { week[it] }?.takeIf { week[it] > 0 }

    fun dayLabel(index: Int): String = weekDays[index].format(DAY)

    companion object {
        private val MONTH = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)
        private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        private val DAY = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)

        /** Pure assembly from query results; [build] is what tests exercise. */
        fun build(
            today: LocalDate,
            zone: ZoneId,
            records: List<SpendRecord>,
            overallBudgetPaise: Long?,
            hasAnyTransactions: Boolean,
            start: MonthStart,
            budgetPeriod: BudgetPeriod = BudgetPeriod.MONTHLY,
        ): WidgetSnapshot {
            val month = start.range(start.monthOf(today), zone)
            val monthRecords = records.filter { it.occurredAt in month }
            val todayRange = TimeRange.day(today, zone)
            // The overall budget runs over today, this week or this month.
            val budgetRange = BudgetWindows.of(budgetPeriod, today, start).range(zone)
            return WidgetSnapshot(
                today = today,
                spentMonthPaise = Insights.netSpend(monthRecords),
                incomeMonthPaise = Insights.income(monthRecords),
                spentTodayPaise = Insights.netSpend(records.filter { it.occurredAt in todayRange }),
                budgetPaise = overallBudgetPaise,
                week = Insights.dailyNetSpend(records, today.minusDays(6), 7, zone),
                hasAnyTransactions = hasAnyTransactions,
                start = start,
                budgetPeriod = budgetPeriod,
                budgetSpentPaise = maxOf(0L, Insights.netSpend(records.filter { it.occurredAt in budgetRange })),
            )
        }

        /** Reads what the widgets need. Call only when the database is open. */
        suspend fun load(repos: Repositories, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): WidgetSnapshot {
            val start = repos.monthStart.first()
            val month = start.range(start.monthOf(today), zone)
            val weekStart = TimeRange.day(today.minusDays(6), zone)
            val from = minOf(month.startMillis, weekStart.startMillis)
            val to = maxOf(month.endMillis, TimeRange.day(today, zone).endMillis)
            // This week's Monday is never before today minus six days, so a weekly budget is covered too.
            val records = repos.transactions.observeSpendRecords(TimeRange(from, to)).first()
            val budget = repos.budgets.book().overall(start.monthOf(today))
            val count = repos.transactions.observeCount().first()
            val favourites = repos.favourites.observeUsable().first().take(WidgetFavourite.MAX).map { WidgetFavourite(it.id, it.name, it.amountPaise, it.type == io.github.sharveshar.mnyboxd.domain.model.TransactionType.INCOME) }
            return build(today, zone, records, budget?.amountPaise, count > 0, start, budget?.period ?: BudgetPeriod.MONTHLY).copy(favourites = favourites)
        }
    }
}

/** A favourite as the widget shows it. */
data class WidgetFavourite(val id: Long, val name: String, val amountPaise: Long, val income: Boolean = false) {
    companion object { const val MAX = 4 }
}
