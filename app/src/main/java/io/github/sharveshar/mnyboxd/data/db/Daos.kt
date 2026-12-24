// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.db

import io.github.sharveshar.mnyboxd.domain.insights.PlaceRecord
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import io.github.sharveshar.mnyboxd.domain.insights.SpendRecord
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.PaymentProvider
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.coroutines.flow.Flow

data class AccountWithBalance(
    @Embedded val account: AccountEntity,
    @ColumnInfo(name = "balance_paise") val balancePaise: Long,
)

/** Flattened row for transaction lists. All joins are parameterised; no SQL is built from strings. */
data class TransactionRow(
    val id: Long,
    val type: TransactionType,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    val description: String,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    val channel: PaymentChannel?,
    val provider: PaymentProvider?,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "to_account_id") val toAccountId: Long?,
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    @ColumnInfo(name = "refund_of_id") val refundOfId: Long?,
    @ColumnInfo(name = "instrument_account_id") val instrumentAccountId: Long?,
    @ColumnInfo(name = "account_name") val accountName: String,
    @ColumnInfo(name = "account_type") val accountType: AccountType,
    @ColumnInfo(name = "to_account_name") val toAccountName: String?,
    @ColumnInfo(name = "instrument_name") val instrumentName: String?,
    @ColumnInfo(name = "category_name") val categoryName: String?,
    @ColumnInfo(name = "category_icon") val categoryIcon: String?,
    @ColumnInfo(name = "category_color") val categoryColor: Int?,
    @ColumnInfo(name = "trip_id") val tripId: Long? = null,
    @ColumnInfo(name = "foreign_currency") val foreignCurrency: String? = null,
    @ColumnInfo(name = "foreign_amount") val foreignAmount: Long? = null,
    /** How many receipt photos it has. */
    @ColumnInfo(name = "receipts") val receipts: Int = 0,
)

private const val ROW_SELECT = """
    SELECT t.id, t.type, t.amount_paise, t.description, t.occurred_at, t.channel, t.provider,
           t.account_id, t.to_account_id, t.category_id, t.refund_of_id, t.instrument_account_id,
           a.name AS account_name, a.type AS account_type, ta.name AS to_account_name,
           ia.name AS instrument_name, c.name AS category_name, c.icon_key AS category_icon,
           c.color_index AS category_color, t.trip_id, t.foreign_currency, t.foreign_amount,
           (SELECT COUNT(*) FROM attachments x WHERE x.transaction_id = t.id) AS receipts
    FROM transactions t
    JOIN accounts a ON a.id = t.account_id
    LEFT JOIN accounts ta ON ta.id = t.to_account_id
    LEFT JOIN accounts ia ON ia.id = t.instrument_account_id
    LEFT JOIN categories c ON c.id = t.category_id
"""

@Dao
interface AccountDao {
    /**
     * Current balance of every account, computed in SQL with exact 64-bit integer sums.
     * Mirrors BalanceCalculator: income/refund add, expense/transfer-out subtract, transfer-in adds.
     */
    @Query(
        """
        SELECT a.*, a.opening_balance_paise
          + COALESCE((SELECT SUM(CASE WHEN t.type IN ('INCOME', 'REFUND') THEN t.amount_paise ELSE -t.amount_paise END)
                      FROM transactions t WHERE t.account_id = a.id), 0)
          + COALESCE((SELECT SUM(t.amount_paise) FROM transactions t
                      WHERE t.to_account_id = a.id AND t.type = 'TRANSFER'), 0) AS balance_paise
        FROM accounts a
        ORDER BY a.is_archived, a.sort_order, a.id
        """,
    )
    fun observeWithBalances(): Flow<List<AccountWithBalance>>

    /** One account's current balance; the same sum as [observeWithBalances]. */
    @Query(
        """
        SELECT a.opening_balance_paise
          + COALESCE((SELECT SUM(CASE WHEN t.type IN ('INCOME', 'REFUND') THEN t.amount_paise ELSE -t.amount_paise END)
                      FROM transactions t WHERE t.account_id = a.id), 0)
          + COALESCE((SELECT SUM(t.amount_paise) FROM transactions t
                      WHERE t.to_account_id = a.id AND t.type = 'TRANSFER'), 0)
        FROM accounts a WHERE a.id = :id
        """,
    )
    suspend fun balanceOf(id: Long): Long?

    @Query("SELECT * FROM accounts ORDER BY is_archived, sort_order, id")
    suspend fun getAll(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun getById(id: Long): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(account: AccountEntity): Long

    @Update
    suspend fun update(account: AccountEntity)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query(
        """
        SELECT (SELECT COUNT(*) FROM transactions WHERE account_id = :id OR to_account_id = :id OR instrument_account_id = :id)
             + (SELECT COUNT(*) FROM accounts WHERE linked_account_id = :id)
        """,
    )
    suspend fun countReferences(id: Long): Int

    /** Favourites and repeating entries that would have nowhere to go without it (plain ids, so nothing else stops a delete). */
    @Query(
        """
        SELECT (SELECT COUNT(*) FROM favourites WHERE account_id = :id)
             + (SELECT COUNT(*) FROM recurring WHERE account_id = :id OR to_account_id = :id)
        """,
    )
    suspend fun countPlans(id: Long): Int

    @Query("SELECT COALESCE(MAX(sort_order), 0) FROM accounts")
    suspend fun maxSortOrder(): Int

    @Query("SELECT COUNT(*) FROM accounts")
    suspend fun count(): Int

    /** Every transaction that moves money on or off a credit card, for card bills. */
    @Query(
        """
        SELECT * FROM transactions
        WHERE account_id IN (SELECT id FROM accounts WHERE type = 'CREDIT_CARD')
           OR to_account_id IN (SELECT id FROM accounts WHERE type = 'CREDIT_CARD')
        """,
    )
    fun observeCardTransactions(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE account_id = :id OR to_account_id = :id")
    suspend fun transactionsOf(id: Long): List<TransactionEntity>

    @Query(
        "UPDATE accounts SET statement_day = :statementDay, due_day = :dueDay, bill_reminders = :reminders " +
            "WHERE id = :id AND type = 'CREDIT_CARD'",
    )
    suspend fun setBillDays(id: Long, statementDay: Int?, dueDay: Int?, reminders: Boolean): Int

    @Query(
        "UPDATE accounts SET bill_for = :billFor, bill_amount_paise = :amount, bill_minimum_paise = :minimum, bill_paid = :paid " +
            "WHERE id = :id AND type = 'CREDIT_CARD'",
    )
    suspend fun setBill(id: Long, billFor: String?, amount: Long?, minimum: Long?, paid: Boolean): Int

    @Query("UPDATE accounts SET bill_reminders = :on WHERE id = :id AND type = 'CREDIT_CARD'")
    suspend fun setBillReminders(id: Long, on: Boolean): Int

    /** Saves that the reminder meant for [at] went out; false if a later one already had. */
    @Query("UPDATE accounts SET reminded_at = :at WHERE id = :id AND (reminded_at IS NULL OR reminded_at < :at)")
    suspend fun markReminded(id: Long, at: Long): Int

    @Query("UPDATE accounts SET limit_alerted = :alerted WHERE id = :id AND limit_alerted <> :alerted")
    suspend fun setLimitAlerted(id: Long, alerted: Boolean): Int
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY is_archived, kind, sort_order, id")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories")
    suspend fun getAll(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun getById(id: Long): CategoryEntity?

    @Query("SELECT * FROM categories WHERE kind = :kind AND name = :name COLLATE NOCASE LIMIT 1")
    suspend fun findByName(kind: String, name: String): CategoryEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(category: CategoryEntity): Long

    @Update
    suspend fun update(category: CategoryEntity)

    @Query("SELECT COUNT(*) FROM transactions WHERE category_id = :id")
    suspend fun countTransactions(id: Long): Int

    /** Favourites and repeating entries filed under it (plain ids, so nothing else stops a delete). */
    @Query("SELECT (SELECT COUNT(*) FROM favourites WHERE category_id = :id) + (SELECT COUNT(*) FROM recurring WHERE category_id = :id)")
    suspend fun countPlans(id: Long): Int

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT COALESCE(MAX(sort_order), 0) FROM categories")
    suspend fun maxSortOrder(): Int

    // Merging: what is filed under one category, moved to another, and moved back by Undo.

    @Query("SELECT id FROM transactions WHERE category_id = :id")
    suspend fun transactionsIn(id: Long): List<Long>

    @Query("UPDATE transactions SET category_id = :into, updated_at = :now WHERE category_id = :from")
    suspend fun moveTransactions(from: Long, into: Long, now: Long)

    @Query("UPDATE transactions SET category_id = :to, updated_at = :now WHERE id IN (:ids) AND category_id = :from")
    suspend fun moveTransactionsBack(ids: List<Long>, from: Long, to: Long, now: Long)

    @Query("SELECT id FROM subscriptions WHERE category_id = :id")
    suspend fun subscriptionsIn(id: Long): List<Long>

    @Query("UPDATE subscriptions SET category_id = :into, updated_at = :now WHERE category_id = :from")
    suspend fun moveSubscriptions(from: Long, into: Long, now: Long)

    @Query("UPDATE subscriptions SET category_id = :to, updated_at = :now WHERE id IN (:ids) AND category_id = :from")
    suspend fun moveSubscriptionsBack(ids: List<Long>, from: Long, to: Long, now: Long)

    @Query("SELECT id FROM recurring WHERE category_id = :id")
    suspend fun recurringIn(id: Long): List<Long>

    @Query("UPDATE recurring SET category_id = :into, updated_at = :now WHERE category_id = :from")
    suspend fun moveRecurring(from: Long, into: Long, now: Long)

    @Query("UPDATE recurring SET category_id = :to, updated_at = :now WHERE id IN (:ids) AND category_id = :from")
    suspend fun moveRecurringBack(ids: List<Long>, from: Long, to: Long, now: Long)

    @Query("SELECT id FROM favourites WHERE category_id = :id")
    suspend fun favouritesIn(id: Long): List<Long>

    @Query("UPDATE favourites SET category_id = :into, updated_at = :now WHERE category_id = :from")
    suspend fun moveFavourites(from: Long, into: Long, now: Long)

    @Query("UPDATE favourites SET category_id = :to, updated_at = :now WHERE id IN (:ids) AND category_id = :from")
    suspend fun moveFavouritesBack(ids: List<Long>, from: Long, to: Long, now: Long)

    /** Most recently used expense categories, newest first. */
    @Query(
        """
        SELECT category_id FROM transactions
        WHERE category_id IS NOT NULL AND type = :type
        GROUP BY category_id ORDER BY MAX(occurred_at) DESC LIMIT :limit
        """,
    )
    fun observeRecentlyUsed(type: String, limit: Int): Flow<List<Long>>
}

@Dao
interface TransactionDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(transaction: TransactionEntity): Long

    @Update
    suspend fun update(transaction: TransactionEntity)

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun getById(id: Long): TransactionEntity?

    // Changing many at once; callers keep the lists short enough for SQLite.
    @Query("SELECT * FROM transactions WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<TransactionEntity>

    @Update
    suspend fun updateAll(transactions: List<TransactionEntity>)

    @Query("DELETE FROM transactions WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("SELECT * FROM transactions WHERE refund_of_id IN (:ids)")
    suspend fun refundsOf(ids: List<Long>): List<TransactionEntity>

    @Query("SELECT id FROM transactions WHERE client_ref = :clientRef")
    suspend fun findIdByClientRef(clientRef: String): Long?

    @Query("SELECT COALESCE(SUM(amount_paise), 0) FROM transactions WHERE refund_of_id = :originalId AND type = 'REFUND' AND id != :excludeId")
    suspend fun refundedTotal(originalId: Long, excludeId: Long): Long

    @Query("SELECT COUNT(*) FROM transactions WHERE refund_of_id = :id")
    suspend fun countRefundsOf(id: Long): Int

    @Query("$ROW_SELECT WHERE t.id = :id")
    fun observeRow(id: Long): Flow<TransactionRow?>

    @Query("$ROW_SELECT ORDER BY t.occurred_at DESC, t.id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TransactionRow>>

    @Query("$ROW_SELECT WHERE t.refund_of_id = :originalId ORDER BY t.occurred_at")
    fun observeRefundsOf(originalId: Long): Flow<List<TransactionRow>>

    /**
     * Filtered history. [query] must already be a LIKE pattern with %, _ and \ escaped
     * (see TransactionRepository.likePattern). Every value is bound as a parameter.
     */
    @Query(
        """
        $ROW_SELECT
        WHERE (:type IS NULL OR t.type = :type)
          AND (:accountId IS NULL OR t.account_id = :accountId OR t.to_account_id = :accountId OR t.instrument_account_id = :accountId)
          AND (:categoryId IS NULL OR t.category_id = :categoryId)
          AND (:tripId IS NULL OR t.trip_id = :tripId)
          AND (:minPaise IS NULL OR t.amount_paise >= :minPaise)
          AND (:maxPaise IS NULL OR t.amount_paise <= :maxPaise)
          AND t.occurred_at >= :fromMillis AND t.occurred_at < :toMillis
          AND (:query IS NULL
               OR t.description LIKE :query ESCAPE '\'
               OR c.name LIKE :query ESCAPE '\'
               OR a.name LIKE :query ESCAPE '\'
               OR (:amountPaise IS NOT NULL AND t.amount_paise = :amountPaise))
        ORDER BY t.occurred_at DESC, t.id DESC
        LIMIT :limit
        """,
    )
    fun observeFiltered(
        type: String?,
        accountId: Long?,
        categoryId: Long?,
        fromMillis: Long,
        toMillis: Long,
        query: String?,
        amountPaise: Long?,
        limit: Int,
        tripId: Long? = null,
        minPaise: Long? = null,
        maxPaise: Long? = null,
    ): Flow<List<TransactionRow>>

    @Query(
        """
        SELECT type, amount_paise AS amountPaise, category_id AS categoryId, channel, occurred_at AS occurredAt
        FROM transactions
        WHERE type IN ('EXPENSE', 'REFUND', 'INCOME') AND occurred_at >= :fromMillis AND occurred_at < :toMillis
        """,
    )
    fun observeSpendRecords(fromMillis: Long, toMillis: Long): Flow<List<SpendRecord>>

    @Query(
        """
        SELECT type, amount_paise AS amountPaise, category_id AS categoryId, channel, occurred_at AS occurredAt
        FROM transactions
        WHERE type IN ('EXPENSE', 'REFUND', 'INCOME') AND occurred_at >= :fromMillis AND occurred_at < :toMillis
        """,
    )
    suspend fun getSpendRecords(fromMillis: Long, toMillis: Long): List<SpendRecord>

    /** Every expense and refund with its note, for Top places. A refund goes with what it refunds. */
    @Query(
        """
        SELECT t.id AS id, t.type AS type, t.amount_paise AS amountPaise, COALESCE(o.description, t.description) AS note,
               CASE WHEN o.id IS NULL THEN t.category_id ELSE o.category_id END AS categoryId, t.occurred_at AS occurredAt
        FROM transactions t LEFT JOIN transactions o ON o.id = t.refund_of_id
        WHERE t.type IN ('EXPENSE', 'REFUND')
        """,
    )
    fun observePlaceRecords(): Flow<List<PlaceRecord>>

    @Query("$ROW_SELECT WHERE t.id IN (:ids) ORDER BY t.occurred_at DESC, t.id DESC")
    fun observeRows(ids: List<Long>): Flow<List<TransactionRow>>

    /** Notes and their categories, newest first. */
    @Query(
        """
        SELECT description AS note, category_id AS categoryId, type FROM transactions
        WHERE description != '' AND category_id IS NOT NULL AND type IN ('EXPENSE', 'INCOME')
        ORDER BY occurred_at DESC, id DESC LIMIT :limit
        """,
    )
    suspend fun notedCategories(limit: Int): List<NotedCategory>

    @Query("SELECT * FROM transactions ORDER BY occurred_at, id")
    suspend fun getAll(): List<TransactionEntity>

    @Query("SELECT COUNT(*) FROM transactions")
    fun observeCount(): Flow<Int>

    /** When a transaction was last added or edited (null with none); the Data Safety reminder's "since the backup". */
    @Query("SELECT MAX(updated_at) FROM transactions")
    suspend fun lastChangedAt(): Long?

    @Query("$ROW_SELECT ORDER BY t.occurred_at, t.id")
    suspend fun getAllRows(): List<TransactionRow>

    @Query("$ROW_SELECT WHERE t.trip_id = :tripId ORDER BY t.occurred_at DESC, t.id DESC")
    fun observeTrip(tripId: Long): Flow<List<TransactionRow>>

    /** Every row from [fromMillis] to before [toMillis], oldest first (the calendar, the recap). */
    @Query("$ROW_SELECT WHERE t.occurred_at >= :fromMillis AND t.occurred_at < :toMillis ORDER BY t.occurred_at, t.id")
    fun observeBetween(fromMillis: Long, toMillis: Long): Flow<List<TransactionRow>>

    /** The first one of this kind and amount from [fromMillis] to before [toMillis], for "already recorded". */
    @Query("$ROW_SELECT WHERE t.type = :type AND t.amount_paise = :amountPaise AND t.occurred_at >= :fromMillis AND t.occurred_at < :toMillis ORDER BY t.occurred_at, t.id LIMIT 1")
    suspend fun firstLike(type: TransactionType, amountPaise: Long, fromMillis: Long, toMillis: Long): TransactionRow?

    @Query("SELECT client_ref FROM transactions WHERE client_ref IN (:refs)")
    suspend fun existingRefs(refs: List<String>): List<String>

    @Query("UPDATE transactions SET trip_id = :tripId WHERE id = :id")
    suspend fun setTrip(id: Long, tripId: Long?)
}

/** A note and the category it was filed under, for guessing the next one. */
data class NotedCategory(val note: String, val categoryId: Long, val type: TransactionType)

@Dao
interface FavouriteDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(item: FavouriteEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(items: List<FavouriteEntity>)

    @Update
    suspend fun update(item: FavouriteEntity)

    @Query("DELETE FROM favourites WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM favourites")
    suspend fun deleteAll()

    @Query("SELECT * FROM favourites WHERE id = :id")
    suspend fun get(id: Long): FavouriteEntity?

    @Query("SELECT * FROM favourites ORDER BY sort_order, id")
    fun observeAll(): Flow<List<FavouriteEntity>>

    @Query("SELECT * FROM favourites ORDER BY sort_order, id")
    suspend fun getAll(): List<FavouriteEntity>
}

@Dao
interface RecurringDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(item: RecurringEntity): Long

    @Update
    suspend fun update(item: RecurringEntity)

    @Query("DELETE FROM recurring WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM recurring WHERE id = :id")
    suspend fun get(id: Long): RecurringEntity?

    @Query("SELECT * FROM recurring WHERE id = :id")
    fun observe(id: Long): Flow<RecurringEntity?>

    @Query("SELECT * FROM recurring ORDER BY status, next_date, id")
    fun observeAll(): Flow<List<RecurringEntity>>

    @Query("SELECT * FROM recurring ORDER BY id")
    suspend fun getAll(): List<RecurringEntity>

    @Query("SELECT * FROM recurring WHERE status = 'ACTIVE' AND next_date <= :today ORDER BY next_date, id")
    suspend fun due(today: String): List<RecurringEntity>

    @Query("SELECT * FROM recurring WHERE status = 'ACTIVE' AND auto_add = 0 AND next_date <= :today ORDER BY next_date, id")
    fun observeWaiting(today: String): Flow<List<RecurringEntity>>

    /** Transactions it has added: client_ref "recurring:<id>:<date>". */
    @Query("$ROW_SELECT WHERE t.client_ref LIKE 'recurring:' || :id || ':%' ORDER BY t.occurred_at DESC, t.id DESC LIMIT 24")
    fun observeAdded(id: Long): Flow<List<TransactionRow>>
}

@Dao
interface TripDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(item: TripEntity): Long

    @Update
    suspend fun update(item: TripEntity)

    @Query("SELECT * FROM trips WHERE id = :id")
    suspend fun get(id: Long): TripEntity?

    @Query("SELECT * FROM trips WHERE id = :id")
    fun observe(id: Long): Flow<TripEntity?>

    @Query("SELECT * FROM trips ORDER BY is_archived, start_date DESC, id DESC")
    fun observeAll(): Flow<List<TripEntity>>

    @Query("SELECT * FROM trips ORDER BY id")
    suspend fun getAll(): List<TripEntity>

    /** Untags its transactions, then deletes the trip; the transactions themselves stay. */
    @Query("UPDATE transactions SET trip_id = NULL WHERE trip_id = :id")
    suspend fun untag(id: Long)

    @Query("DELETE FROM trips WHERE id = :id")
    suspend fun delete(id: Long)

    /** Spending (expenses less refunds) per trip, in rupees. */
    @Query(
        """
        SELECT trip_id AS tripId,
               COALESCE(SUM(CASE WHEN type = 'EXPENSE' THEN amount_paise WHEN type = 'REFUND' THEN -amount_paise ELSE 0 END), 0) AS spentPaise,
               COUNT(*) AS count
        FROM transactions WHERE trip_id IS NOT NULL GROUP BY trip_id
        """,
    )
    fun observeTotals(): Flow<List<TripTotal>>
}

data class TripTotal(val tripId: Long, val spentPaise: Long, val count: Int)

@Dao
interface AttachmentDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(item: AttachmentEntity): Long

    @Query("SELECT * FROM attachments WHERE transaction_id = :transactionId ORDER BY created_at, id")
    fun observeFor(transactionId: Long): Flow<List<AttachmentEntity>>

    @Query("SELECT * FROM attachments WHERE id = :id")
    suspend fun get(id: Long): AttachmentEntity?

    @Query("DELETE FROM attachments WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM attachments ORDER BY id")
    suspend fun getAll(): List<AttachmentEntity>

    /** Photos whose transaction has been deleted. */
    @Query("SELECT * FROM attachments WHERE transaction_id NOT IN (SELECT id FROM transactions)")
    suspend fun orphans(): List<AttachmentEntity>

    @Query("DELETE FROM attachments")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(items: List<AttachmentEntity>)
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets")
    fun observeAll(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets")
    suspend fun getAll(): List<BudgetEntity>

    @Query("SELECT * FROM budgets WHERE category_id IS NULL LIMIT 1")
    suspend fun getOverall(): BudgetEntity?

    @Query("SELECT * FROM budgets WHERE category_id = :categoryId LIMIT 1")
    suspend fun getForCategory(categoryId: Long): BudgetEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(budget: BudgetEntity): Long

    @Update
    suspend fun update(budget: BudgetEntity)

    @Query("DELETE FROM budgets WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM budget_overrides")
    fun observeOverrides(): Flow<List<BudgetOverrideEntity>>

    @Query("SELECT * FROM budget_overrides ORDER BY id")
    suspend fun getOverrides(): List<BudgetOverrideEntity>

    @Query("SELECT * FROM budget_overrides WHERE month = :month")
    suspend fun getOverridesFor(month: String): List<BudgetOverrideEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertOverride(override: BudgetOverrideEntity): Long

    @Update
    suspend fun updateOverride(override: BudgetOverrideEntity)

    @Query("DELETE FROM budget_overrides WHERE id = :id")
    suspend fun deleteOverrideById(id: Long)
}

/** A goal with what's saved in it: deposits minus withdrawals, summed exactly in SQL. */
data class GoalWithSaved(
    @Embedded val goal: SavingsGoalEntity,
    @ColumnInfo(name = "saved_paise") val savedPaise: Long,
)

private const val GOAL_SELECT = """
    SELECT g.*, COALESCE((SELECT SUM(CASE WHEN c.kind = 'DEPOSIT' THEN c.amount_paise ELSE -c.amount_paise END)
                          FROM goal_contributions c WHERE c.goal_id = g.id), 0) AS saved_paise
    FROM savings_goals g
"""

@Dao
interface GoalDao {
    @Query("$GOAL_SELECT ORDER BY g.is_archived, g.sort_order, g.id")
    fun observeAll(): Flow<List<GoalWithSaved>>

    @Query("$GOAL_SELECT WHERE g.id = :id")
    fun observe(id: Long): Flow<GoalWithSaved?>

    @Query("SELECT * FROM savings_goals WHERE id = :id")
    suspend fun getById(id: Long): SavingsGoalEntity?

    @Query("SELECT * FROM savings_goals ORDER BY id")
    suspend fun getAll(): List<SavingsGoalEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(goal: SavingsGoalEntity): Long

    @Update
    suspend fun update(goal: SavingsGoalEntity)

    /** Its contributions go with it (ON DELETE CASCADE). */
    @Query("DELETE FROM savings_goals WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("SELECT COALESCE(MAX(sort_order), 0) FROM savings_goals")
    suspend fun maxSortOrder(): Int

    @Query("SELECT COALESCE(SUM(CASE WHEN kind = 'DEPOSIT' THEN amount_paise ELSE -amount_paise END), 0) FROM goal_contributions WHERE goal_id = :goalId")
    suspend fun savedPaise(goalId: Long): Long

    @Query("SELECT * FROM goal_contributions WHERE goal_id = :goalId ORDER BY occurred_at DESC, id DESC")
    fun observeContributions(goalId: Long): Flow<List<GoalContributionEntity>>

    @Query("SELECT * FROM goal_contributions WHERE id = :id")
    suspend fun getContribution(id: Long): GoalContributionEntity?

    @Query("SELECT * FROM goal_contributions ORDER BY id")
    suspend fun getAllContributions(): List<GoalContributionEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertContribution(contribution: GoalContributionEntity): Long

    @Query("DELETE FROM goal_contributions WHERE id = :id")
    suspend fun deleteContribution(id: Long): Int
}

/** A subscription with the names it shows: its category and account, when they still exist. */
data class SubscriptionRow(
    @Embedded val subscription: SubscriptionEntity,
    @ColumnInfo(name = "category_name") val categoryName: String?,
    @ColumnInfo(name = "category_icon") val categoryIcon: String?,
    @ColumnInfo(name = "category_color") val categoryColor: Int?,
    @ColumnInfo(name = "account_name") val accountName: String?,
)

/** A payment with the expense recorded for it, if any (found by its client_ref; see SubscriptionRepository.expenseRef). */
data class SubscriptionPaymentRow(
    @Embedded val payment: SubscriptionPaymentEntity,
    @ColumnInfo(name = "expense_id") val expenseId: Long?,
    @ColumnInfo(name = "expense_amount_paise") val expenseAmountPaise: Long?,
)

private const val SUBSCRIPTION_SELECT = """
    SELECT s.*, c.name AS category_name, c.icon_key AS category_icon, c.color_index AS category_color, a.name AS account_name
    FROM subscriptions s
    LEFT JOIN categories c ON c.id = s.category_id
    LEFT JOIN accounts a ON a.id = s.account_id
"""

private const val PAYMENT_SELECT = """
    SELECT p.*, t.id AS expense_id, t.amount_paise AS expense_amount_paise
    FROM subscription_payments p
    LEFT JOIN transactions t ON t.client_ref = 'subscription-payment:' || p.id
"""

@Dao
interface SubscriptionDao {
    @Query("$SUBSCRIPTION_SELECT ORDER BY s.next_due, s.name COLLATE NOCASE, s.id")
    fun observeAll(): Flow<List<SubscriptionRow>>

    @Query("$SUBSCRIPTION_SELECT WHERE s.id = :id")
    fun observe(id: Long): Flow<SubscriptionRow?>

    @Query("SELECT * FROM subscriptions ORDER BY id")
    suspend fun getAll(): List<SubscriptionEntity>

    @Query("SELECT * FROM subscriptions WHERE id = :id")
    suspend fun getById(id: Long): SubscriptionEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(subscription: SubscriptionEntity): Long

    @Update
    suspend fun update(subscription: SubscriptionEntity)

    /** Its payment history goes with it (ON DELETE CASCADE). Transactions are never touched. */
    @Query("DELETE FROM subscriptions WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("UPDATE subscriptions SET reminded_for = :due WHERE id = :id AND next_due = :due")
    suspend fun markReminded(id: Long, due: String): Int

    @Query("$PAYMENT_SELECT WHERE p.subscription_id = :subscriptionId ORDER BY p.due_date DESC, p.id DESC")
    fun observePayments(subscriptionId: Long): Flow<List<SubscriptionPaymentRow>>

    @Query("$PAYMENT_SELECT WHERE p.id = :id")
    suspend fun getPaymentRow(id: Long): SubscriptionPaymentRow?

    @Query("SELECT * FROM subscription_payments WHERE subscription_id = :subscriptionId AND due_date = :dueDate")
    suspend fun findPayment(subscriptionId: Long, dueDate: String): SubscriptionPaymentEntity?

    @Query("SELECT MAX(due_date) FROM subscription_payments WHERE subscription_id = :subscriptionId")
    suspend fun latestPaidDue(subscriptionId: Long): String?

    @Query("SELECT * FROM subscription_payments ORDER BY id")
    suspend fun getAllPayments(): List<SubscriptionPaymentEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPayment(payment: SubscriptionPaymentEntity): Long

    @Query("DELETE FROM subscription_payments WHERE id = :id")
    suspend fun deletePayment(id: Long): Int
}

/** A loan with what's been repaid, summed exactly in SQL, and the name of its account if it still exists. */
data class LoanRow(
    @Embedded val loan: LoanEntity,
    @ColumnInfo(name = "repaid_paise") val repaidPaise: Long,
    @ColumnInfo(name = "repayment_count") val repaymentCount: Int,
    @ColumnInfo(name = "account_name") val accountName: String?,
)

/** A repayment with the name of its account, if it still exists. */
data class LoanRepaymentRow(
    @Embedded val repayment: LoanRepaymentEntity,
    @ColumnInfo(name = "account_name") val accountName: String?,
)

private const val LOAN_SELECT = """
    SELECT l.*,
           COALESCE((SELECT SUM(r.amount_paise) FROM loan_repayments r WHERE r.loan_id = l.id), 0) AS repaid_paise,
           (SELECT COUNT(*) FROM loan_repayments r WHERE r.loan_id = l.id) AS repayment_count,
           a.name AS account_name
    FROM loans l
    LEFT JOIN accounts a ON a.id = l.account_id
"""

@Dao
interface LoanDao {
    @Query("$LOAN_SELECT ORDER BY l.date DESC, l.id DESC")
    fun observeAll(): Flow<List<LoanRow>>

    /** The friends' shares of a split expense. */
    @Query("$LOAN_SELECT WHERE l.split_of = :ref ORDER BY l.id")
    fun observeSplit(ref: String): Flow<List<LoanRow>>

    @Query("$LOAN_SELECT WHERE l.id = :id")
    fun observe(id: Long): Flow<LoanRow?>

    @Query("$LOAN_SELECT WHERE l.id = :id")
    suspend fun getRow(id: Long): LoanRow?

    @Query("SELECT * FROM loans ORDER BY id")
    suspend fun getAll(): List<LoanEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(loan: LoanEntity): Long

    @Update
    suspend fun update(loan: LoanEntity)

    /** Repayments go with it (ON DELETE CASCADE). */
    @Query("DELETE FROM loans WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query(
        """
        SELECT r.*, a.name AS account_name FROM loan_repayments r LEFT JOIN accounts a ON a.id = r.account_id
        WHERE r.loan_id = :loanId ORDER BY r.date DESC, r.id DESC
        """,
    )
    fun observeRepayments(loanId: Long): Flow<List<LoanRepaymentRow>>

    @Query("SELECT * FROM loan_repayments WHERE loan_id = :loanId ORDER BY id")
    suspend fun getRepayments(loanId: Long): List<LoanRepaymentEntity>

    @Query("SELECT * FROM loan_repayments WHERE id = :id")
    suspend fun getRepayment(id: Long): LoanRepaymentEntity?

    @Query("SELECT * FROM loan_repayments ORDER BY id")
    suspend fun getAllRepayments(): List<LoanRepaymentEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRepayment(repayment: LoanRepaymentEntity): Long

    @Query("DELETE FROM loan_repayments WHERE id = :id")
    suspend fun deleteRepayment(id: Long): Int

    @Query("SELECT * FROM loan_ledger WHERE id = 1")
    suspend fun ledger(): LoanLedgerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setLedger(ledger: LoanLedgerEntity)
}

/** Bulk operations used only by backup restore, always inside a single transaction. */
@Dao
interface MaintenanceDao {
    @Query("DELETE FROM transactions WHERE refund_of_id IS NOT NULL")
    suspend fun deleteRefunds()

    @Query("DELETE FROM transactions")
    suspend fun deleteTransactions()

    @Query("DELETE FROM budgets")
    suspend fun deleteBudgets()

    @Query("DELETE FROM budget_overrides")
    suspend fun deleteBudgetOverrides()

    @Query("DELETE FROM accounts WHERE linked_account_id IS NOT NULL")
    suspend fun deleteLinkedAccounts()

    @Query("DELETE FROM accounts")
    suspend fun deleteAccounts()

    @Query("DELETE FROM categories")
    suspend fun deleteCategories()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAccounts(items: List<AccountEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCategories(items: List<CategoryEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTransactions(items: List<TransactionEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertBudgets(items: List<BudgetEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertBudgetOverrides(items: List<BudgetOverrideEntity>)

    /** Contributions go with their goals (ON DELETE CASCADE). */
    @Query("DELETE FROM savings_goals")
    suspend fun deleteGoals()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertGoals(items: List<SavingsGoalEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertGoalContributions(items: List<GoalContributionEntity>)

    /** Payments go with their subscriptions (ON DELETE CASCADE). */
    @Query("DELETE FROM subscriptions")
    suspend fun deleteSubscriptions()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSubscriptions(items: List<SubscriptionEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSubscriptionPayments(items: List<SubscriptionPaymentEntity>)

    /** Repayments go with their loans (ON DELETE CASCADE). */
    @Query("DELETE FROM loans")
    suspend fun deleteLoans()

    @Query("DELETE FROM loan_ledger")
    suspend fun deleteLoanLedger()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLoans(items: List<LoanEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLoanRepayments(items: List<LoanRepaymentEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLoanLedger(item: LoanLedgerEntity)

    @Query("DELETE FROM recurring")
    suspend fun deleteRecurring()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRecurring(items: List<RecurringEntity>)

    @Query("DELETE FROM trips")
    suspend fun deleteTrips()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTrips(items: List<TripEntity>)
}
