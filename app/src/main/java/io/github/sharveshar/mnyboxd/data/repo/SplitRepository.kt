// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import androidx.room.withTransaction
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.ledger.ValidationError
import io.github.sharveshar.mnyboxd.domain.loans.LoanRules
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

/** One friend in a split, and what their part of the bill is. */
@Serializable
data class SplitShare(val person: String, val amountPaise: Long)

/** How a bill of [totalPaise] is shared out. Pure; no database. */
object SplitMath {
    /** Equal parts for the user and [friends] people; the paise that don't divide go to the user. */
    fun equal(totalPaise: Long, friends: List<String>): Pair<Long, List<SplitShare>> {
        val n = friends.size + 1
        val each = totalPaise / n
        val mine = totalPaise - each * friends.size
        return mine to friends.map { SplitShare(it, each) }
    }

    /** The user's part when friends' parts are typed: what's left, or null if nothing (or less) is. */
    fun mine(totalPaise: Long, shares: List<SplitShare>): Long? = (totalPaise - shares.sumOf { it.amountPaise }).takeIf { it > 0 }

    fun valid(shares: List<SplitShare>): Boolean =
        shares.isNotEmpty() && shares.all { it.amountPaise > 0 && it.person.isNotBlank() } &&
            shares.map { it.person.trim().lowercase() }.toSet().size == shares.size
}

/**
 * Splitting an expense with friends. Only the user's share is spending; the rest is money lent:
 *
 *  - **The user paid**: the expense is their share, from the account they paid with, and each
 *    friend's share is a loan to that friend from the same account. The account goes down by the
 *    whole bill; spending and budgets count only the user's part; Lent & borrowed shows who owes what.
 *  - **A friend paid**: the expense is the user's share, spent from the "Lent & borrowed" account,
 *    and it's money borrowed from that friend (no account), paid back later from Loans.
 *
 * All of it is one database transaction: it's saved whole or not at all. Each loan's split_of is
 * the expense's client_ref.
 */
class SplitRepository(private val db: MnyboxdDatabase, private val zone: () -> ZoneId = { ZoneId.systemDefault() }, private val clock: () -> Long = System::currentTimeMillis) {
    private val transactions = TransactionRepository(db, zone, clock)
    private val loans = LoanRepository(db, clock, zone)

    private class Abort(val result: SaveResult) : Exception()

    /**
     * Saves [draft] (its amount the whole bill) split with [shares], the user's own part being
     * what's left. [paidBy] is the friend who paid, or null when the user did.
     */
    suspend fun save(draft: TransactionDraft, clientRef: String, shares: List<SplitShare>, paidBy: String?, note: String): SaveResult {
        val total = draft.amountPaise ?: return SaveResult.Invalid(listOf(ValidationError.AMOUNT_MISSING))
        if (draft.type != TransactionType.EXPENSE) return SaveResult.Invalid(listOf(ValidationError.SPLIT_INVALID))
        val mine = SplitMath.mine(total, shares)
        if (!SplitMath.valid(shares) || mine == null) return SaveResult.Invalid(listOf(ValidationError.SPLIT_INVALID))
        return try {
            db.withTransaction {
                db.transactionDao().findIdByClientRef(clientRef)?.let { return@withTransaction SaveResult.Duplicate(it) }
                val date = Instant.ofEpochMilli(draft.occurredAt).atZone(zone()).toLocalDate()
                val what = LoanRules.clean(note.ifBlank { "a bill" }).take(80)
                if (paidBy == null) {
                    val saved = transactions.save(draft.copy(amountPaise = mine), clientRef)
                    if (saved !is SaveResult.Saved) throw Abort(saved)
                    // The account the money really left (a debit card's bank, say).
                    val account = db.transactionDao().getById(saved.id)!!.accountId
                    shares.forEach { s ->
                        val r = loans.create(LoanInput(LoanKind.LENT, s.person, s.amountPaise, date, null, "Share of $what", account, splitOf = clientRef))
                        if (r is WriteResult.Rejected) throw Abort(SaveResult.Invalid(listOf(ValidationError.SPLIT_FAILED)))
                    }
                    saved
                } else {
                    val ledger = (loans.ensureLedgerAccount() as? WriteResult.Ok)?.id
                        ?: throw Abort(SaveResult.Invalid(listOf(ValidationError.SPLIT_FAILED)))
                    val saved = transactions.save(draft.copy(amountPaise = mine, accountId = ledger, channel = null, provider = null), clientRef)
                    if (saved !is SaveResult.Saved) throw Abort(saved)
                    val r = loans.create(LoanInput(LoanKind.BORROWED, paidBy, mine, date, null, "My share of $what", null, splitOf = clientRef))
                    if (r is WriteResult.Rejected) throw Abort(SaveResult.Invalid(listOf(ValidationError.SPLIT_FAILED)))
                    saved
                }
            }
        } catch (a: Abort) {
            a.result
        }
    }
}
