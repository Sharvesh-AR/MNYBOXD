// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import androidx.room.withTransaction
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlin.math.abs

/**
 * Makes an account's balance match the real one. The difference is either recorded as one expense
 * or income, or taken into the starting balance, which leaves spending and income as they were.
 */
class BalanceFixer(private val db: MnyboxdDatabase, private val clock: () -> Long = System::currentTimeMillis) {
    private val transactions = TransactionRepository(db, clock = clock)

    /**
     * [actualPaise] is the real balance, signed: what's owed on a card is below zero.
     * [seenPaise] is the balance the user was looking at; if it has moved since, nothing is changed.
     * [clientRef] makes a double tap record one difference.
     */
    suspend fun fix(accountId: Long, actualPaise: Long, seenPaise: Long, record: Boolean, clientRef: String): WriteResult = db.withTransaction {
        val account = db.accountDao().getById(accountId) ?: return@withTransaction WriteResult.Rejected("This account no longer exists")
        if (account.type == AccountType.DEBIT_CARD) return@withTransaction WriteResult.Rejected("Fix the bank account this card uses")
        if (account.archived) return@withTransaction WriteResult.Rejected("This account is archived")
        if (abs(actualPaise) > Money.MAX_PAISE) return@withTransaction WriteResult.Rejected("That amount is out of range")
        val current = db.accountDao().balanceOf(accountId)!!
        if (current == actualPaise) return@withTransaction WriteResult.Ok(accountId)
        if (current != seenPaise) return@withTransaction WriteResult.Rejected("The balance has just changed. Check it and try again.")
        val difference = Math.subtractExact(actualPaise, current)
        if (!record) {
            val opening = Math.addExact(account.openingBalancePaise, difference)
            if (abs(opening) > Money.MAX_PAISE) return@withTransaction WriteResult.Rejected("That amount is out of range")
            db.accountDao().update(account.copy(openingBalancePaise = opening))
            return@withTransaction WriteResult.Ok(accountId)
        }
        val type = if (difference < 0) TransactionType.EXPENSE else TransactionType.INCOME
        val kind = if (difference < 0) CategoryKind.EXPENSE else CategoryKind.INCOME
        val usable = db.categoryDao().getAll().filter { it.kind == kind && !it.archived }
        val category = usable.firstOrNull { it.key in OTHER } ?: usable.lastOrNull() ?: return@withTransaction WriteResult.Rejected("Add a category first")
        val draft = TransactionDraft(type, abs(difference), accountId, categoryId = category.id, description = NOTE, occurredAt = clock())
        when (val r = transactions.save(draft, clientRef)) {
            is SaveResult.Saved -> WriteResult.Ok(accountId)
            is SaveResult.Duplicate -> WriteResult.Ok(accountId)
            is SaveResult.Invalid -> WriteResult.Rejected(r.errors.firstOrNull()?.message ?: "Couldn't record the difference")
        }
    }

    companion object {
        /** The note of a recorded difference. */
        const val NOTE = "Balance correction"
        private val OTHER = setOf("other", "other_income")
    }
}
