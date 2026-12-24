// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.TransactionEntity
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.BulkRepository
import io.github.sharveshar.mnyboxd.data.repo.BulkResult
import io.github.sharveshar.mnyboxd.data.repo.LoanRepository
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.TransactionRepository
import io.github.sharveshar.mnyboxd.data.repo.TripInput
import io.github.sharveshar.mnyboxd.data.repo.TripRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.ledger.AccountRef
import io.github.sharveshar.mnyboxd.domain.ledger.CategoryRef
import io.github.sharveshar.mnyboxd.domain.ledger.RuleResult
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionRules
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.PaymentProvider
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.time.Duration.Companion.minutes

/** Many transactions changed or deleted at once, and put back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BulkRepositoryTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private var now = 1_766_500_000_000L
    private val db = testDatabase()
    private val transactions = TransactionRepository(db, clock = { now })
    private val bulk = BulkRepository(db) { now }
    private var ref = 0

    @After fun tearDown() = db.close()

    private fun ok(r: WriteResult) = (r as? WriteResult.Ok)?.id ?: error("$r")
    private suspend fun account(name: String, type: AccountType = AccountType.SAVINGS, linked: Long? = null) =
        ok(AccountRepository(db) { now }.create(AccountInput(name, "", type, if (type == AccountType.DEBIT_CARD) 0 else 1_000_00, linked, null, 1)))
    private suspend fun category(key: String) = db.categoryDao().getAll().single { it.key == key }.id
    private suspend fun add(
        account: Long, category: Long?, paise: Long = 100_00, type: TransactionType = TransactionType.EXPENSE, to: Long? = null, refundOf: Long? = null,
        channel: PaymentChannel? = null, provider: PaymentProvider? = null,
    ) = (transactions.save(TransactionDraft(type, paise, account, to, category, channel, provider, refundOf, occurredAt = now), "t${ref++}") as SaveResult.Saved).id
    private suspend fun row(id: Long) = db.transactionDao().getById(id)!!
    private suspend fun all() = db.transactionDao().getAll().sortedBy { it.id }
    private suspend fun balance(id: Long) = db.accountDao().balanceOf(id)
    private fun BulkResult.counts() = changed to left

    /** Every row still passes the rules Quick Add saves by. */
    private suspend fun assertValid(rows: List<TransactionEntity>) {
        val accounts = db.accountDao().getAll().associate { it.id to AccountRef(it.id, it.type, it.archived, it.linkedAccountId) }
        val categories = db.categoryDao().getAll().associate { it.id to CategoryRef(it.id, it.kind, it.archived) }
        rows.filter { it.refundOfId == null }.forEach {
            val r = TransactionRules.resolve(TransactionDraft(it.type, it.amountPaise, it.instrumentAccountId ?: it.accountId, it.toAccountId, it.categoryId, it.channel, it.provider, null, it.description, it.occurredAt), accounts, categories, now)
            assertTrue("$it: $r", r is RuleResult.Valid)
        }
    }

    @Test fun `a category goes only to what can have it`() = runTest {
        val bank = account("Bank"); val other = account("Other")
        val food = category("food"); val travel = category("travel"); val salary = category("salary"); val interest = category("interest")
        val lunch = add(bank, food); val back = add(bank, food, 20_00, TransactionType.REFUND, refundOf = lunch)
        val pay = add(bank, salary, type = TransactionType.INCOME); val move = add(bank, null, type = TransactionType.TRANSFER, to = other)
        val already = add(bank, travel)
        val balances = listOf(balance(bank), balance(other))
        now += 1_000
        val r = bulk.setCategory(listOf(lunch, back, pay, move, already, 9_999), travel)
        assertEquals("one that's gone counts as neither", 2 to 3, r.counts())
        assertEquals(listOf(travel, travel, salary, null, travel), listOf(lunch, back, pay, move, already).map { row(it).categoryId })
        assertEquals(now, row(lunch).updatedAt)
        assertEquals(now - 1_000, row(already).updatedAt)
        assertEquals(1 to 2, bulk.setCategory(listOf(lunch, pay, move), interest).counts())
        assertEquals(interest, row(pay).categoryId)
        assertEquals("no money moved", balances, listOf(balance(bank), balance(other)))
        assertValid(all())
        assertEquals("a category that's gone changes nothing", 0 to 1, bulk.setCategory(listOf(lunch), 9_999).counts())
    }

    @Test fun `undo puts back exactly what was there, except what changed since`() = runTest {
        val bank = account("Bank")
        val food = category("food"); val travel = category("travel")
        val ids = List(4) { add(bank, food) }
        val before = all()
        now += 1_000
        val r = bulk.setCategory(ids, travel)
        assertEquals(4, bulk.undo(r.undo!!))
        assertEquals(before, all())
        assertEquals("only once", 0, bulk.undo(r.undo!!))

        val again = bulk.setCategory(ids, travel)
        now += 1_000
        db.transactionDao().update(row(ids[0]).copy(description = "Lunch", updatedAt = now))
        transactions.delete(ids[1])
        assertEquals(2, bulk.undo(again.undo!!))
        assertEquals("Lunch" to travel, row(ids[0]).let { it.description to it.categoryId })
        assertNull(db.transactionDao().getById(ids[1]))
        assertEquals(before.drop(2), all().drop(1))
        assertNull("nothing changed, nothing to undo", bulk.setCategory(ids.drop(2), food).undo)
    }

    @Test fun `a trip goes to everything but transfers, and can be taken off`() = runTest {
        val bank = account("Bank"); val other = account("Other")
        val goa = ok(TripRepository(db) { now }.create(TripInput("Goa", null, LocalDate.of(2026, 12, 1), null, null)))
        val lunch = add(bank, category("food")); val move = add(bank, null, type = TransactionType.TRANSFER, to = other)
        assertEquals(1 to 1, bulk.setTrip(listOf(lunch, move), goa).counts())
        assertEquals(goa to null, row(lunch).tripId to row(move).tripId)
        assertEquals(1 to 0, bulk.setTrip(listOf(lunch), null).counts())
        assertNull(row(lunch).tripId)
        assertEquals(0 to 1, bulk.setTrip(listOf(lunch), 9_999).counts())
    }

    @Test fun `an account takes the money with it, and the payment method fits`() = runTest {
        val bank = account("Bank"); val second = account("Second"); val cash = account("Pocket", AccountType.CASH)
        val card = account("Debit", AccountType.DEBIT_CARD, linked = bank); val credit = account("Credit", AccountType.CREDIT_CARD)
        val food = category("food")
        val upi = add(bank, food, 100_00, channel = PaymentChannel.UPI, provider = PaymentProvider.GOOGLE_PAY)
        val swiped = add(card, food, 50_00)
        val pay = add(bank, category("salary"), 500_00, TransactionType.INCOME)
        val move = add(bank, null, 10_00, TransactionType.TRANSFER, to = second)
        val ids = listOf(upi, swiped, pay, move)
        val before = all()
        val worth = db.accountDao().observeWithBalances().first().sumOf { it.balancePaise }

        assertEquals(3 to 1, bulk.setAccount(ids, cash).also { r ->
            assertEquals("none was given for the salary, so none is made up", listOf(PaymentChannel.CASH, PaymentChannel.CASH, null), listOf(upi, swiped, pay).map { row(it).channel })
            assertNull(row(upi).provider)
            assertNull("the card is no longer what paid", row(swiped).instrumentAccountId)
            assertEquals(1_000_00L + 500_00 - 100_00 - 50_00, balance(cash))
            assertEquals(1_000_00L - 10_00, balance(bank))
            assertEquals(worth, db.accountDao().observeWithBalances().first().sumOf { it.balancePaise })
            assertValid(all())
            assertEquals(3, bulk.undo(r.undo!!))
        }.counts())
        assertEquals(before, all())

        bulk.setAccount(ids, second)
        assertEquals("a method that fits is kept", PaymentChannel.UPI to PaymentProvider.GOOGLE_PAY, row(upi).channel to row(upi).provider)
        assertEquals(PaymentChannel.DEBIT_CARD to null, row(swiped).channel to row(swiped).instrumentAccountId)
        bulk.setAccount(ids, credit)
        assertValid(all())
        bulk.setAccount(ids, card)
        assertEquals("a debit card's money is its bank's", listOf(bank, bank, bank), listOf(upi, swiped, pay).map { row(it).accountId })
        assertEquals(card to PaymentChannel.DEBIT_CARD, row(upi).instrumentAccountId to row(upi).channel)
        assertValid(all())
        AccountRepository(db) { now }.setArchived(second, true)
        assertEquals("not to an archived account", 0 to 4, bulk.setAccount(ids, second).counts())
    }

    @Test fun `what is kept in Lent and borrowed stays there, and nothing is moved into it`() = runTest {
        val bank = account("Bank")
        val ledger = ok(LoanRepository(db, { now }).ensureLedgerAccount())
        val share = add(ledger, category("food")); val lunch = add(bank, category("food"))
        assertEquals(0 to 1, bulk.setAccount(listOf(share), bank).counts())
        assertEquals(0 to 1, bulk.setAccount(listOf(lunch), ledger).counts())
    }

    @Test fun `deleting takes refunds along only when they're chosen too, in any order`() = runTest {
        val bank = account("Bank"); val food = category("food")
        val lunch = add(bank, food); val back = add(bank, food, 20_00, TransactionType.REFUND, refundOf = lunch)
        val shoes = add(bank, food); add(bank, food, 30_00, TransactionType.REFUND, refundOf = shoes)
        val tea = add(bank, food)
        val before = all()
        val money = balance(bank)
        for (ids in listOf(listOf(lunch, back, shoes, tea), listOf(tea, shoes, back, lunch))) {
            val r = bulk.delete(ids)
            assertEquals("shoes stay: their refund wasn't chosen", 3 to 1, r.counts())
            assertEquals(2, all().size)
            assertEquals(3, bulk.undo(r.undo!!))
            assertEquals(before, all())
            assertEquals(money, balance(bank))
            assertEquals("only once", 0, bulk.undo(r.undo!!))
        }
    }

    @Test fun `undoing a delete skips what no longer has an account`() = runTest {
        val bank = account("Bank"); val old = account("Old"); val food = category("food")
        val r = bulk.delete(listOf(add(bank, food), add(old, food)))
        ok(AccountRepository(db) { now }.deleteIfUnused(old))
        assertEquals(1, bulk.undo(r.undo!!))
        assertEquals(listOf(bank), all().map { it.accountId })
    }

    @Test fun `two thousand at once`() = runTest {
        val bank = account("Bank"); val food = category("food"); val travel = category("travel")
        db.maintenanceDao().insertTransactions(List(2_000) { TransactionEntity(0, TransactionType.EXPENSE, 1_00, bank, categoryId = food, occurredAt = now, createdAt = now, updatedAt = now, clientRef = "many$it") })
        val before = all()
        val ids = before.map { it.id }
        val r = bulk.setCategory(ids, travel)
        assertEquals(2_000 to 0, r.counts())
        assertEquals(2_000, bulk.undo(r.undo!!))
        val gone = bulk.delete(ids)
        assertEquals(0, all().size)
        assertEquals(2_000, bulk.undo(gone.undo!!))
        assertEquals(before, all())
    }
}
