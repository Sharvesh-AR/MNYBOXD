// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.cards

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class CreditCardsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun d(s: String) = LocalDate.parse(s)
    private fun at(day: String, hour: Int = 12) = d(day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun buy(day: String, paise: Long, category: Long? = 1) = CardMovement(at(day), -paise, true, category)
    private fun pay(day: String, paise: Long) = CardMovement(at(day), paise, false, null)
    private fun refund(day: String, paise: Long, category: Long? = 1) = CardMovement(at(day), paise, false, category, isRefund = true)

    @Test fun `statement and due dates follow the days of the month, clamped to short months`() {
        assertEquals(d("2026-12-20"), CardMath.lastStatement(d("2026-12-22"), 20))
        assertEquals(d("2026-12-20"), CardMath.lastStatement(d("2026-12-20"), 20))
        assertEquals(d("2026-11-20"), CardMath.lastStatement(d("2026-12-19"), 20))
        // A 31st statement is the 28th in February, and back to the 31st in March.
        assertEquals(d("2027-02-28"), CardMath.lastStatement(d("2027-03-05"), 31))
        assertEquals(d("2027-03-31"), CardMath.nextStatement(d("2027-02-28"), 31))
        // Due later the same month, or the next month when the day has passed.
        assertEquals(d("2026-12-28"), CardMath.dueDate(d("2026-12-10"), 28))
        assertEquals(d("2027-01-08"), CardMath.dueDate(d("2026-12-20"), 8))
        // Same day as the statement: a month later.
        assertEquals(d("2027-01-20"), CardMath.dueDate(d("2026-12-20"), 20))
    }

    @Test fun `no bill without both days`() {
        assertNull(CardMath.bill(CardBillSetup(20, null), 0, emptyList(), d("2026-12-22"), zone))
        assertNull(CardMath.bill(CardBillSetup(null, 8), 0, emptyList(), d("2026-12-22"), zone))
    }

    @Test fun `the bill is what was owed at the end of the statement day, less what's been paid since`() {
        val setup = CardBillSetup(statementDay = 20, dueDay = 8)
        val moves = listOf(
            buy("2026-12-01", 5_000_00),
            buy("2026-12-20", 1_000_00), // on the statement day: on this bill
            buy("2026-12-21", 700_00), // after: next bill
            pay("2026-12-22", 2_000_00),
        )
        val bill = CardMath.bill(setup, openingPaise = -500_00, movements = moves, today = d("2026-12-23"), zone = zone)!!
        assertEquals(d("2026-12-20"), bill.statement)
        assertEquals(d("2027-01-08"), bill.due)
        assertEquals(6_500_00, bill.amountPaise)
        assertEquals(2_000_00, bill.paidPaise)
        assertEquals(4_500_00, bill.leftPaise)
        assertEquals(BillStatus.UPCOMING, bill.status)
        assertEquals(16, bill.daysLeft)
    }

    @Test fun `statuses from upcoming to overdue, and paid`() {
        val setup = CardBillSetup(20, 8)
        val moves = listOf(buy("2026-12-10", 1_000_00))
        assertEquals(BillStatus.DUE_SOON, CardMath.bill(setup, 0, moves, d("2027-01-05"), zone)!!.status)
        assertEquals(BillStatus.DUE_TODAY, CardMath.bill(setup, 0, moves, d("2027-01-08"), zone)!!.status)
        assertEquals(BillStatus.OVERDUE, CardMath.bill(setup, 0, moves, d("2027-01-09"), zone)!!.status)
        val paid = CardMath.bill(setup, 0, moves + pay("2027-01-02", 1_000_00), d("2027-01-09"), zone)!!
        assertEquals(BillStatus.PAID, paid.status)
        assertFalse(paid.unpaid)
        assertEquals(BillStatus.NOTHING_DUE, CardMath.bill(setup, 0, emptyList(), d("2027-01-05"), zone)!!.status)
        // A card in credit owes nothing.
        assertEquals(0, CardMath.bill(setup, 300_00, emptyList(), d("2027-01-05"), zone)!!.amountPaise)
    }

    @Test fun `the user's bill and paid mark apply to their statement only`() {
        val moves = listOf(buy("2026-12-10", 1_000_00))
        val edited = CardBillSetup(20, 8, billFor = "2026-12-20", billAmountPaise = 1_234_00, billMinimumPaise = 100_00)
        val bill = CardMath.bill(edited, 0, moves, d("2026-12-25"), zone)!!
        assertTrue(bill.amountEdited)
        assertEquals(1_234_00, bill.leftPaise)
        assertEquals(100_00L, bill.minimumPaise)
        // Next statement: worked out again.
        val later = CardMath.bill(edited, 0, moves, d("2027-01-21"), zone)!!
        assertFalse(later.amountEdited)
        assertNull(later.minimumPaise)

        val marked = CardMath.bill(CardBillSetup(20, 8, billFor = "2026-12-20", billPaid = true), 0, moves, d("2026-12-25"), zone)!!
        assertEquals(BillStatus.PAID, marked.status)
        assertTrue(marked.markedPaid)
        assertEquals(BillStatus.UPCOMING, CardMath.bill(CardBillSetup(20, 8, billFor = "2026-11-20", billPaid = true), 0, moves, d("2026-12-25"), zone)!!.status)
    }

    @Test fun `cycle spending counts purchases less refunds since the statement`() {
        val moves = listOf(
            buy("2026-12-20", 900_00), // last cycle
            buy("2026-12-21", 1_000_00, category = 1),
            buy("2026-12-22", 400_00, category = 2),
            refund("2026-12-22", 300_00, category = 1),
            pay("2026-12-22", 5_000_00),
        )
        val c = CardMath.cycle(20, moves, d("2026-12-22"), zone)
        assertEquals(d("2026-12-21"), c.start)
        assertEquals(d("2027-01-20"), c.nextStatement)
        assertEquals(1_100_00, c.spentPaise)
        assertEquals(2, c.purchases)
        assertEquals(listOf<Pair<Long?, Long>>(1L to 700_00, 2L to 400_00), c.byCategory)
        // No statement day: the calendar month.
        assertEquals(d("2026-12-01"), CardMath.cycle(null, moves, d("2026-12-22"), zone).start)
    }

    @Test fun `utilisation and due wording`() {
        assertEquals(25, CardMath.utilisation(25_000_00, 1_00_000_00))
        assertEquals(0, CardMath.utilisation(-500, 1_000_00))
        assertNull(CardMath.utilisation(100, null))
        assertEquals("Due tomorrow", CardMath.dueText(d("2026-12-23"), d("2026-12-22")))
        assertEquals("Overdue by 3 days", CardMath.dueText(d("2026-12-19"), d("2026-12-22")))
    }

    @Test fun `reminder times, the one to send now, and none twice`() {
        val bill = CardMath.bill(CardBillSetup(20, 8), 0, listOf(buy("2026-12-10", 1_000_00)), d("2026-12-22"), zone)!!
        val s = CardAlertSettings(daysBefore = setOf(0, 3), onStatement = true, overdue = true, hour = 9)
        val slots = CardAlerts.slots(bill, s, zone)
        assertEquals(
            listOf(d("2026-12-21") to CardAlertKind.STATEMENT, d("2027-01-05") to CardAlertKind.BEFORE_DUE, d("2027-01-08") to CardAlertKind.BEFORE_DUE, d("2027-01-09") to CardAlertKind.OVERDUE),
            slots.map { it.at.toLocalDate() to it.kind },
        )
        val jan5 = d("2027-01-05").atTime(10, 0).atZone(zone)
        val slot = CardAlerts.dueNow(slots, remindedAt = null, now = jan5)!!
        assertEquals(CardAlertKind.BEFORE_DUE, slot.kind)
        assertNull(CardAlerts.dueNow(slots, slot.at.toInstant().toEpochMilli(), jan5))
        // Too late: skipped.
        assertNull(CardAlerts.dueNow(slots, null, d("2027-01-07").atTime(10, 0).atZone(zone)))
        assertEquals(d("2027-01-08").atTime(9, 0).atZone(zone), CardAlerts.next(slots, jan5))
        // Paid bills get none.
        val paid = CardMath.bill(CardBillSetup(20, 8, billFor = "2026-12-20", billPaid = true), 0, listOf(buy("2026-12-10", 1_000_00)), d("2026-12-22"), zone)!!
        assertTrue(CardAlerts.slots(paid, s, zone).isEmpty())
    }
}
