// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.RecurringInput
import io.github.sharveshar.mnyboxd.data.repo.RecurringRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.RecurringStatus
import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.domain.recurring.RepeatMath
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes

/** Repeating transactions in the real database: what gets added, when, and never twice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecurringRepositoryTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val zone = ZoneId.of("Asia/Kolkata")
    private var today = LocalDate.of(2026, 12, 22)
    private val clock = { today.atTime(10, 0).atZone(zone).toInstant().toEpochMilli() }
    private lateinit var db: MnyboxdDatabase
    private lateinit var repo: RecurringRepository
    private var bank = 0L
    private var rent = 0L
    private var salary = 0L

    @Before fun setUp() = runTest {
        db = testDatabase()
        repo = RecurringRepository(db, clock, { zone })
        bank = (AccountRepository(db, clock).create(AccountInput("HDFC", "", AccountType.SAVINGS, 50_000_00, null, null, 1)) as WriteResult.Ok).id
        val cats = db.categoryDao().getAll()
        rent = cats.single { it.key == "rent" }.id
        salary = cats.single { it.key == "salary" }.id
    }

    @After fun tearDown() = db.close()

    private fun input(start: LocalDate, auto: Boolean = true, type: TransactionType = TransactionType.EXPENSE, end: LocalDate? = null) =
        RecurringInput(type, 15_000_00, bank, categoryId = if (type == TransactionType.INCOME) salary else rent, description = if (type == TransactionType.INCOME) "Salary" else "Rent", every = RepeatEvery.MONTHLY, start = start, end = end, autoAdd = auto)

    private suspend fun count() = db.transactionDao().getAll().size

    @Test fun `due dates are added once, missed ones too, and never twice`() = runTest {
        val id = (repo.create(input(LocalDate.of(2026, 10, 1))) as WriteResult.Ok).id
        val run = repo.addDue()
        assertEquals(3, count())
        assertEquals(3, run.added.single().count)
        assertEquals("2027-01-01", repo.get(id)!!.nextDate)
        repo.addDue()
        assertEquals("running again adds nothing", 3, count())
        val refs = db.transactionDao().getAll().map { it.clientRef }.toSet()
        assertTrue(RepeatMath.ref(id, LocalDate.of(2026, 11, 1)) in refs)
        today = LocalDate.of(2027, 1, 1)
        repo.addDue()
        assertEquals(4, count())
    }

    @Test fun `a rule that asks first waits for a yes or a skip`() = runTest {
        val id = (repo.create(input(today, auto = false)) as WriteResult.Ok).id
        repo.addDue()
        assertEquals(0, count())
        assertEquals(1, repo.observeWaiting(today).first().size)
        repo.addNext(id)
        assertEquals(1, count())
        assertEquals(0, repo.observeWaiting(today).first().size)
        today = LocalDate.of(2027, 1, 22)
        repo.skip(id)
        assertEquals(1, count())
        assertEquals("2027-02-22", repo.get(id)!!.nextDate)
    }

    @Test fun `it stops at its end date`() = runTest {
        val id = (repo.create(input(LocalDate.of(2026, 10, 1), end = LocalDate.of(2026, 11, 15))) as WriteResult.Ok).id
        repo.addDue()
        assertEquals(2, count())
        assertEquals(RecurringStatus.PAUSED, repo.get(id)!!.status)
    }

    @Test fun `pausing and resuming doesn't add what was missed`() = runTest {
        val id = (repo.create(input(LocalDate.of(2027, 1, 1))) as WriteResult.Ok).id
        repo.setPaused(id, true)
        today = LocalDate.of(2027, 3, 5)
        repo.addDue()
        assertEquals(0, count())
        repo.setPaused(id, false)
        assertEquals("2027-04-01", repo.get(id)!!.nextDate)
    }

    @Test fun `income lands in the account`() = runTest {
        repo.create(input(today, type = TransactionType.INCOME))
        repo.addDue()
        val balance = db.accountDao().observeWithBalances().first().single { it.account.id == bank }.balancePaise
        assertEquals(65_000_00L, balance)
    }

    @Test fun `bad rules are refused`() = runTest {
        assertTrue(repo.create(input(today).copy(amountPaise = 0)) is WriteResult.Rejected)
        assertTrue(repo.create(input(today).copy(categoryId = null)) is WriteResult.Rejected)
        assertTrue(repo.create(input(today).copy(end = today.minusDays(1))) is WriteResult.Rejected)
        assertTrue(repo.create(input(today).copy(type = TransactionType.TRANSFER, toAccountId = bank)) is WriteResult.Rejected)
    }

    @Test fun `deleting a rule keeps what it added`() = runTest {
        val id = (repo.create(input(LocalDate.of(2026, 11, 1))) as WriteResult.Ok).id
        repo.addDue()
        repo.delete(id)
        assertEquals(2, count())
    }
}
