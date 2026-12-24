// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import io.github.sharveshar.mnyboxd.domain.insights.range
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.LoanRepaymentEntity
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabaseCallback
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.BudgetRepository
import io.github.sharveshar.mnyboxd.data.repo.LoanInput
import io.github.sharveshar.mnyboxd.data.repo.LoanRepository
import io.github.sharveshar.mnyboxd.data.repo.TransactionRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.insights.BudgetMath
import io.github.sharveshar.mnyboxd.domain.insights.Insights
import io.github.sharveshar.mnyboxd.domain.insights.TimeRange
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.common.AccountUi
import io.github.sharveshar.mnyboxd.ui.common.netWorth
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Money lent and borrowed in the real database: records, repayments, and what it does to balances. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LoanRepositoryTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 1)
    private val clock = { today.atTime(20, 0).atZone(zone).toInstant().toEpochMilli() }
    private lateinit var db: MnyboxdDatabase
    private lateinit var loans: LoanRepository
    private lateinit var txs: TransactionRepository
    private var hdfc = 0L
    private var sbi = 0L

    @Before fun setUp() = runTest {
        db = testDatabase()
        loans = LoanRepository(db, clock, { zone })
        txs = TransactionRepository(db, { zone }, clock)
        val accounts = AccountRepository(db, clock)
        hdfc = (accounts.create(AccountInput("HDFC", "", AccountType.SAVINGS, 50_000_00, null, null, 1)) as WriteResult.Ok).id
        sbi = (accounts.create(AccountInput("SBI", "", AccountType.SAVINGS, 20_000_00, null, null, 2)) as WriteResult.Ok).id
    }

    @After fun tearDown() = db.close()

    private fun lent(person: String = "Rahul", paise: Long = 10_000_00, account: Long? = null, date: LocalDate = today.minusDays(10), due: LocalDate? = null) =
        LoanInput(LoanKind.LENT, person, paise, date, due, "", account)

    private suspend fun create(input: LoanInput) = (loans.create(input) as WriteResult.Ok).id
    private suspend fun row(id: Long) = loans.observe(id).first()!!
    private suspend fun balances() = db.accountDao().observeWithBalances().first().associate { it.account.id to it.balancePaise }
    private suspend fun bal(id: Long): Long = balances()[id]!!
    private suspend fun netWorth() = AccountUi.from(db.accountDao().observeWithBalances().first()).netWorth().netPaise
    private suspend fun transfers() = db.transactionDao().getAll()
    private suspend fun ledger() = loans.ledgerAccountId()!!

    @Test fun `the worked example - 10,000 lent, 2,000 and 3,000 repaid leaves 5,000, then settling closes it`() = runTest {
        val id = create(lent())
        loans.addRepayment(id, 2_000_00, today.minusDays(5), null)
        loans.addRepayment(id, 3_000_00, today.minusDays(2), null)
        var r = row(id)
        assertEquals(5_000_00, r.loan.amountPaise - r.repaidPaise)
        assertEquals(2, r.repaymentCount)

        // More than what's left is refused; settling records exactly what's left.
        assertTrue(loans.addRepayment(id, 5_000_01, today, null) is WriteResult.Rejected)
        assertTrue(loans.settle(id, today, null) is WriteResult.Ok)
        r = row(id)
        assertEquals(10_000_00, r.repaidPaise)
        assertEquals(LoanRepository.SETTLED_NOTE, db.loanDao().getRepayments(id).last().note)
        assertTrue(loans.addRepayment(id, 1_00, today, null) is WriteResult.Rejected)
        assertTrue(loans.settle(id, today, null) is WriteResult.Rejected)
        // Without accounts, nothing touched a balance.
        assertTrue(transfers().isEmpty())
    }

    @Test fun `repayments can never add up to more than the loan, even past the repository`() = runTest {
        val id = create(lent(paise = 1_000_00))
        loans.addRepayment(id, 900_00, today, null)
        try {
            db.loanDao().insertRepayment(LoanRepaymentEntity(loanId = id, amountPaise = 200_00, date = today.toString(), createdAt = 0))
            fail("over-repayment accepted")
        } catch (_: SQLiteConstraintException) {
        }
        // Nor can a loan be cut below what's been repaid.
        assertTrue(loans.update(id, lent(paise = 800_00)) is WriteResult.Rejected)
        try {
            db.loanDao().update(db.loanDao().getAll().single().copy(amountPaise = 800_00))
            fail("loan cut below its repayments")
        } catch (_: SQLiteConstraintException) {
        }
        // Repayments before the loan, or in the future, are refused.
        assertTrue(loans.addRepayment(id, 10_00, today.minusDays(11), null) is WriteResult.Rejected)
        assertTrue(loans.addRepayment(id, 10_00, today.plusDays(1), null) is WriteResult.Rejected)
        assertTrue(loans.addRepayment(id, 0, today, null) is WriteResult.Rejected)
    }

    @Test fun `with an account, balances move by transfers and net worth stays the same`() = runTest {
        val before = netWorth()
        val rahul = create(lent(paise = 10_000_00, account = hdfc))
        assertEquals(40_000_00, bal(hdfc))
        assertEquals(10_000_00, bal(ledger()))
        assertEquals(before, netWorth())

        loans.addRepayment(rahul, 2_000_00, today.minusDays(1), hdfc)
        loans.addRepayment(rahul, 3_000_00, today, sbi) // paid back into another account
        assertEquals(42_000_00, bal(hdfc))
        assertEquals(23_000_00, bal(sbi))
        assertEquals(5_000_00, bal(ledger())) // what Rahul still owes
        assertEquals(before, netWorth())

        // Borrowing: the money arrives, and is owed; repaying sends it back.
        val priya = create(LoanInput(LoanKind.BORROWED, "Priya", 8_000_00, today.minusDays(3), null, "", sbi))
        assertEquals(31_000_00, bal(sbi))
        assertEquals(-3_000_00, bal(ledger()))
        loans.addRepayment(priya, 8_000_00, today, sbi)
        assertEquals(23_000_00, bal(sbi))
        assertEquals(5_000_00, bal(ledger()))
        assertEquals(before, netWorth())

        // Every movement is a transfer, named for what happened, and the ledger account was made once.
        val all = transfers()
        assertEquals(5, all.size)
        assertTrue(all.all { it.type == TransactionType.TRANSFER })
        assertEquals(setOf("Lent to Rahul", "Repaid by Rahul", "Borrowed from Priya", "Repaid to Priya"), all.map { it.description }.toSet())
        assertEquals(1, db.accountDao().getAll().count { it.name == LoanRepository.LEDGER_NAME })
    }

    @Test fun `lending, borrowing and repayments never count as income, spending or budget use`() = runTest {
        BudgetRepository(db, clock).setLimit(null, 5_000_00)
        val id = create(lent(paise = 10_000_00, account = hdfc))
        loans.addRepayment(id, 4_000_00, today, hdfc)
        val b = create(LoanInput(LoanKind.BORROWED, "Priya", 3_000_00, today, null, "", sbi))
        loans.addRepayment(b, 1_000_00, today, sbi)
        // A real expense for comparison.
        txs.save(TransactionDraft(TransactionType.EXPENSE, 500_00, hdfc, null, db.categoryDao().getAll().first { it.key == "food" }.id, null, null, null, "Lunch", clock()), "lunch")

        val month = db.transactionDao().getSpendRecords(MonthStart.FIRST.range(YearMonth.from(today), zone).startMillis, MonthStart.FIRST.range(YearMonth.from(today), zone).endMillis)
        assertEquals(500_00, Insights.netSpend(month))
        assertEquals(0, Insights.income(month))
        assertEquals(10, BudgetMath.status(5_000_00, Insights.netSpend(month)).percentUsed)
    }

    @Test fun `editing keeps one transfer per record in step, and moving or removing the account moves it`() = runTest {
        val id = create(lent(paise = 10_000_00, account = hdfc))
        val rep = (loans.addRepayment(id, 1_000_00, today, hdfc) as WriteResult.Ok).id
        assertEquals(2, transfers().size)

        // A bigger amount, a new name: the same transfers, updated.
        loans.update(id, lent(person = "Rahul K", paise = 12_000_00, account = hdfc))
        assertEquals(2, transfers().size)
        assertEquals(39_000_00, bal(hdfc))
        assertEquals(setOf("Lent to Rahul K", "Repaid by Rahul K"), transfers().map { it.description }.toSet())

        // Paid from SBI after all.
        loans.update(id, lent(person = "Rahul K", paise = 12_000_00, account = sbi))
        assertEquals(51_000_00, bal(hdfc))
        assertEquals(8_000_00, bal(sbi))
        assertEquals(2, transfers().size)

        // No account: the loan's transfer goes; the repayment keeps its own.
        loans.update(id, lent(person = "Rahul K", paise = 12_000_00, account = null))
        assertEquals(1, transfers().size)
        assertEquals(20_000_00, bal(sbi))

        // Deleting the repayment removes its transfer and what's owed goes back up.
        assertTrue(loans.deleteRepayment(rep) is WriteResult.Ok)
        assertTrue(transfers().isEmpty())
        assertEquals(12_000_00L, row(id).let { it.loan.amountPaise - it.repaidPaise })
        assertEquals(50_000_00, bal(hdfc))

        // A date after the first repayment is refused.
        loans.addRepayment(id, 100_00, today.minusDays(5), null)
        assertTrue(loans.update(id, lent(person = "Rahul K", paise = 12_000_00, date = today.minusDays(4))) is WriteResult.Rejected)
    }

    @Test fun `deleting a record removes it, its repayments and their transfers, and nothing else`() = runTest {
        val a = create(lent(paise = 10_000_00, account = hdfc))
        loans.addRepayment(a, 2_000_00, today, hdfc)
        val b = create(lent(person = "Asha", paise = 1_000_00, account = sbi))
        assertTrue(loans.delete(a) is WriteResult.Ok)
        assertNull(loans.observe(a).first())
        assertTrue(db.loanDao().getRepayments(a).isEmpty())
        assertEquals(50_000_00, bal(hdfc))
        assertEquals(19_000_00, bal(sbi))
        assertEquals(listOf("Lent to Asha"), transfers().map { it.description })
        assertTrue(loans.delete(a) is WriteResult.Rejected)
        assertTrue(b > 0)
    }

    @Test fun `a refused write leaves nothing behind`() = runTest {
        create(lent(paise = 100_00, account = hdfc))
        val accounts = db.accountDao()
        accounts.update(accounts.getById(ledger())!!.copy(archived = true))
        val loansBefore = db.loanDao().getAll()
        val result = loans.create(lent(person = "Asha", account = hdfc))
        assertTrue(result is WriteResult.Rejected)
        assertTrue((result as WriteResult.Rejected).reason.contains("archived"))
        assertEquals(loansBefore, db.loanDao().getAll())
        assertEquals(1, transfers().size)
        // The ledger account itself can't be a loan's own account.
        accounts.update(accounts.getById(ledger())!!.copy(archived = false))
        assertTrue(loans.create(lent(account = ledger())) is WriteResult.Rejected)
        // Records without an account are fine all along.
        assertTrue(loans.create(lent(person = "Asha")) is WriteResult.Ok)
    }

    @Test fun `records and repayments survive closing and reopening the database`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "loans-persist.db").also { it.delete() }
        fun open() = Room.databaseBuilder(context, MnyboxdDatabase::class.java, file.path)
            .addCallback(MnyboxdDatabaseCallback(clock))
            .allowMainThreadQueries()
            .build()
        val first = open()
        val cash = first.accountDao().getAll().first { it.type == AccountType.CASH }.id
        val repo = LoanRepository(first, clock, { zone })
        val id = (repo.create(LoanInput(LoanKind.BORROWED, "Priya", 3_000_00, today, today.plusDays(30), "Rent", cash)) as WriteResult.Ok).id
        repo.addRepayment(id, 1_000_00, today, cash)
        first.close()

        val second = open()
        val reopened = LoanRepository(second, clock, { zone })
        val r = reopened.observe(id).first()!!
        assertEquals("Priya", r.loan.person)
        assertEquals(LoanKind.BORROWED, r.loan.kind)
        assertEquals(1_000_00, r.repaidPaise)
        assertEquals(today.plusDays(30).toString(), r.loan.dueDate)
        assertEquals(2_000_00, second.accountDao().observeWithBalances().first().first { it.account.id == cash }.balancePaise)
        assertEquals(1, second.loanDao().observeRepayments(id).first().size)
        second.close()
        file.delete()
    }
}
