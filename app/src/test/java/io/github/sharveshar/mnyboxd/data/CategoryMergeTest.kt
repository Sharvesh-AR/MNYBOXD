// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.backup.BackupCodec
import io.github.sharveshar.mnyboxd.data.backup.BackupRepository
import io.github.sharveshar.mnyboxd.data.backup.BackupValidation
import io.github.sharveshar.mnyboxd.data.backup.BackupValidator
import io.github.sharveshar.mnyboxd.data.db.CategoryEntity
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.BudgetMerge
import io.github.sharveshar.mnyboxd.data.repo.BudgetRepository
import io.github.sharveshar.mnyboxd.data.repo.CategoryRepository
import io.github.sharveshar.mnyboxd.data.repo.FavouriteInput
import io.github.sharveshar.mnyboxd.data.repo.FavouriteRepository
import io.github.sharveshar.mnyboxd.data.repo.MergeResult
import io.github.sharveshar.mnyboxd.data.repo.RecurringInput
import io.github.sharveshar.mnyboxd.data.repo.RecurringRepository
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.SubscriptionInput
import io.github.sharveshar.mnyboxd.data.repo.SubscriptionRepository
import io.github.sharveshar.mnyboxd.data.repo.TransactionRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth
import kotlin.time.Duration.Companion.minutes

/** One category merged into another, undone, and the order the user puts them in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CategoryMergeTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_766_500_000_000L
    private val db = testDatabase()
    private val categories = CategoryRepository(db) { now }
    private val transactions = TransactionRepository(db, clock = { now })
    private val budgets = BudgetRepository(db) { now }
    private var ref = 0

    @After fun tearDown() = db.close()

    private fun ok(r: WriteResult) = (r as? WriteResult.Ok)?.id ?: error("$r")
    private suspend fun account() = ok(AccountRepository(db) { now }.create(AccountInput("Bank", "", AccountType.SAVINGS, 50_000_00, null, null, 1)))
    private suspend fun snacks() = ok(categories.create("Snacks", CategoryKind.EXPENSE, "restaurant", 3))
    private suspend fun builtIn(key: String) = db.categoryDao().getAll().single { it.key == key }.id
    private suspend fun add(account: Long, category: Long?, paise: Long, type: TransactionType = TransactionType.EXPENSE, refundOf: Long? = null) =
        (transactions.save(TransactionDraft(type, paise, account, categoryId = category, refundOfId = refundOf, occurredAt = now), "t${ref++}") as SaveResult.Saved).id
    private suspend fun merge(from: Long, into: Long) = (categories.merge(from, into) as? MergeResult.Merged)?.undo ?: error("not merged")
    private suspend fun filed(id: Long) = db.transactionDao().getById(id)!!.categoryId
    private suspend fun names(kind: CategoryKind = CategoryKind.EXPENSE) = categories.observeAll().first().filter { it.kind == kind }.map { it.name }

    /** Everything in the database a merge may touch, without the times rows were last changed. */
    private suspend fun picture() = listOf(
        db.categoryDao().getAll().sortedBy { it.id },
        db.transactionDao().getAll().sortedBy { it.id }.map { it.copy(updatedAt = 0) },
        db.budgetDao().getAll().sortedBy { it.id }.map { it.copy(updatedAt = 0) },
        db.budgetDao().getOverrides().sortedBy { it.id }.map { it.copy(updatedAt = 0) },
        db.subscriptionDao().getAll().map { it.copy(updatedAt = 0) },
        db.recurringDao().getAll().map { it.copy(updatedAt = 0) },
        db.favouriteDao().getAll().map { it.copy(updatedAt = 0) },
    )

    @Test fun `everything filed under it moves and no money does`() = runTest {
        val bank = account()
        val snacks = snacks()
        val food = builtIn("food")
        val tea = add(bank, snacks, 100_00)
        val back = add(bank, snacks, 30_00, TransactionType.REFUND, refundOf = tea)
        val lunch = add(bank, food, 250_00)
        val bus = add(bank, builtIn("transport"), 40_00)
        val sub = ok(SubscriptionRepository(db, clock = { now }).create(SubscriptionInput("Snack box", 499_00, BillingFrequency.MONTHLY, LocalDate.of(2026, 1, 5), snacks)))
        val rule = ok(RecurringRepository(db, clock = { now }).create(RecurringInput(TransactionType.EXPENSE, 20_00, bank, categoryId = snacks, every = RepeatEvery.DAILY, start = LocalDate.of(2027, 1, 1))))
        val fav = ok(FavouriteRepository(db) { now }.create(FavouriteInput("Tea", TransactionType.EXPENSE, 15_00, bank, snacks, PaymentChannel.UPI)))
        val balances = db.accountDao().observeWithBalances().first().map { it.account.id to it.balancePaise }

        val seen = categories.previewMerge(snacks, food)!!
        assertEquals(listOf(2, 1, 1, 1), listOf(seen.transactions, seen.subscriptions, seen.repeating, seen.favourites))
        assertEquals("looking changes nothing", snacks, filed(tea))

        now += 60_000
        merge(snacks, food)
        assertEquals(listOf(food, food, food, builtIn("transport")), listOf(tea, back, lunch, bus).map { filed(it) })
        assertEquals(food, db.subscriptionDao().getById(sub)!!.categoryId)
        assertEquals(food, db.recurringDao().get(rule)!!.categoryId)
        assertEquals(food, db.favouriteDao().get(fav)!!.categoryId)
        assertNull(db.categoryDao().getById(snacks))
        assertEquals(balances, db.accountDao().observeWithBalances().first().map { it.account.id to it.balancePaise })
        assertEquals("the backup reminder notices", now, transactions.lastChangedAt())
        assertEquals("what didn't move wasn't touched", now - 60_000, db.transactionDao().getById(lunch)!!.updatedAt)
    }

    @Test fun `undo puts back exactly what was there`() = runTest {
        val bank = account()
        val snacks = snacks()
        val food = builtIn("food")
        add(bank, snacks, 100_00); add(bank, food, 250_00)
        FavouriteRepository(db) { now }.create(FavouriteInput("Tea", TransactionType.EXPENSE, 15_00, bank, snacks, PaymentChannel.UPI))
        budgets.setLimit(snacks, 2_000_00); budgets.setLimit(food, 8_000_00)
        budgets.setMonthLimit(YearMonth.of(2026, 10), snacks, 3_000_00)
        budgets.setMonthLimit(YearMonth.of(2026, 11), snacks, 3_000_00)
        budgets.setMonthLimit(YearMonth.of(2026, 11), food, 9_000_00)
        val before = picture()
        val undo = merge(snacks, food)
        assertEquals(10_000_00L, db.budgetDao().getForCategory(food)!!.amountPaise)
        assertEquals(mapOf("2026-10" to 11_000_00L, "2026-11" to 12_000_00L), db.budgetDao().getOverrides().associate { it.month to it.amountPaise })
        assertTrue(before != picture())
        assertTrue(categories.undoMerge(undo))
        assertEquals(before, picture())
        assertFalse("only once", categories.undoMerge(undo))
        assertEquals(before, picture())
    }

    @Test fun `undo leaves what was changed since`() = runTest {
        val bank = account()
        val snacks = snacks()
        val food = builtIn("food")
        val a = add(bank, snacks, 100_00)
        val b = add(bank, snacks, 200_00)
        val c = add(bank, snacks, 300_00)
        budgets.setLimit(snacks, 2_000_00); budgets.setLimit(food, 8_000_00)
        val undo = merge(snacks, food)
        val transport = builtIn("transport")
        db.transactionDao().update(db.transactionDao().getById(a)!!.copy(categoryId = transport))
        transactions.delete(b)
        val later = add(bank, food, 50_00)
        budgets.setLimit(food, 6_000_00)
        assertTrue(categories.undoMerge(undo))
        assertEquals(transport, filed(a))
        assertNull(db.transactionDao().getById(b))
        assertEquals(snacks, filed(c))
        assertEquals(food, filed(later))
        assertEquals("the limit set since stays", 6_000_00L, db.budgetDao().getForCategory(food)!!.amountPaise)
        assertEquals(2_000_00L, db.budgetDao().getForCategory(snacks)!!.amountPaise)
    }

    @Test fun `undo is refused once it can't be right`() = runTest {
        val bank = account()
        val food = builtIn("food")
        val first = snacks()
        val t = add(bank, first, 100_00)
        val undo = merge(first, food)
        snacks()
        assertFalse("the name is taken", categories.undoMerge(undo))
        assertEquals(food, filed(t))

        val sweets = ok(categories.create("Sweets", CategoryKind.EXPENSE, "restaurant", 3))
        val treats = ok(categories.create("Treats", CategoryKind.EXPENSE, "restaurant", 3))
        val gone = merge(sweets, treats)
        merge(treats, food)
        assertFalse("what it was merged into is gone", categories.undoMerge(gone))
    }

    @Test fun `the built-in key goes to the one that stays if it has none`() = runTest {
        val eatingOut = ok(categories.create("Eating out", CategoryKind.EXPENSE, "restaurant", 3))
        val food = builtIn("food")
        val before = picture()
        val undo = merge(food, eatingOut)
        assertEquals("food", db.categoryDao().getById(eatingOut)!!.key)
        assertTrue(categories.undoMerge(undo))
        assertEquals(before, picture())
        merge(builtIn("groceries"), food)
        assertEquals("a key it has is kept", "food", db.categoryDao().getById(food)!!.key)
    }

    @Test fun `only a category of the same kind that's in use can take it`() = runTest {
        val snacks = snacks()
        val food = builtIn("food")
        suspend fun refused(from: Long, into: Long) {
            assertNull(categories.previewMerge(from, into))
            assertTrue(categories.merge(from, into) is MergeResult.Rejected)
        }
        refused(food, food)
        refused(snacks, builtIn("salary"))
        refused(snacks, 9_999)
        refused(9_999, food)
        categories.setArchived(food, true)
        refused(snacks, food)
        assertNotNull(db.categoryDao().getById(snacks))
        merge(food, snacks)
        assertNull("an archived one can be merged into one in use", db.categoryDao().getById(food))
    }

    @Test fun `the preview says what happens to the limits`() = runTest {
        val snacks = snacks()
        val food = builtIn("food")
        budgets.setLimit(snacks, 2_000_00)
        assertEquals(BudgetMerge.Outcome.REMOVED, categories.previewMerge(snacks, food)!!.budget.outcome)
        budgets.setLimit(food, 8_000_00)
        val both = categories.previewMerge(snacks, food)!!.budget
        assertEquals(BudgetMerge.Outcome.ADDED_UP, both.outcome)
        assertEquals(10_000_00L, both.usual!!.amountPaise)
    }

    @Test fun `a backup made after a merge can be restored`() = runTest {
        val bank = account()
        val snacks = snacks()
        add(bank, snacks, 100_00)
        FavouriteRepository(db) { now }.create(FavouriteInput("Tea", TransactionType.EXPENSE, 15_00, bank, snacks, PaymentChannel.UPI))
        budgets.setLimit(snacks, 2_000_00)
        merge(snacks, builtIn("food"))
        val password = "correct horse battery".toCharArray()
        val made = BackupCodec.encrypt(BackupRepository(db, tmp.newFolder()).snapshot(), password, 100_000)
        val v = BackupValidator.validate(BackupCodec.decrypt(made, password))
        assertTrue(v.toString(), v is BackupValidation.Valid)
        val target = testDatabase()
        BackupRepository(target, tmp.newFolder()).restore(v as BackupValidation.Valid)
        assertEquals(db.categoryDao().getAll(), target.categoryDao().getAll())
        assertEquals(db.favouriteDao().getAll(), target.favouriteDao().getAll())
        target.close()
    }

    @Test fun `a category something still uses can't be deleted`() = runTest {
        val bank = account()
        val snacks = snacks()
        val fav = ok(FavouriteRepository(db) { now }.create(FavouriteInput("Tea", TransactionType.EXPENSE, 15_00, bank, snacks, PaymentChannel.UPI)))
        assertTrue(categories.deleteIfUnused(snacks) is WriteResult.Rejected)
        FavouriteRepository(db) { now }.delete(fav)
        val rule = ok(RecurringRepository(db, clock = { now }).create(RecurringInput(TransactionType.EXPENSE, 20_00, bank, categoryId = snacks, every = RepeatEvery.DAILY, start = LocalDate.of(2027, 1, 1))))
        assertTrue(categories.deleteIfUnused(snacks) is WriteResult.Rejected)
        db.recurringDao().delete(rule)
        assertTrue(categories.deleteIfUnused(snacks) is WriteResult.Ok)
    }

    @Test fun `the order is the user's, archived ones last and new ones after the rest`() = runTest {
        val all = names()
        val ids = categories.observeAll().first().filter { it.kind == CategoryKind.EXPENSE }.map(CategoryEntity::id)
        val income = names(CategoryKind.INCOME)
        categories.setArchived(ids[2], true)
        categories.reorder(CategoryKind.EXPENSE, listOf(ids[5], ids[0], 9_999, builtIn("salary"), ids[5]))
        val rest = all.indices.filter { it !in listOf(5, 0, 2) }.map { all[it] }
        assertEquals("ones not named keep their place after those that are", listOf(all[5], all[0]) + rest + all[2], names())
        assertEquals(income, names(CategoryKind.INCOME))
        snacks()
        assertEquals("Snacks", names().dropLast(1).last())
        categories.setArchived(ids[2], false)
        assertEquals(all.toSet() + "Snacks", names().toSet())
    }
}
