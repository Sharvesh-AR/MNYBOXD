// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.goals

import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionRules
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * How far a goal has come. All money is exact paise; [percent] is rounded down, so 100% means
 * the target really is reached.
 */
data class GoalProgress(val targetPaise: Long, val savedPaise: Long) {
    val remainingPaise: Long get() = (targetPaise - savedPaise).coerceAtLeast(0)
    val reached: Boolean get() = targetPaise > 0 && savedPaise >= targetPaise

    /** Whole percent saved, rounded down. Can pass 100 when more than the target is saved. */
    val percent: Int
        get() = if (targetPaise <= 0) 0 else (savedPaise.coerceAtLeast(0).toBigInteger() * 100.toBigInteger() / targetPaise.toBigInteger()).toInt()

    /** Share of the target saved, for a progress bar (0 to 1). */
    val fraction: Float
        get() = if (targetPaise <= 0) 0f else (savedPaise.coerceAtLeast(0).toDouble() / targetPaise).coerceIn(0.0, 1.0).toFloat()
}

/** What the target date asks of the user, from [GoalMath.pace]. */
sealed interface GoalPace {
    data object NoDate : GoalPace
    data object Reached : GoalPace

    /** The date has passed and the target isn't reached. */
    data class Overdue(val days: Long) : GoalPace

    /** Due within a month: just the days left (0 = today). */
    data class DaysLeft(val days: Long) : GoalPace

    /** About [perMonthPaise] each month for the [months] left, rounded up to whole rupees. */
    data class Monthly(val perMonthPaise: Long, val months: Long) : GoalPace
}

object GoalMath {
    /** Deposits add, withdrawals subtract. */
    fun saved(deposits: Long, withdrawals: Long): Long = deposits - withdrawals

    fun pace(progress: GoalProgress, targetDate: LocalDate?, today: LocalDate): GoalPace {
        if (progress.reached) return GoalPace.Reached
        if (targetDate == null) return GoalPace.NoDate
        val days = ChronoUnit.DAYS.between(today, targetDate)
        if (days < 0) return GoalPace.Overdue(-days)
        // Months still to go, counting a part month as a whole one: 10 Jan → 25 Mar is 3.
        var months = ChronoUnit.MONTHS.between(today, targetDate)
        if (today.plusMonths(months).isBefore(targetDate)) months++
        if (months <= 1) return GoalPace.DaysLeft(days)
        val per = ceilDiv(progress.remainingPaise, months)
        return GoalPace.Monthly(ceilDiv(per, 100) * 100, months)
    }

    private fun ceilDiv(a: Long, b: Long): Long = if (a <= 0) 0 else (a + b - 1) / b
}

/** Limits for goal fields. The repository enforces them; the database checks amounts again. */
object GoalRules {
    const val MAX_NAME = 40
    const val MAX_DESCRIPTION = 200
    const val MAX_NOTE = 120
    val MIN_DATE: LocalDate = LocalDate.of(2000, 1, 1)
    val MAX_DATE: LocalDate = LocalDate.of(2100, 12, 31)

    fun clean(raw: String): String = TransactionRules.sanitizeDescription(raw)

    /** Problem with a goal's fields, or null when they're fine. */
    fun problem(name: String, targetPaise: Long, description: String, targetDate: LocalDate?): String? {
        val n = clean(name)
        return when {
            n.isEmpty() -> "Enter a name for the goal"
            n.length > MAX_NAME -> "Name must be $MAX_NAME characters or fewer"
            !Money.isValidAmount(targetPaise) -> "Enter a target amount"
            clean(description).length > MAX_DESCRIPTION -> "Description must be $MAX_DESCRIPTION characters or fewer"
            targetDate != null && (targetDate.isBefore(MIN_DATE) || targetDate.isAfter(MAX_DATE)) -> "Choose a target date before 2101"
            else -> null
        }
    }
}
