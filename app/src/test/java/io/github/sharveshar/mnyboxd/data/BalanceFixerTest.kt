// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.BalanceFixer
import io.github.sharveshar.mnyboxd.data.repo.TransactionRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.minutes

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BalanceFixerTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val now = 1_766_500_000_000L
    private val db = testDatabase()
    private val accounts = AccountRepository(db) { now }
    private val fixer = BalanceFixer(db) { now }

    @After fun tearDown() = db.close()

    private suspend fun account(type: AccountType, opening: Long, linked: Long? = null) =
        (accounts.create(AccountInput(type.name, "", type, opening, linked, null, 1)) as WriteResult.Ok).id
    private suspend fun balance(id: Long) = accounts.observeWithBalances().first().single { it.account.id == id }.balancePaise
    private suspend fun all() = db.transactionDao().getAll()

    @Test fun `a forgotten payment is recorded once, as spending, and the balance matches`() = runTest {
        val bank = account(AccountType.SAVINGS, 8_400_00)
        assertTrue(fixer.fix(bank, 7_950_00, 8_400_00, record = true, "tap") is WriteResult.Ok)
        fixer.fix(bank, 7_950_00, 8_400_00, record = true, "tap")
        assertEquals(7_950_00L, balance(bank))
        val t = all().single()
        assertEquals(TransactionType.EXPENSE, t.type)
        assertEquals(450_00L, t.amountPaise)
        assertEquals("other", db.categoryDao().getById(t.categoryId!!)!!.key)
        assertEquals(BalanceFixer.NOTE, t.description)
    }

    @Test fun `more than expected is income`() = runTest {
        val cash = account(AccountType.CASH, 100_00)
        fixer.fix(cash, 250_00, 100_00, record = true, "a")
        assertEquals(TransactionType.INCOME, all().single().type)
        assertEquals(250_00L, balance(cash))
    }

    @Test fun `only fixing leaves spending alone, and editing the account later keeps it`() = runTest {
        val bank = account(AccountType.SAVINGS, 0)
        val food = db.categoryDao().getAll().single { it.key == "food" }.id
        val income = db.categoryDao().getAll().first { it.kind.name == "INCOME" }.id
        val txs = TransactionRepository(db, clock = { now })
        txs.save(TransactionDraft(TransactionType.INCOME, 1_000_00, bank, categoryId = income, occurredAt = now), "i")
        txs.save(TransactionDraft(TransactionType.EXPENSE, 200_00, bank, categoryId = food, occurredAt = now), "e")
        assertTrue(fixer.fix(bank, 350_00, 800_00, record = false, "x") is WriteResult.Ok)
        assertEquals(350_00L, balance(bank))
        assertEquals("nothing added", 2, all().size)
        assertEquals("the start is now below zero", -450_00L, accounts.getById(bank)!!.openingBalancePaise)
        // Renaming the account must not disturb that.
        assertTrue(accounts.update(bank, AccountInput("Renamed", "", AccountType.SAVINGS, 0, null, null, 1, keepOpening = true)) is WriteResult.Ok)
        assertEquals(350_00L, balance(bank))
        accounts.update(bank, AccountInput("Renamed", "", AccountType.SAVINGS, 500_00, null, null, 1))
        assertEquals("a typed amount counts", 1_300_00L, balance(bank))
    }

    @Test fun `a card's debt is below zero`() = runTest {
        val card = account(AccountType.CREDIT_CARD, 1_000_00)
        assertEquals(-1_000_00L, balance(card))
        fixer.fix(card, -1_300_00, -1_000_00, record = true, "a")
        assertEquals(-1_300_00L, balance(card))
        assertEquals(TransactionType.EXPENSE, all().single().type)
        fixer.fix(card, -900_00, -1_300_00, record = false, "b")
        assertEquals(-900_00L, balance(card))
        assertEquals(1, all().size)
    }

    @Test fun `a balance that moved, a debit card and an archived account are refused`() = runTest {
        val bank = account(AccountType.SAVINGS, 500_00)
        assertTrue(fixer.fix(bank, 400_00, 600_00, record = true, "a") is WriteResult.Rejected)
        val debit = account(AccountType.DEBIT_CARD, 0, bank)
        assertTrue(fixer.fix(debit, 400_00, 0, record = true, "b") is WriteResult.Rejected)
        accounts.setArchived(bank, true)
        assertTrue(fixer.fix(bank, 400_00, 500_00, record = true, "c") is WriteResult.Rejected)
        assertEquals(500_00L, balance(bank))
        assertTrue(all().isEmpty())
    }

    @Test fun `the balance read for one account is the one shown in the list`() = runTest {
        val a = account(AccountType.SAVINGS, 500_00)
        val b = account(AccountType.CASH, 20_00)
        TransactionRepository(db, clock = { now }).save(TransactionDraft(TransactionType.TRANSFER, 120_00, a, toAccountId = b, occurredAt = now), "t")
        for (id in listOf(a, b)) assertEquals(balance(id), db.accountDao().balanceOf(id))
        assertEquals(140_00L, balance(b))
    }
}
