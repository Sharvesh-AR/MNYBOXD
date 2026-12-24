// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import androidx.room.withTransaction
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.db.TransactionEntity
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionRules
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.TransactionType

/**
 * What one change to many transactions did. [left] stay as they were, because the change doesn't
 * apply to them or they had it already; [undo] is null when nothing changed.
 */
data class BulkResult(val changed: Int, val left: Int, val undo: BulkUndo?)

/** The rows as they were, and as the change left them (null: deleted). Held only in memory, while "Undo" can be tapped. */
class BulkUndo internal constructor(internal val rows: List<Pair<TransactionEntity, TransactionEntity?>>)

/** Changes or deletes many transactions at once: all of it happens, or none of it. */
class BulkRepository(private val db: MnyboxdDatabase, private val clock: () -> Long = System::currentTimeMillis) {
    private val dao = db.transactionDao()

    /** An income category goes only to income, an expense category only to expenses and refunds. */
    suspend fun setCategory(ids: Collection<Long>, categoryId: Long): BulkResult = db.withTransaction {
        val kind = db.categoryDao().getById(categoryId)?.kind
        change(ids) { t ->
            val fits = when (t.type) {
                TransactionType.EXPENSE, TransactionType.REFUND -> kind == CategoryKind.EXPENSE
                TransactionType.INCOME -> kind == CategoryKind.INCOME
                TransactionType.TRANSFER -> false
            }
            if (fits) t.copy(categoryId = categoryId) else null
        }
    }

    /** Puts them on a trip, or takes them off it when [tripId] is null. Transfers have none. */
    suspend fun setTrip(ids: Collection<Long>, tripId: Long?): BulkResult = db.withTransaction {
        val known = tripId == null || db.tripDao().get(tripId) != null
        change(ids) { t -> if (known && t.type != TransactionType.TRANSFER) t.copy(tripId = tripId) else null }
    }

    /**
     * Moves the money to another account: the old one gets it back, the new one pays or receives
     * it. A payment method that doesn't fit there becomes that account's usual one. Transfers, and
     * what is kept in Lent & borrowed, stay where they are.
     */
    suspend fun setAccount(ids: Collection<Long>, accountId: Long): BulkResult = db.withTransaction {
        val accounts = db.accountDao()
        val ledger = db.loanDao().ledger()?.accountId
        val picked = accounts.getById(accountId)?.takeIf { !it.archived && it.id != ledger }
        val card = picked?.takeIf { it.type == AccountType.DEBIT_CARD }
        // A debit card holds no money: its bank account does.
        val funding = if (card == null) picked else card.linkedAccountId?.let { accounts.getById(it) }?.takeIf { !it.archived && it.type.isBank }
        change(ids) { t ->
            if (picked == null || funding == null || t.type == TransactionType.TRANSFER || t.accountId == ledger) return@change null
            if (t.accountId == funding.id && t.instrumentAccountId == card?.id) return@change t
            val fits = TransactionRules.channelsFor(picked.type)
            val channel = when {
                card != null -> PaymentChannel.DEBIT_CARD
                t.channel == null || t.channel in fits -> t.channel
                else -> TransactionRules.defaultChannelFor(picked.type)
            }
            t.copy(
                accountId = funding.id,
                instrumentAccountId = card?.id,
                channel = channel,
                provider = t.provider?.takeIf { channel == PaymentChannel.UPI || channel == PaymentChannel.WALLET },
            )
        }
    }

    /** Deletes them. An expense stays if it has a refund that isn't among them. */
    suspend fun delete(ids: Collection<Long>): BulkResult = db.withTransaction {
        val rows = load(ids)
        val chosen = rows.mapTo(HashSet()) { it.id }
        val kept = rows.map { it.id }.chunked(IN_LIST).flatMap { dao.refundsOf(it) }.filter { it.id !in chosen }.mapTo(HashSet()) { it.refundOfId }
        val (stay, go) = rows.partition { it.id in kept }
        // Refunds first, in a command of their own: an expense can't go while one points at it.
        val (refunds, others) = go.map { it.id to it.refundOfId }.partition { it.second != null }
        (refunds.chunked(IN_LIST) + others.chunked(IN_LIST)).forEach { part -> dao.deleteByIds(part.map { it.first }) }
        BulkResult(go.size, stay.size, if (go.isEmpty()) null else BulkUndo(go.map { it to null }))
    }

    /**
     * Puts back exactly what was there, except what has been changed or deleted since, or whose
     * account or category is gone. Returns how many were put back.
     */
    suspend fun undo(undo: BulkUndo): Int = db.withTransaction {
        val accounts = db.accountDao().getAll().mapTo(HashSet()) { it.id }
        val categories = db.categoryDao().getAll().mapTo(HashSet()) { it.id }
        val here = load(undo.rows.map { it.first.id }).associateBy { it.id }
        val possible = undo.rows.filter { (old, _) ->
            old.accountId in accounts && (old.toAccountId == null || old.toAccountId in accounts) &&
                (old.instrumentAccountId == null || old.instrumentAccountId in accounts) && (old.categoryId == null || old.categoryId in categories)
        }
        val changed = possible.filter { (old, new) -> new != null && here[old.id] == new }.map { it.first }
        changed.chunked(IN_LIST).forEach { dao.updateAll(it) }

        val deleted = possible.filter { (old, new) -> new == null && old.id !in here }.map { it.first }
        val taken = deleted.map { it.clientRef }.chunked(IN_LIST).flatMap { dao.existingRefs(it) }.toSet()
        // Expenses before the refunds that point at them.
        val (first, refunds) = deleted.filter { it.clientRef !in taken }.partition { it.refundOfId == null }
        first.chunked(IN_LIST).forEach { db.maintenanceDao().insertTransactions(it) }
        val back = refunds.filter { dao.getById(it.refundOfId!!) != null }
        back.chunked(IN_LIST).forEach { db.maintenanceDao().insertTransactions(it) }
        changed.size + first.size + back.size
    }

    /** Saves what [how] makes of each row; null or the same row leaves it. Call inside a transaction. */
    private suspend fun change(ids: Collection<Long>, how: (TransactionEntity) -> TransactionEntity?): BulkResult {
        val now = clock()
        val rows = load(ids)
        val changed = rows.mapNotNull { old -> how(old)?.takeIf { it != old }?.let { old to it.copy(updatedAt = now) } }
        changed.map { it.second }.chunked(IN_LIST).forEach { dao.updateAll(it) }
        return BulkResult(changed.size, rows.size - changed.size, if (changed.isEmpty()) null else BulkUndo(changed))
    }

    private suspend fun load(ids: Collection<Long>): List<TransactionEntity> = ids.distinct().chunked(IN_LIST).flatMap { dao.getByIds(it) }

    private companion object {
        /** SQLite takes a limited number of values in one statement. */
        const val IN_LIST = 500
    }
}
