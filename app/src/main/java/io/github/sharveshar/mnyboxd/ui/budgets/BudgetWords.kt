// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.budgets

import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.domain.insights.BudgetLevel
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import io.github.sharveshar.mnyboxd.domain.recurring.RepeatMath

/** How budgets talk about their period, in one place so every screen says it the same way. */
object BudgetWords {
    /** "Daily budget", "Weekly budget", "Monthly budget". */
    fun title(period: BudgetPeriod) = "${period.label} budget"

    /** "today", "this week", "this month". */
    fun now(period: BudgetPeriod) = when (period) {
        BudgetPeriod.DAILY -> "today"
        BudgetPeriod.WEEKLY -> "this week"
        BudgetPeriod.MONTHLY -> "this month"
    }

    /** " today" or " this week" after an amount; nothing for a monthly budget, whose month is on screen. */
    fun nowSuffix(period: BudgetPeriod) = if (period == BudgetPeriod.MONTHLY) "" else " ${now(period)}"

    /** "Monthly budget", "Food & Dining budget" or "Daily Food & Dining budget"; [category] null is the overall one. */
    fun name(category: String?, period: BudgetPeriod) = when {
        category == null -> title(period)
        period == BudgetPeriod.MONTHLY -> "$category budget"
        else -> "${period.label} $category budget"
    }

    /** "Food & Dining budget is 85% used" or "Weekly budget is used up (104%)". */
    fun reached(category: String?, period: BudgetPeriod, level: BudgetLevel, percentUsed: Int) =
        name(category, period) + if (level == BudgetLevel.EXCEEDED) " is used up ($percentUsed%)" else " is $percentUsed% used"

    /** "₹450 left this week", "Nothing left today" or "Over by ₹40 this month". */
    fun left(period: BudgetPeriod, remainingPaise: Long) = when {
        remainingPaise < 0 -> "Over by ${Money.format(-remainingPaise)} ${now(period)}"
        remainingPaise == 0L -> "Nothing left ${now(period)}"
        else -> "${Money.format(remainingPaise)} left ${now(period)}"
    }

    /** "Every day", "Every week", "Every month". */
    fun every(period: BudgetPeriod) = "Every ${period.unit}"

    /** "₹500 a day". */
    fun perPeriod(paise: Long, period: BudgetPeriod) = "${Money.format(paise)} a ${period.unit}"

    /** "₹500 a day" or, for a monthly budget, just "₹500"; [compact] gives "₹1.2K a week". */
    fun amount(paise: Long, period: BudgetPeriod, compact: Boolean = false): String {
        val text = if (compact) Money.formatCompact(paise) else Money.format(paise)
        return if (period == BudgetPeriod.MONTHLY) text else "$text a ${period.unit}"
    }

    /** "1 day", "18 days", "1 week". */
    fun count(n: Int, period: BudgetPeriod) = "$n ${period.unit}" + if (n == 1) "" else "s"

    /** What the editor says about when the budget starts over. */
    fun rhythm(period: BudgetPeriod, start: MonthStart) = when (period) {
        BudgetPeriod.DAILY -> "Starts over every day at midnight."
        BudgetPeriod.WEEKLY -> "Runs Monday to Sunday and starts over every Monday."
        BudgetPeriod.MONTHLY -> "Starts over on the ${RepeatMath.ordinal(start.day)} of every month" + if (start.day > 28) ", or its last day." else "."
    }
}
