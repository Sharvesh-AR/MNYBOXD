// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.bill

import io.github.sharveshar.mnyboxd.data.db.TransactionRow
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.PaymentProvider
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.data.prefs.BillSpeed
import io.github.sharveshar.mnyboxd.data.prefs.BillStay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class BillTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val row = TransactionRow(
        id = 42, type = TransactionType.EXPENSE, amountPaise = 1_23_450_50, description = "Lunch with the team",
        occurredAt = LocalDateTime.of(2026, 12, 5, 13, 24).atZone(zone).toInstant().toEpochMilli(),
        channel = PaymentChannel.UPI, provider = PaymentProvider.GOOGLE_PAY, accountId = 3, toAccountId = null, categoryId = 1,
        refundOfId = null, instrumentAccountId = null, accountName = "HDFC Savings", accountType = AccountType.SAVINGS,
        toAccountName = null, instrumentName = null, categoryName = "Food & Dining", categoryIcon = null, categoryColor = null,
    )

    private fun Bill.said() = lines.map { it.label to it.value }

    @Test fun `an expense bill lists exactly what was entered`() {
        val b = Bill.from(row, zone)
        assertEquals("Expense bill", b.heading)
        assertEquals("5 Dec 2026", b.date)
        assertEquals("1:24 PM", b.time.uppercase())
        assertEquals(
            listOf("Category" to "Food & Dining", "Paid with" to "HDFC Savings", "Method" to "UPI", "App" to "Google Pay", "Note" to "Lunch with the team"),
            b.said(),
        )
        assertEquals("Total" to "₹1,23,450.50", b.totalLabel to b.total)
    }

    @Test fun `details left out are left off, and cash isn't said twice`() {
        val b = Bill.from(row.copy(description = "", provider = null, channel = PaymentChannel.CASH, accountName = "Cash", amountPaise = 420_00), zone)
        assertEquals(listOf("Category" to "Food & Dining", "Paid with" to "Cash"), b.said())
        assertEquals("₹420.00", b.total)
    }

    @Test fun `a card payment names the card, and adding more uses it again`() {
        val b = Bill.from(row.copy(instrumentAccountId = 9, instrumentName = "HDFC Debit", channel = PaymentChannel.DEBIT_CARD, provider = null), zone)
        assertEquals("HDFC Debit", b.lines.first { it.label == "Paid with" }.value)
        assertEquals(9L, b.accountId)
    }

    @Test fun `income, refunds and transfers use their own words`() {
        assertEquals("Received", Bill.from(row.copy(type = TransactionType.INCOME), zone).totalLabel)
        assertTrue(Bill.from(row.copy(type = TransactionType.REFUND), zone).said().contains("Refunded to" to "HDFC Savings"))
        val moved = Bill.from(row.copy(type = TransactionType.TRANSFER, categoryName = null, channel = null, provider = null, description = "", toAccountId = 4, toAccountName = "ICICI Coral"), zone)
        assertEquals(listOf("From" to "HDFC Savings", "To" to "ICICI Coral"), moved.said())
    }

    @Test fun `the balance is only on a bill that's given one, and a card shows what's owed`() {
        assertEquals(null, Bill.from(row, zone).balance)
        assertEquals(BillLine("Balance now", "₹12,400.50"), Bill.balanceLine(AccountType.SAVINGS, 12_400_50))
        assertEquals(BillLine("Owed on card", "₹900.00"), Bill.balanceLine(AccountType.CREDIT_CARD, -900_00))
        assertEquals("Card credit", Bill.balanceLine(AccountType.CREDIT_CARD, 100).label)
    }

    @Test fun `each speed is quicker than the last, and a budget warning always stays longer`() {
        val speeds = BillSpeed.entries.map { it.printMs }
        assertEquals(speeds.sortedDescending(), speeds)
        BillStay.entries.forEach { assertTrue(BillPace(stay = it).staysMs(true) > BillPace(stay = it).staysMs(false)) }
    }

    @Test fun `paper only ever moves out of the printer, from nothing to all of it`() {
        for (rows in 5..9) {
            val steps = (0..200).map { feedAt(it / 200f, rows) }
            assertEquals(0f, steps.first(), 1e-4f)
            assertEquals(1f, steps.last(), 1e-4f)
            assertTrue(steps.zipWithNext().all { (a, b) -> b >= a })
        }
    }
}
