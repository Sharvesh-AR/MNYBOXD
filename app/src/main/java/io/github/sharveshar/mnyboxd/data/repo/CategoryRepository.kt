// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import androidx.room.withTransaction
import io.github.sharveshar.mnyboxd.data.db.BudgetEntity
import io.github.sharveshar.mnyboxd.data.db.BudgetOverrideEntity
import io.github.sharveshar.mnyboxd.data.db.CategoryEntity
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionRules
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.coroutines.flow.Flow

/** What merging one category into another would move, for the user to see first. */
data class MergePreview(
    val from: CategoryEntity,
    val into: CategoryEntity,
    val transactions: Int,
    val subscriptions: Int,
    val repeating: Int,
    val favourites: Int,
    /** The usual limit of the one that goes, if it has one. */
    val usualBefore: BudgetEntity?,
    /** How many months it has a limit of their own in. */
    val monthLimits: Int,
    val budget: BudgetMerge,
)

sealed interface MergeResult {
    data class Merged(val undo: MergeUndo) : MergeResult
    data class Rejected(val reason: String) : MergeResult
}

/** Everything needed to take a merge back. Held only in memory, while "Undo" can be tapped. */
class MergeUndo internal constructor(
    internal val from: CategoryEntity,
    internal val into: Long,
    internal val tookKey: Boolean,
    internal val moved: Moved,
    internal val limits: List<BudgetEntity>,
    internal val monthLimits: List<BudgetOverrideEntity>,
    internal val usualBefore: BudgetEntity?,
    internal val usualAfter: BudgetEntity?,
    internal val monthsBefore: List<BudgetOverrideEntity>,
    internal val monthsAfter: List<BudgetOverrideEntity>,
) {
    internal class Moved(val transactions: List<Long>, val subscriptions: List<Long>, val recurring: List<Long>, val favourites: List<Long>)
}

class CategoryRepository(private val db: MnyboxdDatabase, private val clock: () -> Long = System::currentTimeMillis) {
    private val dao = db.categoryDao()

    fun observeAll(): Flow<List<CategoryEntity>> = dao.observeAll()

    fun observeRecentlyUsed(type: TransactionType, limit: Int = 6): Flow<List<Long>> =
        dao.observeRecentlyUsed(type.name, limit)

    suspend fun create(name: String, kind: CategoryKind, iconKey: String, colorIndex: Int): WriteResult = db.withTransaction {
        val clean = TransactionRules.sanitizeDescription(name)
        validateName(clean)?.let { return@withTransaction WriteResult.Rejected(it) }
        if (dao.findByName(kind.name, clean) != null) return@withTransaction WriteResult.Rejected("A category with that name already exists")
        val id = dao.insert(
            CategoryEntity(name = clean, kind = kind, iconKey = iconKey, colorIndex = colorIndex.coerceIn(0, 9), sortOrder = dao.maxSortOrder() + 1),
        )
        WriteResult.Ok(id)
    }

    suspend fun update(id: Long, name: String, iconKey: String, colorIndex: Int): WriteResult = db.withTransaction {
        val existing = dao.getById(id) ?: return@withTransaction WriteResult.Rejected("Category not found")
        val clean = TransactionRules.sanitizeDescription(name)
        validateName(clean)?.let { return@withTransaction WriteResult.Rejected(it) }
        val clash = dao.findByName(existing.kind.name, clean)
        if (clash != null && clash.id != id) return@withTransaction WriteResult.Rejected("A category with that name already exists")
        dao.update(existing.copy(name = clean, iconKey = iconKey, colorIndex = colorIndex.coerceIn(0, 9)))
        WriteResult.Ok(id)
    }

    suspend fun setArchived(id: Long, archived: Boolean): WriteResult = db.withTransaction {
        val existing = dao.getById(id) ?: return@withTransaction WriteResult.Rejected("Category not found")
        dao.update(existing.copy(archived = archived))
        WriteResult.Ok(id)
    }

    suspend fun deleteIfUnused(id: Long): WriteResult = db.withTransaction {
        if (dao.countTransactions(id) > 0) return@withTransaction WriteResult.Rejected("This category is used by transactions. Archive it instead.")
        if (dao.countPlans(id) > 0) return@withTransaction WriteResult.Rejected("A favourite or repeating entry uses this category. Archive it instead.")
        dao.deleteById(id) // budgets for it cascade
        WriteResult.Ok(id)
    }

    /** What merging [from] into [into] would do, or null if it can't be done. Changes nothing. */
    suspend fun previewMerge(from: Long, into: Long): MergePreview? = db.withTransaction {
        val (a, b) = pair(from, into) ?: return@withTransaction null
        val book = BudgetBook(db.budgetDao().getAll(), db.budgetDao().getOverrides())
        MergePreview(
            from = a, into = b,
            transactions = dao.countTransactions(from),
            subscriptions = dao.subscriptionsIn(from).size,
            repeating = dao.recurringIn(from).size,
            favourites = dao.favouritesIn(from).size,
            usualBefore = book.usual.firstOrNull { it.categoryId == from },
            monthLimits = book.overrides.count { it.categoryId == from },
            budget = BudgetMerge.plan(from, into, book),
        )
    }

    /**
     * Moves everything filed under [from] to [into], then removes [from]. No amount, date or
     * account changes. All of it happens, or none of it.
     */
    suspend fun merge(from: Long, into: Long): MergeResult = db.withTransaction {
        val (a, b) = pair(from, into) ?: return@withTransaction MergeResult.Rejected("These two can't be merged")
        val now = clock()
        val budgets = db.budgetDao()
        val book = BudgetBook(budgets.getAll(), budgets.getOverrides())
        val plan = BudgetMerge.plan(from, into, book)
        val moved = MergeUndo.Moved(dao.transactionsIn(from), dao.subscriptionsIn(from), dao.recurringIn(from), dao.favouritesIn(from))
        dao.moveTransactions(from, into, now)
        dao.moveSubscriptions(from, into, now)
        dao.moveRecurring(from, into, now)
        dao.moveFavourites(from, into, now)
        plan.usual?.let { u -> if (u != book.usual.first { it.id == u.id }) budgets.update(u.copy(updatedAt = now)) }
        val months = plan.months.map { m ->
            val row = m.copy(updatedAt = now)
            if (row.id == 0L) row.copy(id = budgets.insertOverride(row)) else row.also { budgets.updateOverride(it) }
        }
        dao.deleteById(from) // its own limits go with it
        // "food" is how voice entry and imports find it: whoever takes over its payments takes that too.
        val key = a.key?.takeIf { b.key == null }
        if (key != null) dao.update(b.copy(key = key))
        MergeResult.Merged(
            MergeUndo(
                from = a, into = b.id, tookKey = key != null, moved = moved,
                limits = book.usual.filter { it.categoryId == from }, monthLimits = book.overrides.filter { it.categoryId == from },
                usualBefore = book.usual.firstOrNull { it.categoryId == into }, usualAfter = plan.usual,
                monthsBefore = book.overrides.filter { it.categoryId == into }, monthsAfter = months,
            ),
        )
    }

    /**
     * Puts a merged category back with everything that was filed under it, except what has been
     * changed since. False if it can't be: its name was used again, or what it was merged into is gone.
     */
    suspend fun undoMerge(undo: MergeUndo): Boolean = db.withTransaction {
        val into = dao.getById(undo.into) ?: return@withTransaction false
        val a = undo.from
        if (dao.getById(a.id) != null || dao.findByName(a.kind.name, a.name) != null) return@withTransaction false
        if (undo.tookKey && into.key == a.key) dao.update(into.copy(key = null))
        val keyTaken = a.key != null && dao.getAll().any { it.key == a.key }
        dao.insert(if (keyTaken) a.copy(key = null) else a)
        val now = clock()
        undo.moved.transactions.chunked(IN_LIST).forEach { dao.moveTransactionsBack(it, into.id, a.id, now) }
        undo.moved.subscriptions.chunked(IN_LIST).forEach { dao.moveSubscriptionsBack(it, into.id, a.id, now) }
        undo.moved.recurring.chunked(IN_LIST).forEach { dao.moveRecurringBack(it, into.id, a.id, now) }
        undo.moved.favourites.chunked(IN_LIST).forEach { dao.moveFavouritesBack(it, into.id, a.id, now) }
        val budgets = db.budgetDao()
        // A limit set for the other one since then is the user's latest word on it.
        val usual = budgets.getForCategory(into.id)
        if (undo.usualBefore != null && usual != null && usual.amountPaise == undo.usualAfter?.amountPaise && usual.period == undo.usualAfter.period) budgets.update(undo.usualBefore)
        val monthsNow = budgets.getOverrides().associateBy { it.id }
        undo.monthsAfter.forEach { after ->
            if (monthsNow[after.id]?.amountPaise != after.amountPaise) return@forEach
            val before = undo.monthsBefore.firstOrNull { it.id == after.id }
            if (before != null) budgets.updateOverride(before) else budgets.deleteOverrideById(after.id)
        }
        undo.limits.forEach { budgets.insert(it) }
        undo.monthLimits.forEach { budgets.insertOverride(it) }
        true
    }

    /**
     * Puts the categories of [kind] in the order of [ids]. Any in use that [ids] leaves out follow
     * in the order they had, then the archived ones.
     */
    suspend fun reorder(kind: CategoryKind, ids: List<Long>) = db.withTransaction {
        val all = dao.getAll().filter { it.kind == kind }.sortedWith(compareBy({ it.archived }, { it.sortOrder }, { it.id }))
        val byId = all.associateBy { it.id }
        val first = ids.distinct().mapNotNull { byId[it] }.filter { !it.archived }
        (first + (all - first.toSet())).forEachIndexed { i, c -> if (c.sortOrder != i) dao.update(c.copy(sortOrder = i)) }
    }

    /** Both of them, if the first can be merged into the second. */
    private suspend fun pair(from: Long, into: Long): Pair<CategoryEntity, CategoryEntity>? {
        val a = dao.getById(from) ?: return null
        val b = dao.getById(into) ?: return null
        return if (a.id == b.id || a.kind != b.kind || b.archived) null else a to b
    }

    private fun validateName(name: String): String? = when {
        name.isEmpty() -> "Enter a name"
        name.length > 30 -> "Name must be 30 characters or fewer"
        else -> null
    }

    private companion object {
        /** SQLite takes a limited number of values in one statement. */
        const val IN_LIST = 500
    }
}
