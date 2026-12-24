// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.backup

import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.goals.GoalRules
import io.github.sharveshar.mnyboxd.domain.subscriptions.SubscriptionRules
import io.github.sharveshar.mnyboxd.domain.loans.LoanRules
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.model.SubscriptionStatus
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionRules
import io.github.sharveshar.mnyboxd.domain.message.AccountDigits
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.ContributionKind
import io.github.sharveshar.mnyboxd.domain.model.GoalStatus
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.PaymentProvider
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import java.time.LocalDate

sealed interface BackupValidation {
    data class Valid(val snapshot: BackupSnapshot, val summary: BackupSummary) : BackupValidation
    data class Invalid(val problems: List<String>) : BackupValidation
}

/**
 * Checks every record of a decrypted backup before it can replace local data: schema version,
 * limits, unique ids, referential integrity, enum values, amounts and transaction shape.
 * Nothing is written unless the whole snapshot is valid.
 */
object BackupValidator {
    private const val MAX_ACCOUNTS = 1_000
    private const val MAX_CATEGORIES = 1_000
    private const val MAX_TRANSACTIONS = 1_000_000
    private const val MAX_BUDGETS = 1_000
    private const val MAX_BUDGET_OVERRIDES = 20_000
    private const val MAX_GOALS = 1_000
    private const val MAX_GOAL_CONTRIBUTIONS = 200_000
    private const val MAX_SUBSCRIPTIONS = 1_000
    private const val MAX_SUBSCRIPTION_PAYMENTS = 200_000
    private const val MAX_LOANS = 10_000
    private const val MAX_LOAN_REPAYMENTS = 200_000
    private const val MAX_RECURRING = 1_000
    private const val MAX_TRIPS = 1_000
    private const val MAX_RECEIPTS = 20_000
    private const val MAX_RECEIPT_BASE64 = 8 * 1024 * 1024
    private val CURRENCY = Regex("""[A-Z]{3}""")
    private val FILE_NAME = Regex("""[A-Za-z0-9._-]{1,80}""")
    private val DATE = Regex("""\d{4}-\d{2}-\d{2}""")
    private val MONTH = Regex("""\d{4}-(0[1-9]|1[0-2])""")
    private const val MAX_PROBLEMS = 10

    /**
     * Without the favourites and repeating entries whose account is gone, or whose category is: a
     * favourite is no use without one, a repeating entry can be given another. Versions 2.15 to 2.20
     * let a category or account be deleted while these still used it, and that must never cost
     * anyone the rest of their backup.
     */
    fun withoutLeftovers(s: BackupSnapshot): BackupSnapshot {
        val accounts = s.accounts.mapTo(HashSet()) { it.id }
        val categories = s.categories.mapTo(HashSet()) { it.id }
        return s.copy(
            favourites = s.favourites?.filter { it.accountId in accounts && it.categoryId in categories },
            recurring = s.recurring?.filter { it.accountId in accounts && (it.toAccountId == null || it.toAccountId in accounts) }
                ?.map { if (it.categoryId == null || it.categoryId in categories) it else it.copy(categoryId = null) },
        )
    }

    fun validate(snapshot: BackupSnapshot): BackupValidation {
        val s = withoutLeftovers(snapshot)
        val problems = mutableListOf<String>()
        fun fail(msg: String) { if (problems.size < MAX_PROBLEMS) problems += msg }

        if (s.schema != BackupCodec.SCHEMA_VERSION) {
            return BackupValidation.Invalid(listOf("Unsupported backup schema version ${s.schema}"))
        }
        if (s.accounts.size > MAX_ACCOUNTS || s.categories.size > MAX_CATEGORIES ||
            s.transactions.size > MAX_TRANSACTIONS || s.budgets.size > MAX_BUDGETS || s.budgetOverrides.size > MAX_BUDGET_OVERRIDES ||
            s.goals.orEmpty().size > MAX_GOALS || s.goalContributions.orEmpty().size > MAX_GOAL_CONTRIBUTIONS ||
            s.subscriptions.orEmpty().size > MAX_SUBSCRIPTIONS || s.subscriptionPayments.orEmpty().size > MAX_SUBSCRIPTION_PAYMENTS ||
            s.loans.orEmpty().size > MAX_LOANS || s.loanRepayments.orEmpty().size > MAX_LOAN_REPAYMENTS ||
            s.recurring.orEmpty().size > MAX_RECURRING || s.trips.orEmpty().size > MAX_TRIPS || s.receipts.orEmpty().size > MAX_RECEIPTS ||
            s.favourites.orEmpty().size > io.github.sharveshar.mnyboxd.data.repo.FavouriteRepository.MAX
        ) return BackupValidation.Invalid(listOf("Backup contains more records than MNYBOXD supports"))

        // --- Accounts ---
        val accountTypes = HashMap<Long, AccountType>()
        for (a in s.accounts) {
            val type = enumOrNull<AccountType>(a.type)
            when {
                a.id <= 0 -> fail("Account has an invalid id")
                accountTypes.containsKey(a.id) -> fail("Duplicate account id ${a.id}")
                type == null -> fail("Account ${a.id} has an unknown type")
                else -> accountTypes[a.id] = type
            }
            if (!validText(a.name, 1, 40)) fail("Account ${a.id} has an invalid name")
            if (!validText(a.institution, 0, 40)) fail("Account ${a.id} has an invalid institution")
            if (kotlin.math.abs(a.openingBalancePaise) > Money.MAX_PAISE) fail("Account ${a.id} opening balance out of range")
            a.creditLimitPaise?.let { if (it < 0 || it > Money.MAX_PAISE) fail("Account ${a.id} credit limit out of range") }
            if (a.colorIndex !in 0..9) fail("Account ${a.id} has an invalid colour")
            if (a.statementDay != null && a.statementDay !in 1..31) fail("Account ${a.id} has an invalid statement day")
            if (a.dueDay != null && a.dueDay !in 1..31) fail("Account ${a.id} has an invalid due day")
            a.billAmountPaise?.let { if (it < 0 || it > Money.MAX_PAISE) fail("Account ${a.id} bill out of range") }
            a.billMinimumPaise?.let { if (it < 0 || it > Money.MAX_PAISE) fail("Account ${a.id} minimum due out of range") }
            a.lastDigits?.let { if (!AccountDigits.isStored(it)) fail("Account ${a.id} has invalid last digits") }
            a.billFor?.let { if (!DATE.matches(it) || runCatching { LocalDate.parse(it) }.isFailure) fail("Account ${a.id} has an invalid bill date") }
        }
        for (a in s.accounts) {
            val type = accountTypes[a.id] ?: continue
            if (type == AccountType.DEBIT_CARD) {
                val linkedType = a.linkedAccountId?.let { accountTypes[it] }
                if (linkedType == null || !linkedType.isBank) fail("Debit card ${a.id} is not linked to a bank account")
                if (a.openingBalancePaise != 0L) fail("Debit card ${a.id} has a balance")
            } else if (a.linkedAccountId != null) {
                fail("Account ${a.id} has an unexpected link")
            }
        }

        // --- Categories ---
        val categoryKinds = HashMap<Long, CategoryKind>()
        val keys = HashSet<String>()
        for (c in s.categories) {
            val kind = enumOrNull<CategoryKind>(c.kind)
            when {
                c.id <= 0 -> fail("Category has an invalid id")
                categoryKinds.containsKey(c.id) -> fail("Duplicate category id ${c.id}")
                kind == null -> fail("Category ${c.id} has an unknown kind")
                else -> categoryKinds[c.id] = kind
            }
            c.key?.let { if (!keys.add(it) || !validText(it, 1, 40)) fail("Category ${c.id} has a duplicate key") }
            if (!validText(c.name, 1, 30)) fail("Category ${c.id} has an invalid name")
            if (!validText(c.iconKey, 1, 30)) fail("Category ${c.id} has an invalid icon")
            if (c.colorIndex !in 0..9) fail("Category ${c.id} has an invalid colour")
        }

        // --- Transactions ---
        val txTypes = HashMap<Long, TransactionType>()
        val txAmounts = HashMap<Long, Long>()
        val refs = HashSet<String>()
        for (t in s.transactions) {
            val type = enumOrNull<TransactionType>(t.type)
            when {
                t.id <= 0 -> fail("Transaction has an invalid id")
                txTypes.containsKey(t.id) -> fail("Duplicate transaction id ${t.id}")
                type == null -> fail("Transaction ${t.id} has an unknown type")
                else -> { txTypes[t.id] = type; txAmounts[t.id] = t.amountPaise }
            }
            if (!validText(t.clientRef, 1, 64) || !refs.add(t.clientRef)) fail("Transaction ${t.id} has a duplicate reference")
        }
        val refundedTotals = HashMap<Long, Long>()
        for (t in s.transactions) {
            val type = txTypes[t.id] ?: continue
            if (!Money.isValidAmount(t.amountPaise)) fail("Transaction ${t.id} has an invalid amount")
            if (!validText(t.description, 0, TransactionRules.MAX_DESCRIPTION)) fail("Transaction ${t.id} has an invalid description")
            if (t.occurredAt < TransactionRules.MIN_OCCURRED_AT) fail("Transaction ${t.id} has an invalid date")
            val accType = accountTypes[t.accountId]
            if (accType == null) fail("Transaction ${t.id} refers to a missing account")
            else if (accType == AccountType.DEBIT_CARD) fail("Transaction ${t.id} is funded by a debit card directly")
            if (t.channel != null && enumOrNull<PaymentChannel>(t.channel) == null) fail("Transaction ${t.id} has an unknown payment method")
            if (t.provider != null && enumOrNull<PaymentProvider>(t.provider) == null) fail("Transaction ${t.id} has an unknown payment app")
            t.instrumentAccountId?.let { if (accountTypes[it] != AccountType.DEBIT_CARD) fail("Transaction ${t.id} has an invalid card") }
            when (type) {
                TransactionType.TRANSFER -> {
                    val toType = t.toAccountId?.let { accountTypes[it] }
                    if (toType == null || toType == AccountType.DEBIT_CARD || t.toAccountId == t.accountId) fail("Transfer ${t.id} has an invalid destination")
                    if (t.categoryId != null) fail("Transfer ${t.id} has a category")
                }
                else -> {
                    if (t.toAccountId != null) fail("Transaction ${t.id} has an unexpected destination")
                    val expected = if (type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                    val kind = t.categoryId?.let { categoryKinds[it] }
                    if (t.categoryId != null && kind != expected) fail("Transaction ${t.id} has an invalid category")
                    if (t.categoryId == null && type != TransactionType.INCOME) fail("Transaction ${t.id} is missing a category")
                }
            }
            if (t.refundOfId != null) {
                if (type != TransactionType.REFUND || txTypes[t.refundOfId] != TransactionType.EXPENSE) {
                    fail("Refund ${t.id} is linked to an invalid transaction")
                } else {
                    refundedTotals[t.refundOfId] = (refundedTotals[t.refundOfId] ?: 0L) + t.amountPaise
                }
            }
        }
        for ((originalId, total) in refundedTotals) {
            if (total > (txAmounts[originalId] ?: 0L)) fail("Refunds exceed expense $originalId")
        }

        // --- Budgets ---
        val budgetIds = HashSet<Long>()
        val budgetCats = HashSet<Long?>()
        for (b in s.budgets) {
            if (b.id <= 0 || !budgetIds.add(b.id)) fail("Budget has an invalid id")
            if (!budgetCats.add(b.categoryId)) fail("Duplicate budget")
            if (!Money.isValidAmount(b.amountPaise)) fail("Budget ${b.id} has an invalid amount")
            if (enumOrNull<BudgetPeriod>(b.period) == null) fail("Budget ${b.id} has an unknown period")
            b.categoryId?.let { if (categoryKinds[it] != CategoryKind.EXPENSE) fail("Budget ${b.id} has an invalid category") }
        }

        val overrideIds = HashSet<Long>()
        val overrideKeys = HashSet<Pair<String, Long?>>()
        for (b in s.budgetOverrides) {
            if (b.id <= 0 || !overrideIds.add(b.id)) fail("Monthly budget has an invalid id")
            if (!MONTH.matches(b.month)) fail("Monthly budget ${b.id} has an invalid month")
            if (!overrideKeys.add(b.month to b.categoryId)) fail("Duplicate monthly budget")
            if (!Money.isValidAmount(b.amountPaise)) fail("Monthly budget ${b.id} has an invalid amount")
            b.categoryId?.let { if (categoryKinds[it] != CategoryKind.EXPENSE) fail("Monthly budget ${b.id} has an invalid category") }
        }

        // --- Savings goals ---
        if (s.goals == null && !s.goalContributions.isNullOrEmpty()) fail("Goal history without goals")
        val goalIds = HashSet<Long>()
        for (g in s.goals.orEmpty()) {
            if (g.id <= 0 || !goalIds.add(g.id)) fail("Goal has an invalid id")
            if (!validText(g.name, 1, GoalRules.MAX_NAME) || g.name.isBlank()) fail("Goal ${g.id} has an invalid name")
            if (!validText(g.description, 0, GoalRules.MAX_DESCRIPTION)) fail("Goal ${g.id} has an invalid description")
            if (!validText(g.iconKey, 1, 30)) fail("Goal ${g.id} has an invalid icon")
            if (!Money.isValidAmount(g.targetPaise)) fail("Goal ${g.id} has an invalid target")
            if (enumOrNull<GoalStatus>(g.status) == null) fail("Goal ${g.id} has an unknown status")
            g.targetDate?.let { d ->
                val date = if (DATE.matches(d)) runCatching { LocalDate.parse(d) }.getOrNull() else null
                if (date == null || date.isBefore(GoalRules.MIN_DATE) || date.isAfter(GoalRules.MAX_DATE)) fail("Goal ${g.id} has an invalid date")
            }
        }
        val contributionIds = HashSet<Long>()
        val goalSaved = HashMap<Long, Long>()
        for (c in s.goalContributions.orEmpty()) {
            val kind = enumOrNull<ContributionKind>(c.kind)
            if (c.id <= 0 || !contributionIds.add(c.id)) fail("Goal entry has an invalid id")
            if (c.goalId !in goalIds) fail("Goal entry ${c.id} refers to a missing goal")
            if (kind == null) fail("Goal entry ${c.id} has an unknown kind")
            if (!Money.isValidAmount(c.amountPaise)) fail("Goal entry ${c.id} has an invalid amount")
            if (!validText(c.note, 0, GoalRules.MAX_NOTE)) fail("Goal entry ${c.id} has an invalid note")
            if (c.occurredAt < TransactionRules.MIN_OCCURRED_AT) fail("Goal entry ${c.id} has an invalid date")
            if (kind != null) {
                val signed = if (kind == ContributionKind.DEPOSIT) c.amountPaise else -c.amountPaise
                goalSaved[c.goalId] = (goalSaved[c.goalId] ?: 0L) + signed
            }
        }
        for ((id, saved) in goalSaved) {
            if (saved < 0 || saved > Money.MAX_PAISE) fail("Goal $id has more withdrawn than saved")
        }

        // --- Subscriptions ---
        // Category and account ids are kept even if they're missing: the subscription then shows them as not set.
        fun date(d: String): LocalDate? = if (DATE.matches(d)) runCatching { LocalDate.parse(d) }.getOrNull() else null
        if (s.subscriptions == null && !s.subscriptionPayments.isNullOrEmpty()) fail("Subscription payments without subscriptions")
        val subscriptionIds = HashSet<Long>()
        for (x in s.subscriptions.orEmpty()) {
            if (x.id <= 0 || !subscriptionIds.add(x.id)) fail("Subscription has an invalid id")
            if (!validText(x.name, 1, SubscriptionRules.MAX_NAME) || x.name.isBlank()) fail("Subscription ${x.id} has an invalid name")
            if (!validText(x.description, 0, SubscriptionRules.MAX_DESCRIPTION)) fail("Subscription ${x.id} has an invalid description")
            if (!Money.isValidAmount(x.amountPaise)) fail("Subscription ${x.id} has an invalid amount")
            if (enumOrNull<BillingFrequency>(x.frequency) == null) fail("Subscription ${x.id} has an unknown frequency")
            if (enumOrNull<SubscriptionStatus>(x.status) == null) fail("Subscription ${x.id} has an unknown status")
            if (date(x.nextDue) == null) fail("Subscription ${x.id} has an invalid date")
            if (x.billingDay !in 1..31) fail("Subscription ${x.id} has an invalid billing day")
            if (x.remindDaysBefore != null && x.remindDaysBefore !in SubscriptionRules.REMINDER_DAYS) fail("Subscription ${x.id} has an invalid reminder")
            if (x.remindedFor != null && date(x.remindedFor) == null) fail("Subscription ${x.id} has an invalid reminder date")
        }
        val paymentIds = HashSet<Long>()
        val paymentKeys = HashSet<Pair<Long, String>>()
        for (p in s.subscriptionPayments.orEmpty()) {
            if (p.id <= 0 || !paymentIds.add(p.id)) fail("Subscription payment has an invalid id")
            if (p.subscriptionId !in subscriptionIds) fail("Subscription payment ${p.id} refers to a missing subscription")
            if (!paymentKeys.add(p.subscriptionId to p.dueDate)) fail("Subscription payment ${p.id} is a duplicate")
            if (!Money.isValidAmount(p.amountPaise)) fail("Subscription payment ${p.id} has an invalid amount")
            if (date(p.dueDate) == null || date(p.paidOn) == null) fail("Subscription payment ${p.id} has an invalid date")
        }

        // --- Lent and borrowed ---
        // Account ids may be missing (the record then shows no account), but the ledger account must exist.
        s.loanLedgerAccountId?.let { if (it !in accountTypes) fail("The Lent & borrowed account is missing") }
        if (s.loans == null && !s.loanRepayments.isNullOrEmpty()) fail("Repayments without loans")
        val loanAmounts = HashMap<Long, Long>()
        for (l in s.loans.orEmpty()) {
            if (l.id <= 0 || loanAmounts.containsKey(l.id)) fail("Loan has an invalid id")
            if (enumOrNull<LoanKind>(l.kind) == null) fail("Loan ${l.id} has an unknown kind")
            if (!validText(l.person, 1, LoanRules.MAX_PERSON) || l.person.isBlank()) fail("Loan ${l.id} has an invalid name")
            if (!validText(l.description, 0, LoanRules.MAX_DESCRIPTION)) fail("Loan ${l.id} has an invalid description")
            if (!Money.isValidAmount(l.amountPaise)) fail("Loan ${l.id} has an invalid amount")
            if (date(l.date) == null || (l.dueDate != null && date(l.dueDate) == null)) fail("Loan ${l.id} has an invalid date")
            l.splitOf?.let { if (!validText(it, 1, 200)) fail("Loan ${l.id} has an invalid split") }
            loanAmounts[l.id] = l.amountPaise
        }
        val repaymentIds = HashSet<Long>()
        val repaid = HashMap<Long, Long>()
        for (r in s.loanRepayments.orEmpty()) {
            if (r.id <= 0 || !repaymentIds.add(r.id)) fail("Repayment has an invalid id")
            if (r.loanId !in loanAmounts) fail("Repayment ${r.id} refers to a missing loan")
            if (!Money.isValidAmount(r.amountPaise)) fail("Repayment ${r.id} has an invalid amount")
            if (!validText(r.note, 0, LoanRules.MAX_NOTE)) fail("Repayment ${r.id} has an invalid note")
            if (date(r.date) == null) fail("Repayment ${r.id} has an invalid date")
            if (Money.isValidAmount(r.amountPaise)) repaid[r.loanId] = (repaid[r.loanId] ?: 0L) + r.amountPaise
        }
        for ((id, total) in repaid) {
            if (total > (loanAmounts[id] ?: 0L)) fail("Loan $id has more repaid than was lent or borrowed")
        }

        // --- Trips, and transactions' trips and other currencies ---
        val tripIds = HashSet<Long>()
        for (t in s.trips.orEmpty()) {
            if (t.id <= 0 || !tripIds.add(t.id)) fail("Trip has an invalid id")
            if (!validText(t.name, 1, 40) || t.name.isBlank()) fail("Trip ${t.id} has an invalid name")
            if (t.currency != null && !CURRENCY.matches(t.currency)) fail("Trip ${t.id} has an invalid currency")
            val start = date(t.startDate)
            val end = t.endDate?.let(::date)
            if (start == null || (t.endDate != null && end == null) || (start != null && end != null && end < start)) fail("Trip ${t.id} has invalid dates")
            t.budgetPaise?.let { if (!Money.isValidAmount(it)) fail("Trip ${t.id} has an invalid budget") }
        }
        for (t in s.transactions) {
            t.tripId?.let { if (it !in tripIds) fail("Transaction ${t.id} refers to a missing trip") }
            if ((t.foreignCurrency == null) != (t.foreignAmount == null)) fail("Transaction ${t.id} has half an amount in another currency")
            t.foreignCurrency?.let { if (!CURRENCY.matches(it)) fail("Transaction ${t.id} has an invalid currency") }
            t.foreignAmount?.let { if (it <= 0 || it > Money.MAX_PAISE) fail("Transaction ${t.id} has an invalid amount in another currency") }
        }

        // --- Repeating transactions ---
        val recurringIds = HashSet<Long>()
        for (r in s.recurring.orEmpty()) {
            if (r.id <= 0 || !recurringIds.add(r.id)) fail("Repeating transaction has an invalid id")
            val type = enumOrNull<TransactionType>(r.type)
            if (type == null || type == TransactionType.REFUND) fail("Repeating transaction ${r.id} has an invalid type")
            if (!Money.isValidAmount(r.amountPaise)) fail("Repeating transaction ${r.id} has an invalid amount")
            if (r.accountId !in accountTypes) fail("Repeating transaction ${r.id} refers to a missing account")
            r.toAccountId?.let { if (it !in accountTypes) fail("Repeating transaction ${r.id} refers to a missing account") }
            r.categoryId?.let { if (it !in categoryKinds) fail("Repeating transaction ${r.id} refers to a missing category") }
            if (r.channel != null && enumOrNull<PaymentChannel>(r.channel) == null) fail("Repeating transaction ${r.id} has an unknown method")
            if (r.provider != null && enumOrNull<PaymentProvider>(r.provider) == null) fail("Repeating transaction ${r.id} has an unknown app")
            if (!validText(r.description, 0, io.github.sharveshar.mnyboxd.domain.ledger.TransactionRules.MAX_DESCRIPTION)) fail("Repeating transaction ${r.id} has an invalid description")
            if (enumOrNull<io.github.sharveshar.mnyboxd.domain.model.RepeatEvery>(r.every) == null) fail("Repeating transaction ${r.id} has an unknown repeat")
            if (enumOrNull<io.github.sharveshar.mnyboxd.domain.model.RecurringStatus>(r.status) == null) fail("Repeating transaction ${r.id} has an unknown status")
            if (r.interval !in io.github.sharveshar.mnyboxd.domain.recurring.RepeatMath.INTERVALS) fail("Repeating transaction ${r.id} has an invalid interval")
            if (r.anchorDay !in 1..31) fail("Repeating transaction ${r.id} has an invalid day")
            if (date(r.nextDate) == null || (r.endDate != null && date(r.endDate) == null)) fail("Repeating transaction ${r.id} has an invalid date")
        }

        // --- Favourites ---
        val favouriteIds = HashSet<Long>()
        for (f in s.favourites.orEmpty()) {
            if (f.id <= 0 || !favouriteIds.add(f.id)) fail("Favourite has an invalid id")
            val type = enumOrNull<TransactionType>(f.type)
            if (type != TransactionType.EXPENSE && type != TransactionType.INCOME) fail("Favourite ${f.id} has an invalid type")
            if (!Money.isValidAmount(f.amountPaise)) fail("Favourite ${f.id} has an invalid amount")
            if (!validText(f.name, 1, io.github.sharveshar.mnyboxd.data.repo.FavouriteRepository.MAX_NAME)) fail("Favourite ${f.id} has an invalid name")
            if (f.accountId !in accountTypes) fail("Favourite ${f.id} refers to a missing account")
            if (f.categoryId !in categoryKinds) fail("Favourite ${f.id} refers to a missing category")
            if (f.channel != null && enumOrNull<PaymentChannel>(f.channel) == null) fail("Favourite ${f.id} has an unknown method")
            if (f.provider != null && enumOrNull<PaymentProvider>(f.provider) == null) fail("Favourite ${f.id} has an unknown app")
        }

        // --- Receipt photos ---
        val txIds = s.transactions.mapTo(HashSet()) { it.id }
        val receiptIds = HashSet<Long>()
        val receiptNames = HashSet<String>()
        for (r in s.receipts.orEmpty()) {
            if (r.id <= 0 || !receiptIds.add(r.id)) fail("Receipt photo has an invalid id")
            if (r.transactionId !in txIds) fail("Receipt photo ${r.id} refers to a missing transaction")
            if (!FILE_NAME.matches(r.fileName) || r.fileName.startsWith(".") || !receiptNames.add(r.fileName)) fail("Receipt photo ${r.id} has an invalid name")
            if (r.jpeg.length > MAX_RECEIPT_BASE64 || runCatching { java.util.Base64.getDecoder().decode(r.jpeg) }.isFailure) fail("Receipt photo ${r.id} is damaged")
        }

        if (problems.isNotEmpty()) return BackupValidation.Invalid(problems)
        return BackupValidation.Valid(
            s,
            BackupSummary(s.createdAt, s.accounts.size, s.categories.size, s.transactions.size, s.budgets.size, s.goals?.size),
        )
    }

    private fun validText(s: String, min: Int, max: Int) = s.length in min..max && s.none { it.isISOControl() }

    private inline fun <reified E : Enum<E>> enumOrNull(name: String): E? = enumValues<E>().firstOrNull { it.name == name }
}
