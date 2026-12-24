// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import io.github.sharveshar.mnyboxd.data.db.BudgetEntity
import io.github.sharveshar.mnyboxd.data.db.BudgetOverrideEntity
import io.github.sharveshar.mnyboxd.data.repo.BudgetBook
import io.github.sharveshar.mnyboxd.data.repo.BudgetMerge
import io.github.sharveshar.mnyboxd.data.repo.BudgetMerge.Outcome
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What becomes of two categories' limits when one is merged into the other. */
class BudgetMergeTest {
    private val snacks = 1L
    private val food = 2L

    private fun usual(category: Long, rupees: Long, period: BudgetPeriod = BudgetPeriod.MONTHLY) = BudgetEntity(category * 10, category, rupees * 100, 0, period)
    private fun only(month: String, category: Long, rupees: Long) = BudgetOverrideEntity(category * 100 + month.takeLast(2).toLong(), month, category, rupees * 100, 0)
    private fun plan(vararg usual: BudgetEntity, months: List<BudgetOverrideEntity> = emptyList()) = BudgetMerge.plan(snacks, food, BudgetBook(usual.toList(), months))
    private fun BudgetMerge.month(m: String) = months.singleOrNull { it.month == m }?.let { it.id to it.amountPaise / 100 }

    @Test fun `limits with the same rhythm are added up`() {
        val p = plan(usual(snacks, 2_000), usual(food, 8_000))
        assertEquals(Outcome.ADDED_UP, p.outcome)
        assertEquals(usual(food, 10_000), p.usual)
        assertEquals(Outcome.ADDED_UP, plan(usual(snacks, 50, BudgetPeriod.DAILY), usual(food, 300, BudgetPeriod.DAILY)).outcome)
    }

    @Test fun `the one that stays keeps its own when the rhythms differ`() {
        val p = plan(usual(snacks, 500, BudgetPeriod.WEEKLY), usual(food, 8_000))
        assertEquals(Outcome.KEEPS_OWN, p.outcome)
        assertEquals(usual(food, 8_000), p.usual)
    }

    @Test fun `a limit only the one that goes had is removed`() {
        val p = plan(usual(snacks, 2_000))
        assertEquals(Outcome.REMOVED, p.outcome)
        assertNull(p.usual)
    }

    @Test fun `nothing to say when the one that goes had no limit`() {
        assertEquals(Outcome.NONE, plan(usual(food, 8_000)).outcome)
        assertEquals(usual(food, 8_000), plan(usual(food, 8_000)).usual)
        assertEquals(Outcome.NONE, plan().outcome)
    }

    @Test fun `a sum too large to be a limit leaves the one that stays as it was`() {
        val most = usual(food, 99_99_99_999)
        val p = plan(usual(snacks, 2_000), most)
        assertEquals(Outcome.KEEPS_OWN, p.outcome)
        assertEquals(most, p.usual)
    }

    @Test fun `limits for one month alone follow month by month`() {
        // Both have one: added up in the row that's there, as there can only be one per month.
        assertEquals(210L to 7_000L, plan(months = listOf(only("2026-10", snacks, 3_000), only("2026-10", food, 4_000))).month("2026-10"))
        // Only the one that goes: on top of what the other usually has.
        assertEquals(0L to 11_000L, plan(usual(food, 8_000), months = listOf(only("2026-10", snacks, 3_000))).month("2026-10"))
        // Only the one that stays: plus what the other usually had.
        assertEquals(210L to 7_000L, plan(usual(snacks, 2_000), usual(food, 8_000), months = listOf(only("2026-10", food, 5_000))).month("2026-10"))
        // The one that stays has no limit that month: none is made up for it.
        assertNull(plan(months = listOf(only("2026-10", snacks, 3_000))).month("2026-10"))
        // A weekly limit and a month's amount can't be added.
        assertNull(plan(usual(food, 900, BudgetPeriod.WEEKLY), months = listOf(only("2026-10", snacks, 3_000))).month("2026-10"))
        assertNull(plan(usual(snacks, 500, BudgetPeriod.WEEKLY), months = listOf(only("2026-10", food, 5_000))).month("2026-10"))
    }

    @Test fun `other categories and the overall budget are left out`() {
        val overall = BudgetEntity(99, null, 50_000_00, 0)
        val p = plan(overall, usual(3, 700), usual(snacks, 2_000), usual(food, 8_000), months = listOf(BudgetOverrideEntity(7, "2026-10", null, 1, 0), only("2026-10", 3, 5)))
        assertEquals(usual(food, 10_000), p.usual)
        assertEquals(emptyList<BudgetOverrideEntity>(), p.months)
    }
}
