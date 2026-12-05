// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.loans

import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionRules
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import java.time.LocalDate

/** Where a loan stands. Worked out from its amounts and dates, never stored. */
enum class LoanStatus(val label: String) {
    OUTSTANDING("Outstanding"),
    PARTLY_REPAID("Partly repaid"),
    OVERDUE("Overdue"),
    SETTLED("Settled"),
}

/**
 * A loan's position: what was lent or borrowed, what's been repaid, what's left. [remainingPaise]
 * always comes from the original amount and the repayment records, never a stored balance.
 */
data class LoanBalance(val amountPaise: Long, val repaidPaise: Long) {
    val remainingPaise: Long get() = (amountPaise - repaidPaise).coerceAtLeast(0)
    val settled: Boolean get() = amountPaise > 0 && repaidPaise >= amountPaise

    /** Share repaid, for a progress bar (0 to 1). */
    val fraction: Float get() = if (amountPaise <= 0) 0f else (repaidPaise.toDouble() / amountPaise).coerceIn(0.0, 1.0).toFloat()

    fun status(dueDate: LocalDate?, today: LocalDate): LoanStatus = when {
        settled -> LoanStatus.SETTLED
        dueDate != null && dueDate.isBefore(today) -> LoanStatus.OVERDUE
        repaidPaise > 0 -> LoanStatus.PARTLY_REPAID
        else -> LoanStatus.OUTSTANDING
    }
}

/** Limits for loan fields. The repository enforces them; the database checks amounts again. */
object LoanRules {
    const val MAX_PERSON = 40
    const val MAX_DESCRIPTION = 200
    const val MAX_NOTE = 120
    val MIN_DATE: LocalDate = LocalDate.of(2000, 1, 1)
    val MAX_DATE: LocalDate = LocalDate.of(2100, 12, 31)

    fun clean(raw: String): String = TransactionRules.sanitizeDescription(raw)

    /** Problem with a loan's fields, or null when they're fine. */
    fun problem(person: String, amountPaise: Long, date: LocalDate, dueDate: LocalDate?, description: String, today: LocalDate): String? {
        val p = clean(person)
        return when {
            p.isEmpty() -> "Enter the person's name"
            p.length > MAX_PERSON -> "Name must be $MAX_PERSON characters or fewer"
            !Money.isValidAmount(amountPaise) -> "Enter an amount, for example 10000"
            date.isAfter(today) -> "Choose a date that isn't in the future"
            date.isBefore(MIN_DATE) -> "Choose a date after 2000"
            dueDate != null && dueDate.isBefore(date) -> "The due date can't be before the date of the loan"
            dueDate != null && dueDate.isAfter(MAX_DATE) -> "Choose a due date before 2101"
            clean(description).length > MAX_DESCRIPTION -> "Description must be $MAX_DESCRIPTION characters or fewer"
            else -> null
        }
    }

    /** What the transfer for the loan itself is called in Activity: "Lent to Rahul". */
    fun loanText(kind: LoanKind, person: String) = (if (kind == LoanKind.LENT) "Lent to " else "Borrowed from ") + person

    /** What the transfer for a repayment is called: "Repaid by Rahul" / "Repaid to Priya". */
    fun repaymentText(kind: LoanKind, person: String) = (if (kind == LoanKind.LENT) "Repaid by " else "Repaid to ") + person
}
