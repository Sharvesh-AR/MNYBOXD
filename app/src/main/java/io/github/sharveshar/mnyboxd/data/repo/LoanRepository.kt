// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import androidx.room.withTransaction
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.AccountEntity
import io.github.sharveshar.mnyboxd.data.db.LoanEntity
import io.github.sharveshar.mnyboxd.data.db.LoanLedgerEntity
import io.github.sharveshar.mnyboxd.data.db.LoanRepaymentEntity
import io.github.sharveshar.mnyboxd.data.db.LoanRepaymentRow
import io.github.sharveshar.mnyboxd.data.db.LoanRow
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.loans.LoanRules
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class LoanInput(
    val kind: LoanKind,
    val person: String,
    val amountPaise: Long,
    val date: LocalDate,
    val dueDate: LocalDate? = null,
    val description: String = "",
    /** The account the money left (lent) or arrived in (borrowed); null changes no balance. */
    val accountId: Long? = null,
    /** A share of a split expense: that expense's client_ref. */
    val splitOf: String? = null,
)

/**
 * Money lent and borrowed, and the repayments against it.
 *
 * A loan is neither spending nor income, and a repayment is neither income nor spending. When the
 * user picks an account, the money that moved is booked as an ordinary transfer between that
 * account and the "Lent & borrowed" account (made here the first time it's needed), so the
 * account's balance is right, net worth counts what's owed, and income, spending and budgets are
 * untouched, as for any transfer. Each transfer's client_ref is [loanRef] or [repaymentRef]: one
 * transfer per record at most, kept in step when the record is edited and removed with it.
 *
 * What's still owed is the original amount less the repayments, never a stored figure, and
 * repayments can't add up to more than the loan (checked here and by the database).
 */
class LoanRepository(
    private val db: MnyboxdDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private val dao = db.loanDao()
    private val transactions = TransactionRepository(db, zone, clock)

    /** Stops a write part-way; the database transaction rolls back and the reason is returned. */
    private class Refused(val reason: String) : Exception(reason)

    private suspend fun write(block: suspend () -> Long): WriteResult = try {
        WriteResult.Ok(db.withTransaction { block() })
    } catch (e: Refused) {
        WriteResult.Rejected(e.reason)
    }

    private fun today(): LocalDate = Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate()

    fun observeAll(): Flow<List<LoanRow>> = dao.observeAll()

    suspend fun getAll(): List<LoanRow> = dao.observeAll().first()

    fun observe(id: Long): Flow<LoanRow?> = dao.observe(id)

    /** Shares of the split expense whose client_ref is [ref]. */
    fun observeSplit(ref: String): Flow<List<LoanRow>> = dao.observeSplit(ref)

    fun observeRepayments(loanId: Long): Flow<List<LoanRepaymentRow>> = dao.observeRepayments(loanId)

    /** The "Lent & borrowed" account, if it has been made. It isn't offered as a loan's own account. */
    suspend fun ledgerAccountId(): Long? = dao.ledger()?.accountId

    suspend fun create(input: LoanInput): WriteResult = write {
        check(input)
        val now = clock()
        val id = dao.insert(
            LoanEntity(
                kind = input.kind,
                person = LoanRules.clean(input.person),
                amountPaise = input.amountPaise,
                date = input.date.toString(),
                dueDate = input.dueDate?.toString(),
                description = LoanRules.clean(input.description),
                accountId = input.accountId,
                createdAt = now,
                updatedAt = now,
                splitOf = input.splitOf,
            ),
        )
        syncLoanTransfer(dao.getRow(id)!!.loan)
        id
    }

    /**
     * Changes a loan's details. It can't be made smaller than what's been repaid, and its kind
     * stays as it was made. Its transfer follows: moved, resized, added or removed to match.
     */
    suspend fun update(id: Long, input: LoanInput): WriteResult = write {
        val row = dao.getRow(id) ?: throw Refused(NOT_FOUND)
        check(input)
        if (input.amountPaise < row.repaidPaise) throw Refused("${Money.format(row.repaidPaise)} has already been repaid, so the amount can't be less than that")
        dao.getRepayments(id).minOfOrNull { it.date }?.let { first ->
            if (input.date.toString() > first) throw Refused("A repayment was made before that date")
        }
        val updated = row.loan.copy(
            person = LoanRules.clean(input.person),
            amountPaise = input.amountPaise,
            date = input.date.toString(),
            dueDate = input.dueDate?.toString(),
            description = LoanRules.clean(input.description),
            accountId = input.accountId,
            updatedAt = clock(),
        )
        dao.update(updated)
        syncLoanTransfer(updated)
        // The person's name is in each repayment transfer's description too.
        if (updated.person != row.loan.person) dao.getRepayments(id).forEach { syncRepaymentTransfer(updated, it) }
        id
    }

    /** Deletes the loan, its repayments and the transfers made for them, so balances are as before it. */
    suspend fun delete(id: Long): WriteResult = write {
        dao.getRow(id) ?: throw Refused(NOT_FOUND)
        dao.getRepayments(id).forEach { removeTransfer(repaymentRef(it.id)) }
        removeTransfer(loanRef(id))
        dao.deleteById(id)
        id
    }

    /**
     * Records [amountPaise] paid back on [date], to the user for money lent or by the user for money
     * borrowed. It can't be more than what's still owed. Returns the repayment's id.
     */
    suspend fun addRepayment(loanId: Long, amountPaise: Long, date: LocalDate, accountId: Long?, note: String = ""): WriteResult = write {
        val row = dao.getRow(loanId) ?: throw Refused(NOT_FOUND)
        val remaining = row.loan.amountPaise - row.repaidPaise
        if (!Money.isValidAmount(amountPaise)) throw Refused("Enter an amount")
        if (remaining <= 0) throw Refused("This is already settled")
        if (amountPaise > remaining) throw Refused("Only ${Money.format(remaining)} is still owed")
        if (date.isAfter(today())) throw Refused("Choose a date that isn't in the future")
        if (date.toString() < row.loan.date) throw Refused("Choose a date on or after ${row.loan.date.let { LocalDate.parse(it).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH)) }}")
        val cleanNote = LoanRules.clean(note)
        if (cleanNote.length > LoanRules.MAX_NOTE) throw Refused("Note must be ${LoanRules.MAX_NOTE} characters or fewer")
        checkAccount(accountId)
        val id = dao.insertRepayment(LoanRepaymentEntity(loanId = loanId, amountPaise = amountPaise, date = date.toString(), note = cleanNote, accountId = accountId, createdAt = clock()))
        syncRepaymentTransfer(row.loan, dao.getRepayment(id)!!)
        dao.update(row.loan.copy(updatedAt = clock()))
        id
    }

    /** Records whatever is still owed as repaid on [date]: the loan is then settled. */
    suspend fun settle(loanId: Long, date: LocalDate, accountId: Long?): WriteResult {
        val row = dao.getRow(loanId) ?: return WriteResult.Rejected(NOT_FOUND)
        return addRepayment(loanId, row.loan.amountPaise - row.repaidPaise, date, accountId, SETTLED_NOTE)
    }

    /** Removes a repayment and its transfer. What's owed goes back up by its amount. */
    suspend fun deleteRepayment(id: Long): WriteResult = write {
        val r = dao.getRepayment(id) ?: throw Refused("Repayment not found")
        removeTransfer(repaymentRef(id))
        dao.deleteRepayment(id)
        dao.getRow(r.loanId)?.let { dao.update(it.loan.copy(updatedAt = clock())) }
        id
    }

    private suspend fun check(input: LoanInput) {
        LoanRules.problem(input.person, input.amountPaise, input.date, input.dueDate, input.description, today())?.let { throw Refused(it) }
        checkAccount(input.accountId)
    }

    private suspend fun checkAccount(accountId: Long?) {
        if (accountId == null) return
        val a = db.accountDao().getById(accountId) ?: throw Refused("That account no longer exists")
        if (accountId == dao.ledger()?.accountId) throw Refused("Choose the account the money came from or went to")
        if (!a.type.holdsBalance) throw Refused("Choose the bank account behind the card")
    }

    /** The loan's own transfer: there when it has an account, matching its amount, date and direction. */
    private suspend fun syncLoanTransfer(loan: LoanEntity) {
        val ref = loanRef(loan.id)
        val accountId = loan.accountId ?: return removeTransfer(ref)
        // Lent: the money leaves the account. Borrowed: it arrives.
        book(ref, outOfAccount = loan.kind == LoanKind.LENT, accountId, loan.amountPaise, LocalDate.parse(loan.date), LoanRules.loanText(loan.kind, loan.person))
    }

    private suspend fun syncRepaymentTransfer(loan: LoanEntity, r: LoanRepaymentEntity) {
        val ref = repaymentRef(r.id)
        val accountId = r.accountId ?: return removeTransfer(ref)
        // Repaid lent money arrives in the account; repaying a borrowed sum leaves it.
        book(ref, outOfAccount = loan.kind == LoanKind.BORROWED, accountId, r.amountPaise, LocalDate.parse(r.date), LoanRules.repaymentText(loan.kind, loan.person))
    }

    private suspend fun book(ref: String, outOfAccount: Boolean, accountId: Long, amountPaise: Long, date: LocalDate, text: String) {
        val ledger = ledgerAccount()
        val at = if (date == today()) clock() else date.atTime(12, 0).atZone(zone()).toInstant().toEpochMilli()
        val existing = db.transactionDao().findIdByClientRef(ref)
        val draft = TransactionDraft(
            type = TransactionType.TRANSFER,
            amountPaise = amountPaise,
            accountId = if (outOfAccount) accountId else ledger,
            toAccountId = if (outOfAccount) ledger else accountId,
            description = text.take(120),
            occurredAt = at,
        )
        when (val r = transactions.save(draft, ref, editingId = existing)) {
            is SaveResult.Invalid -> throw Refused(r.errors.first().message)
            else -> Unit
        }
    }

    private suspend fun removeTransfer(ref: String) {
        db.transactionDao().findIdByClientRef(ref)?.let { transactions.delete(it) }
    }

    /** The "Lent & borrowed" account, made now if it isn't there yet (a split a friend paid for is spent from it). */
    suspend fun ensureLedgerAccount(): WriteResult = write { ledgerAccount() }

    /** People in loans so far, most recent first: the names a split offers. */
    suspend fun people(): List<String> = dao.observeAll().first().sortedByDescending { it.loan.createdAt }.map { it.loan.person }.distinctBy { it.lowercase() }

    /** The account that holds loan money, made the first time a loan is booked to an account. */
    private suspend fun ledgerAccount(): Long {
        val accounts = db.accountDao()
        dao.ledger()?.let { l ->
            val a = accounts.getById(l.accountId)
            if (a != null) {
                if (a.archived) throw Refused("The $LEDGER_NAME account is archived. Restore it in Accounts to book loans to an account.")
                return a.id
            }
        }
        val id = accounts.insert(
            AccountEntity(name = LEDGER_NAME, institution = "", type = AccountType.WALLET, sortOrder = accounts.maxSortOrder() + 1, createdAt = clock()),
        )
        dao.setLedger(LoanLedgerEntity(accountId = id))
        return id
    }

    companion object {
        const val LEDGER_NAME = "Lent & borrowed"
        const val SETTLED_NOTE = "Settled"
        private const val NOT_FOUND = "Record not found"

        fun loanRef(loanId: Long) = "loan:$loanId"
        fun repaymentRef(repaymentId: Long) = "loan-repayment:$repaymentId"
    }
}
