// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.insights

import io.github.sharveshar.mnyboxd.core.time.DateSpan
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.data.db.AccountEntity
import io.github.sharveshar.mnyboxd.data.db.RecurringEntity
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.RecurringStatus
import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class CalendarMathTest {
    @Test fun `weeks start on Monday and pad the ends`() {
        val weeks = CalendarMath.weeks(DateSpan.month(YearMonth.of(2027, 2))) // 1 Feb 2027 is a Monday
        assertEquals(4, weeks.size)
        assertEquals(LocalDate.of(2027, 2, 1), weeks[0][0])
        val dec = CalendarMath.weeks(DateSpan.month(YearMonth.of(2026, 12))) // starts on a Tuesday
        assertNull(dec[0][0])
        assertEquals(LocalDate.of(2026, 12, 1), dec[0][1])
        assertEquals(31, dec.flatten().count { it != null })
        dec.forEach { assertEquals(7, it.size) }
    }

    @Test fun `levels split the spending days in four`() {
        assertEquals(listOf(0, 1, 2, 3, 4), CalendarMath.levels(listOf(0, 10, 20, 30, 40)))
        assertEquals(listOf(0, 0), CalendarMath.levels(listOf(0, 0)))
    }

    @Test fun `weekly rules show every date, cards their due day`() {
        val rule = RecurringEntity(
            id = 1, type = TransactionType.EXPENSE, amountPaise = 500_00, accountId = 1, toAccountId = null, categoryId = 1,
            channel = null, provider = null, description = "Maid", every = RepeatEvery.WEEKLY, interval = 1, anchorDay = 4,
            nextDate = "2026-12-04", endDate = null, autoAdd = true, status = RecurringStatus.ACTIVE, createdAt = 0, updatedAt = 0,
        )
        val card = AccountEntity(id = 2, name = "Amex", type = AccountType.CREDIT_CARD, dueDay = 31, createdAt = 0)
        val events = CalendarMath.events(DateSpan.month(YearMonth.of(2027, 2)), listOf(rule), emptyList(), listOf(card))
        assertEquals(4, events.count { (_, e) -> e.any { it.text == "Maid" } })
        assertEquals("Amex bill due", events[LocalDate.of(2027, 2, 28)]!!.single().text)
    }

    @Test fun `a month from salary to salary shows its own days, and bills from both sides of the 1st`() {
        val days = MonthStart(25).span(YearMonth.of(2026, 12)) // Wednesday 25 Nov to Thursday 24 Dec
        val weeks = CalendarMath.weeks(days)
        assertEquals(LocalDate.of(2026, 11, 25), weeks[0][2])
        assertNull(weeks[0][1])
        assertEquals(LocalDate.of(2026, 12, 24), weeks.last()[3])
        assertEquals(30, weeks.flatten().count { it != null })
        fun card(id: Long, name: String, due: Int) = AccountEntity(id = id, name = name, type = AccountType.CREDIT_CARD, dueDay = due, createdAt = 0)
        val events = CalendarMath.events(days, emptyList(), emptyList(), listOf(card(1, "Late", 28), card(2, "Early", 5), card(3, "Last", 31)))
        assertEquals(
            mapOf(LocalDate.of(2026, 11, 28) to "Late bill due", LocalDate.of(2026, 12, 5) to "Early bill due", LocalDate.of(2026, 11, 30) to "Last bill due"),
            events.mapValues { it.value.single().text },
        )
    }
}
