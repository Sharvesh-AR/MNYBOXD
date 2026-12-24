// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.model

/** What a transaction does to money. Stored by [name] in the database; never rename constants. */
enum class TransactionType(val label: String) {
    EXPENSE("Expense"),
    INCOME("Income"),
    TRANSFER("Transfer"),
    REFUND("Refund"),
}

/**
 * Kinds of accounts. Every account except [DEBIT_CARD] holds its own balance.
 *
 * Balances are kept in "net worth" terms: for a [CREDIT_CARD] the stored balance is the
 * negative of what is owed, so a purchase (balance − amount) increases the outstanding and a
 * repayment transfer (balance + amount) reduces it. A debit card has no balance of its own:
 * payments made with it are booked against its linked bank account.
 */
enum class AccountType(val label: String) {
    SAVINGS("Savings account"),
    CURRENT("Current account"),
    CASH("Cash wallet"),
    DEBIT_CARD("Debit card"),
    CREDIT_CARD("Credit card"),
    WALLET("Other wallet"),
    ;

    val holdsBalance: Boolean get() = this != DEBIT_CARD
    val isLiability: Boolean get() = this == CREDIT_CARD
    val isBank: Boolean get() = this == SAVINGS || this == CURRENT
}

/** How the payment was made (the rail), independent of which account funded it. */
enum class PaymentChannel(val label: String) {
    UPI("UPI"),
    CASH("Cash"),
    DEBIT_CARD("Debit card"),
    CREDIT_CARD("Credit card"),
    NET_BANKING("Net banking"),
    BANK_TRANSFER("Bank transfer"),
    WALLET("Wallet"),
    OTHER("Other"),
}

/** The app used to make a UPI or wallet payment. Purely descriptive; never moves money. */
enum class PaymentProvider(val label: String) {
    GOOGLE_PAY("Google Pay"),
    PHONEPE("PhonePe"),
    PAYTM("Paytm"),
    BHIM("BHIM"),
    AMAZON_PAY("Amazon Pay"),
    CRED("CRED"),
    WHATSAPP_PAY("WhatsApp Pay"),
    MOBIKWIK("MobiKwik"),
    OTHER("Other app"),
}

enum class CategoryKind { EXPENSE, INCOME }

/**
 * How often a budget starts over: every day at midnight, every Monday, or with the month (the 1st, or the day chosen in Settings).
 * Stored by [name] in the database and in backups; never rename constants.
 */
enum class BudgetPeriod(val label: String, val unit: String) {
    DAILY("Daily", "day"),
    WEEKLY("Weekly", "week"),
    MONTHLY("Monthly", "month"),
}

/**
 * Where a savings goal stands. Stored by [name] in the database and in backups; never rename
 * constants. Archiving is separate (a flag), so a goal comes back from the archive as it was.
 */
enum class GoalStatus(val label: String) {
    ACTIVE("Active"),
    PAUSED("Paused"),
    COMPLETED("Completed"),
}

/** Money put into a goal, or taken back out of it. Stored by [name]; never rename constants. */
enum class ContributionKind(val label: String) {
    DEPOSIT("Added"),
    WITHDRAWAL("Withdrawn"),
}

/**
 * How often a subscription is billed, and how many bills that makes in a year. A week is counted
 * as 52 to the year. Stored by [name] in the database and in backups; never rename constants.
 */
enum class BillingFrequency(val label: String, val perYear: Int, val months: Long) {
    WEEKLY("Weekly", 52, 0),
    MONTHLY("Monthly", 12, 1),
    QUARTERLY("Quarterly", 4, 3),
    HALF_YEARLY("Half-yearly", 2, 6),
    YEARLY("Yearly", 1, 12),
}

/**
 * Where a subscription stands. Only [ACTIVE] ones have payments due, count towards the totals and
 * get reminders. Stored by [name]; never rename constants.
 */
enum class SubscriptionStatus(val label: String) {
    ACTIVE("Active"),
    PAUSED("Paused"),
    CANCELLED("Cancelled"),
}

/**
 * Which way money went: lent to someone (they owe the user) or borrowed from someone (the user
 * owes them). Stored by [name] in the database and in backups; never rename constants.
 */
enum class LoanKind(val label: String) {
    LENT("Lent"),
    BORROWED("Borrowed"),
}

/** How often a repeating transaction comes round (since 2.15). Stored by name. */
enum class RepeatEvery(val label: String, val unit: String) {
    DAILY("Daily", "day"),
    WEEKLY("Weekly", "week"),
    MONTHLY("Monthly", "month"),
    YEARLY("Yearly", "year"),
}

enum class RecurringStatus(val label: String) {
    ACTIVE("Active"),
    PAUSED("Paused"),
}
