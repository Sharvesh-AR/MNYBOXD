// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.BudgetRepository
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.TransactionRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.budgets.SafeToSpendReport
import io.github.sharveshar.mnyboxd.ui.budgets.safeToSpend
import io.github.sharveshar.mnyboxd.ui.budgets.safeToSpendRange
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Safe to spend from the real database: budgets, transactions and their edits. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SafeToSpendReportTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 11, 19) // 12 days left in November
    private val now = today.atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
    private lateinit var db: MnyboxdDatabase
    private lateinit var txs: TransactionRepository
    private lateinit var budgets: BudgetRepository
    private var bank = 0L
    private var cash = 0L
    private var food = 0L
    private var shopping = 0L
    private var salary = 0L
    private var ref = 0

    @Before fun setUp() = runTest {
        db = testDatabase()
        txs = TransactionRepository(db, { zone }, { now })
        budgets = BudgetRepository(db) { now }
        bank = (AccountRepository(db) { now }.create(AccountInput("HDFC", "", AccountType.SAVINGS, 2_00_000_00, null, null, 1)) as WriteResult.Ok).id
        cash = db.accountDao().getAll().first { it.type == AccountType.CASH }.id
        val cats = db.categoryDao().getAll()
        food = cats.first { it.key == "food" }.id
        shopping = cats.first { it.key == "shopping" }.id
        salary = cats.first { it.key == "salary" }.id
    }

    @After fun tearDown() = db.close()

    private suspend fun report(on: LocalDate = today): SafeToSpendReport =
        budgets.observeBook().first().safeToSpend(txs.observeSpendRecords(safeToSpendRange(on, zone, MonthStart.FIRST)).first(), on, zone, MonthStart.FIRST)

    private suspend fun save(type: TransactionType, paise: Long, category: Long?, to: Long? = null, day: LocalDate = today, refundOf: Long? = null): Long {
        val at = day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val r = txs.save(TransactionDraft(type, paise, bank, to, category, null, null, refundOf, "", at), "safe-${ref++}")
        return (r as SaveResult.Saved).id
    }

    @Test fun `no overall budget means no figure, even with money in the accounts`() = runTest {
        assertNull(report().overall)
        // A category budget alone isn't enough to say what's safe overall.
        budgets.setLimit(food, 6_000_00)
        val r = report()
        assertNull(r.overall)
        assertEquals(listOf(food), r.categories.map { it.first })
    }

    @Test fun `expenses count, income and transfers don't, and edits, deletions and budget changes recalculate`() = runTest {
        budgets.setLimit(null, 30_000_00)
        assertEquals(2_500_00, report().overall!!.dailyPaise) // ₹30,000 over 12 days

        val lunch = save(TransactionType.EXPENSE, 7_000_00, food, day = today.minusDays(3))
        save(TransactionType.EXPENSE, 5_000_00, shopping)
        save(TransactionType.INCOME, 80_000_00, salary)
        save(TransactionType.TRANSFER, 20_000_00, null, to = cash)
        var o = report().overall!!
        assertEquals(12_000_00, o.spentPaise)
        assertEquals(18_000_00, o.remainingPaise)
        assertEquals(1_500_00, o.dailyPaise)

        // Edit: the expense becomes ₹4,000.
        val original = db.transactionDao().getById(lunch)!!
        txs.save(TransactionDraft(TransactionType.EXPENSE, 4_000_00, bank, null, food, null, null, null, "", original.occurredAt), "edit", editingId = lunch)
        assertEquals(9_000_00, report().overall!!.spentPaise)

        // A partial refund of it.
        save(TransactionType.REFUND, 1_000_00, null, refundOf = lunch)
        assertEquals(8_000_00, report().overall!!.spentPaise)

        // Delete the shopping expense.
        val shop = db.transactionDao().getAll().first { it.categoryId == shopping }.id
        txs.delete(shop)
        o = report().overall!!
        assertEquals(3_000_00, o.spentPaise)
        assertEquals(27_000_00 / 12 / 100 * 100, o.dailyPaise)

        // Budget changes: a lower limit, then one for this month only.
        budgets.setLimit(null, 15_000_00)
        assertEquals(1_000_00, report().overall!!.dailyPaise)
        budgets.setMonthLimit(YearMonth.of(2026, 11), null, 3_000_00)
        o = report().overall!!
        assertTrue(o.custom)
        assertEquals(0, o.remainingPaise)
        assertEquals(0, o.dailyPaise)
        // And going over.
        save(TransactionType.EXPENSE, 600_00, food)
        assertEquals(-600_00, report().overall!!.remainingPaise)
        assertEquals(0, report().overall!!.dailyPaise)
    }

    @Test fun `category budgets are shown on their own and never taken off the overall figure`() = runTest {
        budgets.setLimit(null, 30_000_00)
        budgets.setLimit(food, 400_00, BudgetPeriod.DAILY)
        save(TransactionType.EXPENSE, 150_00, food)
        save(TransactionType.EXPENSE, 1_850_00, shopping)
        val r = report()
        assertEquals(2_000_00, r.overall!!.spentPaise) // each expense once
        assertEquals(28_000_00, r.overall!!.remainingPaise)
        val f = r.categories.single { it.first == food }.second
        assertEquals(BudgetPeriod.DAILY, f.period)
        assertEquals(250_00, f.dailyPaise)
    }

    @Test fun `a new day or month changes the figure without any new data`() = runTest {
        budgets.setLimit(null, 30_000_00)
        save(TransactionType.EXPENSE, 12_000_00, food, day = LocalDate.of(2026, 11, 2))
        assertEquals(1_500_00, report(today).overall!!.dailyPaise)
        assertEquals(18_000_00, report(LocalDate.of(2026, 11, 30)).overall!!.dailyPaise)
        val dec = report(LocalDate.of(2026, 12, 1)).overall!!
        assertEquals(0, dec.spentPaise)
        assertEquals(31, dec.daysLeft)
        // A budget set for November only doesn't follow into December.
        budgets.removeUsual(null)
        budgets.setMonthLimit(YearMonth.of(2026, 11), null, 30_000_00)
        assertNull(report(LocalDate.of(2026, 12, 1)).overall)
    }

    @Test fun `nothing is written while working it out`() = runTest {
        budgets.setLimit(null, 30_000_00)
        save(TransactionType.EXPENSE, 1_000_00, food)
        val before = db.transactionDao().getAll()
        val balances = db.accountDao().observeWithBalances().first()
        report(); report(LocalDate.of(2026, 12, 1))
        assertEquals(before, db.transactionDao().getAll())
        assertEquals(balances, db.accountDao().observeWithBalances().first())
    }
}
