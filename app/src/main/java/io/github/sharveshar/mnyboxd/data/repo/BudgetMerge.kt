// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.BudgetEntity
import io.github.sharveshar.mnyboxd.data.db.BudgetOverrideEntity
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import java.time.YearMonth

/**
 * What becomes of two categories' limits when one is merged into the other. Limits with the same
 * rhythm are added up; otherwise the one that stays keeps its own, and a limit only the one that
 * goes had is dropped, as ₹2,000 for Snacks says nothing about all of Food.
 */
data class BudgetMerge(
    val outcome: Outcome,
    /** The usual limit of the one that stays, as it will be; null if it has none. */
    val usual: BudgetEntity?,
    /** Limits for one month alone to write for the one that stays; an id of 0 means a new row. */
    val months: List<BudgetOverrideEntity>,
) {
    /** What happens to the usual limits. [NONE]: the one that goes had none. */
    enum class Outcome { NONE, ADDED_UP, KEEPS_OWN, REMOVED }

    companion object {
        fun plan(from: Long, into: Long, book: BudgetBook): BudgetMerge {
            val goes = book.usual.firstOrNull { it.categoryId == from }
            val stays = book.usual.firstOrNull { it.categoryId == into }
            val sum = if (goes != null && stays != null && goes.period == stays.period) add(goes.amountPaise, stays.amountPaise) else null
            val outcome = when {
                goes == null -> Outcome.NONE
                stays == null -> Outcome.REMOVED
                sum != null -> Outcome.ADDED_UP
                else -> Outcome.KEEPS_OWN
            }
            val months = book.overrides.filter { it.categoryId == from || it.categoryId == into }.map { it.month }.distinct().sorted().mapNotNull { month ->
                val limits = book.forMonth(YearMonth.parse(month)).associateBy { it.categoryId }
                val a = limits[from]?.takeIf { it.period == BudgetPeriod.MONTHLY } ?: return@mapNotNull null
                val b = limits[into]?.takeIf { it.period == BudgetPeriod.MONTHLY } ?: return@mapNotNull null
                val total = add(a.amountPaise, b.amountPaise) ?: return@mapNotNull null
                val row = book.overrides.firstOrNull { it.month == month && it.categoryId == into }
                row?.copy(amountPaise = total) ?: BudgetOverrideEntity(month = month, categoryId = into, amountPaise = total, updatedAt = 0)
            }
            return BudgetMerge(outcome, if (sum != null) stays!!.copy(amountPaise = sum) else stays, months)
        }

        private fun add(a: Long, b: Long): Long? = (a + b).takeIf(Money::isValidAmount)
    }
}
