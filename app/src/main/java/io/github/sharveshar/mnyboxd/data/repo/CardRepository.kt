// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import androidx.room.withTransaction
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.AccountEntity
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.db.TransactionEntity
import io.github.sharveshar.mnyboxd.domain.cards.CardBill
import io.github.sharveshar.mnyboxd.domain.cards.CardBillSetup
import io.github.sharveshar.mnyboxd.domain.cards.CardCycle
import io.github.sharveshar.mnyboxd.domain.cards.CardMath
import io.github.sharveshar.mnyboxd.domain.cards.CardMovement
import io.github.sharveshar.mnyboxd.domain.cards.CardRules
import io.github.sharveshar.mnyboxd.domain.ledger.BalanceCalculator
import io.github.sharveshar.mnyboxd.domain.ledger.LedgerEntry
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.LocalDate
import java.time.ZoneId

/** One credit card with its balance, its latest bill and the cycle still open. */
data class CardState(
    val account: AccountEntity,
    /** Signed net-worth balance: negative while money is owed. */
    val balancePaise: Long,
    val bill: CardBill?,
    val cycle: CardCycle,
) {
    val id: Long get() = account.id
    val name: String get() = account.name
    val outstandingPaise: Long get() = BalanceCalculator.outstanding(balancePaise)
    val limitPaise: Long? get() = account.creditLimitPaise?.takeIf { it > 0 }
    val availablePaise: Long? get() = limitPaise?.let { (it - outstandingPaise).coerceAtLeast(0) }
    val utilisation: Int? get() = CardMath.utilisation(outstandingPaise, limitPaise)
    val setUp: Boolean get() = bill != null
}

/** Totals over every active card. */
data class CardTotals(val owedPaise: Long, val limitPaise: Long, val availablePaise: Long, val dueSoonPaise: Long, val cards: Int) {
    val utilisation: Int? get() = CardMath.utilisation(owedPaise, limitPaise.takeIf { it > 0 })

    companion object {
        fun of(cards: List<CardState>): CardTotals {
            val active = cards.filter { !it.account.archived }
            val withLimit = active.filter { it.limitPaise != null }
            return CardTotals(
                owedPaise = active.sumOf { it.outstandingPaise },
                limitPaise = withLimit.sumOf { it.limitPaise!! },
                availablePaise = withLimit.sumOf { it.availablePaise!! },
                dueSoonPaise = active.mapNotNull { it.bill?.takeIf { b -> b.unpaid } }.sumOf { it.leftPaise },
                cards = active.size,
            )
        }
    }
}

/**
 * Credit card bills. Cards are ordinary accounts of type CREDIT_CARD: purchases, payments
 * (transfers to the card) and refunds already move their balance. This adds what a bill needs on
 * top: statement and due days, the bill the user sees on their statement, and "mark as paid" for
 * payments MNYBOXD didn't record. Nothing here creates a transaction.
 */
class CardRepository(
    private val db: MnyboxdDatabase,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private val dao = db.accountDao()

    /** Every credit card (archived ones too) as of [today]. */
    fun observe(today: Flow<LocalDate>): Flow<List<CardState>> =
        combine(dao.observeWithBalances(), dao.observeCardTransactions(), today) { accounts, transactions, day ->
            val byCard = movementsByCard(transactions)
            accounts.filter { it.account.type == AccountType.CREDIT_CARD }
                .map { state(it.account, it.balancePaise, byCard[it.account.id].orEmpty(), day) }
        }

    /** Every credit card now, for reminders. */
    suspend fun getAll(today: LocalDate): List<CardState> = dao.getAll().filter { it.type == AccountType.CREDIT_CARD }.map { a ->
        val tx = dao.transactionsOf(a.id)
        val moves = movementsOf(a.id, tx)
        state(a, moves.fold(a.openingBalancePaise) { acc, m -> Math.addExact(acc, m.delta) }, moves, today)
    }

    private fun state(a: AccountEntity, balance: Long, moves: List<CardMovement>, today: LocalDate): CardState {
        val z = zone()
        return CardState(a, balance, CardMath.bill(setupOf(a), a.openingBalancePaise, moves, today, z), CardMath.cycle(a.statementDay, moves, today, z))
    }

    /** Sets a card's statement and due days (null clears them) and whether it gets reminders. */
    suspend fun setBillDays(id: Long, statementDay: Int?, dueDay: Int?, reminders: Boolean): WriteResult {
        CardRules.dayProblem(statementDay, "statement day")?.let { return WriteResult.Rejected(it) }
        CardRules.dayProblem(dueDay, "due day")?.let { return WriteResult.Rejected(it) }
        if ((statementDay == null) != (dueDay == null)) return WriteResult.Rejected("Choose both the statement day and the due day")
        return if (dao.setBillDays(id, statementDay, dueDay, reminders) > 0) WriteResult.Ok(id) else WriteResult.Rejected(NOT_FOUND)
    }

    suspend fun setReminders(id: Long, on: Boolean): WriteResult =
        if (dao.setBillReminders(id, on) > 0) WriteResult.Ok(id) else WriteResult.Rejected(NOT_FOUND)

    /**
     * The bill printed on the statement dated [statement]: [amountPaise] (null = work it out from
     * transactions) and the minimum due, if the user wants it shown. Keeps a "paid" mark for the
     * same statement.
     */
    suspend fun setBillAmount(id: Long, statement: LocalDate, amountPaise: Long?, minimumPaise: Long?): WriteResult = db.withTransaction {
        val a = dao.getById(id)?.takeIf { it.type == AccountType.CREDIT_CARD } ?: return@withTransaction WriteResult.Rejected(NOT_FOUND)
        if (amountPaise != null && (amountPaise < 0 || amountPaise > Money.MAX_PAISE)) return@withTransaction WriteResult.Rejected("Enter the bill amount")
        if (minimumPaise != null && (minimumPaise < 0 || minimumPaise > Money.MAX_PAISE)) return@withTransaction WriteResult.Rejected("Enter the minimum due")
        if (amountPaise != null && minimumPaise != null && minimumPaise > amountPaise) return@withTransaction WriteResult.Rejected("The minimum due can't be more than the bill")
        val key = statement.toString()
        val paid = a.billFor == key && a.billPaid
        dao.setBill(id, key, amountPaise, minimumPaise, paid)
        WriteResult.Ok(id)
    }

    /** Marks the bill of [statement] as paid, or not, without recording a payment. */
    suspend fun setPaid(id: Long, statement: LocalDate, paid: Boolean): WriteResult = db.withTransaction {
        val a = dao.getById(id)?.takeIf { it.type == AccountType.CREDIT_CARD } ?: return@withTransaction WriteResult.Rejected(NOT_FOUND)
        val key = statement.toString()
        val same = a.billFor == key
        dao.setBill(id, key, if (same) a.billAmountPaise else null, if (same) a.billMinimumPaise else null, paid)
        WriteResult.Ok(id)
    }

    suspend fun markReminded(id: Long, at: Long): Boolean = dao.markReminded(id, at) > 0

    /** True if this changed it (so a warning is sent once, however many updates race). */
    suspend fun setLimitAlerted(id: Long, alerted: Boolean): Boolean = dao.setLimitAlerted(id, alerted) > 0

    companion object {
        private const val NOT_FOUND = "Card not found"

        fun setupOf(a: AccountEntity) = CardBillSetup(a.statementDay, a.dueDay, a.billFor, a.billAmountPaise, a.billMinimumPaise, a.billPaid)

        private fun entry(t: TransactionEntity) = LedgerEntry(t.type, t.amountPaise, t.accountId, t.toAccountId)

        /** Each transaction's effect on the card [cardId], as [CardMovement]s. */
        fun movementsOf(cardId: Long, transactions: List<TransactionEntity>): List<CardMovement> = transactions.flatMap { t ->
            BalanceCalculator.effects(entry(t)).filter { it.first == cardId }.map { (_, delta) ->
                CardMovement(t.occurredAt, delta, isPurchase = t.type == TransactionType.EXPENSE || (t.type == TransactionType.TRANSFER && delta < 0), categoryId = t.categoryId, isRefund = t.type == TransactionType.REFUND)
            }
        }

        fun movementsByCard(transactions: List<TransactionEntity>): Map<Long, List<CardMovement>> {
            val result = HashMap<Long, MutableList<CardMovement>>()
            for (t in transactions) {
                for ((id, delta) in BalanceCalculator.effects(entry(t))) {
                    result.getOrPut(id) { mutableListOf() } +=
                        CardMovement(t.occurredAt, delta, isPurchase = t.type == TransactionType.EXPENSE || (t.type == TransactionType.TRANSFER && delta < 0), categoryId = t.categoryId, isRefund = t.type == TransactionType.REFUND)
                }
            }
            return result
        }
    }
}
