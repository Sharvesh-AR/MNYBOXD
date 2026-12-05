// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.subscriptions

import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionRules
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import java.math.BigInteger
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** What one subscription costs once its frequency is spread over a year or a month. */
data class SubscriptionCost(val yearlyPaise: Long, val monthlyPaise: Long)

/** Where a payment date stands against today. */
sealed interface DueState {
    data class Overdue(val days: Long) : DueState
    data object Today : DueState
    data object Tomorrow : DueState
    data class InDays(val days: Long) : DueState
}

object SubscriptionMath {
    /**
     * The payment date after [due]: a week later, or the same day of the month [BillingFrequency.months]
     * later. [billingDay] is the day of the month the subscription is billed on, so a bill on the 31st
     * falls on the 30th in April and the 28th or 29th in February, and comes back to the 31st after.
     */
    fun next(due: LocalDate, frequency: BillingFrequency, billingDay: Int): LocalDate {
        if (frequency == BillingFrequency.WEEKLY) return due.plusWeeks(1)
        val month = due.plusMonths(frequency.months)
        return month.withDayOfMonth(billingDay.coerceIn(1, month.lengthOfMonth()))
    }

    /** The date before [due] on the same schedule (used to undo a payment). */
    fun previous(due: LocalDate, frequency: BillingFrequency, billingDay: Int): LocalDate {
        if (frequency == BillingFrequency.WEEKLY) return due.minusWeeks(1)
        val month = due.minusMonths(frequency.months)
        return month.withDayOfMonth(billingDay.coerceIn(1, month.lengthOfMonth()))
    }

    /** The first payment date on or after [today], starting from [due]. Dates already on or after today stay. */
    fun firstFrom(due: LocalDate, frequency: BillingFrequency, billingDay: Int, today: LocalDate): LocalDate {
        var d = due
        var guard = 0
        while (d.isBefore(today) && guard++ < 10_000) d = next(d, frequency, billingDay)
        return d
    }

    /** Exact paise a year: the amount times the bills in a year. */
    fun yearlyPaise(amountPaise: Long, frequency: BillingFrequency): Long = Math.multiplyExact(amountPaise, frequency.perYear.toLong())

    /**
     * What a subscription costs per year and per month, whatever its frequency. Monthly is the yearly
     * figure divided by 12, rounded to the nearest paisa; a weekly ₹100 is ₹5,200 a year, ₹433.33 a month.
     */
    fun cost(amountPaise: Long, frequency: BillingFrequency): SubscriptionCost {
        val yearly = yearlyPaise(amountPaise, frequency)
        return SubscriptionCost(yearly, perMonth(yearly))
    }

    /**
     * Totals over many subscriptions. The yearly figures are added exactly first and divided by 12
     * once, so rounding never builds up and a ₹1,200 yearly plan adds ₹100 a month, never ₹1,200.
     */
    fun total(items: Iterable<Pair<Long, BillingFrequency>>): SubscriptionCost {
        var yearly = BigInteger.ZERO
        for ((amount, frequency) in items) yearly += BigInteger.valueOf(amount) * BigInteger.valueOf(frequency.perYear.toLong())
        val y = yearly.min(BigInteger.valueOf(Long.MAX_VALUE / 2)).toLong()
        return SubscriptionCost(y, perMonth(y))
    }

    private fun perMonth(yearlyPaise: Long): Long = (yearlyPaise + 6) / 12

    fun dueState(due: LocalDate, today: LocalDate): DueState {
        val days = ChronoUnit.DAYS.between(today, due)
        return when {
            days < 0 -> DueState.Overdue(-days)
            days == 0L -> DueState.Today
            days == 1L -> DueState.Tomorrow
            else -> DueState.InDays(days)
        }
    }
}

/** Limits for subscription fields. The repository enforces them; the database checks again. */
object SubscriptionRules {
    const val MAX_NAME = 40
    const val MAX_DESCRIPTION = 200
    val MIN_DATE: LocalDate = LocalDate.of(2000, 1, 1)
    val MAX_DATE: LocalDate = LocalDate.of(2100, 12, 31)

    /** Days before a payment a reminder can come: on the day, or 1, 3 or 7 days before. */
    val REMINDER_DAYS = listOf(0, 1, 3, 7)

    fun clean(raw: String): String = TransactionRules.sanitizeDescription(raw)

    /** Problem with a subscription's fields, or null when they're fine. */
    fun problem(name: String, amountPaise: Long, description: String, nextDue: LocalDate, remindDaysBefore: Int?): String? {
        val n = clean(name)
        return when {
            n.isEmpty() -> "Enter a name, for example Netflix"
            n.length > MAX_NAME -> "Name must be $MAX_NAME characters or fewer"
            !Money.isValidAmount(amountPaise) -> "Enter an amount, for example 649"
            clean(description).length > MAX_DESCRIPTION -> "Description must be $MAX_DESCRIPTION characters or fewer"
            nextDue.isBefore(MIN_DATE) || nextDue.isAfter(MAX_DATE) -> "Choose a payment date before 2101"
            remindDaysBefore != null && remindDaysBefore !in REMINDER_DAYS -> "Choose when to be reminded"
            else -> null
        }
    }
}

/** When payment reminders come, worked out in the phone's own time zone. */
object ReminderTiming {
    /** Reminders come at 9 AM local time. */
    val TIME: LocalTime = LocalTime.of(9, 0)

    fun at(due: LocalDate, daysBefore: Int, zone: ZoneId): ZonedDateTime = due.minusDays(daysBefore.toLong()).atTime(TIME).atZone(zone)
}
