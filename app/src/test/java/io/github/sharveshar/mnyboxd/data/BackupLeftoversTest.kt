// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.backup.BackupRepository
import io.github.sharveshar.mnyboxd.data.backup.BackupSnapshot
import io.github.sharveshar.mnyboxd.data.backup.BackupValidation
import io.github.sharveshar.mnyboxd.data.backup.BackupValidator
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.CategoryRepository
import io.github.sharveshar.mnyboxd.data.repo.FavouriteInput
import io.github.sharveshar.mnyboxd.data.repo.FavouriteRepository
import io.github.sharveshar.mnyboxd.data.repo.RecurringInput
import io.github.sharveshar.mnyboxd.data.repo.RecurringRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.time.Duration.Companion.minutes

/** A favourite or repeating entry whose category or account is gone must never cost anyone their backup. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupLeftoversTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    @get:Rule val tmp = TemporaryFolder()
    private val now = 1_766_500_000_000L
    private val db = testDatabase()
    private val accounts = AccountRepository(db) { now }
    private val categories = CategoryRepository(db)
    private val favourites = FavouriteRepository(db) { now }
    private val recurring = RecurringRepository(db, clock = { now })

    @After fun tearDown() = db.close()

    private fun ok(r: WriteResult) = (r as? WriteResult.Ok)?.id ?: error("$r")
    private suspend fun account(name: String) = ok(accounts.create(AccountInput(name, "", AccountType.SAVINGS, 1_000_00, null, null, 1)))
    private suspend fun category(name: String) = ok(categories.create(name, CategoryKind.EXPENSE, "restaurant", 1))
    private suspend fun favourite(account: Long, category: Long, name: String = "Tea") =
        ok(favourites.create(FavouriteInput(name, TransactionType.EXPENSE, 15_00, account, category, PaymentChannel.UPI)))
    private suspend fun rule(account: Long, category: Long) =
        ok(recurring.create(RecurringInput(TransactionType.EXPENSE, 20_00, account, categoryId = category, every = RepeatEvery.DAILY, start = LocalDate.of(2027, 1, 1))))
    private suspend fun snapshot(): BackupSnapshot = BackupRepository(db, tmp.newFolder()) { now }.snapshot()

    @Test fun `a backup is good even when something points at a category or account that's gone`() = runTest {
        val bank = account("Bank"); val old = account("Old bank")
        val food = category("Eating out"); val snacks = category("Snacks")
        favourite(bank, food); favourite(bank, snacks, "Chips"); favourite(old, food, "Lunch")
        val kept = rule(bank, food); val noCategory = rule(bank, snacks); rule(old, food)
        // As versions 2.15 to 2.20 left it: both could be deleted while these still used them.
        db.categoryDao().deleteById(snacks)
        db.accountDao().deleteById(old)

        val made = snapshot()
        val v = BackupValidator.validate(made)
        assertTrue(v.toString(), v is BackupValidation.Valid)
        assertEquals(listOf("Tea"), made.favourites!!.map { it.name })
        assertEquals(listOf(kept to food, noCategory to null), made.recurring!!.map { it.id to it.categoryId })
    }

    @Test fun `a file made that way before is restored without them, and with everything else`() = runTest {
        val bank = account("Bank")
        val food = category("Eating out")
        favourite(bank, food); val rule = rule(bank, food)
        val good = snapshot()
        val f = good.favourites!!.single()
        val r = good.recurring!!.single()
        val file = good.copy(
            favourites = listOf(f, f.copy(id = 90, categoryId = 999), f.copy(id = 91, accountId = 999)),
            recurring = listOf(r, r.copy(id = 90, categoryId = 999), r.copy(id = 91, accountId = 999), r.copy(id = 92, toAccountId = 999)),
        )
        val v = BackupValidator.validate(file)
        assertTrue(v.toString(), v is BackupValidation.Valid)
        val target = testDatabase()
        BackupRepository(target, tmp.newFolder()).restore(v as BackupValidation.Valid)
        assertEquals(listOf(f.id), target.favouriteDao().getAll().map { it.id })
        assertEquals(listOf(rule to food, 90L to null), target.recurringDao().getAll().map { it.id to it.categoryId })
        assertEquals(db.accountDao().getAll(), target.accountDao().getAll())
        target.close()
    }

    @Test fun `a category or account a favourite or repeating entry uses can't be deleted`() = runTest {
        val bank = account("Bank"); val snacks = category("Snacks")
        val fav = favourite(bank, snacks)
        assertTrue(categories.deleteIfUnused(snacks) is WriteResult.Rejected)
        assertTrue(accounts.deleteIfUnused(bank) is WriteResult.Rejected)
        favourites.delete(fav)
        val rule = rule(bank, snacks)
        assertTrue(categories.deleteIfUnused(snacks) is WriteResult.Rejected)
        assertTrue(accounts.deleteIfUnused(bank) is WriteResult.Rejected)
        db.recurringDao().delete(rule)
        val other = account("Other")
        val move = ok(recurring.create(RecurringInput(TransactionType.TRANSFER, 20_00, other, toAccountId = bank, every = RepeatEvery.DAILY, start = LocalDate.of(2027, 1, 1))))
        assertTrue(accounts.deleteIfUnused(bank) is WriteResult.Rejected)
        db.recurringDao().delete(move)
        assertTrue(categories.deleteIfUnused(snacks) is WriteResult.Ok)
        assertTrue(accounts.deleteIfUnused(bank) is WriteResult.Ok)
        assertNull(db.accountDao().getById(bank))
    }
}
