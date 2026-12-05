// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabaseCallback
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.GoalInput
import io.github.sharveshar.mnyboxd.data.repo.GoalRepository
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.TransactionRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.goals.GoalProgress
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.ContributionKind
import io.github.sharveshar.mnyboxd.domain.model.ContributionKind.DEPOSIT
import io.github.sharveshar.mnyboxd.domain.model.ContributionKind.WITHDRAWAL
import io.github.sharveshar.mnyboxd.domain.model.GoalStatus
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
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
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GoalRepositoryTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val now = 1_760_000_000_000L
    private lateinit var db: MnyboxdDatabase
    private lateinit var goals: GoalRepository

    @Before fun setUp() {
        db = testDatabase()
        goals = GoalRepository(db) { now }
    }

    @After fun tearDown() = db.close()

    private suspend fun create(name: String = "New iPhone", target: Long = 80_000_00, start: Long = 0, date: LocalDate? = null): Long =
        (goals.create(GoalInput(name, target, "", "phone", date), start) as WriteResult.Ok).id

    private suspend fun saved(id: Long) = goals.observe(id).first()!!.savedPaise

    private suspend fun rejected(r: WriteResult): String = (r as? WriteResult.Rejected)?.reason ?: run { fail("expected a rejection, got $r"); "" }

    @Test fun `create stores the goal and records what's already saved as the first entry`() = runTest {
        val id = create("Emergency Fund", 1_00_000_00, start = 25_000_00, date = LocalDate.of(2027, 6, 30))
        val g = goals.observe(id).first()!!
        assertEquals("Emergency Fund", g.goal.name)
        assertEquals(1_00_000_00, g.goal.targetPaise)
        assertEquals("2027-06-30", g.goal.targetDate)
        assertEquals(GoalStatus.ACTIVE, g.goal.status)
        assertEquals(25_000_00, g.savedPaise)
        val history = goals.observeContributions(id).first()
        assertEquals(1, history.size)
        assertEquals(DEPOSIT, history.single().kind)
        assertEquals(GoalRepository.STARTING_NOTE, history.single().note)
        // Without a starting amount there's no history.
        assertTrue(goals.observeContributions(create("Bike")).first().isEmpty())
    }

    @Test fun `invalid goals are rejected and nothing is written`() = runTest {
        rejected(goals.create(GoalInput("", 100_00)))
        rejected(goals.create(GoalInput("Bike", 0)))
        rejected(goals.create(GoalInput("Bike", -100)))
        rejected(goals.create(GoalInput("Bike", 1_00_00), startingPaise = -1))
        rejected(goals.create(GoalInput("Bike", 100_000_000_000L)))
        assertTrue(db.goalDao().getAll().isEmpty())
    }

    @Test fun `editing changes the details but never what's saved`() = runTest {
        val id = create(start = 10_000_00)
        goals.update(id, GoalInput("iPhone 17 Pro", 1_30_000_00, "256 GB", "gadgets", LocalDate.of(2027, 3, 1)))
        val g = goals.observe(id).first()!!
        assertEquals("iPhone 17 Pro", g.goal.name)
        assertEquals(1_30_000_00, g.goal.targetPaise)
        assertEquals("256 GB", g.goal.description)
        assertEquals("gadgets", g.goal.iconKey)
        assertEquals(10_000_00, g.savedPaise)
        rejected(goals.update(id, GoalInput("iPhone", 0)))
        rejected(goals.update(9_999, GoalInput("Ghost", 100)))
        // A date can be removed.
        goals.update(id, GoalInput("iPhone 17 Pro", 1_30_000_00))
        assertNull(goals.observe(id).first()!!.goal.targetDate)
    }

    @Test fun `contributions and partial withdrawals recalculate saved and remaining`() = runTest {
        val id = create(target = 80_000_00)
        goals.addContribution(id, DEPOSIT, 30_000_00, "Diwali bonus")
        goals.addContribution(id, DEPOSIT, 15_000_50)
        goals.addContribution(id, WITHDRAWAL, 5_000_00, "Needed it")
        assertEquals(40_000_50, saved(id))
        val p = GoalProgress(80_000_00, saved(id))
        assertEquals(39_999_50, p.remainingPaise)
        assertEquals(50, p.percent)
        assertEquals(3, goals.observeContributions(id).first().size)
        // Reaching and passing the target.
        goals.addContribution(id, DEPOSIT, 45_000_00)
        assertTrue(GoalProgress(80_000_00, saved(id)).reached)
    }

    @Test fun `money in and out is validated`() = runTest {
        val id = create()
        assertEquals("Nothing is saved in this goal yet", rejected(goals.addContribution(id, WITHDRAWAL, 1_00)))
        goals.addContribution(id, DEPOSIT, 500_00)
        assertEquals("Only ₹500 is saved in this goal", rejected(goals.addContribution(id, WITHDRAWAL, 500_01)))
        rejected(goals.addContribution(id, DEPOSIT, 0))
        rejected(goals.addContribution(id, DEPOSIT, -100))
        rejected(goals.addContribution(id, DEPOSIT, 100_000_000_000L))
        rejected(goals.addContribution(id, DEPOSIT, 100, occurredAt = now + 3L * 24 * 60 * 60 * 1000))
        rejected(goals.addContribution(id, DEPOSIT, 100, note = "n".repeat(121)))
        rejected(goals.addContribution(424_242, DEPOSIT, 100))
        assertEquals(500_00, saved(id))
        // Withdrawing everything is fine.
        goals.addContribution(id, WITHDRAWAL, 500_00)
        assertEquals(0, saved(id))
    }

    @Test fun `the database itself refuses bad amounts and overdrawn withdrawals`() = runTest {
        val id = create(start = 100_00)
        val dao = db.goalDao()
        fun entry(kind: ContributionKind, amount: Long) =
            io.github.sharveshar.mnyboxd.data.db.GoalContributionEntity(goalId = id, kind = kind, amountPaise = amount, occurredAt = now, createdAt = now)
        for (bad in listOf(entry(DEPOSIT, 0), entry(DEPOSIT, -5), entry(WITHDRAWAL, 100_01))) {
            try { dao.insertContribution(bad); fail("should be refused: $bad") } catch (_: Exception) { }
        }
        try { dao.insert(dao.getById(id)!!.copy(id = 0, targetPaise = -1)); fail("negative target accepted") } catch (_: Exception) { }
        assertEquals(100_00, saved(id))
    }

    @Test fun `paused, completed and archived goals limit what can be done`() = runTest {
        val id = create(start = 1_000_00)
        goals.setStatus(id, GoalStatus.PAUSED)
        assertEquals("Resume this goal to add money", rejected(goals.addContribution(id, DEPOSIT, 100)))
        assertTrue(goals.addContribution(id, WITHDRAWAL, 100_00) is WriteResult.Ok)
        goals.setStatus(id, GoalStatus.COMPLETED)
        assertEquals("Reopen this goal to add money", rejected(goals.addContribution(id, DEPOSIT, 100)))
        goals.setArchived(id, true)
        rejected(goals.addContribution(id, WITHDRAWAL, 100))
        rejected(goals.deleteContribution(goals.observeContributions(id).first().first().id))
        // Restoring keeps the status it had; reopening takes money again.
        goals.setArchived(id, false)
        assertEquals(GoalStatus.COMPLETED, goals.observe(id).first()!!.goal.status)
        goals.setStatus(id, GoalStatus.ACTIVE)
        assertTrue(goals.addContribution(id, DEPOSIT, 100_00) is WriteResult.Ok)
        assertEquals(1_000_00, saved(id))
    }

    @Test fun `deleting an entry recalculates, but can't leave less than nothing saved`() = runTest {
        val id = create()
        val a = (goals.addContribution(id, DEPOSIT, 100_00) as WriteResult.Ok).id
        goals.addContribution(id, WITHDRAWAL, 60_00)
        val b = (goals.addContribution(id, DEPOSIT, 100_00) as WriteResult.Ok).id
        assertEquals(140_00, saved(id))
        assertTrue(goals.deleteContribution(a) is WriteResult.Ok)
        assertEquals(40_00, saved(id))
        rejected(goals.deleteContribution(b))
        assertEquals(40_00, saved(id))
        rejected(goals.deleteContribution(9_999))
    }

    @Test fun `deleting a goal removes its history and nothing else`() = runTest {
        val keep = create("Bike", start = 5_000_00)
        val gone = create("iPhone", start = 2_000_00)
        goals.addContribution(gone, DEPOSIT, 1_00)
        assertTrue(goals.delete(gone) is WriteResult.Ok)
        assertNull(goals.observe(gone).first())
        assertTrue(goals.observeContributions(gone).first().isEmpty())
        assertEquals(1, db.goalDao().getAllContributions().size)
        assertEquals(5_000_00, saved(keep))
        rejected(goals.delete(gone))
    }

    @Test fun `goals never touch transactions or account balances`() = runTest {
        val accounts = AccountRepository(db) { now }
        val txs = TransactionRepository(db, { ZoneId.of("UTC") }, { now })
        val bank = (accounts.create(AccountInput("HDFC", "", AccountType.SAVINGS, 50_000_00, null, null, 1)) as WriteResult.Ok).id
        val food = db.categoryDao().getAll().first { it.key == "food" }.id
        assertTrue(txs.save(TransactionDraft(TransactionType.EXPENSE, 250_00, bank, null, food, null, null, null, "Lunch", now), "t1") is SaveResult.Saved)
        val txBefore = db.transactionDao().getAll()
        val balancesBefore = db.accountDao().observeWithBalances().first().associate { it.account.id to it.balancePaise }

        val id = create(start = 10_000_00)
        goals.addContribution(id, DEPOSIT, 5_000_00)
        goals.addContribution(id, WITHDRAWAL, 2_000_00)
        goals.delete(create("Other", start = 1_00))

        assertEquals(txBefore, db.transactionDao().getAll())
        assertEquals(balancesBefore, db.accountDao().observeWithBalances().first().associate { it.account.id to it.balancePaise })
        assertEquals(49_750_00L, balancesBefore[bank])
    }

    @Test fun `goals and history survive closing and reopening the database`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "goals-restart-test.db"
        context.deleteDatabase(name)
        fun open() = Room.databaseBuilder(context, MnyboxdDatabase::class.java, name)
            .addMigrations(*MnyboxdDatabase.MIGRATIONS)
            .addCallback(MnyboxdDatabaseCallback { now })
            .allowMainThreadQueries()
            .build()
        val first = open()
        val repo = GoalRepository(first) { now }
        val id = (repo.create(GoalInput("New Bike", 1_50_000_00, "Classic 350", "bike", LocalDate.of(2027, 12, 31)), 20_000_00) as WriteResult.Ok).id
        repo.addContribution(id, DEPOSIT, 7_500_00, "November")
        repo.addContribution(id, WITHDRAWAL, 2_500_00)
        repo.setStatus(id, GoalStatus.PAUSED)
        first.close()

        val second = open()
        val again = GoalRepository(second) { now }.observe(id).first()!!
        assertEquals("New Bike", again.goal.name)
        assertEquals("Classic 350", again.goal.description)
        assertEquals("2027-12-31", again.goal.targetDate)
        assertEquals(GoalStatus.PAUSED, again.goal.status)
        assertEquals(25_000_00, again.savedPaise)
        assertEquals(3, second.goalDao().getAllContributions().size)
        second.close()
        context.deleteDatabase(name)
    }
}
