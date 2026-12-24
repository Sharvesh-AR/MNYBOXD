// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.budgets

import androidx.compose.runtime.Immutable
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.data.repo.BudgetBook
import io.github.sharveshar.mnyboxd.domain.insights.BudgetWindows
import io.github.sharveshar.mnyboxd.domain.insights.SafeToSpend
import io.github.sharveshar.mnyboxd.domain.insights.SafeToSpendMath
import io.github.sharveshar.mnyboxd.domain.insights.SpendRecord
import io.github.sharveshar.mnyboxd.domain.insights.TimeRange
import java.time.LocalDate
import java.time.ZoneId

/**
 * Safe to spend today: from the overall budget, and for each category budget on its own. Null
 * [overall] means there's no overall budget, so there isn't enough to work a figure out from.
 * Category budgets are parts of the overall spending, so they're shown beside it, never taken off it.
 */
@Immutable
data class SafeToSpendReport(val overall: SafeToSpend? = null, val categories: List<Pair<Long, SafeToSpend>> = emptyList())

/** The budgets that apply this month, each seen in the day, week or month that contains [today]. */
fun BudgetBook.safeToSpend(records: List<SpendRecord>, today: LocalDate, zone: ZoneId, start: MonthStart): SafeToSpendReport {
    val budgets = forMonth(start.monthOf(today))
    fun of(b: io.github.sharveshar.mnyboxd.data.repo.MonthBudget) =
        SafeToSpendMath.of(b.categoryId, b.period, b.amountPaise, b.custom, records, today, zone, start)
    return SafeToSpendReport(
        overall = budgets.firstOrNull { it.categoryId == null }?.let(::of),
        categories = budgets.filter { it.categoryId != null }.map { it.categoryId!! to of(it) },
    )
}

/** The spending records to load for [safeToSpend] on [today]: the week either side of the month covers every window. */
fun safeToSpendRange(today: LocalDate, zone: ZoneId, start: MonthStart): TimeRange = BudgetWindows.around(start.monthOf(today), start).range(zone)
