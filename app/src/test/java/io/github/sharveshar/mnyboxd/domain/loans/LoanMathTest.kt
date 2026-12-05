// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.loans

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LoanMathTest {
    private val today = LocalDate.of(2026, 12, 1)

    @Test fun `what's left is the amount less the repayments`() {
        // ₹10,000 lent, ₹2,000 and ₹3,000 repaid: ₹5,000 left.
        val b = LoanBalance(10_000_00, 2_000_00 + 3_000_00)
        assertEquals(5_000_00, b.remainingPaise)
        assertFalse(b.settled)
        assertEquals(0.5f, b.fraction, 0.0001f)
        val settled = LoanBalance(10_000_00, 10_000_00)
        assertEquals(0, settled.remainingPaise)
        assertTrue(settled.settled)
        assertEquals(1f, settled.fraction, 0.0001f)
    }

    @Test fun `status follows repayments and the due date`() {
        assertEquals(LoanStatus.OUTSTANDING, LoanBalance(1_000_00, 0).status(null, today))
        assertEquals(LoanStatus.OUTSTANDING, LoanBalance(1_000_00, 0).status(today, today))
        assertEquals(LoanStatus.PARTLY_REPAID, LoanBalance(1_000_00, 1_00).status(today.plusDays(3), today))
        assertEquals(LoanStatus.OVERDUE, LoanBalance(1_000_00, 1_00).status(today.minusDays(1), today))
        assertEquals(LoanStatus.SETTLED, LoanBalance(1_000_00, 1_000_00).status(today.minusDays(30), today))
    }

    @Test fun `fields are checked`() {
        assertNull(LoanRules.problem("Rahul", 10_000_00, today, today.plusMonths(1), "", today))
        assertNull(LoanRules.problem("Rahul", 10_000_00, today, null, "", today))
        assertNotNull(LoanRules.problem(" ", 10_000_00, today, null, "", today))
        assertNotNull(LoanRules.problem("x".repeat(41), 10_000_00, today, null, "", today))
        assertNotNull(LoanRules.problem("Rahul", 0, today, null, "", today))
        assertNotNull(LoanRules.problem("Rahul", 10_000_00, today.plusDays(1), null, "", today))
        assertNotNull(LoanRules.problem("Rahul", 10_000_00, today, today.minusDays(1), "", today))
        assertNotNull(LoanRules.problem("Rahul", 10_000_00, today, null, "x".repeat(201), today))
    }

    @Test fun `transfers are named for what happened`() {
        assertEquals("Lent to Rahul", LoanRules.loanText(io.github.sharveshar.mnyboxd.domain.model.LoanKind.LENT, "Rahul"))
        assertEquals("Borrowed from Priya", LoanRules.loanText(io.github.sharveshar.mnyboxd.domain.model.LoanKind.BORROWED, "Priya"))
        assertEquals("Repaid by Rahul", LoanRules.repaymentText(io.github.sharveshar.mnyboxd.domain.model.LoanKind.LENT, "Rahul"))
        assertEquals("Repaid to Priya", LoanRules.repaymentText(io.github.sharveshar.mnyboxd.domain.model.LoanKind.BORROWED, "Priya"))
    }
}
