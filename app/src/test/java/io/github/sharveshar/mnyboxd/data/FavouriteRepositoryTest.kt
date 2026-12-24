// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.backup.BackupCodec
import io.github.sharveshar.mnyboxd.data.backup.BackupRepository
import io.github.sharveshar.mnyboxd.data.backup.BackupValidation
import io.github.sharveshar.mnyboxd.data.backup.BackupValidator
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.FavouriteInput
import io.github.sharveshar.mnyboxd.data.repo.FavouriteRepository
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.coroutines.flow.first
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
import kotlin.time.Duration.Companion.minutes

/** Favourites: saved, added with one tap, put in order, and carried by backups. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FavouriteRepositoryTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    @get:Rule val tmp = TemporaryFolder()
    private val now = 1_766_500_000_000L
    private val db = testDatabase()
    private val favourites = FavouriteRepository(db) { now }

    @After fun tearDown() = db.close()

    private suspend fun cash() = (AccountRepository(db) { now }.create(AccountInput("Cash", "", AccountType.CASH, 1_000_00, null, null, 1)) as WriteResult.Ok).id
    private suspend fun category(key: String) = db.categoryDao().getAll().single { it.key == key }.id
    private suspend fun tea(account: Long, name: String = "Tea", paise: Long = 15_00) =
        favourites.create(FavouriteInput(name, TransactionType.EXPENSE, paise, account, category("food"), PaymentChannel.CASH))

    @Test fun `one tap adds an ordinary transaction, and the same tap twice adds one`() = runTest {
        val account = cash()
        val id = (tea(account) as WriteResult.Ok).id
        assertTrue(favourites.add(id, "tap")!!.second is SaveResult.Saved)
        favourites.add(id, "tap")
        val t = db.transactionDao().getAll().single()
        assertEquals(15_00L, t.amountPaise)
        assertEquals("Tea", t.description)
        assertEquals(account, t.accountId)
        assertEquals(category("food"), t.categoryId)
        assertEquals(now, t.occurredAt)
        favourites.add(id, "another tap")
        assertEquals(2, db.transactionDao().getAll().size)
        favourites.delete(id)
        assertNull(favourites.add(id, "gone"))
        assertEquals("what it added stays", 2, db.transactionDao().getAll().size)
    }

    @Test fun `what can't be added again isn't accepted`() = runTest {
        val account = cash()
        assertTrue(tea(account, name = "  ") is WriteResult.Rejected)
        assertTrue(tea(account, paise = 0) is WriteResult.Rejected)
        assertTrue(tea(999) is WriteResult.Rejected)
        assertTrue("an income category on an expense", favourites.create(FavouriteInput("X", TransactionType.EXPENSE, 100, account, db.categoryDao().getAll().first { it.kind.name == "INCOME" }.id)) is WriteResult.Rejected)
        assertTrue(tea(account) is WriteResult.Ok)
        assertTrue("twice the same", tea(account, name = "tea") is WriteResult.Rejected)
        assertTrue("another price is another favourite", tea(account, paise = 20_00) is WriteResult.Ok)
    }

    @Test fun `they keep the order they're put in, and hide with an archived account`() = runTest {
        val account = cash()
        for (n in listOf("Tea", "Bus", "Milk")) tea(account, n)
        val milk = db.favouriteDao().getAll().last().id
        favourites.moveUp(milk)
        favourites.moveUp(milk)
        favourites.moveUp(milk)
        assertEquals(listOf("Milk", "Tea", "Bus"), favourites.observeUsable().first().map { it.name })
        db.openHelper.writableDatabase.execSQL("UPDATE accounts SET is_archived = 1 WHERE id = $account")
        assertEquals(emptyList<String>(), favourites.observeUsable().first().map { it.name })
        assertEquals(3, favourites.observeAll().first().size)
    }

    @Test fun `a backup brings them back, and a damaged one is refused`() = runTest {
        val account = cash()
        tea(account); tea(account, "Bus", 20_00)
        val password = "correct horse battery".toCharArray()
        val snapshot = BackupRepository(db, tmp.newFolder("a")) { now }.snapshot()
        val v = BackupValidator.validate(BackupCodec.decrypt(BackupCodec.encrypt(snapshot, password, 100_000), password))
        assertTrue(v.toString(), v is BackupValidation.Valid)
        val target = testDatabase()
        BackupRepository(target, tmp.newFolder("b")).restore(v as BackupValidation.Valid)
        assertEquals(db.favouriteDao().getAll(), target.favouriteDao().getAll())
        // A backup from before favourites restores, with none.
        val old = BackupValidator.validate(snapshot.copy(favourites = null)) as BackupValidation.Valid
        BackupRepository(target, tmp.newFolder("c")).restore(old)
        assertEquals(0, target.favouriteDao().getAll().size)
        target.close()

        // One whose account or category is gone is left out instead: BackupLeftoversTest.
        val f = snapshot.favourites!!.first()
        for (bad in listOf(f.copy(amountPaise = 0), f.copy(type = "TRANSFER"), f.copy(name = ""), f.copy(channel = "PIGEON"))) {
            assertTrue(bad.toString(), BackupValidator.validate(snapshot.copy(favourites = listOf(bad))) is BackupValidation.Invalid)
        }
    }
}
