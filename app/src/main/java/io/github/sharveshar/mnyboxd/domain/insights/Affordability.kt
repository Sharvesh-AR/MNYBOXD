// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.insights

/** The short answer to "Can I afford this?". */
enum class Afford { YES, CAREFUL, NO }

/** Why the answer isn't a plain yes. */
enum class AffordReason {
    /** It costs more than there is in bank accounts, cash and wallets. */
    NOT_ENOUGH,
    /** What's coming up would take the balance below zero within the forecast. */
    RUNS_OUT,
    /** The balance would fall under the user's own low mark within the forecast. */
    RUNS_LOW,
    OVER_BUDGET,
    OVER_CATEGORY,
    /** It would take money that's set aside for savings goals. */
    USES_SAVINGS,
}

/**
 * One thing the user is thinking of buying today for [pricePaise], paid from their own money, set
 * against what they've recorded. Nothing here is saved.
 */
data class Affordability(
    val pricePaise: Long,
    /** In bank accounts, cash and wallets now. */
    val cashPaise: Long,
    /** Saved towards goals that are still going; it's part of [cashPaise]. */
    val setAsidePaise: Long,
    val forecast: Forecast,
    val lowMarkPaise: Long,
    /** The overall budget and the chosen category's, where there is one. */
    val budget: SafeToSpend?,
    val category: SafeToSpend?,
) {
    val cashAfterPaise: Long get() = cashPaise - pricePaise
    val lowestAfterPaise: Long get() = forecast.lowestPaise - pricePaise
    val budgetAfter: SafeToSpend? get() = budget?.after()
    val categoryAfter: SafeToSpend? get() = category?.after()
    private fun SafeToSpend.after() = copy(spentPaise = Math.addExact(spentPaise, pricePaise))

    val reasons: List<AffordReason>
        get() = buildList {
            if (cashAfterPaise < 0) add(AffordReason.NOT_ENOUGH)
            else if (lowestAfterPaise < 0) add(AffordReason.RUNS_OUT)
            else if (lowestAfterPaise < lowMarkPaise) add(AffordReason.RUNS_LOW)
            if ((budgetAfter?.remainingPaise ?: 0) < 0) add(AffordReason.OVER_BUDGET)
            if ((categoryAfter?.remainingPaise ?: 0) < 0) add(AffordReason.OVER_CATEGORY)
            if (setAsidePaise > 0 && cashAfterPaise in 0 until setAsidePaise) add(AffordReason.USES_SAVINGS)
        }

    val answer: Afford
        get() = when {
            AffordReason.NOT_ENOUGH in reasons -> Afford.NO
            reasons.isNotEmpty() -> Afford.CAREFUL
            else -> Afford.YES
        }
}
