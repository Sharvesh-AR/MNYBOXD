// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.subscriptions

import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency.HALF_YEARLY
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency.MONTHLY
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency.QUARTERLY
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency.WEEKLY
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency.YEARLY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SubscriptionMathTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun `each frequency moves the payment date on by its own period`() {
        assertEquals(d("2026-12-10"), SubscriptionMath.next(d("2026-12-03"), WEEKLY, 3))
        assertEquals(d("2027-01-03"), SubscriptionMath.next(d("2026-12-03"), MONTHLY, 3))
        assertEquals(d("2027-03-03"), SubscriptionMath.next(d("2026-12-03"), QUARTERLY, 3))
        assertEquals(d("2027-06-03"), SubscriptionMath.next(d("2026-12-03"), HALF_YEARLY, 3))
        assertEquals(d("2027-12-03"), SubscriptionMath.next(d("2026-12-03"), YEARLY, 3))
        // Weekly runs over month and year ends.
        assertEquals(d("2027-01-04"), SubscriptionMath.next(d("2026-12-28"), WEEKLY, 28))
    }

    @Test fun `a bill on the 31st falls on the last day of short months and comes back to the 31st`() {
        var due = d("2027-01-31")
        val dates = (1..6).map { due = SubscriptionMath.next(due, MONTHLY, 31); due }
        assertEquals(listOf("2027-02-28", "2027-03-31", "2027-04-30", "2027-05-31", "2027-06-30", "2027-07-31").map(::d), dates)
        // Leap year February.
        assertEquals(d("2028-02-29"), SubscriptionMath.next(d("2028-01-31"), MONTHLY, 31))
        // Quarterly from 30 Nov: 28 Feb, then back to 30 May.
        assertEquals(d("2027-02-28"), SubscriptionMath.next(d("2026-11-30"), QUARTERLY, 30))
        assertEquals(d("2027-05-30"), SubscriptionMath.next(d("2027-02-28"), QUARTERLY, 30))
        // A yearly plan from 29 Feb lands on the 28th in ordinary years and the 29th in leap years.
        assertEquals(d("2029-02-28"), SubscriptionMath.next(d("2028-02-29"), YEARLY, 29))
        assertEquals(d("2032-02-29"), SubscriptionMath.next(d("2031-02-28"), YEARLY, 29))
    }

    @Test fun `previous undoes next`() {
        for (f in BillingFrequency.entries) {
            val due = d("2027-03-31")
            assertEquals(f.name, due, SubscriptionMath.previous(SubscriptionMath.next(due, f, 31), f, 31))
        }
    }

    @Test fun `first date from today skips the dates already past, and keeps a date still ahead`() {
        assertEquals(d("2027-03-05"), SubscriptionMath.firstFrom(d("2026-12-05"), MONTHLY, 5, d("2027-02-20")))
        assertEquals(d("2027-02-20"), SubscriptionMath.firstFrom(d("2027-02-20"), MONTHLY, 20, d("2027-02-20")))
        assertEquals(d("2027-06-01"), SubscriptionMath.firstFrom(d("2027-06-01"), YEARLY, 1, d("2027-02-20")))
        assertEquals(d("2027-02-22"), SubscriptionMath.firstFrom(d("2027-01-04"), WEEKLY, 4, d("2027-02-20")))
    }

    @Test fun `costs are normalised to a year and a month by frequency`() {
        assertEquals(SubscriptionCost(7_788_00, 649_00), SubscriptionMath.cost(649_00, MONTHLY))
        assertEquals(SubscriptionCost(1_499_00, 124_92), SubscriptionMath.cost(1_499_00, YEARLY)) // 124.916… rounds up
        assertEquals(SubscriptionCost(5_200_00, 433_33), SubscriptionMath.cost(100_00, WEEKLY)) // 52 weeks
        assertEquals(SubscriptionCost(1_196_00, 99_67), SubscriptionMath.cost(299_00, QUARTERLY))
        assertEquals(SubscriptionCost(2_400_00, 200_00), SubscriptionMath.cost(1_200_00, HALF_YEARLY))
    }

    @Test fun `totals add yearly figures first, never yearly and monthly prices as they are`() {
        // ₹649 a month and ₹1,200 a year: ₹749 a month, ₹8,988 a year (not ₹1,849 a month).
        val t = SubscriptionMath.total(listOf(649_00L to MONTHLY, 1_200_00L to YEARLY))
        assertEquals(8_988_00, t.yearlyPaise)
        assertEquals(749_00, t.monthlyPaise)
        // Rounding happens once on the total: three yearly ₹1 plans are 25 paise a month, not 3 × 8.
        assertEquals(25, SubscriptionMath.total(List(3) { 1_00L to YEARLY }).monthlyPaise)
        assertEquals(SubscriptionCost(0, 0), SubscriptionMath.total(emptyList()))
        // The largest amounts don't overflow.
        val big = SubscriptionMath.total(List(1_000) { 99_999_999_999L to WEEKLY })
        assertEquals(99_999_999_999L * 52 * 1_000, big.yearlyPaise)
    }

    @Test fun `due state counts days from today`() {
        val today = d("2026-12-01")
        assertEquals(DueState.Overdue(2), SubscriptionMath.dueState(d("2026-11-29"), today))
        assertEquals(DueState.Today, SubscriptionMath.dueState(today, today))
        assertEquals(DueState.Tomorrow, SubscriptionMath.dueState(d("2026-12-02"), today))
        assertEquals(DueState.InDays(31), SubscriptionMath.dueState(d("2027-01-01"), today))
    }

    @Test fun `fields are checked`() {
        val ok = d("2026-12-03")
        assertNull(SubscriptionRules.problem("Netflix", 649_00, "", ok, 1))
        assertNull(SubscriptionRules.problem("Netflix", 649_00, "", ok, null))
        assertNotNull(SubscriptionRules.problem("  ", 649_00, "", ok, null))
        assertNotNull(SubscriptionRules.problem("x".repeat(41), 649_00, "", ok, null))
        assertNotNull(SubscriptionRules.problem("Netflix", 0, "", ok, null))
        assertNotNull(SubscriptionRules.problem("Netflix", 649_00, "x".repeat(201), ok, null))
        assertNotNull(SubscriptionRules.problem("Netflix", 649_00, "", d("2101-01-01"), null))
        assertNotNull(SubscriptionRules.problem("Netflix", 649_00, "", ok, 2))
    }

    @Test fun `reminders come at 9 AM local time, the chosen number of days before`() {
        val kolkata = ZoneId.of("Asia/Kolkata")
        assertEquals(d("2026-12-02").atTime(9, 0).atZone(kolkata), ReminderTiming.at(d("2026-12-03"), 1, kolkata))
        assertEquals(d("2026-12-03").atTime(9, 0).atZone(kolkata), ReminderTiming.at(d("2026-12-03"), 0, kolkata))
        // Across a daylight-saving change it's still 9 AM on the wall clock.
        val london = ZoneId.of("Europe/London")
        assertEquals(9, ReminderTiming.at(d("2027-03-30"), 3, london).hour)
    }
}
