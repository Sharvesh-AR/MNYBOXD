// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.backup

import io.github.sharveshar.mnyboxd.data.db.FavouriteEntity
import androidx.room.withTransaction
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.AccountEntity
import io.github.sharveshar.mnyboxd.data.db.BudgetEntity
import io.github.sharveshar.mnyboxd.data.db.BudgetOverrideEntity
import io.github.sharveshar.mnyboxd.data.db.CategoryEntity
import io.github.sharveshar.mnyboxd.data.db.GoalContributionEntity
import io.github.sharveshar.mnyboxd.data.db.SavingsGoalEntity
import io.github.sharveshar.mnyboxd.data.db.LoanEntity
import io.github.sharveshar.mnyboxd.data.db.LoanLedgerEntity
import io.github.sharveshar.mnyboxd.data.db.LoanRepaymentEntity
import io.github.sharveshar.mnyboxd.data.db.SubscriptionEntity
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.data.db.SubscriptionPaymentEntity
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.model.SubscriptionStatus
import io.github.sharveshar.mnyboxd.data.db.SeedData
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.db.TransactionEntity
import io.github.sharveshar.mnyboxd.data.db.TransactionRow
import io.github.sharveshar.mnyboxd.data.db.AttachmentEntity
import io.github.sharveshar.mnyboxd.data.db.RecurringEntity
import io.github.sharveshar.mnyboxd.data.db.TripEntity
import io.github.sharveshar.mnyboxd.domain.model.RecurringStatus
import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.ContributionKind
import io.github.sharveshar.mnyboxd.domain.model.GoalStatus
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.PaymentProvider
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import java.io.OutputStream
import java.io.Writer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class BackupRepository(
    private val db: MnyboxdDatabase,
    /** Where receipt photos are kept; null leaves them out of backups (tests). */
    private val receiptsDir: java.io.File? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Receipt photos left out of the last snapshot because the file would be too large. */
    @Volatile var receiptsLeftOut: Int = 0
        private set

    suspend fun snapshot(): BackupSnapshot = db.withTransaction {
        val receipts = receipts()
        BackupValidator.withoutLeftovers(BackupSnapshot(
            schema = BackupCodec.SCHEMA_VERSION,
            createdAt = clock(),
            accounts = db.accountDao().getAll().map {
                BackupAccount(
                    it.id, it.name, it.institution, it.type.name, it.openingBalancePaise, it.linkedAccountId, it.creditLimitPaise, it.colorIndex, it.archived, it.sortOrder, it.createdAt,
                    it.statementDay, it.dueDay, it.billReminders, it.billFor, it.billAmountPaise, it.billMinimumPaise, it.billPaid, it.lastDigits,
                )
            },
            categories = db.categoryDao().getAll().map {
                BackupCategory(it.id, it.key, it.name, it.kind.name, it.iconKey, it.colorIndex, it.archived, it.sortOrder)
            },
            transactions = db.transactionDao().getAll().map {
                BackupTransaction(
                    it.id, it.type.name, it.amountPaise, it.accountId, it.toAccountId, it.categoryId, it.channel?.name,
                    it.provider?.name, it.instrumentAccountId, it.refundOfId, it.description, it.occurredAt, it.createdAt,
                    it.updatedAt, it.clientRef, it.tripId, it.foreignCurrency, it.foreignAmount,
                )
            },
            budgets = db.budgetDao().getAll().map { BackupBudget(it.id, it.categoryId, it.amountPaise, it.updatedAt, it.period.name) },
            budgetOverrides = db.budgetDao().getOverrides().map { BackupBudgetOverride(it.id, it.month, it.categoryId, it.amountPaise, it.updatedAt) },
            goals = db.goalDao().getAll().map {
                BackupGoal(it.id, it.name, it.targetPaise, it.description, it.iconKey, it.targetDate, it.status.name, it.archived, it.sortOrder, it.createdAt, it.updatedAt)
            }.takeIf { it.isNotEmpty() },
            goalContributions = db.goalDao().getAllContributions().map {
                BackupGoalContribution(it.id, it.goalId, it.kind.name, it.amountPaise, it.note, it.occurredAt, it.createdAt)
            }.takeIf { it.isNotEmpty() },
            subscriptions = db.subscriptionDao().getAll().map {
                BackupSubscription(
                    it.id, it.name, it.amountPaise, it.frequency.name, it.nextDue, it.billingDay, it.categoryId, it.accountId,
                    it.description, it.remindDaysBefore, it.remindedFor, it.status.name, it.createdAt, it.updatedAt,
                )
            }.takeIf { it.isNotEmpty() },
            subscriptionPayments = db.subscriptionDao().getAllPayments().map {
                BackupSubscriptionPayment(it.id, it.subscriptionId, it.dueDate, it.amountPaise, it.paidOn, it.createdAt)
            }.takeIf { it.isNotEmpty() },
            loans = db.loanDao().getAll().map {
                BackupLoan(it.id, it.kind.name, it.person, it.amountPaise, it.date, it.dueDate, it.description, it.accountId, it.createdAt, it.updatedAt, it.splitOf)
            }.takeIf { it.isNotEmpty() },
            loanRepayments = db.loanDao().getAllRepayments().map {
                BackupLoanRepayment(it.id, it.loanId, it.amountPaise, it.date, it.note, it.accountId, it.createdAt)
            }.takeIf { it.isNotEmpty() },
            loanLedgerAccountId = db.loanDao().ledger()?.accountId,
            recurring = db.recurringDao().getAll().map {
                BackupRecurring(
                    it.id, it.type.name, it.amountPaise, it.accountId, it.toAccountId, it.categoryId, it.channel?.name, it.provider?.name,
                    it.description, it.every.name, it.interval, it.anchorDay, it.nextDate, it.endDate, it.autoAdd, it.status.name, it.createdAt, it.updatedAt,
                )
            }.takeIf { it.isNotEmpty() },
            trips = db.tripDao().getAll().map {
                BackupTrip(it.id, it.name, it.currency, it.startDate, it.endDate, it.budgetPaise, it.archived, it.createdAt, it.updatedAt)
            }.takeIf { it.isNotEmpty() },
            receipts = receipts,
            favourites = db.favouriteDao().getAll().map {
                BackupFavourite(it.id, it.name, it.type.name, it.amountPaise, it.accountId, it.categoryId, it.channel?.name, it.provider?.name, it.sortOrder, it.createdAt, it.updatedAt)
            }.takeIf { it.isNotEmpty() },
        ))
    }

    /**
     * Receipt photos, newest first, up to [RECEIPTS_BUDGET] bytes in all so the backup file stays
     * under the size MNYBOXD will read back. The ones that don't fit are counted in [receiptsLeftOut].
     */
    private suspend fun receipts(): List<BackupReceipt>? {
        receiptsLeftOut = 0
        val dir = receiptsDir ?: return null
        val all = db.attachmentDao().getAll().sortedByDescending { it.createdAt }
        var used = 0L
        val out = mutableListOf<BackupReceipt>()
        for (a in all) {
            val file = java.io.File(dir, java.io.File(a.fileName).name)
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: continue
            if (used + bytes.size > RECEIPTS_BUDGET) { receiptsLeftOut++; continue }
            used += bytes.size
            out += BackupReceipt(a.id, a.transactionId, a.fileName, a.createdAt, java.util.Base64.getEncoder().encodeToString(bytes))
        }
        return out.takeIf { it.isNotEmpty() }
    }

    companion object {
        /** Photos in a backup: Base64 makes them a third bigger, and a backup file is read up to 64 MB. */
        const val RECEIPTS_BUDGET = 30L * 1024 * 1024
    }

    /** Writes an encrypted backup. The caller supplies the stream for a user-chosen SAF document. */
    suspend fun exportEncrypted(out: OutputStream, password: CharArray) {
        val bytes = BackupCodec.encrypt(snapshot(), password)
        out.write(bytes)
        out.flush()
    }

    /**
     * Replaces ALL local data with [snapshot] in one database transaction. Callers must have
     * validated the snapshot with [BackupValidator] and obtained explicit user confirmation.
     * If anything fails the transaction rolls back and existing data is untouched.
     */
    suspend fun restore(validated: BackupValidation.Valid) {
        val s = validated.snapshot
        val written = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { writeReceipts(s) }
        db.withTransaction {
            val m = db.maintenanceDao()
            m.deleteRefunds()
            m.deleteTransactions()
            m.deleteBudgets()
            m.deleteBudgetOverrides()
            m.deleteLinkedAccounts()
            m.deleteAccounts()
            m.deleteCategories()

            m.insertCategories(s.categories.map {
                CategoryEntity(it.id, it.key, it.name, CategoryKind.valueOf(it.kind), it.iconKey, it.colorIndex, it.archived, it.sortOrder)
            })
            val accounts = s.accounts.map {
                AccountEntity(
                    it.id, it.name, it.institution, AccountType.valueOf(it.type), it.openingBalancePaise, it.linkedAccountId, it.creditLimitPaise, it.colorIndex, it.archived, it.sortOrder, it.createdAt,
                    statementDay = it.statementDay, dueDay = it.dueDay, billReminders = it.billReminders, billFor = it.billFor,
                    billAmountPaise = it.billAmountPaise, billMinimumPaise = it.billMinimumPaise, billPaid = it.billPaid,
                    lastDigits = it.lastDigits,
                )
            }
            // Parents before the debit cards that link to them.
            m.insertAccounts(accounts.filter { it.linkedAccountId == null })
            m.insertAccounts(accounts.filter { it.linkedAccountId != null })
            val txs = s.transactions.map {
                TransactionEntity(
                    it.id, TransactionType.valueOf(it.type), it.amountPaise, it.accountId, it.toAccountId, it.categoryId,
                    it.channel?.let(PaymentChannel::valueOf), it.provider?.let(PaymentProvider::valueOf),
                    it.instrumentAccountId, it.refundOfId, it.description, it.occurredAt, it.createdAt, it.updatedAt, it.clientRef,
                    tripId = it.tripId, foreignCurrency = it.foreignCurrency, foreignAmount = it.foreignAmount,
                )
            }
            // Trips before the transactions tagged with them. A backup without trips keeps the phone's.
            if (s.trips != null) {
                m.deleteTrips()
                m.insertTrips(s.trips.map { TripEntity(it.id, it.name, it.currency, it.startDate, it.endDate, it.budgetPaise, it.archived, it.createdAt, it.updatedAt) })
            }
            // Originals before the refunds that reference them.
            m.insertTransactions(txs.filter { it.refundOfId == null })
            m.insertTransactions(txs.filter { it.refundOfId != null })
            m.insertBudgets(s.budgets.map { BudgetEntity(it.id, it.categoryId, it.amountPaise, it.updatedAt, BudgetPeriod.valueOf(it.period)) })
            m.insertBudgetOverrides(s.budgetOverrides.map { BudgetOverrideEntity(it.id, it.month, it.categoryId, it.amountPaise, it.updatedAt) })
            // A backup without goals (made before 2.11, or when there were none) keeps the phone's.
            if (s.goals != null) {
                m.deleteGoals()
                m.insertGoals(s.goals.map {
                    SavingsGoalEntity(it.id, it.name, it.targetPaise, it.description, it.iconKey, it.targetDate, GoalStatus.valueOf(it.status), it.archived, it.sortOrder, it.createdAt, it.updatedAt)
                })
                val contributions = s.goalContributions.orEmpty().map {
                    GoalContributionEntity(it.id, it.goalId, ContributionKind.valueOf(it.kind), it.amountPaise, it.note, it.occurredAt, it.createdAt)
                }
                // Deposits first: a withdrawal is only accepted when the money is already there.
                m.insertGoalContributions(contributions.filter { it.kind == ContributionKind.DEPOSIT })
                m.insertGoalContributions(contributions.filter { it.kind == ContributionKind.WITHDRAWAL })
            }
            // Likewise, a backup without subscriptions keeps the phone's.
            if (s.subscriptions != null) {
                m.deleteSubscriptions()
                m.insertSubscriptions(s.subscriptions.map {
                    SubscriptionEntity(
                        it.id, it.name, it.amountPaise, BillingFrequency.valueOf(it.frequency), it.nextDue, it.billingDay, it.categoryId,
                        it.accountId, it.description, it.remindDaysBefore, it.remindedFor, SubscriptionStatus.valueOf(it.status), it.createdAt, it.updatedAt,
                    )
                })
                m.insertSubscriptionPayments(s.subscriptionPayments.orEmpty().map {
                    SubscriptionPaymentEntity(it.id, it.subscriptionId, it.dueDate, it.amountPaise, it.paidOn, it.createdAt)
                })
            }
            // Likewise for money lent and borrowed. The "Lent & borrowed" account is always taken from
            // the backup (whose accounts replace the phone's), so it never points at someone else's.
            if (s.loans != null) {
                m.deleteLoans()
                m.insertLoans(s.loans.map {
                    LoanEntity(it.id, LoanKind.valueOf(it.kind), it.person, it.amountPaise, it.date, it.dueDate, it.description, it.accountId, it.createdAt, it.updatedAt, splitOf = it.splitOf)
                })
                m.insertLoanRepayments(s.loanRepayments.orEmpty().map {
                    LoanRepaymentEntity(it.id, it.loanId, it.amountPaise, it.date, it.note, it.accountId, it.createdAt)
                })
            }
            m.deleteLoanLedger()
            s.loanLedgerAccountId?.let { m.insertLoanLedger(LoanLedgerEntity(accountId = it)) }
            // Repeating rules always come from the backup: the phone's point at accounts just replaced.
            m.deleteRecurring()
            m.insertRecurring(s.recurring.orEmpty().map {
                RecurringEntity(
                    it.id, TransactionType.valueOf(it.type), it.amountPaise, it.accountId, it.toAccountId, it.categoryId,
                    it.channel?.let(PaymentChannel::valueOf), it.provider?.let(PaymentProvider::valueOf), it.description,
                    RepeatEvery.valueOf(it.every), it.interval, it.anchorDay, it.nextDate, it.endDate, it.autoAdd, RecurringStatus.valueOf(it.status), it.createdAt, it.updatedAt,
                )
            })
            // Favourites likewise.
            db.favouriteDao().deleteAll()
            db.favouriteDao().insertAll(s.favourites.orEmpty().map {
                FavouriteEntity(
                    it.id, it.name, TransactionType.valueOf(it.type), it.amountPaise, it.accountId, it.categoryId,
                    it.channel?.let(PaymentChannel::valueOf), it.provider?.let(PaymentProvider::valueOf), it.sortOrder, it.createdAt, it.updatedAt,
                )
            })
            // Photos belong to the transactions just replaced: the phone's go, the backup's come in.
            // Their files were written before this transaction; files nobody points at are tidied later.
            db.attachmentDao().deleteAll()
            db.attachmentDao().insertAll(written)
        }
        // The phone's old photos now belong to nothing.
        val keep = written.map { it.fileName }.toSet()
        receiptsDir?.let { dir -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { dir.listFiles()?.filter { it.name !in keep }?.forEach { it.delete() } } }
    }

    /** Writes the backup's photos into the receipts folder (under their own names) and returns their rows. */
    private fun writeReceipts(s: BackupSnapshot): List<AttachmentEntity> {
        val dir = receiptsDir ?: return emptyList()
        return s.receipts.orEmpty().mapNotNull { r ->
            val bytes = runCatching { java.util.Base64.getDecoder().decode(r.jpeg) }.getOrNull() ?: return@mapNotNull null
            val name = java.io.File(r.fileName).name
            runCatching { java.io.File(dir.apply { mkdirs() }, name).writeBytes(bytes) }.getOrNull() ?: return@mapNotNull null
            AttachmentEntity(r.id, r.transactionId, name, bytes.size.toLong(), r.createdAt)
        }
    }

    /**
     * Deletes every transaction, budget, savings goal, subscription, loan, repeating rule, favourite, trip, receipt photo record, account and category and puts back the defaults a new
     * install starts with (default categories and the Cash wallet), all in one database
     * transaction: if anything fails, nothing is deleted. Part of Settings → Reset MNYBOXD.
     */
    suspend fun resetToDefaults(now: Long) {
        db.withTransaction {
            val m = db.maintenanceDao()
            m.deleteRefunds()
            m.deleteTransactions()
            m.deleteBudgets()
            m.deleteBudgetOverrides()
            m.deleteLinkedAccounts()
            m.deleteAccounts()
            m.deleteCategories()
            m.deleteGoals()
            m.deleteSubscriptions()
            m.deleteLoans()
            m.deleteLoanLedger()
            m.deleteRecurring()
            m.deleteTrips()
            db.attachmentDao().deleteAll()
            db.favouriteDao().deleteAll()
            SeedData.insertDefaults(db.openHelper.writableDatabase, now)
        }
    }

    /** Plain-text CSV of all transactions. The UI warns that this file is unencrypted. */
    suspend fun exportCsv(writer: Writer, zone: ZoneId = ZoneId.systemDefault()) {
        CsvExporter.write(db.transactionDao().getAllRows(), writer, zone)
    }
}

object CsvExporter {
    private val dateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    val header = listOf("Date", "Time", "Type", "Amount (INR)", "Category", "Account", "To account", "Card", "Payment method", "Payment app", "Description")

    fun write(rows: List<TransactionRow>, writer: Writer, zone: ZoneId) {
        writer.write(header.joinToString(",") { cell(it) })
        writer.write("\r\n")
        for (r in rows) {
            val dt = Instant.ofEpochMilli(r.occurredAt).atZone(zone)
            val line = listOf(
                dt.format(dateFormat),
                dt.format(timeFormat),
                r.type.label,
                Money.toPlainString(r.amountPaise),
                r.categoryName.orEmpty(),
                r.accountName,
                r.toAccountName.orEmpty(),
                r.instrumentName.orEmpty(),
                r.channel?.label.orEmpty(),
                r.provider?.label.orEmpty(),
                r.description,
            )
            writer.write(line.mapIndexed { i, v -> if (i == 3) v else cell(v) }.joinToString(","))
            writer.write("\r\n")
        }
        writer.flush()
    }

    /**
     * Quotes a text cell and neutralises spreadsheet formula injection: values starting with
     * = + - @ tab or CR are prefixed with an apostrophe.
     */
    fun cell(raw: String): String {
        val safe = if (raw.isNotEmpty() && raw[0] in charArrayOf('=', '+', '-', '@', '\t', '\r')) "'$raw" else raw
        return "\"" + safe.replace("\"", "\"\"") + "\""
    }
}
