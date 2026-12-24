// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.insights

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import java.time.LocalDate
import java.time.ZoneId

/**
 * How much can be spent each day for the rest of a budget's period without going over it.
 *
 *     remaining = limit − spent
 *     per day   = remaining ÷ days left (today included), rounded down to the rupee
 *
 * [spentPaise] is the budget's own measure of spending: expenses in the period less refunds of
 * them, never below zero (see [BudgetMath.status]). Income and transfers aren't spending and are
 * never counted; each expense is counted once. Account balances play no part: not all of the
 * money in them is for spending.
 */
data class SafeToSpend(
    /** Null for the overall budget. */
    val categoryId: Long?,
    val period: BudgetPeriod,
    /** A limit set for this month only, rather than the recurring one. */
    val custom: Boolean,
    val limitPaise: Long,
    val spentPaise: Long,
    /** The day, week or month the budget covers now. */
    val window: BudgetWindow,
    val today: LocalDate,
) {
    val status: BudgetStatus get() = BudgetMath.status(limitPaise, spentPaise)

    /** Can be negative when the budget is overspent. */
    val remainingPaise: Long get() = limitPaise - status.spentPaise

    /** Days from today to the period's last day, both included: 1 on the last day. */
    val daysLeft: Int get() = (window.end.toEpochDay() - today.toEpochDay()).toInt().coerceIn(1, window.days)

    val lastDay: Boolean get() = daysLeft == 1

    /** Nothing when the budget is used up or overspent; otherwise whole rupees, rounded down so it never runs over. */
    val dailyPaise: Long get() = if (remainingPaise <= 0) 0 else remainingPaise / daysLeft / 100 * 100

    /** The per-day figure is a little under the exact share (paise and odd amounts are dropped). */
    val roundedDown: Boolean get() = remainingPaise > 0 && dailyPaise * daysLeft != remainingPaise

    /** The last day of the period. */
    val lastDate: LocalDate get() = window.end.minusDays(1)
}

object SafeToSpendMath {
    /**
     * Safe to spend for one budget ([categoryId] null = overall), in the [period] window that
     * contains [today]. [records] must cover that window; anything outside it is ignored, as are
     * other categories' records for a category budget.
     */
    fun of(
        categoryId: Long?,
        period: BudgetPeriod,
        limitPaise: Long,
        custom: Boolean,
        records: Iterable<SpendRecord>,
        today: LocalDate,
        zone: ZoneId,
        start: MonthStart,
    ): SafeToSpend {
        val window = BudgetWindows.of(period, today, start)
        val range = window.range(zone)
        val spent = Insights.netSpend(records.filter { it.occurredAt in range && (categoryId == null || it.categoryId == categoryId) })
        return SafeToSpend(categoryId, period, custom, limitPaise, maxOf(0L, spent), window, today)
    }
}
