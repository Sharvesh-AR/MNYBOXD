// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.ContributionKind
import io.github.sharveshar.mnyboxd.domain.model.GoalStatus
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.PaymentProvider
import io.github.sharveshar.mnyboxd.domain.model.RecurringStatus
import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import io.github.sharveshar.mnyboxd.domain.model.SubscriptionStatus
import io.github.sharveshar.mnyboxd.domain.model.TransactionType

/**
 * A place money lives. No credentials, card numbers, CVVs, PINs or OTPs are ever stored.
 * [openingBalancePaise] uses the signed net-worth convention: a credit card with ₹1,500
 * outstanding is stored as −150000.
 */
@Entity(
    tableName = "accounts",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["linked_account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index("linked_account_id")],
)
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val institution: String = "",
    val type: AccountType,
    @ColumnInfo(name = "opening_balance_paise") val openingBalancePaise: Long = 0,
    @ColumnInfo(name = "linked_account_id") val linkedAccountId: Long? = null,
    @ColumnInfo(name = "credit_limit_paise") val creditLimitPaise: Long? = null,
    @ColumnInfo(name = "color_index") val colorIndex: Int = 0,
    @ColumnInfo(name = "is_archived") val archived: Boolean = false,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    // Credit cards only (since 2.14). The day of the month the statement is made and the bill is due.
    @ColumnInfo(name = "statement_day") val statementDay: Int? = null,
    @ColumnInfo(name = "due_day") val dueDay: Int? = null,
    /** This card's bill reminders; the kinds and times are set for all cards in Settings. */
    @ColumnInfo(name = "bill_reminders", defaultValue = "1") val billReminders: Boolean = true,
    /** The statement date ("2026-12-20") the three bill fields below are about. */
    @ColumnInfo(name = "bill_for") val billFor: String? = null,
    /** The bill as printed on the statement, when the user entered it. */
    @ColumnInfo(name = "bill_amount_paise") val billAmountPaise: Long? = null,
    @ColumnInfo(name = "bill_minimum_paise") val billMinimumPaise: Long? = null,
    /** The user marked the bill for [billFor] as paid (for payments MNYBOXD didn't see). */
    @ColumnInfo(name = "bill_paid", defaultValue = "0") val billPaid: Boolean = false,
    /** When the last bill reminder was meant for (epoch millis), so none comes twice. Not backed up. */
    @ColumnInfo(name = "reminded_at") val remindedAt: Long? = null,
    /** The limit warning was sent and the card is still over it. Not backed up. */
    @ColumnInfo(name = "limit_alerted", defaultValue = "0") val limitAlerted: Boolean = false,
    /** How a bank's messages name this account and its cards: their last digits, "1234 5678" (since 2.20). Never a whole number. */
    @ColumnInfo(name = "last_digits") val lastDigits: String? = null,
)

@Entity(
    tableName = "categories",
    indices = [Index(value = ["key"], unique = true), Index("kind")],
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Stable identifier for built-in categories (null for user-created ones). */
    val key: String? = null,
    val name: String,
    val kind: CategoryKind,
    @ColumnInfo(name = "icon_key") val iconKey: String,
    @ColumnInfo(name = "color_index") val colorIndex: Int = 0,
    @ColumnInfo(name = "is_archived") val archived: Boolean = false,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
)

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["to_account_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["instrument_account_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["refund_of_id"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [
        Index(value = ["client_ref"], unique = true),
        Index("account_id"),
        Index("to_account_id"),
        Index("instrument_account_id"),
        Index("category_id"),
        Index("refund_of_id"),
        Index("occurred_at"),
        Index(value = ["type", "occurred_at"]),
        Index("trip_id"),
    ],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: TransactionType,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    /** Balance-holding account debited (expense/transfer) or credited (income/refund). */
    @ColumnInfo(name = "account_id") val accountId: Long,
    /** Destination of a transfer; null otherwise. */
    @ColumnInfo(name = "to_account_id") val toAccountId: Long? = null,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    val channel: PaymentChannel? = null,
    val provider: PaymentProvider? = null,
    /** Debit card used for the payment; the money still comes from [accountId]. */
    @ColumnInfo(name = "instrument_account_id") val instrumentAccountId: Long? = null,
    @ColumnInfo(name = "refund_of_id") val refundOfId: Long? = null,
    val description: String = "",
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** Idempotency key generated when the entry form opens; a unique index blocks double saves. */
    @ColumnInfo(name = "client_ref") val clientRef: String,
    /** The trip it was part of (since 2.15). A plain id: a restore replaces trips. */
    @ColumnInfo(name = "trip_id") val tripId: Long? = null,
    /**
     * Paid in another currency (since 2.15): its ISO code ("USD") and the amount in hundredths of
     * it. [amountPaise] is always what it cost in rupees, and is what every total uses.
     */
    @ColumnInfo(name = "foreign_currency") val foreignCurrency: String? = null,
    @ColumnInfo(name = "foreign_amount") val foreignAmount: Long? = null,
)

/**
 * A limit for one particular month ([month] is "2026-12"), used instead of the recurring one:
 * a festival, a trip, a tight month. [categoryId] null means the overall budget for that month.
 */
@Entity(
    tableName = "budget_overrides",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["month", "category_id"], unique = true), Index("category_id")],
)
data class BudgetOverrideEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val month: String,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * A recurring limit that starts over every [period]: each day, each Monday-to-Sunday week or each
 * month. [categoryId] null means the overall budget (all spending).
 */
@Entity(
    tableName = "budgets",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["category_id"], unique = true)],
)
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** Budgets made before 2.7 are monthly. */
    @ColumnInfo(name = "period", defaultValue = "MONTHLY") val period: BudgetPeriod = BudgetPeriod.MONTHLY,
)

/**
 * Something the user is saving up for. Goal money is set aside on paper: contributions never
 * create transactions or change account balances, so nothing is counted twice. What's saved is
 * the sum of [GoalContributionEntity] rows, never a stored total.
 * [targetDate] is an ISO date ("2027-03-31") or null.
 */
@Entity(tableName = "savings_goals", indices = [Index("is_archived")])
data class SavingsGoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "target_paise") val targetPaise: Long,
    val description: String = "",
    /** A key from CategoryIcons; unknown keys show the savings icon. */
    @ColumnInfo(name = "icon_key") val iconKey: String = "savings",
    @ColumnInfo(name = "target_date") val targetDate: String? = null,
    val status: GoalStatus = GoalStatus.ACTIVE,
    @ColumnInfo(name = "is_archived") val archived: Boolean = false,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Money added to or taken out of a goal. [amountPaise] is always positive; [kind] gives the direction. */
@Entity(
    tableName = "goal_contributions",
    foreignKeys = [
        ForeignKey(entity = SavingsGoalEntity::class, parentColumns = ["id"], childColumns = ["goal_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("goal_id")],
)
data class GoalContributionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "goal_id") val goalId: Long,
    val kind: ContributionKind,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    val note: String = "",
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * A recurring payment the user expects to make: Netflix, a phone plan, the internet bill. It is a
 * record of an obligation, never a transaction: nothing is spent or added to an account until the
 * user records the payment themselves.
 *
 * [nextDue] is the next unpaid payment date (ISO, "2026-12-03"). [billingDay] is the day of the
 * month it's billed on (1 to 31), kept so a bill on the 31st comes back to the 31st after a short
 * month. [categoryId] and [accountId] are plain ids, not foreign keys: a backup restore replaces
 * categories and accounts, and a key would wipe the link; a missing one just shows as not set.
 * [remindedFor] is the payment date the last reminder was for, so each date is reminded once.
 */
@Entity(tableName = "subscriptions", indices = [Index("status")])
data class SubscriptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    val frequency: BillingFrequency,
    @ColumnInfo(name = "next_due") val nextDue: String,
    @ColumnInfo(name = "billing_day") val billingDay: Int,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    @ColumnInfo(name = "account_id") val accountId: Long? = null,
    val description: String = "",
    /** Null = no reminder; otherwise 0 (on the day), 1, 3 or 7 days before. */
    @ColumnInfo(name = "remind_days_before") val remindDaysBefore: Int? = null,
    @ColumnInfo(name = "reminded_for") val remindedFor: String? = null,
    val status: SubscriptionStatus = SubscriptionStatus.ACTIVE,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * One scheduled payment the user said they made: for the payment due on [dueDate], [amountPaise]
 * paid on [paidOn]. Kept apart from transactions; the expense, if the user records one, is the
 * transaction whose client_ref is [io.github.sharveshar.mnyboxd.data.repo.SubscriptionRepository.expenseRef]
 * of this row. One row per due date at most (unique index), so a payment can't be marked twice.
 */
@Entity(
    tableName = "subscription_payments",
    foreignKeys = [
        ForeignKey(entity = SubscriptionEntity::class, parentColumns = ["id"], childColumns = ["subscription_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["subscription_id", "due_date"], unique = true)],
)
data class SubscriptionPaymentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "subscription_id") val subscriptionId: Long,
    @ColumnInfo(name = "due_date") val dueDate: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    @ColumnInfo(name = "paid_on") val paidOn: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * Money lent to or borrowed from a person. What's still owed is always [amountPaise] minus the
 * sum of its [LoanRepaymentEntity] rows, never a stored balance. [date] and [dueDate] are ISO
 * dates. [accountId] is the account the money left or arrived in, if the user picked one: the cash
 * movement is then a transfer between it and the "Lent & borrowed" account (see LoanRepository),
 * so it never counts as income or spending. Null means the record changes no balance. It is a plain
 * id, not a foreign key, because a backup restore replaces accounts.
 */
@Entity(tableName = "loans", indices = [Index("kind")])
data class LoanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: LoanKind,
    val person: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    val date: String,
    @ColumnInfo(name = "due_date") val dueDate: String? = null,
    val description: String = "",
    @ColumnInfo(name = "account_id") val accountId: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** A friend's share of a split expense (since 2.15): the client_ref of that expense. */
    @ColumnInfo(name = "split_of") val splitOf: String? = null,
)

/** Part (or all) of a loan paid back, on [date], into or out of [accountId] if one was picked. */
@Entity(
    tableName = "loan_repayments",
    foreignKeys = [
        ForeignKey(entity = LoanEntity::class, parentColumns = ["id"], childColumns = ["loan_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("loan_id")],
)
data class LoanRepaymentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "loan_id") val loanId: Long,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    val date: String,
    val note: String = "",
    @ColumnInfo(name = "account_id") val accountId: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * Which account is the "Lent & borrowed" account MNYBOXD made to hold loan money: one row, id 1.
 * Its balance is what others owe the user less what the user owes, for the loans booked to an account.
 */
@Entity(tableName = "loan_ledger")
data class LoanLedgerEntity(
    @PrimaryKey val id: Long = 1,
    @ColumnInfo(name = "account_id") val accountId: Long,
)

/**
 * A transaction that repeats (since 2.15): salary, rent, a SIP. On each [nextDate] MNYBOXD adds it
 * (when [autoAdd]) or asks first. Each one it adds has the client_ref
 * "recurring:<id>:<date>", so no date can ever be added twice. [anchorDay] is the day of the
 * month it was set up on, so a rule on the 31st comes back to the 31st after a short month.
 * Account and category ids are plain ids, not foreign keys, as a restore replaces them.
 */
@Entity(tableName = "recurring", indices = [Index("status"), Index("next_date")])
data class RecurringEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: TransactionType,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "to_account_id") val toAccountId: Long? = null,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    val channel: PaymentChannel? = null,
    val provider: PaymentProvider? = null,
    val description: String = "",
    val every: RepeatEvery,
    /** Every [interval] days, weeks, months or years. */
    @ColumnInfo(name = "repeat_interval") val interval: Int = 1,
    @ColumnInfo(name = "anchor_day") val anchorDay: Int,
    @ColumnInfo(name = "next_date") val nextDate: String,
    @ColumnInfo(name = "end_date") val endDate: String? = null,
    /** Added by itself; otherwise MNYBOXD asks with a notification and on Home. */
    @ColumnInfo(name = "auto_add") val autoAdd: Boolean = true,
    val status: RecurringStatus = RecurringStatus.ACTIVE,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * A favourite (since 2.16): something bought or received often, added again with one tap. Ids are
 * plain ids, not foreign keys, as a restore replaces accounts and categories.
 */
@Entity(tableName = "favourites")
data class FavouriteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Shown on its button, and the note of what it adds. */
    val name: String,
    val type: TransactionType,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    @ColumnInfo(name = "account_id") val accountId: Long,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    val channel: PaymentChannel? = null,
    val provider: PaymentProvider? = null,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * A trip (since 2.15): its transactions are those tagged with its id. [currency] is the ISO code
 * spent in (null = rupees). Dates are ISO; [endDate] null means it's still going.
 */
@Entity(tableName = "trips", indices = [Index("is_archived")])
data class TripEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val currency: String? = null,
    @ColumnInfo(name = "start_date") val startDate: String,
    @ColumnInfo(name = "end_date") val endDate: String? = null,
    @ColumnInfo(name = "budget_paise") val budgetPaise: Long? = null,
    @ColumnInfo(name = "is_archived") val archived: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * A receipt photo (since 2.15), kept as a JPEG in MNYBOXD's private files under receipts/.
 * [transactionId] is a plain id; photos whose transaction is gone are tidied away at start-up.
 */
@Entity(tableName = "attachments", indices = [Index("transaction_id")])
data class AttachmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "transaction_id") val transactionId: Long,
    @ColumnInfo(name = "file_name") val fileName: String,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)
