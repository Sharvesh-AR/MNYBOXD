// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.domain.insights.Places
import io.github.sharveshar.mnyboxd.domain.insights.PlaceBook
import androidx.room.withTransaction
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.db.TransactionEntity
import io.github.sharveshar.mnyboxd.data.db.TransactionRow
import io.github.sharveshar.mnyboxd.domain.insights.BudgetLevel
import io.github.sharveshar.mnyboxd.domain.insights.BudgetMath
import io.github.sharveshar.mnyboxd.domain.insights.BudgetStatus
import io.github.sharveshar.mnyboxd.domain.insights.BudgetWindows
import io.github.sharveshar.mnyboxd.domain.insights.Insights
import io.github.sharveshar.mnyboxd.domain.insights.SpendRecord
import io.github.sharveshar.mnyboxd.domain.insights.TimeRange
import io.github.sharveshar.mnyboxd.domain.ledger.AccountRef
import io.github.sharveshar.mnyboxd.domain.ledger.CategoryRef
import io.github.sharveshar.mnyboxd.domain.ledger.RefundOriginal
import io.github.sharveshar.mnyboxd.domain.ledger.RuleResult
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionRules
import io.github.sharveshar.mnyboxd.domain.ledger.ValidationError
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A save took a budget past 80% or 100% of its day, week or month ([categoryName] null = overall). */
data class BudgetAlert(val level: BudgetLevel, val categoryName: String?, val percentUsed: Int, val period: BudgetPeriod = BudgetPeriod.MONTHLY)

sealed interface SaveResult {
    data class Saved(val id: Long, val alert: BudgetAlert?) : SaveResult
    /** The same entry form was already saved (double tap / retry); nothing new was written. */
    data class Duplicate(val existingId: Long) : SaveResult
    data class Invalid(val errors: List<ValidationError>) : SaveResult
}

sealed interface DeleteResult {
    data object Deleted : DeleteResult
    data object NotFound : DeleteResult
    data class HasRefunds(val count: Int) : DeleteResult
}

data class TransactionFilter(
    val type: TransactionType? = null,
    val accountId: Long? = null,
    val categoryId: Long? = null,
    val fromMillis: Long = 0,
    val toMillis: Long = Long.MAX_VALUE,
    val query: String = "",
    val tripId: Long? = null,
    /** Amount range, in paise, both ends included. */
    val minPaise: Long? = null,
    val maxPaise: Long? = null,
)

class TransactionRepository(
    private val db: MnyboxdDatabase,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val clock: () -> Long = System::currentTimeMillis,
    /** The day the user's months start on, for the budget notice after a save. */
    private val monthStart: Flow<MonthStart> = flowOf(MonthStart.FIRST),
) {
    private val dao = db.transactionDao()

    fun observeRecent(limit: Int): Flow<List<TransactionRow>> = dao.observeRecent(limit)

    fun observeRow(id: Long): Flow<TransactionRow?> = dao.observeRow(id)

    fun observeRefundsOf(id: Long): Flow<List<TransactionRow>> = dao.observeRefundsOf(id)

    fun observeSpendRecords(range: TimeRange): Flow<List<SpendRecord>> =
        dao.observeSpendRecords(range.startMillis, range.endMillis)

    suspend fun spendRecords(range: TimeRange): List<SpendRecord> = dao.getSpendRecords(range.startMillis, range.endMillis)

    fun observeCount(): Flow<Int> = dao.observeCount()

    /** Where the money goes, worked out from the notes of every expense. */
    fun observePlaces(): Flow<PlaceBook> = dao.observePlaceRecords().map(Places::book).flowOn(Dispatchers.Default)

    /** These transactions, newest first. */
    fun observeRows(ids: List<Long>): Flow<List<TransactionRow>> = dao.observeRows(ids)

    suspend fun lastChangedAt(): Long? = dao.lastChangedAt()

    fun observeFiltered(filter: TransactionFilter, limit: Int = 2_000): Flow<List<TransactionRow>> {
        val q = filter.query.trim().take(60)
        return dao.observeFiltered(
            type = filter.type?.name,
            accountId = filter.accountId,
            categoryId = filter.categoryId,
            fromMillis = filter.fromMillis,
            toMillis = filter.toMillis,
            query = if (q.isEmpty()) null else likePattern(q),
            amountPaise = if (q.isEmpty()) null else Money.parseRupees(q),
            limit = limit,
            tripId = filter.tripId,
            minPaise = filter.minPaise,
            maxPaise = filter.maxPaise,
        )
    }

    suspend fun getById(id: Long): TransactionEntity? = dao.getById(id)

    /** Remaining refundable amount for an expense. */
    suspend fun refundableAmount(originalId: Long): Long? {
        val original = dao.getById(originalId) ?: return null
        if (original.type != TransactionType.EXPENSE) return null
        return original.amountPaise - dao.refundedTotal(originalId, -1)
    }

    /**
     * Validates and stores a transaction atomically.
     *
     * @param clientRef idempotency key created when the form opened; saving the same form twice
     *   returns [SaveResult.Duplicate] instead of inserting a second record.
     * @param editingId id of the record being edited, or null to insert.
     */
    suspend fun save(draft: TransactionDraft, clientRef: String, editingId: Long? = null): SaveResult =
        // Off the main thread from the start: between the tap and the write, nothing waits for the screen.
        withContext(Dispatchers.Default) {
            // Read before the transaction, which holds the database.
            val start = monthStart.first()
            db.withTransaction { store(draft, clientRef, editingId, start) }
        }

    private suspend fun store(draft: TransactionDraft, clientRef: String, editingId: Long?, start: MonthStart): SaveResult {
        if (editingId == null) {
            dao.findIdByClientRef(clientRef)?.let { return SaveResult.Duplicate(it) }
        }
        val existing = editingId?.let { dao.getById(it) ?: return SaveResult.Invalid(listOf(ValidationError.NOT_FOUND)) }

        val accounts = db.accountDao().getAll().associate { it.id to AccountRef(it.id, it.type, it.archived, it.linkedAccountId) }
        val categories = db.categoryDao().getAll().associate { it.id to CategoryRef(it.id, it.kind, it.archived) }
        val refundOriginal = draft.refundOfId?.let { originalId ->
            dao.getById(originalId)?.let { o ->
                RefundOriginal(o.id, o.type, o.amountPaise, dao.refundedTotal(o.id, editingId ?: -1), o.accountId, o.categoryId)
            }
        }
        val now = clock()

        val result = TransactionRules.resolve(draft, accounts, categories, now, refundOriginal, editing = editingId != null)
        if (result is RuleResult.Invalid) return SaveResult.Invalid(result.errors)
        val t = (result as RuleResult.Valid).transaction

        if (existing != null) {
            val refunded = dao.refundedTotal(existing.id, -1)
            if (refunded > 0 && (t.type != TransactionType.EXPENSE || t.amountPaise < refunded)) {
                return SaveResult.Invalid(listOf(ValidationError.HAS_REFUNDS))
            }
        }

        // Each budget is judged on the day, week or month the entry falls in.
        val date = Instant.ofEpochMilli(t.occurredAt).atZone(zone()).toLocalDate()
        val before = if (affectsBudgets(t.type)) budgetStatuses(date, start) else emptyMap()

        val entity = TransactionEntity(
            id = existing?.id ?: 0,
            type = t.type,
            amountPaise = t.amountPaise,
            accountId = t.accountId,
            toAccountId = t.toAccountId,
            categoryId = t.categoryId,
            channel = t.channel,
            provider = t.provider,
            instrumentAccountId = t.instrumentAccountId,
            refundOfId = t.refundOfId,
            description = t.description,
            occurredAt = t.occurredAt,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
            clientRef = existing?.clientRef ?: clientRef,
            tripId = draft.tripId,
            // Both or neither, and only sensible values.
            foreignCurrency = draft.foreignCurrency?.takeIf { c -> Regex("[A-Z]{3}").matches(c) && draft.foreignAmount != null && draft.foreignAmount in 1..Money.MAX_PAISE },
            foreignAmount = draft.foreignAmount?.takeIf { draft.foreignCurrency != null && Regex("[A-Z]{3}").matches(draft.foreignCurrency) && it in 1..Money.MAX_PAISE },
        )
        val id = if (existing != null) {
            dao.update(entity)
            existing.id
        } else {
            dao.insert(entity)
        }

        val alert = if (affectsBudgets(t.type)) {
            val after = budgetStatuses(date, start)
            worstCrossing(before, after, t.categoryId)
        } else null
        return SaveResult.Saved(id, alert)
    }

    /** Past notes and their categories, newest first, for guessing the next one. */
    suspend fun notedCategories(): List<io.github.sharveshar.mnyboxd.data.db.NotedCategory> =
        dao.notedCategories(io.github.sharveshar.mnyboxd.domain.insights.CategoryGuess.HISTORY)

    /** One of the same kind and amount already recorded on the day of [occurredAt], or null. */
    suspend fun sameThatDay(type: TransactionType, amountPaise: Long, occurredAt: Long): TransactionRow? {
        val zone = zone()
        val day = Instant.ofEpochMilli(occurredAt).atZone(zone).toLocalDate()
        return dao.firstLike(type, amountPaise, day.atStartOfDay(zone).toInstant().toEpochMilli(), day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
    }

    suspend fun delete(id: Long): DeleteResult = db.withTransaction {
        dao.getById(id) ?: return@withTransaction DeleteResult.NotFound
        val refunds = dao.countRefundsOf(id)
        if (refunds > 0) return@withTransaction DeleteResult.HasRefunds(refunds)
        dao.deleteById(id)
        DeleteResult.Deleted
    }

    /**
     * Deletes like [delete] and also returns the removed row, so the UI can offer Undo. The row
     * is held only in memory; nothing extra is stored.
     */
    suspend fun deleteForUndo(id: Long): Pair<DeleteResult, TransactionEntity?> = db.withTransaction {
        val existing = dao.getById(id) ?: return@withTransaction DeleteResult.NotFound to null
        val refunds = dao.countRefundsOf(id)
        if (refunds > 0) return@withTransaction DeleteResult.HasRefunds(refunds) to null
        dao.deleteById(id)
        DeleteResult.Deleted to existing
    }

    /**
     * Undo for [deleteForUndo]: puts the exact row back (same id, amount, accounts and dates), so
     * every balance and total returns to what it was. Returns false if it can't be restored,
     * e.g. an account it used was deleted in the meantime.
     */
    suspend fun restoreDeleted(row: TransactionEntity): Boolean = try {
        db.withTransaction {
            if (dao.getById(row.id) != null) return@withTransaction false
            db.maintenanceDao().insertTransactions(listOf(row))
            true
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: RuntimeException) {
        // A constraint failed (SQLite or SQLCipher exception): leave the data as it is.
        false
    }

    private fun affectsBudgets(type: TransactionType) = type == TransactionType.EXPENSE || type == TransactionType.REFUND

    /**
     * Each budget that applies on [date], keyed by category id (null = overall), with its status
     * over the day, week or month containing [date].
     */
    private suspend fun budgetStatuses(date: LocalDate, start: MonthStart): Map<Long?, Pair<BudgetPeriod, BudgetStatus>> {
        val month = start.monthOf(date)
        val budgets = BudgetBook(db.budgetDao().getAll(), db.budgetDao().getOverridesFor(month.toString())).forMonth(month)
        if (budgets.isEmpty()) return emptyMap()
        val windows = budgets.associate { it.categoryId to BudgetWindows.of(it.period, date, start) }
        val from = windows.values.minOf { it.start }
        val to = windows.values.maxOf { it.end }
        val records = dao.getSpendRecords(from.atStartOfDay(zone()).toInstant().toEpochMilli(), to.atStartOfDay(zone()).toInstant().toEpochMilli())
        return budgets.associate { b ->
            val range = windows.getValue(b.categoryId).range(zone())
            val spent = Insights.netSpend(records.filter { it.occurredAt in range && (b.categoryId == null || it.categoryId == b.categoryId) })
            b.categoryId to (b.period to BudgetMath.status(b.amountPaise, spent))
        }
    }

    private suspend fun worstCrossing(
        before: Map<Long?, Pair<BudgetPeriod, BudgetStatus>>,
        after: Map<Long?, Pair<BudgetPeriod, BudgetStatus>>,
        categoryId: Long?,
    ): BudgetAlert? {
        fun crossing(id: Long?): BudgetAlert? {
            val (period, a) = after[id] ?: return null
            val b = before[id]?.second ?: return null
            val level = BudgetStatus.crossed(b, a) ?: return null
            return BudgetAlert(level, null, a.percentUsed, period)
        }
        val candidates = listOfNotNull(categoryId?.let { id -> crossing(id)?.let { id to it } }, crossing(null)?.let { null to it })
        val (id, worst) = candidates.maxByOrNull { it.second.level.ordinal } ?: return null
        return worst.copy(categoryName = id?.let { db.categoryDao().getById(it)?.name })
    }

    companion object {
        /** Escapes LIKE wildcards so user text is matched literally. */
        fun likePattern(query: String): String {
            val escaped = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            return "%$escaped%"
        }
    }
}
