// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import androidx.room.withTransaction
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.db.SubscriptionEntity
import io.github.sharveshar.mnyboxd.data.db.SubscriptionPaymentEntity
import io.github.sharveshar.mnyboxd.data.db.SubscriptionPaymentRow
import io.github.sharveshar.mnyboxd.data.db.SubscriptionRow
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.model.SubscriptionStatus
import io.github.sharveshar.mnyboxd.domain.subscriptions.SubscriptionMath
import io.github.sharveshar.mnyboxd.domain.subscriptions.SubscriptionRules
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.ZoneId

data class SubscriptionInput(
    val name: String,
    val amountPaise: Long,
    val frequency: BillingFrequency,
    val nextDue: LocalDate,
    val categoryId: Long?,
    val accountId: Long? = null,
    val description: String = "",
    /** Null = no reminder; otherwise 0, 1, 3 or 7 days before. */
    val remindDaysBefore: Int? = null,
)

/** What Quick Add is filled with when the user records a paid subscription as an expense. */
data class SubscriptionExpense(
    val paymentId: Long,
    val name: String,
    val amountPaise: Long,
    val categoryId: Long?,
    val accountId: Long?,
    val paidOn: LocalDate,
    /** The transaction's idempotency key: at most one expense can ever be saved for this payment. */
    val clientRef: String,
)

/**
 * Subscriptions and the payments the user marks as made. A subscription is an obligation, not
 * spending: nothing here creates, edits or deletes a transaction or changes a balance. Marking a
 * payment as paid only records that the user said so and moves the next payment date on; the
 * expense, if they want one, is added through Quick Add with [expenseRef] as its key.
 */
class SubscriptionRepository(
    private val db: MnyboxdDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private val dao = db.subscriptionDao()

    private fun today(): LocalDate = java.time.Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate()

    fun observeAll(): Flow<List<SubscriptionRow>> = dao.observeAll()

    fun observe(id: Long): Flow<SubscriptionRow?> = dao.observe(id)

    fun observePayments(subscriptionId: Long): Flow<List<SubscriptionPaymentRow>> = dao.observePayments(subscriptionId)

    suspend fun getAll(): List<SubscriptionEntity> = dao.getAll()

    suspend fun create(input: SubscriptionInput): WriteResult = db.withTransaction {
        problem(input)?.let { return@withTransaction WriteResult.Rejected(it) }
        val now = clock()
        val id = dao.insert(
            SubscriptionEntity(
                name = SubscriptionRules.clean(input.name),
                amountPaise = input.amountPaise,
                frequency = input.frequency,
                nextDue = input.nextDue.toString(),
                billingDay = input.nextDue.dayOfMonth,
                categoryId = input.categoryId,
                accountId = input.accountId,
                description = SubscriptionRules.clean(input.description),
                remindDaysBefore = input.remindDaysBefore,
                createdAt = now,
                updatedAt = now,
            ),
        )
        WriteResult.Ok(id)
    }

    /** Changes a subscription's details. Its payment history is kept as it is. */
    suspend fun update(id: Long, input: SubscriptionInput): WriteResult = db.withTransaction {
        val existing = dao.getById(id) ?: return@withTransaction WriteResult.Rejected(NOT_FOUND)
        problem(input)?.let { return@withTransaction WriteResult.Rejected(it) }
        val dateChanged = input.nextDue.toString() != existing.nextDue
        dao.update(
            existing.copy(
                name = SubscriptionRules.clean(input.name),
                amountPaise = input.amountPaise,
                frequency = input.frequency,
                nextDue = input.nextDue.toString(),
                // A new date sets the billing day; an unchanged one keeps it (a 31st stays the 31st).
                billingDay = if (dateChanged) input.nextDue.dayOfMonth else existing.billingDay,
                categoryId = input.categoryId,
                accountId = input.accountId,
                description = SubscriptionRules.clean(input.description),
                remindDaysBefore = input.remindDaysBefore,
                updatedAt = clock(),
            ),
        )
        WriteResult.Ok(id)
    }

    /**
     * Pause, cancel or make active again. Nothing is due while a subscription isn't active, so
     * coming back moves the next payment to the first date on its schedule from today on.
     */
    suspend fun setStatus(id: Long, status: SubscriptionStatus): WriteResult = db.withTransaction {
        val s = dao.getById(id) ?: return@withTransaction WriteResult.Rejected(NOT_FOUND)
        if (s.status == status) return@withTransaction WriteResult.Ok(id)
        val next = if (status == SubscriptionStatus.ACTIVE) {
            SubscriptionMath.firstFrom(LocalDate.parse(s.nextDue), s.frequency, s.billingDay, today()).toString()
        } else s.nextDue
        dao.update(s.copy(status = status, nextDue = next, updatedAt = clock()))
        WriteResult.Ok(id)
    }

    /** Deletes the subscription and its payment history. Expenses recorded for it stay in Transactions. */
    suspend fun delete(id: Long): WriteResult = db.withTransaction {
        if (dao.deleteById(id) == 0) WriteResult.Rejected(NOT_FOUND) else WriteResult.Ok(id)
    }

    /**
     * The user says the payment due on the subscription's next date was made: [amountPaise] on
     * [paidOn]. Records it in the payment history and moves the next date on by one period.
     * Each date can be marked once. No transaction is created. Returns the payment's id.
     */
    suspend fun markPaid(id: Long, paidOn: LocalDate, amountPaise: Long): WriteResult = db.withTransaction {
        val s = dao.getById(id) ?: return@withTransaction WriteResult.Rejected(NOT_FOUND)
        if (s.status != SubscriptionStatus.ACTIVE) return@withTransaction WriteResult.Rejected("Make it active again to mark a payment")
        if (!Money.isValidAmount(amountPaise)) return@withTransaction WriteResult.Rejected("Enter the amount paid")
        if (paidOn.isAfter(today())) return@withTransaction WriteResult.Rejected("Choose a date that isn't in the future")
        if (paidOn.isBefore(SubscriptionRules.MIN_DATE)) return@withTransaction WriteResult.Rejected("Choose a date after 2000")
        if (dao.findPayment(id, s.nextDue) != null) return@withTransaction WriteResult.Rejected("This payment is already marked as paid")
        val due = LocalDate.parse(s.nextDue)
        val paymentId = dao.insertPayment(
            SubscriptionPaymentEntity(subscriptionId = id, dueDate = s.nextDue, amountPaise = amountPaise, paidOn = paidOn.toString(), createdAt = clock()),
        )
        dao.update(s.copy(nextDue = SubscriptionMath.next(due, s.frequency, s.billingDay).toString(), updatedAt = clock()))
        WriteResult.Ok(paymentId)
    }

    /**
     * Takes a payment out of the history. If it was the latest one and the schedule hasn't been
     * changed since, its date becomes the next payment again. An expense recorded for it is a
     * transaction of its own and stays.
     */
    suspend fun deletePayment(paymentId: Long): WriteResult = db.withTransaction {
        val p = dao.getPaymentRow(paymentId)?.payment ?: return@withTransaction WriteResult.Rejected("Payment not found")
        val s = dao.getById(p.subscriptionId) ?: return@withTransaction WriteResult.Rejected(NOT_FOUND)
        val due = LocalDate.parse(p.dueDate)
        val wasLatest = dao.latestPaidDue(s.id) == p.dueDate
        dao.deletePayment(paymentId)
        if (wasLatest && s.nextDue == SubscriptionMath.next(due, s.frequency, s.billingDay).toString()) {
            dao.update(s.copy(nextDue = p.dueDate, updatedAt = clock()))
        }
        WriteResult.Ok(paymentId)
    }

    /** What to fill Quick Add with for [paymentId], or null if it's gone or already has its expense. */
    suspend fun expenseFor(paymentId: Long): SubscriptionExpense? {
        val row = dao.getPaymentRow(paymentId) ?: return null
        if (row.expenseId != null) return null
        val s = dao.getById(row.payment.subscriptionId) ?: return null
        return SubscriptionExpense(
            paymentId = paymentId,
            name = s.name,
            amountPaise = row.payment.amountPaise,
            categoryId = s.categoryId,
            accountId = s.accountId,
            paidOn = LocalDate.parse(row.payment.paidOn),
            clientRef = expenseRef(paymentId),
        )
    }

    /** Records that the reminder for [due] went out. False if the date moved on in the meantime. */
    suspend fun markReminded(id: Long, due: String): Boolean = dao.markReminded(id, due) > 0

    private fun problem(input: SubscriptionInput): String? =
        SubscriptionRules.problem(input.name, input.amountPaise, input.description, input.nextDue, input.remindDaysBefore)
            ?: if (input.categoryId == null) "Choose a category" else null

    companion object {
        private const val NOT_FOUND = "Subscription not found"

        /** The client_ref of the expense recorded for payment [paymentId]. The transactions table keeps it unique. */
        fun expenseRef(paymentId: Long) = "subscription-payment:$paymentId"
    }
}
