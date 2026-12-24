// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.SplitMath
import io.github.sharveshar.mnyboxd.data.repo.SplitRepository
import io.github.sharveshar.mnyboxd.data.repo.SplitShare
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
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
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes

/** Splitting a bill: only the user's share is spending, and the account still pays what it paid. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SplitRepositoryTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = LocalDate.of(2026, 12, 22).atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
    private val clock = { now }
    private lateinit var db: MnyboxdDatabase
    private lateinit var splits: SplitRepository
    private var bank = 0L
    private var food = 0L

    @Before fun setUp() = runTest {
        db = testDatabase()
        splits = SplitRepository(db, { zone }, clock)
        bank = (AccountRepository(db, clock).create(AccountInput("HDFC", "", AccountType.SAVINGS, 10_000_00, null, null, 1)) as WriteResult.Ok).id
        food = db.categoryDao().getAll().single { it.key == "food" }.id
    }

    @After fun tearDown() = db.close()

    private fun dinner(total: Long) = TransactionDraft(TransactionType.EXPENSE, total, bank, categoryId = food, description = "Dinner", occurredAt = now)
    private suspend fun balances() = db.accountDao().observeWithBalances().first().associate { it.account.name to it.balancePaise }
    private suspend fun spent() = db.transactionDao().getAll().filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountPaise }

    @Test fun `equal parts, the odd paise are the user's`() {
        val (mine, shares) = SplitMath.equal(1_000_00 + 1, listOf("Asha", "Ravi"))
        assertEquals(333_35L, mine)
        assertEquals(listOf(333_33L, 333_33L), shares.map { it.amountPaise })
        assertNull(SplitMath.mine(100_00, listOf(SplitShare("Asha", 100_00))))
    }

    @Test fun `I paid - the bank pays all of it, I spend my part, friends owe theirs`() = runTest {
        val r = splits.save(dinner(3_000_00), "split-1", listOf(SplitShare("Asha", 1_000_00), SplitShare("Ravi", 1_000_00)), null, "Dinner")
        assertTrue(r is SaveResult.Saved)
        assertEquals(1_000_00L, spent())
        assertEquals(7_000_00L, balances()["HDFC"])
        val loans = db.loanDao().observeSplit("split-1").first()
        assertEquals(listOf("Asha", "Ravi"), loans.map { it.loan.person })
        assertTrue(loans.all { it.loan.kind == LoanKind.LENT && it.loan.amountPaise == 1_000_00L })
        assertTrue("saving it again does nothing", splits.save(dinner(3_000_00), "split-1", listOf(SplitShare("Asha", 1_000_00)), null, "") is SaveResult.Duplicate)
        assertEquals(2, db.loanDao().observeAll().first().size)
    }

    @Test fun `a friend paid - my bank is untouched, I owe them my part`() = runTest {
        val r = splits.save(dinner(3_000_00), "split-2", listOf(SplitShare("Asha", 2_000_00)), "Asha", "")
        assertTrue(r is SaveResult.Saved)
        assertEquals(1_000_00L, spent())
        assertEquals(10_000_00L, balances()["HDFC"])
        val loan = db.loanDao().observeSplit("split-2").first().single()
        assertEquals(LoanKind.BORROWED, loan.loan.kind)
        assertEquals(1_000_00L, loan.loan.amountPaise)
    }

    @Test fun `a split that doesn't add up saves nothing`() = runTest {
        assertTrue(splits.save(dinner(1_000_00), "x", listOf(SplitShare("Asha", 1_000_00)), null, "") is SaveResult.Invalid)
        assertTrue(splits.save(dinner(1_000_00), "y", listOf(SplitShare("Asha", 1_00), SplitShare("asha", 1_00)), null, "") is SaveResult.Invalid)
        assertEquals(0, db.transactionDao().getAll().size)
        assertEquals(0, db.loanDao().observeAll().first().size)
    }
}
