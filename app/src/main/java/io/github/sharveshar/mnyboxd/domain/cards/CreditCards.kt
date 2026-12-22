// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.cards

import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * One change to a credit card's balance, in the app's signed net-worth terms: a purchase is
 * negative (more owed), a payment or refund positive (less owed). [categoryId] is set for
 * expenses only.
 */
data class CardMovement(val occurredAt: Long, val delta: Long, val isPurchase: Boolean, val categoryId: Long?, val isRefund: Boolean = false)

/**
 * What the user told MNYBOXD about one card's bill. [billFor] is the statement date ("2026-12-20")
 * the other bill fields refer to. They count only while that statement is the latest one, so they
 * stop applying when the next statement comes.
 */
data class CardBillSetup(
    val statementDay: Int?,
    val dueDay: Int?,
    val billFor: String? = null,
    val billAmountPaise: Long? = null,
    val billMinimumPaise: Long? = null,
    val billPaid: Boolean = false,
)

enum class BillStatus {
    /** No bill yet: nothing was owed on the statement date. */
    NOTHING_DUE,
    PAID,
    UPCOMING,
    DUE_SOON,
    DUE_TODAY,
    OVERDUE,
}

/** The bill from the latest statement, and where it stands today. */
data class CardBill(
    val statement: LocalDate,
    val due: LocalDate,
    /** The bill: the user's own figure if they gave one, otherwise what was owed at the end of [statement]. */
    val amountPaise: Long,
    val amountEdited: Boolean,
    val minimumPaise: Long?,
    /** Payments and refunds to the card since [statement]. */
    val paidPaise: Long,
    /** What's still to pay on this bill: nothing once it's paid or marked as paid. */
    val leftPaise: Long,
    val markedPaid: Boolean,
    val status: BillStatus,
    /** Days from today to [due]; negative once it has passed. */
    val daysLeft: Long,
) {
    val unpaid: Boolean get() = leftPaise > 0
}

/** Spending in the cycle that's still open: from the day after the latest statement to the next one. */
data class CardCycle(
    val start: LocalDate,
    val nextStatement: LocalDate,
    val spentPaise: Long,
    val purchases: Int,
    /** Spending per category id (null = no category), biggest first. */
    val byCategory: List<Pair<Long?, Long>>,
)

object CardMath {
    /** Bills are "due soon" this many days ahead. */
    const val DUE_SOON_DAYS = 3

    /** [day] of [month], or its last day when the month is shorter (a 31st is the 30th in April). */
    fun dayIn(month: YearMonth, day: Int): LocalDate = month.atDay(day.coerceIn(1, month.lengthOfMonth()))

    /** The latest statement date on or before [today]. */
    fun lastStatement(today: LocalDate, statementDay: Int): LocalDate {
        val thisMonth = dayIn(YearMonth.from(today), statementDay)
        return if (thisMonth.isAfter(today)) dayIn(YearMonth.from(today).minusMonths(1), statementDay) else thisMonth
    }

    /** The statement after [statement]. */
    fun nextStatement(statement: LocalDate, statementDay: Int): LocalDate = dayIn(YearMonth.from(statement).plusMonths(1), statementDay)

    /** The first [dueDay] after [statement]: the same month if it's still ahead, otherwise the next. */
    fun dueDate(statement: LocalDate, dueDay: Int): LocalDate {
        val sameMonth = dayIn(YearMonth.from(statement), dueDay)
        return if (sameMonth.isAfter(statement)) sameMonth else dayIn(YearMonth.from(statement).plusMonths(1), dueDay)
    }

    fun startOf(date: LocalDate, zone: ZoneId): Long = date.atStartOfDay(zone).toInstant().toEpochMilli()

    fun isSetUp(setup: CardBillSetup): Boolean = setup.statementDay in 1..31 && setup.dueDay in 1..31

    /**
     * The latest bill, or null when the card's statement and due days aren't set. [openingPaise] is
     * the card's signed opening balance and [movements] every change to it since, in any order.
     */
    fun bill(setup: CardBillSetup, openingPaise: Long, movements: List<CardMovement>, today: LocalDate, zone: ZoneId): CardBill? {
        if (!isSetUp(setup)) return null
        val statement = lastStatement(today, setup.statementDay!!)
        val due = dueDate(statement, setup.dueDay!!)
        val cutoff = startOf(statement.plusDays(1), zone)
        var balanceAtStatement = openingPaise
        var paidSince = 0L
        for (m in movements) {
            if (m.occurredAt < cutoff) balanceAtStatement = Math.addExact(balanceAtStatement, m.delta)
            else if (m.delta > 0) paidSince = Math.addExact(paidSince, m.delta)
        }
        val mine = setup.billFor == statement.toString()
        val edited = mine && setup.billAmountPaise != null
        val amount = if (edited) setup.billAmountPaise!! else (-balanceAtStatement).coerceAtLeast(0)
        val markedPaid = mine && setup.billPaid
        val left = if (markedPaid) 0L else (amount - paidSince).coerceAtLeast(0)
        val days = ChronoUnit.DAYS.between(today, due)
        val status = when {
            amount <= 0 -> BillStatus.NOTHING_DUE
            left <= 0 -> BillStatus.PAID
            days < 0 -> BillStatus.OVERDUE
            days == 0L -> BillStatus.DUE_TODAY
            days <= DUE_SOON_DAYS -> BillStatus.DUE_SOON
            else -> BillStatus.UPCOMING
        }
        return CardBill(
            statement = statement,
            due = due,
            amountPaise = amount,
            amountEdited = edited,
            minimumPaise = if (mine) setup.billMinimumPaise?.coerceAtMost(amount) else null,
            paidPaise = paidSince,
            leftPaise = left,
            markedPaid = markedPaid,
            status = status,
            daysLeft = days,
        )
    }

    /**
     * Spending in the open cycle. Without a statement day the cycle is the calendar month so far.
     * Spending is every purchase on the card less the refunds of that cycle; payments don't count.
     * [byCategory] holds purchases less refunds per category, leaving out any that come to nothing.
     */
    fun cycle(statementDay: Int?, movements: List<CardMovement>, today: LocalDate, zone: ZoneId): CardCycle {
        val start: LocalDate
        val next: LocalDate
        if (statementDay in 1..31) {
            val last = lastStatement(today, statementDay!!)
            start = last.plusDays(1)
            next = nextStatement(last, statementDay)
        } else {
            start = today.withDayOfMonth(1)
            next = YearMonth.from(today).atEndOfMonth()
        }
        val from = startOf(start, zone)
        val until = startOf(today.plusDays(1), zone)
        var spent = 0L
        var count = 0
        val byCategory = LinkedHashMap<Long?, Long>()
        for (m in movements) {
            if (m.occurredAt < from || m.occurredAt >= until) continue
            if (m.isPurchase) {
                spent = Math.addExact(spent, -m.delta)
                count++
                byCategory[m.categoryId] = Math.addExact(byCategory[m.categoryId] ?: 0L, -m.delta)
            } else if (m.isRefund) {
                spent = Math.subtractExact(spent, m.delta)
                byCategory[m.categoryId] = Math.subtractExact(byCategory[m.categoryId] ?: 0L, m.delta)
            }
        }
        val categories = byCategory.entries.filter { it.value > 0 }.sortedByDescending { it.value }.map { it.key to it.value }
        return CardCycle(start, next, spent.coerceAtLeast(0), count, categories)
    }

    /** Percent of [limitPaise] used, rounded down; null without a limit. */
    fun utilisation(outstandingPaise: Long, limitPaise: Long?): Int? {
        if (limitPaise == null || limitPaise <= 0) return null
        return (outstandingPaise.coerceAtLeast(0).toBigInteger() * 100.toBigInteger() / limitPaise.toBigInteger()).toInt()
    }

    /** How a due date reads: "Due today", "Due tomorrow", "Due in 4 days", "Overdue by 2 days". */
    fun dueText(due: LocalDate, today: LocalDate): String {
        val days = ChronoUnit.DAYS.between(today, due)
        return when {
            days == 0L -> "Due today"
            days == 1L -> "Due tomorrow"
            days > 1 -> "Due in $days days"
            days == -1L -> "Overdue since yesterday"
            else -> "Overdue by ${-days} days"
        }
    }
}

/** The user's choices for credit card reminders (Settings → Credit cards). */
data class CardAlertSettings(
    /** Remind this many days before the due date; 0 is the day itself. */
    val daysBefore: Set<Int> = DEFAULT_DAYS,
    /** A reminder the day after the statement, when the new bill is ready. */
    val onStatement: Boolean = true,
    /** A reminder the day after the due date if the bill is still unpaid. */
    val overdue: Boolean = true,
    /** Hour of the day reminders come, 0 to 23. */
    val hour: Int = DEFAULT_HOUR,
) {
    companion object {
        val DAY_CHOICES = listOf(0, 1, 2, 3, 5, 7)
        val DEFAULT_DAYS = setOf(0, 1, 3)
        val HOUR_CHOICES = listOf(8, 9, 10, 12, 18, 20)
        const val DEFAULT_HOUR = 9
    }
}

enum class CardAlertKind { STATEMENT, BEFORE_DUE, OVERDUE }

data class CardAlertSlot(val at: ZonedDateTime, val kind: CardAlertKind)

object CardAlerts {
    /** A reminder older than this when it's finally sent (the phone was off) is skipped. */
    const val STALE_HOURS = 36L

    /** Every reminder time for [bill], earliest first. None for a bill that's paid or empty. */
    fun slots(bill: CardBill, s: CardAlertSettings, zone: ZoneId): List<CardAlertSlot> {
        if (!bill.unpaid) return emptyList()
        val time = LocalTime.of(s.hour.coerceIn(0, 23), 0)
        val earliest = bill.statement.plusDays(1)
        val list = mutableListOf<CardAlertSlot>()
        if (s.onStatement) list += CardAlertSlot(earliest.atTime(time).atZone(zone), CardAlertKind.STATEMENT)
        for (d in s.daysBefore) {
            val day = bill.due.minusDays(d.toLong())
            if (!day.isBefore(earliest)) list += CardAlertSlot(day.atTime(time).atZone(zone), CardAlertKind.BEFORE_DUE)
        }
        if (s.overdue) list += CardAlertSlot(bill.due.plusDays(1).atTime(time).atZone(zone), CardAlertKind.OVERDUE)
        return list.distinctBy { it.at }.sortedBy { it.at }
    }

    /**
     * The reminder to send now: the latest one whose time has come, not sent before (after
     * [remindedAt]) and not stale. Null when there's nothing to send.
     */
    fun dueNow(slots: List<CardAlertSlot>, remindedAt: Long?, now: ZonedDateTime): CardAlertSlot? {
        val latest = slots.lastOrNull { !it.at.isAfter(now) } ?: return null
        val millis = latest.at.toInstant().toEpochMilli()
        if (remindedAt != null && millis <= remindedAt) return null
        if (latest.at.plusHours(STALE_HOURS).isBefore(now)) return null
        return latest
    }

    /** The newest reminder time already passed, sent or not, so skipped ones are never sent later. */
    fun passed(slots: List<CardAlertSlot>, now: ZonedDateTime): Long? = slots.lastOrNull { !it.at.isAfter(now) }?.at?.toInstant()?.toEpochMilli()

    /** The next reminder time still ahead. */
    fun next(slots: List<CardAlertSlot>, now: ZonedDateTime): ZonedDateTime? = slots.firstOrNull { it.at.isAfter(now) }?.at
}

/** Limits for card fields. */
object CardRules {
    val LIMIT_ALERT_CHOICES = listOf(50, 70, 80, 90, 100)
    const val DEFAULT_LIMIT_ALERT = 80
    val POPUP_DAY_CHOICES = listOf(1, 3, 5, 7)
    const val DEFAULT_POPUP_DAYS = 3

    fun dayProblem(day: Int?, what: String): String? = if (day != null && day !in 1..31) "Choose a $what between 1 and 31" else null
}
