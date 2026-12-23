// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.backup

import kotlinx.serialization.Serializable

/**
 * Backup payload. Plain data classes with primitive fields only (no polymorphism, no class names),
 * so decoding can never instantiate arbitrary types. Enum values are carried as strings and
 * checked by [BackupValidator] before anything touches the database.
 */
@Serializable
data class BackupSnapshot(
    val schema: Int,
    val createdAt: Long,
    val accounts: List<BackupAccount>,
    val categories: List<BackupCategory>,
    val transactions: List<BackupTransaction>,
    val budgets: List<BackupBudget>,
    /** Budgets for single months. Absent in backups made before 2.4. */
    val budgetOverrides: List<BackupBudgetOverride> = emptyList(),
    /**
     * Savings goals, from 2.11. Null (left out) when there were none, which keeps the file readable
     * by earlier versions; restoring a backup without goals leaves the phone's goals as they are.
     */
    val goals: List<BackupGoal>? = null,
    val goalContributions: List<BackupGoalContribution>? = null,
    /**
     * Subscriptions and the payments marked against them. Null (left out) when there were none;
     * restoring a backup without them leaves the phone's subscriptions as they are.
     */
    val subscriptions: List<BackupSubscription>? = null,
    val subscriptionPayments: List<BackupSubscriptionPayment>? = null,
    /**
     * Money lent and borrowed and its repayments. Null (left out) when there were none; restoring
     * a backup without them leaves the phone's records as they are.
     */
    val loans: List<BackupLoan>? = null,
    val loanRepayments: List<BackupLoanRepayment>? = null,
    /** The id of the "Lent & borrowed" account, if MNYBOXD has made one. */
    val loanLedgerAccountId: Long? = null,
    /**
     * Repeating transactions (2.15). Null in older backups: the phone's rules are then removed,
     * as they point at accounts the restore replaces.
     */
    val recurring: List<BackupRecurring>? = null,
    /** Trips (2.15). Null (none, or an older backup) keeps the phone's. */
    val trips: List<BackupTrip>? = null,
    /** Receipt photos (2.15), the newest first, as many as fit; see [BackupRepository]. */
    val receipts: List<BackupReceipt>? = null,
    /** Favourites (2.16). Null (left out) when there were none; like repeating rules, a restore replaces the phone's. */
    val favourites: List<BackupFavourite>? = null,
)

@Serializable
data class BackupFavourite(
    val id: Long,
    val name: String,
    val type: String,
    val amountPaise: Long,
    val accountId: Long,
    val categoryId: Long,
    val channel: String? = null,
    val provider: String? = null,
    val sortOrder: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class BackupRecurring(
    val id: Long,
    val type: String,
    val amountPaise: Long,
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val channel: String? = null,
    val provider: String? = null,
    val description: String = "",
    val every: String,
    val interval: Int = 1,
    val anchorDay: Int,
    val nextDate: String,
    val endDate: String? = null,
    val autoAdd: Boolean = true,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class BackupTrip(
    val id: Long,
    val name: String,
    val currency: String? = null,
    val startDate: String,
    val endDate: String? = null,
    val budgetPaise: Long? = null,
    val archived: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/** A receipt photo: its JPEG bytes in Base64. */
@Serializable
data class BackupReceipt(
    val id: Long,
    val transactionId: Long,
    val fileName: String,
    val createdAt: Long,
    val jpeg: String,
)

@Serializable
data class BackupAccount(
    val id: Long,
    val name: String,
    val institution: String,
    val type: String,
    val openingBalancePaise: Long,
    val linkedAccountId: Long? = null,
    val creditLimitPaise: Long? = null,
    val colorIndex: Int,
    val archived: Boolean,
    val sortOrder: Int,
    val createdAt: Long,
    /** Credit card bill details (2.14 and later); older backups have none. */
    val statementDay: Int? = null,
    val dueDay: Int? = null,
    val billReminders: Boolean = true,
    val billFor: String? = null,
    val billAmountPaise: Long? = null,
    val billMinimumPaise: Long? = null,
    val billPaid: Boolean = false,
    /** Last digits, "1234 5678" (2.20 and later). Left out when there are none, so older versions can still read the file. */
    val lastDigits: String? = null,
)

@Serializable
data class BackupCategory(
    val id: Long,
    val key: String? = null,
    val name: String,
    val kind: String,
    val iconKey: String,
    val colorIndex: Int,
    val archived: Boolean,
    val sortOrder: Int,
)

@Serializable
data class BackupTransaction(
    val id: Long,
    val type: String,
    val amountPaise: Long,
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val channel: String? = null,
    val provider: String? = null,
    val instrumentAccountId: Long? = null,
    val refundOfId: Long? = null,
    val description: String,
    val occurredAt: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val clientRef: String,
    /** Since 2.15: the trip, and the amount in another currency (ISO code, hundredths). */
    val tripId: Long? = null,
    val foreignCurrency: String? = null,
    val foreignAmount: Long? = null,
)

@Serializable
data class BackupBudget(
    val id: Long,
    val categoryId: Long? = null,
    val amountPaise: Long,
    val updatedAt: Long,
    /** DAILY, WEEKLY or MONTHLY. Absent in backups made before 2.7, whose budgets are all monthly. */
    val period: String = "MONTHLY",
)

@Serializable
data class BackupBudgetOverride(
    val id: Long,
    val month: String,
    val categoryId: Long? = null,
    val amountPaise: Long,
    val updatedAt: Long,
)

@Serializable
data class BackupGoal(
    val id: Long,
    val name: String,
    val targetPaise: Long,
    val description: String = "",
    val iconKey: String,
    val targetDate: String? = null,
    /** ACTIVE, PAUSED or COMPLETED. */
    val status: String,
    val archived: Boolean,
    val sortOrder: Int,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class BackupGoalContribution(
    val id: Long,
    val goalId: Long,
    /** DEPOSIT or WITHDRAWAL. */
    val kind: String,
    val amountPaise: Long,
    val note: String = "",
    val occurredAt: Long,
    val createdAt: Long,
)

@Serializable
data class BackupSubscription(
    val id: Long,
    val name: String,
    val amountPaise: Long,
    /** WEEKLY, MONTHLY, QUARTERLY, HALF_YEARLY or YEARLY. */
    val frequency: String,
    val nextDue: String,
    val billingDay: Int,
    val categoryId: Long? = null,
    val accountId: Long? = null,
    val description: String = "",
    val remindDaysBefore: Int? = null,
    val remindedFor: String? = null,
    /** ACTIVE, PAUSED or CANCELLED. */
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class BackupSubscriptionPayment(
    val id: Long,
    val subscriptionId: Long,
    val dueDate: String,
    val amountPaise: Long,
    val paidOn: String,
    val createdAt: Long,
)

@Serializable
data class BackupLoan(
    val id: Long,
    /** LENT or BORROWED. */
    val kind: String,
    val person: String,
    val amountPaise: Long,
    val date: String,
    val dueDate: String? = null,
    val description: String = "",
    val accountId: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
    /** Since 2.15: a friend's share of a split expense (that expense's client_ref). */
    val splitOf: String? = null,
)

@Serializable
data class BackupLoanRepayment(
    val id: Long,
    val loanId: Long,
    val amountPaise: Long,
    val date: String,
    val note: String = "",
    val accountId: Long? = null,
    val createdAt: Long,
)

data class BackupSummary(
    val createdAt: Long,
    val accounts: Int,
    val categories: Int,
    val transactions: Int,
    val budgets: Int,
    /** Null when the backup carries no goals (the phone's goals are kept). */
    val goals: Int? = null,
)
