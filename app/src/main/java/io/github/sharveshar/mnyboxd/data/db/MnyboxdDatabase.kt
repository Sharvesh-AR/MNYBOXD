// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase.CONFLICT_ABORT
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.StableNames

@Database(
    entities = [
        AccountEntity::class, CategoryEntity::class, TransactionEntity::class, BudgetEntity::class, BudgetOverrideEntity::class,
        SavingsGoalEntity::class, GoalContributionEntity::class, SubscriptionEntity::class, SubscriptionPaymentEntity::class,
        LoanEntity::class, LoanRepaymentEntity::class, LoanLedgerEntity::class,
        RecurringEntity::class, TripEntity::class, AttachmentEntity::class, FavouriteEntity::class,
    ],
    version = MnyboxdDatabase.VERSION,
    exportSchema = true,
)
abstract class MnyboxdDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun budgetDao(): BudgetDao
    abstract fun maintenanceDao(): MaintenanceDao
    abstract fun goalDao(): GoalDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun loanDao(): LoanDao
    abstract fun recurringDao(): RecurringDao
    abstract fun favouriteDao(): FavouriteDao
    abstract fun tripDao(): TripDao
    abstract fun attachmentDao(): AttachmentDao

    companion object {
        const val VERSION = 10
        const val FILE_NAME = StableNames.DATABASE_FILE

        /**
         * Migrations, newest last. Room is never configured with destructive fallback: if a
         * migration is missing the open fails and the app shows a recovery screen instead of
         * deleting financial data.
         */
        val MIGRATIONS = arrayOf<androidx.room.migration.Migration>(
            // 2: budgets for one particular month (budget_overrides). Nothing existing changes.
            object : androidx.room.migration.Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `budget_overrides` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `month` TEXT NOT NULL, " +
                            "`category_id` INTEGER, `amount_paise` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                            "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_budget_overrides_month_category_id` ON `budget_overrides` (`month`, `category_id`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_budget_overrides_category_id` ON `budget_overrides` (`category_id`)")
                }
            },
            // 3: daily and weekly budgets. Every existing budget stays monthly.
            object : androidx.room.migration.Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `budgets` ADD COLUMN `period` TEXT NOT NULL DEFAULT 'MONTHLY'")
                }
            },
            // 4: savings goals and their contributions. Two new tables; nothing existing changes.
            object : androidx.room.migration.Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `savings_goals` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                            "`target_paise` INTEGER NOT NULL, `description` TEXT NOT NULL, `icon_key` TEXT NOT NULL, `target_date` TEXT, " +
                            "`status` TEXT NOT NULL, `is_archived` INTEGER NOT NULL, `sort_order` INTEGER NOT NULL, " +
                            "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL)",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_savings_goals_is_archived` ON `savings_goals` (`is_archived`)")
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `goal_contributions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `goal_id` INTEGER NOT NULL, " +
                            "`kind` TEXT NOT NULL, `amount_paise` INTEGER NOT NULL, `note` TEXT NOT NULL, `occurred_at` INTEGER NOT NULL, " +
                            "`created_at` INTEGER NOT NULL, " +
                            "FOREIGN KEY(`goal_id`) REFERENCES `savings_goals`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_goal_contributions_goal_id` ON `goal_contributions` (`goal_id`)")
                }
            },
            // 5: subscriptions and their payment history. Two new tables; nothing existing changes.
            object : androidx.room.migration.Migration(4, 5) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `subscriptions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                            "`amount_paise` INTEGER NOT NULL, `frequency` TEXT NOT NULL, `next_due` TEXT NOT NULL, `billing_day` INTEGER NOT NULL, " +
                            "`category_id` INTEGER, `account_id` INTEGER, `description` TEXT NOT NULL, `remind_days_before` INTEGER, " +
                            "`reminded_for` TEXT, `status` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL)",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_subscriptions_status` ON `subscriptions` (`status`)")
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `subscription_payments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`subscription_id` INTEGER NOT NULL, `due_date` TEXT NOT NULL, `amount_paise` INTEGER NOT NULL, `paid_on` TEXT NOT NULL, " +
                            "`created_at` INTEGER NOT NULL, " +
                            "FOREIGN KEY(`subscription_id`) REFERENCES `subscriptions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                    db.execSQL(
                        "CREATE UNIQUE INDEX IF NOT EXISTS `index_subscription_payments_subscription_id_due_date` " +
                            "ON `subscription_payments` (`subscription_id`, `due_date`)",
                    )
                }
            },
            // 6: money lent and borrowed, its repayments, and which account holds loan money.
            // Three new tables; nothing existing changes.
            object : androidx.room.migration.Migration(5, 6) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `loans` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `kind` TEXT NOT NULL, " +
                            "`person` TEXT NOT NULL, `amount_paise` INTEGER NOT NULL, `date` TEXT NOT NULL, `due_date` TEXT, " +
                            "`description` TEXT NOT NULL, `account_id` INTEGER, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL)",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_loans_kind` ON `loans` (`kind`)")
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `loan_repayments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `loan_id` INTEGER NOT NULL, " +
                            "`amount_paise` INTEGER NOT NULL, `date` TEXT NOT NULL, `note` TEXT NOT NULL, `account_id` INTEGER, " +
                            "`created_at` INTEGER NOT NULL, " +
                            "FOREIGN KEY(`loan_id`) REFERENCES `loans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_loan_repayments_loan_id` ON `loan_repayments` (`loan_id`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `loan_ledger` (`id` INTEGER NOT NULL, `account_id` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                }
            },
            // 7: credit card bills: statement and due days, the bill as the user sees it, reminders.
            // New columns on accounts only; every existing account keeps its values.
            object : androidx.room.migration.Migration(6, 7) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `accounts` ADD COLUMN `statement_day` INTEGER")
                    db.execSQL("ALTER TABLE `accounts` ADD COLUMN `due_day` INTEGER")
                    db.execSQL("ALTER TABLE `accounts` ADD COLUMN `bill_reminders` INTEGER NOT NULL DEFAULT 1")
                    db.execSQL("ALTER TABLE `accounts` ADD COLUMN `bill_for` TEXT")
                    db.execSQL("ALTER TABLE `accounts` ADD COLUMN `bill_amount_paise` INTEGER")
                    db.execSQL("ALTER TABLE `accounts` ADD COLUMN `bill_minimum_paise` INTEGER")
                    db.execSQL("ALTER TABLE `accounts` ADD COLUMN `bill_paid` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE `accounts` ADD COLUMN `reminded_at` INTEGER")
                    db.execSQL("ALTER TABLE `accounts` ADD COLUMN `limit_alerted` INTEGER NOT NULL DEFAULT 0")
                }
            },
            // 8: repeating transactions, trips and other currencies, receipt photos, split expenses.
            // New tables, and new nullable columns on transactions and loans; nothing existing changes.
            object : androidx.room.migration.Migration(7, 8) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `trip_id` INTEGER")
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `foreign_currency` TEXT")
                    db.execSQL("ALTER TABLE `transactions` ADD COLUMN `foreign_amount` INTEGER")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_trip_id` ON `transactions` (`trip_id`)")
                    db.execSQL("ALTER TABLE `loans` ADD COLUMN `split_of` TEXT")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `recurring` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `amount_paise` INTEGER NOT NULL, `account_id` INTEGER NOT NULL, `to_account_id` INTEGER, `category_id` INTEGER, `channel` TEXT, `provider` TEXT, `description` TEXT NOT NULL, `every` TEXT NOT NULL, `repeat_interval` INTEGER NOT NULL, `anchor_day` INTEGER NOT NULL, `next_date` TEXT NOT NULL, `end_date` TEXT, `auto_add` INTEGER NOT NULL, `status` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_status` ON `recurring` (`status`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_next_date` ON `recurring` (`next_date`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `trips` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `currency` TEXT, `start_date` TEXT NOT NULL, `end_date` TEXT, `budget_paise` INTEGER, `is_archived` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_trips_is_archived` ON `trips` (`is_archived`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `attachments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `transaction_id` INTEGER NOT NULL, `file_name` TEXT NOT NULL, `size_bytes` INTEGER NOT NULL, `created_at` INTEGER NOT NULL)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_attachments_transaction_id` ON `attachments` (`transaction_id`)")
                }
            },
            // 9: favourites. One new table; nothing existing changes.
            object : androidx.room.migration.Migration(8, 9) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `favourites` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `type` TEXT NOT NULL, `amount_paise` INTEGER NOT NULL, `account_id` INTEGER NOT NULL, `category_id` INTEGER NOT NULL, `channel` TEXT, `provider` TEXT, `sort_order` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL)")
                }
            },
            // 10: an account's last digits, to know which one a bank's message is about. One new
            // nullable column; nothing existing changes.
            object : androidx.room.migration.Migration(9, 10) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `accounts` ADD COLUMN `last_digits` TEXT")
                }
            },
        )
    }
}

/** Default categories and the cash wallet created on first launch. */
object SeedData {
    data class SeedCategory(val key: String, val name: String, val kind: CategoryKind, val icon: String, val color: Int)

    val categories = listOf(
        SeedCategory("food", "Food & Dining", CategoryKind.EXPENSE, "restaurant", 0),
        SeedCategory("groceries", "Groceries", CategoryKind.EXPENSE, "grocery", 1),
        SeedCategory("transport", "Transport", CategoryKind.EXPENSE, "commute", 2),
        SeedCategory("fuel", "Fuel", CategoryKind.EXPENSE, "fuel", 3),
        SeedCategory("shopping", "Shopping", CategoryKind.EXPENSE, "shopping", 4),
        SeedCategory("bills", "Bills & Utilities", CategoryKind.EXPENSE, "bills", 5),
        SeedCategory("rent", "Rent & Housing", CategoryKind.EXPENSE, "home", 6),
        SeedCategory("health", "Health", CategoryKind.EXPENSE, "health", 7),
        SeedCategory("entertainment", "Entertainment", CategoryKind.EXPENSE, "movie", 8),
        SeedCategory("travel", "Travel", CategoryKind.EXPENSE, "travel", 9),
        SeedCategory("education", "Education", CategoryKind.EXPENSE, "school", 2),
        SeedCategory("personal_care", "Personal Care", CategoryKind.EXPENSE, "spa", 7),
        SeedCategory("gifts", "Gifts & Donations", CategoryKind.EXPENSE, "gift", 4),
        SeedCategory("other", "Other", CategoryKind.EXPENSE, "other", 9),
        SeedCategory("salary", "Salary", CategoryKind.INCOME, "work", 0),
        SeedCategory("business", "Business", CategoryKind.INCOME, "store", 1),
        SeedCategory("interest", "Interest", CategoryKind.INCOME, "savings", 2),
        SeedCategory("gift_income", "Gifts received", CategoryKind.INCOME, "gift", 4),
        SeedCategory("other_income", "Other income", CategoryKind.INCOME, "other", 9),
    )

    fun insertDefaults(db: SupportSQLiteDatabase, now: Long) {
        categories.forEachIndexed { index, c ->
            db.insert(
                "categories",
                CONFLICT_ABORT,
                ContentValues().apply {
                    put("key", c.key)
                    put("name", c.name)
                    put("kind", c.kind.name)
                    put("icon_key", c.icon)
                    put("color_index", c.color)
                    put("is_archived", 0)
                    put("sort_order", index)
                },
            )
        }
        db.insert(
            "accounts",
            CONFLICT_ABORT,
            ContentValues().apply {
                put("name", "Cash")
                put("institution", "")
                put("type", AccountType.CASH.name)
                put("opening_balance_paise", 0L)
                put("color_index", 0)
                put("is_archived", 0)
                put("sort_order", 0)
                put("created_at", now)
            },
        )
    }
}

/**
 * Integrity rules enforced inside SQLite itself, as a last line of defence beneath the Kotlin
 * validation. They are (re)created on every open with IF NOT EXISTS so restored and migrated
 * databases always carry them.
 */
object IntegrityTriggers {
    private const val MAX = 99_999_999_999L

    val statements = listOf(
        """CREATE TRIGGER IF NOT EXISTS trg_card_bill_ins BEFORE INSERT ON accounts
           WHEN (NEW.statement_day IS NOT NULL AND (NEW.statement_day < 1 OR NEW.statement_day > 31))
             OR (NEW.due_day IS NOT NULL AND (NEW.due_day < 1 OR NEW.due_day > 31))
             OR (NEW.bill_amount_paise IS NOT NULL AND (NEW.bill_amount_paise < 0 OR NEW.bill_amount_paise > $MAX))
             OR (NEW.bill_minimum_paise IS NOT NULL AND (NEW.bill_minimum_paise < 0 OR NEW.bill_minimum_paise > $MAX))
             OR (NEW.bill_for IS NOT NULL AND NEW.bill_for NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]')
           BEGIN SELECT RAISE(ABORT, 'invalid card bill'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_card_bill_upd BEFORE UPDATE ON accounts
           WHEN (NEW.statement_day IS NOT NULL AND (NEW.statement_day < 1 OR NEW.statement_day > 31))
             OR (NEW.due_day IS NOT NULL AND (NEW.due_day < 1 OR NEW.due_day > 31))
             OR (NEW.bill_amount_paise IS NOT NULL AND (NEW.bill_amount_paise < 0 OR NEW.bill_amount_paise > $MAX))
             OR (NEW.bill_minimum_paise IS NOT NULL AND (NEW.bill_minimum_paise < 0 OR NEW.bill_minimum_paise > $MAX))
             OR (NEW.bill_for IS NOT NULL AND NEW.bill_for NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]')
           BEGIN SELECT RAISE(ABORT, 'invalid card bill'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_tx_amount_ins BEFORE INSERT ON transactions
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX
           BEGIN SELECT RAISE(ABORT, 'invalid amount'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_tx_amount_upd BEFORE UPDATE ON transactions
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX
           BEGIN SELECT RAISE(ABORT, 'invalid amount'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_tx_shape_ins BEFORE INSERT ON transactions
           WHEN (NEW.type = 'TRANSFER' AND (NEW.to_account_id IS NULL OR NEW.to_account_id = NEW.account_id))
             OR (NEW.type <> 'TRANSFER' AND NEW.to_account_id IS NOT NULL)
             OR (NEW.type NOT IN ('EXPENSE', 'INCOME', 'TRANSFER', 'REFUND'))
             OR (NEW.refund_of_id IS NOT NULL AND NEW.type <> 'REFUND')
           BEGIN SELECT RAISE(ABORT, 'invalid transaction shape'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_tx_shape_upd BEFORE UPDATE ON transactions
           WHEN (NEW.type = 'TRANSFER' AND (NEW.to_account_id IS NULL OR NEW.to_account_id = NEW.account_id))
             OR (NEW.type <> 'TRANSFER' AND NEW.to_account_id IS NOT NULL)
             OR (NEW.type NOT IN ('EXPENSE', 'INCOME', 'TRANSFER', 'REFUND'))
             OR (NEW.refund_of_id IS NOT NULL AND NEW.type <> 'REFUND')
           BEGIN SELECT RAISE(ABORT, 'invalid transaction shape'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_tx_no_debit_card_funding BEFORE INSERT ON transactions
           WHEN (SELECT type FROM accounts WHERE id = NEW.account_id) = 'DEBIT_CARD'
             OR (SELECT type FROM accounts WHERE id = NEW.to_account_id) = 'DEBIT_CARD'
           BEGIN SELECT RAISE(ABORT, 'debit cards hold no balance'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_tx_no_debit_card_funding_upd BEFORE UPDATE ON transactions
           WHEN (SELECT type FROM accounts WHERE id = NEW.account_id) = 'DEBIT_CARD'
             OR (SELECT type FROM accounts WHERE id = NEW.to_account_id) = 'DEBIT_CARD'
           BEGIN SELECT RAISE(ABORT, 'debit cards hold no balance'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_budget_amount_ins BEFORE INSERT ON budgets
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX
           BEGIN SELECT RAISE(ABORT, 'invalid budget'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_budget_amount_upd BEFORE UPDATE ON budgets
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX
           BEGIN SELECT RAISE(ABORT, 'invalid budget'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_budget_period_ins BEFORE INSERT ON budgets
           WHEN NEW.period NOT IN ('DAILY', 'WEEKLY', 'MONTHLY')
           BEGIN SELECT RAISE(ABORT, 'invalid budget period'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_budget_period_upd BEFORE UPDATE ON budgets
           WHEN NEW.period NOT IN ('DAILY', 'WEEKLY', 'MONTHLY')
           BEGIN SELECT RAISE(ABORT, 'invalid budget period'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_budget_override_ins BEFORE INSERT ON budget_overrides
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX OR NEW.month NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]'
           BEGIN SELECT RAISE(ABORT, 'invalid budget'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_budget_override_upd BEFORE UPDATE ON budget_overrides
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX OR NEW.month NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]'
           BEGIN SELECT RAISE(ABORT, 'invalid budget'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_goal_ins BEFORE INSERT ON savings_goals
           WHEN NEW.target_paise <= 0 OR NEW.target_paise > $MAX OR NEW.status NOT IN ('ACTIVE', 'PAUSED', 'COMPLETED')
             OR length(trim(NEW.name)) = 0
             OR (NEW.target_date IS NOT NULL AND NEW.target_date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]')
           BEGIN SELECT RAISE(ABORT, 'invalid goal'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_goal_upd BEFORE UPDATE ON savings_goals
           WHEN NEW.target_paise <= 0 OR NEW.target_paise > $MAX OR NEW.status NOT IN ('ACTIVE', 'PAUSED', 'COMPLETED')
             OR length(trim(NEW.name)) = 0
             OR (NEW.target_date IS NOT NULL AND NEW.target_date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]')
           BEGIN SELECT RAISE(ABORT, 'invalid goal'); END""",
        // Contributions are positive, and a withdrawal can never take out more than the goal holds.
        """CREATE TRIGGER IF NOT EXISTS trg_goal_contribution_ins BEFORE INSERT ON goal_contributions
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX OR NEW.kind NOT IN ('DEPOSIT', 'WITHDRAWAL')
             OR (NEW.kind = 'WITHDRAWAL' AND NEW.amount_paise > COALESCE((SELECT SUM(CASE WHEN kind = 'DEPOSIT' THEN amount_paise ELSE -amount_paise END)
                                                                         FROM goal_contributions WHERE goal_id = NEW.goal_id), 0))
           BEGIN SELECT RAISE(ABORT, 'invalid contribution'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_goal_contribution_upd BEFORE UPDATE ON goal_contributions
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX OR NEW.kind NOT IN ('DEPOSIT', 'WITHDRAWAL')
           BEGIN SELECT RAISE(ABORT, 'invalid contribution'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_subscription_ins BEFORE INSERT ON subscriptions
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX OR length(trim(NEW.name)) = 0
             OR NEW.frequency NOT IN ('WEEKLY', 'MONTHLY', 'QUARTERLY', 'HALF_YEARLY', 'YEARLY')
             OR NEW.status NOT IN ('ACTIVE', 'PAUSED', 'CANCELLED')
             OR NEW.next_due NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'
             OR NEW.billing_day < 1 OR NEW.billing_day > 31
             OR (NEW.remind_days_before IS NOT NULL AND NEW.remind_days_before NOT IN (0, 1, 3, 7))
           BEGIN SELECT RAISE(ABORT, 'invalid subscription'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_subscription_upd BEFORE UPDATE ON subscriptions
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX OR length(trim(NEW.name)) = 0
             OR NEW.frequency NOT IN ('WEEKLY', 'MONTHLY', 'QUARTERLY', 'HALF_YEARLY', 'YEARLY')
             OR NEW.status NOT IN ('ACTIVE', 'PAUSED', 'CANCELLED')
             OR NEW.next_due NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'
             OR NEW.billing_day < 1 OR NEW.billing_day > 31
             OR (NEW.remind_days_before IS NOT NULL AND NEW.remind_days_before NOT IN (0, 1, 3, 7))
           BEGIN SELECT RAISE(ABORT, 'invalid subscription'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_subscription_payment_ins BEFORE INSERT ON subscription_payments
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX
             OR NEW.due_date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'
             OR NEW.paid_on NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'
           BEGIN SELECT RAISE(ABORT, 'invalid subscription payment'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_subscription_payment_upd BEFORE UPDATE ON subscription_payments
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX
             OR NEW.due_date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'
             OR NEW.paid_on NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'
           BEGIN SELECT RAISE(ABORT, 'invalid subscription payment'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_loan_ins BEFORE INSERT ON loans
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX OR length(trim(NEW.person)) = 0
             OR NEW.kind NOT IN ('LENT', 'BORROWED')
             OR NEW.date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'
             OR (NEW.due_date IS NOT NULL AND NEW.due_date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]')
           BEGIN SELECT RAISE(ABORT, 'invalid loan'); END""",
        // A loan can't be made smaller than what's already been repaid on it.
        """CREATE TRIGGER IF NOT EXISTS trg_loan_upd BEFORE UPDATE ON loans
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX OR length(trim(NEW.person)) = 0
             OR NEW.kind NOT IN ('LENT', 'BORROWED')
             OR NEW.date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'
             OR (NEW.due_date IS NOT NULL AND NEW.due_date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]')
             OR NEW.amount_paise < COALESCE((SELECT SUM(amount_paise) FROM loan_repayments WHERE loan_id = NEW.id), 0)
           BEGIN SELECT RAISE(ABORT, 'invalid loan'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_recurring_ins BEFORE INSERT ON recurring
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX
             OR NEW.type NOT IN ('EXPENSE', 'INCOME', 'TRANSFER')
             OR NEW.every NOT IN ('DAILY', 'WEEKLY', 'MONTHLY', 'YEARLY')
             OR NEW.status NOT IN ('ACTIVE', 'PAUSED')
             OR NEW.repeat_interval < 1 OR NEW.repeat_interval > 99
             OR NEW.anchor_day < 1 OR NEW.anchor_day > 31
             OR NEW.next_date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'
             OR (NEW.end_date IS NOT NULL AND NEW.end_date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]')
           BEGIN SELECT RAISE(ABORT, 'invalid repeating transaction'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_recurring_upd BEFORE UPDATE ON recurring
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX
             OR NEW.type NOT IN ('EXPENSE', 'INCOME', 'TRANSFER')
             OR NEW.every NOT IN ('DAILY', 'WEEKLY', 'MONTHLY', 'YEARLY')
             OR NEW.status NOT IN ('ACTIVE', 'PAUSED')
             OR NEW.repeat_interval < 1 OR NEW.repeat_interval > 99
             OR NEW.anchor_day < 1 OR NEW.anchor_day > 31
             OR NEW.next_date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'
             OR (NEW.end_date IS NOT NULL AND NEW.end_date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]')
           BEGIN SELECT RAISE(ABORT, 'invalid repeating transaction'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_favourite_ins BEFORE INSERT ON favourites
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX OR length(trim(NEW.name)) = 0
             OR NEW.type NOT IN ('EXPENSE', 'INCOME')
           BEGIN SELECT RAISE(ABORT, 'invalid favourite'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_favourite_upd BEFORE UPDATE ON favourites
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX OR length(trim(NEW.name)) = 0
             OR NEW.type NOT IN ('EXPENSE', 'INCOME')
           BEGIN SELECT RAISE(ABORT, 'invalid favourite'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_trip_ins BEFORE INSERT ON trips
           WHEN length(trim(NEW.name)) = 0 OR NEW.start_date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'
             OR (NEW.end_date IS NOT NULL AND (NEW.end_date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]' OR NEW.end_date < NEW.start_date))
             OR (NEW.budget_paise IS NOT NULL AND (NEW.budget_paise <= 0 OR NEW.budget_paise > $MAX))
           BEGIN SELECT RAISE(ABORT, 'invalid trip'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_trip_upd BEFORE UPDATE ON trips
           WHEN length(trim(NEW.name)) = 0 OR NEW.start_date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'
             OR (NEW.end_date IS NOT NULL AND (NEW.end_date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]' OR NEW.end_date < NEW.start_date))
             OR (NEW.budget_paise IS NOT NULL AND (NEW.budget_paise <= 0 OR NEW.budget_paise > $MAX))
           BEGIN SELECT RAISE(ABORT, 'invalid trip'); END""",
        // Repayments are positive and can never add up to more than the loan.
        """CREATE TRIGGER IF NOT EXISTS trg_loan_repayment_ins BEFORE INSERT ON loan_repayments
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX OR NEW.date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'
             OR NEW.amount_paise + COALESCE((SELECT SUM(amount_paise) FROM loan_repayments WHERE loan_id = NEW.loan_id), 0)
                > (SELECT amount_paise FROM loans WHERE id = NEW.loan_id)
           BEGIN SELECT RAISE(ABORT, 'invalid repayment'); END""",
        """CREATE TRIGGER IF NOT EXISTS trg_loan_repayment_upd BEFORE UPDATE ON loan_repayments
           WHEN NEW.amount_paise <= 0 OR NEW.amount_paise > $MAX OR NEW.date NOT GLOB '[0-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'
             OR NEW.amount_paise - OLD.amount_paise + COALESCE((SELECT SUM(amount_paise) FROM loan_repayments WHERE loan_id = NEW.loan_id), 0)
                > (SELECT amount_paise FROM loans WHERE id = NEW.loan_id)
           BEGIN SELECT RAISE(ABORT, 'invalid repayment'); END""",
    )
}

class MnyboxdDatabaseCallback(private val clock: () -> Long = System::currentTimeMillis) : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        SeedData.insertDefaults(db, clock())
    }

    override fun onOpen(db: SupportSQLiteDatabase) {
        db.execSQL("PRAGMA foreign_keys = ON")
        IntegrityTriggers.statements.forEach { db.execSQL(it) }
    }
}
