// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.goals

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GoalMathTest {
    private val today = LocalDate.of(2026, 11, 28)

    @Test fun `progress works out remaining and percent exactly`() {
        val p = GoalProgress(targetPaise = 80_000_00, savedPaise = 20_000_00)
        assertEquals(60_000_00, p.remainingPaise)
        assertEquals(25, p.percent)
        assertEquals(0.25f, p.fraction, 0.0001f)
        assertFalse(p.reached)
    }

    @Test fun `percent rounds down so 100 means really reached`() {
        assertEquals(99, GoalProgress(1_00_000_00, 99_999_99).percent)
        assertFalse(GoalProgress(1_00_000_00, 99_999_99).reached)
        assertEquals(100, GoalProgress(1_00_000_00, 1_00_000_00).percent)
        assertTrue(GoalProgress(1_00_000_00, 1_00_000_00).reached)
        assertEquals(0, GoalProgress(3_00, 1).percent)
    }

    @Test fun `saving more than the target caps the bar, not the percent`() {
        val p = GoalProgress(1_000_00, 1_250_00)
        assertEquals(0, p.remainingPaise)
        assertEquals(125, p.percent)
        assertEquals(1f, p.fraction, 0f)
        assertTrue(p.reached)
    }

    @Test fun `nothing saved is zero, and the largest amounts don't overflow`() {
        val empty = GoalProgress(1_50_000_00, 0)
        assertEquals(0, empty.percent)
        assertEquals(0f, empty.fraction, 0f)
        assertEquals(1_50_000_00, empty.remainingPaise)
        val huge = GoalProgress(99_999_999_999L, 99_999_999_999L)
        assertEquals(100, huge.percent)
    }

    @Test fun `pace spreads what's left over the months to go, rounded up to whole rupees`() {
        // ₹60,000 left, 6 months to go: ₹10,000 a month.
        val p = GoalProgress(80_000_00, 20_000_00)
        assertEquals(GoalPace.Monthly(10_000_00, 6), GoalMath.pace(p, today.plusMonths(6), today))
        // ₹100 over 3 months is ₹33.33…, asked as ₹34 so following it reaches the target.
        assertEquals(GoalPace.Monthly(34_00, 3), GoalMath.pace(GoalProgress(100_00, 0), today.plusMonths(3), today))
        // A part month counts as a whole one.
        assertEquals(GoalPace.Monthly(50_00, 2), GoalMath.pace(GoalProgress(100_00, 0), today.plusMonths(1).plusDays(3), today))
    }

    @Test fun `pace near and past the date, and without one`() {
        val p = GoalProgress(10_000_00, 1_000_00)
        assertEquals(GoalPace.DaysLeft(12), GoalMath.pace(p, today.plusDays(12), today))
        assertEquals(GoalPace.DaysLeft(0), GoalMath.pace(p, today, today))
        assertEquals(GoalPace.Overdue(3), GoalMath.pace(p, today.minusDays(3), today))
        assertEquals(GoalPace.NoDate, GoalMath.pace(p, null, today))
        assertEquals(GoalPace.Reached, GoalMath.pace(GoalProgress(100, 100), today.minusDays(3), today))
    }

    @Test fun `rules reject empty names, bad targets and dates out of range`() {
        assertEquals("Enter a name for the goal", GoalRules.problem("  ", 100, "", null))
        assertEquals("Enter a target amount", GoalRules.problem("Bike", 0, "", null))
        assertEquals("Enter a target amount", GoalRules.problem("Bike", -5, "", null))
        assertEquals("Enter a target amount", GoalRules.problem("Bike", 100_000_000_000L, "", null))
        assertTrue(GoalRules.problem("x".repeat(41), 100, "", null) != null)
        assertTrue(GoalRules.problem("Bike", 100, "d".repeat(201), null) != null)
        assertTrue(GoalRules.problem("Bike", 100, "", LocalDate.of(2101, 1, 1)) != null)
        assertNull(GoalRules.problem("New Bike", 1_50_000_00, "Royal Enfield", today.plusYears(1)))
    }
}
