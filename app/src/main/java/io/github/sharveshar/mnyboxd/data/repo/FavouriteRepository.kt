// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import androidx.room.withTransaction
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.FavouriteEntity
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.PaymentProvider
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

data class FavouriteInput(
    val name: String,
    val type: TransactionType,
    val amountPaise: Long,
    val accountId: Long,
    val categoryId: Long,
    val channel: PaymentChannel? = null,
    val provider: PaymentProvider? = null,
)

/**
 * Favourites: entries the user makes often, added again with one tap. Adding one saves an ordinary
 * transaction through [TransactionRepository], with every check a typed one gets.
 */
class FavouriteRepository(private val db: MnyboxdDatabase, private val clock: () -> Long = System::currentTimeMillis) {
    private val dao = db.favouriteDao()
    private val transactions = TransactionRepository(db, clock = clock)

    private class Refused(val reason: String) : Exception(reason)

    private suspend fun write(block: suspend () -> Long): WriteResult = try {
        WriteResult.Ok(db.withTransaction { block() })
    } catch (e: Refused) {
        WriteResult.Rejected(e.reason)
    }

    fun observeAll(): Flow<List<FavouriteEntity>> = dao.observeAll()

    /** Those that can be added now: their account and category are still in use. */
    fun observeUsable(): Flow<List<FavouriteEntity>> = combine(dao.observeAll(), db.accountDao().observeWithBalances(), db.categoryDao().observeAll()) { all, accounts, categories ->
        val a = accounts.filter { !it.account.archived }.map { it.account.id }.toSet()
        val c = categories.filter { !it.archived }.map { it.id }.toSet()
        all.filter { it.accountId in a && it.categoryId in c }
    }

    suspend fun create(input: FavouriteInput): WriteResult = write {
        val name = input.name.trim().take(MAX_NAME)
        if (name.isEmpty()) throw Refused("Give it a name")
        if (!Money.isValidAmount(input.amountPaise)) throw Refused("Enter an amount")
        val kind = when (input.type) {
            TransactionType.EXPENSE -> CategoryKind.EXPENSE
            TransactionType.INCOME -> CategoryKind.INCOME
            else -> throw Refused("Only expenses and income can be favourites")
        }
        if (db.categoryDao().getById(input.categoryId)?.kind != kind) throw Refused("Choose a category")
        if (db.accountDao().getById(input.accountId) == null) throw Refused("Choose an account")
        val all = dao.getAll()
        if (all.any { it.name.equals(name, true) && it.amountPaise == input.amountPaise && it.accountId == input.accountId }) throw Refused("That's already a favourite")
        if (all.size >= MAX) throw Refused("You have $MAX favourites. Delete one to add another")
        val now = clock()
        dao.insert(FavouriteEntity(0, name, input.type, input.amountPaise, input.accountId, input.categoryId, input.channel, input.provider, (all.maxOfOrNull { it.sortOrder } ?: 0) + 1, now, now))
    }

    suspend fun update(id: Long, name: String, amountPaise: Long): WriteResult = write {
        val f = dao.get(id) ?: throw Refused(NOT_FOUND)
        val clean = name.trim().take(MAX_NAME)
        if (clean.isEmpty()) throw Refused("Give it a name")
        if (!Money.isValidAmount(amountPaise)) throw Refused("Enter an amount")
        dao.update(f.copy(name = clean, amountPaise = amountPaise, updatedAt = clock()))
        id
    }

    /** Deletes the favourite. What it already added stays. */
    suspend fun delete(id: Long): WriteResult = write { dao.delete(id); id }

    /** Swaps it with the one before it. */
    suspend fun moveUp(id: Long): WriteResult = write {
        val all = dao.getAll()
        val i = all.indexOfFirst { it.id == id }
        if (i > 0) {
            val order = all.toMutableList().apply { add(i - 1, removeAt(i)) }
            order.forEachIndexed { n, f -> if (f.sortOrder != n) dao.update(f.copy(sortOrder = n)) }
        }
        id
    }

    /** Adds it as a transaction dated now. [clientRef] makes a repeat of the same tap save nothing twice. */
    suspend fun add(id: Long, clientRef: String): Pair<FavouriteEntity, SaveResult>? {
        val f = dao.get(id) ?: return null
        return f to transactions.save(
            TransactionDraft(
                type = f.type, amountPaise = f.amountPaise, accountId = f.accountId, categoryId = f.categoryId,
                channel = f.channel, provider = f.provider, description = f.name, occurredAt = clock(),
            ),
            clientRef,
        )
    }

    companion object {
        const val MAX = 30
        const val MAX_NAME = 40
        private const val NOT_FOUND = "This favourite is no longer there"
    }
}
