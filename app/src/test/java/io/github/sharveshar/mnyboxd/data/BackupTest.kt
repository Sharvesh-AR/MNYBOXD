// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.StableNames
import io.github.sharveshar.mnyboxd.data.backup.BackupCodec
import io.github.sharveshar.mnyboxd.data.backup.BackupFormatException
import io.github.sharveshar.mnyboxd.data.backup.BackupPasswordException
import io.github.sharveshar.mnyboxd.data.backup.BackupRepository
import io.github.sharveshar.mnyboxd.data.backup.BackupValidation
import io.github.sharveshar.mnyboxd.data.backup.BackupValidator
import io.github.sharveshar.mnyboxd.data.backup.CsvExporter
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.TransactionRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.StringWriter
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val now = 1_760_000_000_000L
    private val password = "correct horse battery".toCharArray()
    private val fastIterations = 100_000

    private suspend fun populated(): Pair<io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase, Long> {
        val db = testDatabase()
        val accounts = AccountRepository(db) { now }
        val txs = TransactionRepository(db, { ZoneId.of("UTC") }, { now })
        val bank = (accounts.create(AccountInput("HDFC", "HDFC Bank", AccountType.SAVINGS, 50_000_00, null, null, 1)) as WriteResult.Ok).id
        val card = (accounts.create(AccountInput("HDFC Debit", "", AccountType.DEBIT_CARD, 0, bank, null, 1)) as WriteResult.Ok).id
        val cc = (accounts.create(AccountInput("Coral", "ICICI", AccountType.CREDIT_CARD, 0, null, 1_00_000_00, 2, statementDay = 20, dueDay = 8, billReminders = false)) as WriteResult.Ok).id
        io.github.sharveshar.mnyboxd.data.repo.CardRepository(db).setBillAmount(cc, java.time.LocalDate.of(2026, 12, 20), 1_234_00, 100_00)
        val food = db.categoryDao().getAll().first { it.key == "food" }.id
        val exp = (txs.save(TransactionDraft(TransactionType.EXPENSE, 1_000_00, cc, null, food, null, null, null, "=cmd|' /C calc'!A0", now), "a") as SaveResult.Saved).id
        txs.save(TransactionDraft(TransactionType.REFUND, 250_00, cc, null, null, null, null, exp, "partial", now), "b")
        txs.save(TransactionDraft(TransactionType.EXPENSE, 99_99, card, null, food, null, null, null, "Lunch, \"office\"", now), "c")
        txs.save(TransactionDraft(TransactionType.TRANSFER, 750_00, bank, cc, null, null, null, null, "repay", now), "d")
        val budgets = io.github.sharveshar.mnyboxd.data.repo.BudgetRepository(db) { now }
        budgets.setLimit(null, 20_000_00)
        budgets.setMonthLimit(java.time.YearMonth.of(2026, 12), null, 45_000_00)
        budgets.setMonthLimit(java.time.YearMonth.of(2026, 12), food, 9_000_00)
        budgets.setLimit(food, 400_00, io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod.DAILY)
        val shopping = db.categoryDao().getAll().first { it.key == "shopping" }.id
        budgets.setLimit(shopping, 2_500_00, io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod.WEEKLY)
        return db to bank
    }

    private suspend fun balances(db: io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase) =
        db.accountDao().observeWithBalances().first().associate { it.account.id to it.balancePaise }

    @Test fun `encrypted backup round trips and restores identical balances`() = runTest {
        val (source, _) = populated()
        val snapshot = BackupRepository(source) { now }.snapshot()
        val file = BackupCodec.encrypt(snapshot, password, fastIterations)
        // Ciphertext must not contain plaintext fragments.
        assertTrue(!String(file, Charsets.ISO_8859_1).contains("HDFC"))

        val decoded = BackupCodec.decrypt(file, password)
        assertEquals(snapshot, decoded)
        val validation = BackupValidator.validate(decoded)
        assertTrue(validation is BackupValidation.Valid)

        val target = testDatabase()
        BackupRepository(target).restore(validation as BackupValidation.Valid)
        assertEquals(balances(source), balances(target))
        assertEquals(source.transactionDao().getAll(), target.transactionDao().getAll())
        assertEquals(source.budgetDao().getOverrides(), target.budgetDao().getOverrides())
        // Credit card bill details come back too (reminder bookkeeping isn't backed up).
        val cardOf = { d: io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase -> kotlinx.coroutines.runBlocking { d.accountDao().getAll().first { it.type == AccountType.CREDIT_CARD } } }
        assertEquals(cardOf(source).copy(remindedAt = null, limitAlerted = false), cardOf(target))
        assertEquals(20, cardOf(target).statementDay)
        assertEquals(1_234_00L, cardOf(target).billAmountPaise)
        // Daily and weekly budgets come back as daily and weekly.
        assertEquals(source.budgetDao().getAll().sortedBy { it.id }, target.budgetDao().getAll().sortedBy { it.id })
        assertEquals(setOf("MONTHLY", "DAILY", "WEEKLY"), snapshot.budgets.map { it.period }.toSet())
        source.close(); target.close()
    }

    @Test fun `new backups start with MNYBOXDB, and backups made before the rename still restore`() = runTest {
        val (source, _) = populated()
        val snapshot = BackupRepository(source) { now }.snapshot()
        val fresh = BackupCodec.encrypt(snapshot, password, fastIterations)
        assertEquals("MNYBOXDB", String(fresh, 0, 8, Charsets.US_ASCII))
        // A backup from 2.7.0 or earlier: the same format with the old first eight bytes.
        val old = BackupCodec.encrypt(snapshot, password, fastIterations, magic = StableNames.OLD_BACKUP_MAGIC.toByteArray(Charsets.US_ASCII))
        assertEquals(snapshot, BackupCodec.decrypt(old, password))
        // The signature is authenticated with the rest of the header, so swapping it is caught.
        val swapped = old.copyOf().also { "MNYBOXDB".toByteArray(Charsets.US_ASCII).copyInto(it) }
        expect<BackupPasswordException> { BackupCodec.decrypt(swapped, password) }
        source.close()
    }

    @Test fun `wrong password and tampering are detected`() = runTest {
        val (db, _) = populated()
        val file = BackupCodec.encrypt(BackupRepository(db) { now }.snapshot(), password, fastIterations)
        expect<BackupPasswordException> { BackupCodec.decrypt(file, "wrong password!".toCharArray()) }
        // Flip a ciphertext byte
        val tampered = file.copyOf().also { it[it.size - 20] = (it[it.size - 20].toInt() xor 1).toByte() }
        expect<BackupPasswordException> { BackupCodec.decrypt(tampered, password) }
        // Flip a header byte (salt) – header is authenticated
        val header = file.copyOf().also { it[16] = (it[16].toInt() xor 1).toByte() }
        expect<BackupPasswordException> { BackupCodec.decrypt(header, password) }
        db.close()
    }

    @Test fun `malformed files are rejected with clear errors`() {
        expect<BackupFormatException> { BackupCodec.decrypt(ByteArray(0), password) }
        expect<BackupFormatException> { BackupCodec.decrypt("not a backup at all, just text".toByteArray(), password) }
        expect<BackupFormatException> { BackupCodec.decrypt("MNYBOXDB".toByteArray(), password) }
        val future = "MNYBOXDB".toByteArray() + byteArrayOf(9, 1, 0, 1, 0, 0) + ByteArray(64)
        expect<BackupFormatException> { BackupCodec.decrypt(future, password) }
        // Absurd iteration count (DoS) is refused before any key derivation.
        val dos = "MNYBOXDB".toByteArray() + byteArrayOf(1, 1, 0x7F, 0x7F, 0x7F, 0x7F) + ByteArray(64)
        expect<BackupFormatException> { BackupCodec.decrypt(dos, password) }
        expect<IllegalArgumentException> { BackupCodec.encrypt(sampleEmpty(), "short".toCharArray()) }
    }

    @Test fun `validator rejects inconsistent snapshots`() = runTest {
        val (db, bank) = populated()
        val good = BackupRepository(db) { now }.snapshot()
        db.close()
        fun invalid(s: io.github.sharveshar.mnyboxd.data.backup.BackupSnapshot) =
            assertTrue("should be invalid", BackupValidator.validate(s) is BackupValidation.Invalid)

        invalid(good.copy(schema = 2))
        invalid(good.copy(transactions = good.transactions.map { it.copy(amountPaise = -1) }))
        invalid(good.copy(transactions = good.transactions.map { it.copy(accountId = 999) }))
        invalid(good.copy(transactions = good.transactions + good.transactions.first()))
        invalid(good.copy(transactions = good.transactions.map { it.copy(type = "STEAL") }))
        invalid(good.copy(transactions = good.transactions.map { if (it.type == "REFUND") it.copy(amountPaise = 2_000_00) else it }))
        invalid(good.copy(transactions = good.transactions.map { if (it.type == "TRANSFER") it.copy(toAccountId = it.accountId) else it }))
        invalid(good.copy(accounts = good.accounts.map { if (it.id == bank) it.copy(type = "WALLET") else it }))
        invalid(good.copy(accounts = good.accounts.map { it.copy(name = "x".repeat(41)) }))
        invalid(good.copy(transactions = good.transactions.map { it.copy(description = "evil\u0000") }))
        invalid(good.copy(budgetOverrides = good.budgetOverrides.map { it.copy(month = "2026-13") }))
        invalid(good.copy(budgetOverrides = good.budgetOverrides + good.budgetOverrides.first().copy(id = 99)))
        invalid(good.copy(budgetOverrides = good.budgetOverrides.map { it.copy(amountPaise = 0) }))
        invalid(good.copy(budgets = good.budgets.map { it.copy(period = "YEARLY") }))
        // Backups made before month budgets existed still restore.
        assertTrue(BackupValidator.validate(good.copy(budgetOverrides = emptyList())) is BackupValidation.Valid)
        // So do backups made before daily and weekly budgets: theirs are all monthly.
        val old = BackupCodec.json.encodeToString(io.github.sharveshar.mnyboxd.data.backup.BackupSnapshot.serializer(), good).replace(Regex(",\\s*\"period\":\"[A-Z]+\""), "")
        val decoded = BackupCodec.json.decodeFromString(io.github.sharveshar.mnyboxd.data.backup.BackupSnapshot.serializer(), old)
        assertTrue(decoded.budgets.all { it.period == "MONTHLY" })
        assertTrue(BackupValidator.validate(decoded) is BackupValidation.Valid)
        assertEquals(2, good.budgetOverrides.size)
    }

    @Test fun `an account's last digits are backed up, and only written when there are some`() = runTest {
        val (source, bank) = populated()
        val repo = BackupRepository(source) { now }
        fun text(s: io.github.sharveshar.mnyboxd.data.backup.BackupSnapshot) = BackupCodec.json.encodeToString(io.github.sharveshar.mnyboxd.data.backup.BackupSnapshot.serializer(), s)
        // Without any, the file has no trace of them, so an older MNYBOXD can still read it.
        assertTrue(!text(repo.snapshot()).contains("lastDigits"))

        AccountRepository(source) { now }.learnDigits(bank, "1234")
        val snapshot = repo.snapshot()
        assertTrue(text(snapshot).contains("\"lastDigits\":\"1234\""))
        val valid = BackupValidator.validate(BackupCodec.decrypt(BackupCodec.encrypt(snapshot, password, fastIterations), password))
        val target = testDatabase()
        BackupRepository(target).restore(valid as BackupValidation.Valid)
        assertEquals("1234", target.accountDao().getById(bank)?.lastDigits)

        fun with(digits: String) = BackupValidator.validate(snapshot.copy(accounts = snapshot.accounts.map { if (it.id == bank) it.copy(lastDigits = digits) else it }))
        assertTrue(with("1234 567890 111 2222") is BackupValidation.Valid)
        // Never a whole number, never text, never more than are kept.
        for (bad in listOf("", "12", "1234567890123456", "1234  5678", "1234,5678", "abcd", " 1234", "111 222 333 444 555")) assertTrue(bad, with(bad) is BackupValidation.Invalid)
        source.close(); target.close()
    }

    @Test fun `savings goals and their history are backed up, restored and validated`() = runTest {
        val (source, _) = populated()
        val goals = io.github.sharveshar.mnyboxd.data.repo.GoalRepository(source) { now }
        val bike = (goals.create(io.github.sharveshar.mnyboxd.data.repo.GoalInput("New Bike", 1_50_000_00, "Classic", "bike", java.time.LocalDate.of(2027, 12, 31)), 10_000_00) as WriteResult.Ok).id
        val a = (goals.addContribution(bike, io.github.sharveshar.mnyboxd.domain.model.ContributionKind.DEPOSIT, 5_000_00) as WriteResult.Ok).id
        goals.addContribution(bike, io.github.sharveshar.mnyboxd.domain.model.ContributionKind.WITHDRAWAL, 12_000_00)
        goals.addContribution(bike, io.github.sharveshar.mnyboxd.domain.model.ContributionKind.DEPOSIT, 20_000_00)
        // The deposit made before the withdrawal is deleted: replaying by id would overdraw, so restore must not.
        assertTrue(goals.deleteContribution(a) is WriteResult.Ok)
        val phone = (goals.create(io.github.sharveshar.mnyboxd.data.repo.GoalInput("iPhone", 80_000_00)) as WriteResult.Ok).id
        goals.setArchived(phone, true)
        val snapshot = BackupRepository(source) { now }.snapshot()
        assertEquals(2, snapshot.goals?.size)
        val decoded = BackupCodec.decrypt(BackupCodec.encrypt(snapshot, password, fastIterations), password)
        assertEquals(snapshot, decoded)
        val valid = BackupValidator.validate(decoded) as BackupValidation.Valid
        assertEquals(2, valid.summary.goals)

        val target = testDatabase()
        val targetGoals = io.github.sharveshar.mnyboxd.data.repo.GoalRepository(target) { now }
        targetGoals.create(io.github.sharveshar.mnyboxd.data.repo.GoalInput("Replaced", 100))
        BackupRepository(target).restore(valid)
        val restored = target.goalDao().observeAll().first()
        assertEquals(listOf("New Bike", "iPhone"), restored.map { it.goal.name })
        assertEquals(18_000_00, restored.first { it.goal.id == bike }.savedPaise)
        assertTrue(restored.first { it.goal.id == phone }.goal.archived)
        assertEquals(source.goalDao().getAllContributions(), target.goalDao().getAllContributions())

        // A backup without goals (made before 2.11) leaves the phone's goals alone.
        val old = decoded.copy(goals = null, goalContributions = null)
        BackupRepository(target).restore(BackupValidator.validate(old) as BackupValidation.Valid)
        assertEquals(2, target.goalDao().getAll().size)
        // Reset removes them with everything else.
        BackupRepository(target).resetToDefaults(now)
        assertTrue(target.goalDao().getAll().isEmpty())
        assertTrue(target.goalDao().getAllContributions().isEmpty())

        fun invalid(s: io.github.sharveshar.mnyboxd.data.backup.BackupSnapshot) =
            assertTrue("should be invalid", BackupValidator.validate(s) is BackupValidation.Invalid)
        invalid(snapshot.copy(goals = snapshot.goals!!.map { it.copy(targetPaise = 0) }))
        invalid(snapshot.copy(goals = snapshot.goals!!.map { it.copy(status = "WON") }))
        invalid(snapshot.copy(goals = snapshot.goals!!.map { it.copy(targetDate = "2027-02-30") }))
        invalid(snapshot.copy(goals = snapshot.goals!!.map { it.copy(name = "") }))
        invalid(snapshot.copy(goals = snapshot.goals!! + snapshot.goals!!.first()))
        invalid(snapshot.copy(goalContributions = snapshot.goalContributions!!.map { it.copy(amountPaise = -1) }))
        invalid(snapshot.copy(goalContributions = snapshot.goalContributions!!.map { it.copy(goalId = 999) }))
        invalid(snapshot.copy(goalContributions = snapshot.goalContributions!!.map { it.copy(kind = "WITHDRAWAL") }))
        invalid(snapshot.copy(goals = null))
        source.close()
        target.close()
    }

    @Test fun `subscriptions and their payments are backed up, restored and validated`() = runTest {
        val (source, bank) = populated()
        val subs = io.github.sharveshar.mnyboxd.data.repo.SubscriptionRepository(source, { now }, { ZoneId.of("UTC") })
        val bills = source.categoryDao().getAll().first { it.key == "bills" }.id
        val tv = (subs.create(io.github.sharveshar.mnyboxd.data.repo.SubscriptionInput("Netflix", 649_00, io.github.sharveshar.mnyboxd.domain.model.BillingFrequency.MONTHLY, java.time.LocalDate.of(2025, 10, 31), bills, bank, "4K", 1)) as WriteResult.Ok).id
        val paid = (subs.markPaid(tv, java.time.LocalDate.of(2025, 10, 9), 649_00) as WriteResult.Ok).id
        val e = subs.expenseFor(paid)!!
        TransactionRepository(source, { ZoneId.of("UTC") }, { now }).save(TransactionDraft(TransactionType.EXPENSE, e.amountPaise, bank, null, bills, null, null, null, e.name, now), e.clientRef)
        val gym = (subs.create(io.github.sharveshar.mnyboxd.data.repo.SubscriptionInput("Gym", 12_000_00, io.github.sharveshar.mnyboxd.domain.model.BillingFrequency.YEARLY, java.time.LocalDate.of(2026, 1, 1), bills)) as WriteResult.Ok).id
        subs.setStatus(gym, io.github.sharveshar.mnyboxd.domain.model.SubscriptionStatus.PAUSED)

        val snapshot = BackupRepository(source) { now }.snapshot()
        assertEquals(2, snapshot.subscriptions?.size)
        val decoded = BackupCodec.decrypt(BackupCodec.encrypt(snapshot, password, fastIterations), password)
        assertEquals(snapshot, decoded)
        val valid = BackupValidator.validate(decoded) as BackupValidation.Valid

        val target = testDatabase()
        io.github.sharveshar.mnyboxd.data.repo.SubscriptionRepository(target).create(
            io.github.sharveshar.mnyboxd.data.repo.SubscriptionInput("Replaced", 100, io.github.sharveshar.mnyboxd.domain.model.BillingFrequency.WEEKLY, java.time.LocalDate.of(2026, 1, 1), 1),
        )
        BackupRepository(target).restore(valid)
        assertEquals(source.subscriptionDao().getAll(), target.subscriptionDao().getAll())
        assertEquals(source.subscriptionDao().getAllPayments(), target.subscriptionDao().getAllPayments())
        // The restored payment still knows its restored expense.
        assertEquals(1, target.subscriptionDao().observePayments(tv).first().count { it.expenseId != null })
        assertEquals("HDFC", target.subscriptionDao().observe(tv).first()!!.accountName)

        // A backup without subscriptions (made before them) leaves the phone's alone, links included.
        BackupRepository(target).restore(BackupValidator.validate(decoded.copy(subscriptions = null, subscriptionPayments = null)) as BackupValidation.Valid)
        assertEquals(2, target.subscriptionDao().getAll().size)
        assertEquals("Bills & Utilities", target.subscriptionDao().observe(tv).first()!!.categoryName)
        // Reset removes them with everything else.
        BackupRepository(target).resetToDefaults(now)
        assertTrue(target.subscriptionDao().getAll().isEmpty())
        assertTrue(target.subscriptionDao().getAllPayments().isEmpty())

        fun invalid(s: io.github.sharveshar.mnyboxd.data.backup.BackupSnapshot) =
            assertTrue("should be invalid", BackupValidator.validate(s) is BackupValidation.Invalid)
        val list = snapshot.subscriptions!!
        val pays = snapshot.subscriptionPayments!!
        invalid(snapshot.copy(subscriptions = list.map { it.copy(amountPaise = 0) }))
        invalid(snapshot.copy(subscriptions = list.map { it.copy(frequency = "DAILY") }))
        invalid(snapshot.copy(subscriptions = list.map { it.copy(status = "GONE") }))
        invalid(snapshot.copy(subscriptions = list.map { it.copy(nextDue = "2027-02-30") }))
        invalid(snapshot.copy(subscriptions = list.map { it.copy(billingDay = 32) }))
        invalid(snapshot.copy(subscriptions = list.map { it.copy(remindDaysBefore = 2) }))
        invalid(snapshot.copy(subscriptions = list.map { it.copy(name = "") }))
        invalid(snapshot.copy(subscriptions = list + list.first()))
        invalid(snapshot.copy(subscriptionPayments = pays.map { it.copy(subscriptionId = 999) }))
        invalid(snapshot.copy(subscriptionPayments = pays + pays.first().copy(id = 99)))
        invalid(snapshot.copy(subscriptionPayments = pays.map { it.copy(paidOn = "yesterday") }))
        invalid(snapshot.copy(subscriptions = null))
        source.close()
        target.close()
    }

    @Test fun `backups without subscriptions stay readable by earlier versions`() = runTest {
        val (db, _) = populated()
        val text = BackupCodec.json.encodeToString(io.github.sharveshar.mnyboxd.data.backup.BackupSnapshot.serializer(), BackupRepository(db) { now }.snapshot())
        assertTrue("no subscription keys when there are none", !text.contains("subscription"))
        db.close()
    }

    @Test fun `lent and borrowed money is backed up and restored with its transfers and balances`() = runTest {
        val (source, bank) = populated()
        val loans = io.github.sharveshar.mnyboxd.data.repo.LoanRepository(source, { now }, { ZoneId.of("UTC") })
        val day = java.time.LocalDate.of(2025, 10, 1)
        val rahul = (loans.create(io.github.sharveshar.mnyboxd.data.repo.LoanInput(io.github.sharveshar.mnyboxd.domain.model.LoanKind.LENT, "Rahul", 10_000_00, day, day.plusDays(30), "Bike repair", bank)) as WriteResult.Ok).id
        loans.addRepayment(rahul, 2_000_00, day.plusDays(2), bank, "UPI")
        loans.addRepayment(rahul, 3_000_00, day.plusDays(4), null)
        loans.create(io.github.sharveshar.mnyboxd.data.repo.LoanInput(io.github.sharveshar.mnyboxd.domain.model.LoanKind.BORROWED, "Priya", 500_00, day))
        val before = balances(source)

        val snapshot = BackupRepository(source) { now }.snapshot()
        assertEquals(2, snapshot.loans?.size)
        assertEquals(2, snapshot.loanRepayments?.size)
        val decoded = BackupCodec.decrypt(BackupCodec.encrypt(snapshot, password, fastIterations), password)
        assertEquals(snapshot, decoded)
        val valid = BackupValidator.validate(decoded) as BackupValidation.Valid

        val target = testDatabase()
        BackupRepository(target).restore(valid)
        assertEquals(source.loanDao().getAll(), target.loanDao().getAll())
        assertEquals(source.loanDao().getAllRepayments(), target.loanDao().getAllRepayments())
        assertEquals(before, balances(target))
        assertEquals(5_000_00L, target.loanDao().getRow(rahul)!!.let { it.loan.amountPaise - it.repaidPaise })
        // The restored ledger account is used again, not a second one made.
        val targetLoans = io.github.sharveshar.mnyboxd.data.repo.LoanRepository(target, { now }, { ZoneId.of("UTC") })
        assertEquals(source.loanDao().ledger(), target.loanDao().ledger())
        targetLoans.addRepayment(rahul, 1_000_00, day.plusDays(5), bank)
        assertEquals(1, target.accountDao().getAll().count { it.name == io.github.sharveshar.mnyboxd.data.repo.LoanRepository.LEDGER_NAME })

        // A backup made before lent and borrowed money keeps the phone's records but never points at a wrong ledger.
        BackupRepository(target).restore(BackupValidator.validate(decoded.copy(loans = null, loanRepayments = null, loanLedgerAccountId = null)) as BackupValidation.Valid)
        assertEquals(2, target.loanDao().getAll().size)
        assertNull(target.loanDao().ledger())
        // Reset removes them with everything else.
        BackupRepository(target).resetToDefaults(now)
        assertTrue(target.loanDao().getAll().isEmpty())
        assertTrue(target.loanDao().getAllRepayments().isEmpty())

        fun invalid(s: io.github.sharveshar.mnyboxd.data.backup.BackupSnapshot) =
            assertTrue("should be invalid", BackupValidator.validate(s) is BackupValidation.Invalid)
        val list = snapshot.loans!!
        val reps = snapshot.loanRepayments!!
        invalid(snapshot.copy(loans = list.map { it.copy(amountPaise = 0) }))
        invalid(snapshot.copy(loans = list.map { it.copy(kind = "GIFT") }))
        invalid(snapshot.copy(loans = list.map { it.copy(person = " ") }))
        invalid(snapshot.copy(loans = list.map { it.copy(date = "2025-13-01") }))
        invalid(snapshot.copy(loans = list + list.first()))
        invalid(snapshot.copy(loanRepayments = reps.map { it.copy(loanId = 999) }))
        invalid(snapshot.copy(loanRepayments = reps + reps.first().copy(id = 99, amountPaise = 6_000_00)))
        invalid(snapshot.copy(loanRepayments = reps.map { it.copy(amountPaise = -1) }))
        invalid(snapshot.copy(loanLedgerAccountId = 999))
        invalid(snapshot.copy(loans = null))
        source.close()
        target.close()
    }

    @Test fun `backups without lent and borrowed money stay readable by earlier versions`() = runTest {
        val (db, _) = populated()
        val text = BackupCodec.json.encodeToString(io.github.sharveshar.mnyboxd.data.backup.BackupSnapshot.serializer(), BackupRepository(db) { now }.snapshot())
        assertTrue("no loan keys when there are none", !text.contains("loan"))
        db.close()
    }

    @Test fun `backups without goals stay readable by earlier versions`() = runTest {
        val (db, _) = populated()
        val text = BackupCodec.json.encodeToString(io.github.sharveshar.mnyboxd.data.backup.BackupSnapshot.serializer(), BackupRepository(db) { now }.snapshot())
        assertTrue("no goal keys when there are no goals", !text.contains("goal"))
        db.close()
    }

    @Test fun `failed restore rolls back and keeps existing data`() = runTest {
        val (db, _) = populated()
        val before = db.transactionDao().getAll()
        val snapshot = BackupRepository(db) { now }.snapshot()
        // Bypass the validator with a broken reference; the DB must reject and roll back.
        val broken = snapshot.copy(transactions = snapshot.transactions.map { it.copy(accountId = 424242) })
        try {
            BackupRepository(db).restore(BackupValidation.Valid(broken, BackupValidator.run { (validate(snapshot) as BackupValidation.Valid).summary }))
            fail("restore should fail")
        } catch (e: Exception) {
            // expected
        }
        assertEquals(before, db.transactionDao().getAll())
        db.close()
    }

    @Test fun `csv export quotes cells and neutralises formulas`() = runTest {
        val (db, _) = populated()
        val out = StringWriter()
        BackupRepository(db).exportCsv(out, ZoneId.of("UTC"))
        val text = out.toString()
        assertTrue(text.contains("\"'=cmd|' /C calc'!A0\""))
        assertTrue(text.contains("\"Lunch, \"\"office\"\"\""))
        assertTrue(text.contains(",99.99,"))
        assertEquals(5, text.trim().lines().size)
        assertEquals("\"'-5\"", CsvExporter.cell("-5"))
        assertEquals("\"'@SUM(A1)\"", CsvExporter.cell("@SUM(A1)"))
        db.close()
    }

    private fun sampleEmpty() = io.github.sharveshar.mnyboxd.data.backup.BackupSnapshot(1, now, emptyList(), emptyList(), emptyList(), emptyList())

    private inline fun <reified T : Throwable> expect(block: () -> Unit) {
        try {
            block()
            fail("Expected ${T::class.simpleName}")
        } catch (e: Throwable) {
            if (e !is T) throw AssertionError("Expected ${T::class.simpleName} but got $e", e)
        }
    }
}
