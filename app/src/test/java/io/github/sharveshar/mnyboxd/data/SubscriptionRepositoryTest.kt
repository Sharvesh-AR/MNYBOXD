// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabaseCallback
import io.github.sharveshar.mnyboxd.data.db.SubscriptionPaymentEntity
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.SubscriptionInput
import io.github.sharveshar.mnyboxd.data.repo.SubscriptionRepository
import io.github.sharveshar.mnyboxd.data.repo.TransactionRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.model.SubscriptionStatus
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
import java.time.ZoneId

/** Subscriptions in the real database: records of what's due, kept apart from transactions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SubscriptionRepositoryTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val zone = ZoneId.of("Asia/Kolkata")
    private var today = LocalDate.of(2026, 12, 1)
    private val clock = { today.atTime(20, 0).atZone(zone).toInstant().toEpochMilli() }
    private lateinit var db: MnyboxdDatabase
    private lateinit var subs: SubscriptionRepository
    private lateinit var txs: TransactionRepository
    private var bank = 0L
    private var bills = 0L
    private var entertainment = 0L

    @Before fun setUp() = runTest {
        db = testDatabase()
        subs = SubscriptionRepository(db, clock, { zone })
        txs = TransactionRepository(db, { zone }, clock)
        bank = (AccountRepository(db, clock).create(AccountInput("HDFC", "", AccountType.SAVINGS, 50_000_00, null, null, 1)) as WriteResult.Ok).id
        val cats = db.categoryDao().getAll()
        bills = cats.first { it.key == "bills" }.id
        entertainment = cats.first { it.key == "entertainment" }.id
    }

    @After fun tearDown() = db.close()

    private fun input(
        name: String = "Netflix",
        paise: Long = 649_00,
        frequency: BillingFrequency = BillingFrequency.MONTHLY,
        due: String = "2026-12-03",
        remind: Int? = null,
    ) = SubscriptionInput(name, paise, frequency, LocalDate.parse(due), entertainment, bank, "Premium plan", remind)

    private suspend fun create(i: SubscriptionInput = input()) = (subs.create(i) as WriteResult.Ok).id
    private suspend fun get(id: Long) = subs.observe(id).first()!!
    private suspend fun payments(id: Long) = subs.observePayments(id).first()

    private suspend fun recordExpense(paymentId: Long): SaveResult {
        val e = subs.expenseFor(paymentId)!!
        val at = e.paidOn.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        return txs.save(TransactionDraft(TransactionType.EXPENSE, e.amountPaise, e.accountId, null, e.categoryId, null, null, null, e.name, at), e.clientRef)
    }

    @Test fun `create and edit keep every field, and bad input is refused`() = runTest {
        val id = create()
        val row = get(id)
        assertEquals("Netflix", row.subscription.name)
        assertEquals(649_00, row.subscription.amountPaise)
        assertEquals("2026-12-03", row.subscription.nextDue)
        assertEquals(3, row.subscription.billingDay)
        assertEquals("Entertainment", row.categoryName)
        assertEquals("HDFC", row.accountName)
        assertEquals(SubscriptionStatus.ACTIVE, row.subscription.status)

        assertTrue(subs.update(id, input(name = "Netflix Standard", paise = 499_00, frequency = BillingFrequency.QUARTERLY, remind = 3)) is WriteResult.Ok)
        val edited = get(id).subscription
        assertEquals("Netflix Standard", edited.name)
        assertEquals(499_00, edited.amountPaise)
        assertEquals(BillingFrequency.QUARTERLY, edited.frequency)
        assertEquals(3, edited.remindDaysBefore)

        assertTrue(subs.create(input(name = " ")) is WriteResult.Rejected)
        assertTrue(subs.create(input(paise = 0)) is WriteResult.Rejected)
        assertTrue(subs.create(input().copy(categoryId = null)) is WriteResult.Rejected)
        assertTrue(subs.create(input(remind = 5)) is WriteResult.Rejected)
        assertTrue(subs.update(999, input()) is WriteResult.Rejected)
        // The database refuses what the repository would, too.
        try {
            db.subscriptionDao().insert(get(id).subscription.copy(id = 0, frequency = BillingFrequency.WEEKLY, nextDue = "soon"))
            fail("bad date accepted")
        } catch (_: SQLiteConstraintException) {
        }
    }

    @Test fun `marking paid records history, moves the date on and creates no transaction`() = runTest {
        val id = create()
        val before = db.transactionDao().getAll()
        val balances = db.accountDao().observeWithBalances().first()
        val p1 = (subs.markPaid(id, today, 649_00) as WriteResult.Ok).id
        assertEquals("2027-01-03", get(id).subscription.nextDue)
        assertEquals(before, db.transactionDao().getAll())
        assertEquals(balances, db.accountDao().observeWithBalances().first())
        // An early payment for the next date, at a different price.
        subs.markPaid(id, today, 699_00)
        assertEquals("2027-02-03", get(id).subscription.nextDue)
        val history = payments(id)
        assertEquals(listOf("2027-01-03", "2026-12-03"), history.map { it.payment.dueDate })
        assertEquals(listOf(699_00L, 649_00L), history.map { it.payment.amountPaise })
        assertTrue(history.all { it.expenseId == null })
        assertTrue(p1 > 0)

        // Refused: future dates, nothing paid, paused subscriptions.
        assertTrue(subs.markPaid(id, today.plusDays(1), 649_00) is WriteResult.Rejected)
        assertTrue(subs.markPaid(id, today, 0) is WriteResult.Rejected)
        subs.setStatus(id, SubscriptionStatus.PAUSED)
        assertTrue(subs.markPaid(id, today, 649_00) is WriteResult.Rejected)
    }

    @Test fun `a payment date can only be marked paid once`() = runTest {
        val id = create()
        subs.markPaid(id, today, 649_00)
        // Someone edits the date back to the one already paid: marking it again is refused…
        subs.update(id, input(due = "2026-12-03"))
        assertTrue(subs.markPaid(id, today, 649_00) is WriteResult.Rejected)
        assertEquals(1, payments(id).size)
        // …and the database's unique index stops it even without the check.
        try {
            db.subscriptionDao().insertPayment(SubscriptionPaymentEntity(subscriptionId = id, dueDate = "2026-12-03", amountPaise = 1, paidOn = "2026-12-01", createdAt = 0))
            fail("duplicate payment accepted")
        } catch (_: SQLiteConstraintException) {
        }
    }

    @Test fun `each frequency schedules its own next date, and a 31st stays a 31st after edits`() = runTest {
        val expected = mapOf(
            BillingFrequency.WEEKLY to "2027-02-07",
            BillingFrequency.MONTHLY to "2027-02-28",
            BillingFrequency.QUARTERLY to "2027-04-30",
            BillingFrequency.HALF_YEARLY to "2027-07-31",
            BillingFrequency.YEARLY to "2028-01-31",
        )
        today = LocalDate.of(2027, 1, 31)
        for ((f, next) in expected) {
            val id = create(input(name = f.label, frequency = f, due = "2027-01-31"))
            subs.markPaid(id, today, 100_00)
            assertEquals(f.label, next, get(id).subscription.nextDue)
        }
        // After 28 Feb, a monthly bill is back on the 31st, even when the record is edited in between.
        val monthly = subs.getAll().first { it.frequency == BillingFrequency.MONTHLY }.id
        subs.update(monthly, input(name = "Monthly renamed", due = "2027-02-28"))
        today = LocalDate.of(2027, 2, 28)
        subs.markPaid(monthly, today, 100_00)
        assertEquals("2027-03-31", get(monthly).subscription.nextDue)
    }

    @Test fun `the expense for a payment is recorded at most once and stays linked`() = runTest {
        val id = create()
        val paymentId = (subs.markPaid(id, today, 649_00) as WriteResult.Ok).id
        val e = subs.expenseFor(paymentId)!!
        assertEquals("Netflix", e.name)
        assertEquals(entertainment, e.categoryId)
        assertEquals(bank, e.accountId)
        assertEquals(today, e.paidOn)

        val saved = recordExpense(paymentId) as SaveResult.Saved
        assertEquals(saved.id, payments(id).single().expenseId)
        assertEquals(649_00L, payments(id).single().expenseAmountPaise)
        // Once recorded there's nothing to fill in, and saving the same key again adds nothing.
        assertNull(subs.expenseFor(paymentId))
        val again = txs.save(TransactionDraft(TransactionType.EXPENSE, 649_00, bank, null, entertainment, null, null, null, "Netflix", clock()), e.clientRef)
        assertTrue(again is SaveResult.Duplicate)
        assertEquals(1, db.transactionDao().getAll().size)

        // Editing the expense keeps the link; deleting it frees the payment to be recorded again.
        txs.save(TransactionDraft(TransactionType.EXPENSE, 700_00, bank, null, entertainment, null, null, null, "Netflix", clock()), e.clientRef, editingId = saved.id)
        assertEquals(700_00L, payments(id).single().expenseAmountPaise)
        txs.delete(saved.id)
        assertNull(payments(id).single().expenseId)
        assertNotNull(subs.expenseFor(paymentId))
    }

    @Test fun `removing a payment puts its date back, but never touches the recorded expense`() = runTest {
        val id = create()
        val first = (subs.markPaid(id, today, 649_00) as WriteResult.Ok).id
        val second = (subs.markPaid(id, today, 649_00) as WriteResult.Ok).id
        recordExpense(second)
        assertEquals("2027-02-03", get(id).subscription.nextDue)

        // An older payment comes out of the history without moving the schedule.
        subs.deletePayment(first)
        assertEquals("2027-02-03", get(id).subscription.nextDue)
        // The latest one puts its date back to unpaid; its expense stays in Transactions.
        subs.deletePayment(second)
        assertEquals("2027-01-03", get(id).subscription.nextDue)
        assertEquals(1, db.transactionDao().getAll().size)
        assertTrue(payments(id).isEmpty())
    }

    @Test fun `pausing, cancelling and resuming, and deleting keeps transactions`() = runTest {
        val id = create()
        val paymentId = (subs.markPaid(id, today, 649_00) as WriteResult.Ok).id
        recordExpense(paymentId)
        subs.setStatus(id, SubscriptionStatus.PAUSED)
        assertEquals(SubscriptionStatus.PAUSED, get(id).subscription.status)
        // Three months later it's resumed: the missed dates were never owed, so the next one is from today.
        today = LocalDate.of(2027, 3, 20)
        subs.setStatus(id, SubscriptionStatus.ACTIVE)
        assertEquals("2027-04-03", get(id).subscription.nextDue)
        subs.setStatus(id, SubscriptionStatus.CANCELLED)
        assertEquals(SubscriptionStatus.CANCELLED, get(id).subscription.status)

        assertTrue(subs.delete(id) is WriteResult.Ok)
        assertNull(subs.observe(id).first())
        assertTrue(db.subscriptionDao().getAllPayments().isEmpty())
        assertEquals(1, db.transactionDao().getAll().size)
        assertTrue(subs.delete(id) is WriteResult.Rejected)
    }

    @Test fun `a deleted category or account shows as not set`() = runTest {
        val id = create()
        db.openHelper.writableDatabase.execSQL("UPDATE subscriptions SET category_id = 9999, account_id = 9999 WHERE id = $id")
        val row = get(id)
        assertNull(row.categoryName)
        assertNull(row.accountName)
    }

    @Test fun `subscriptions and their history survive closing and reopening the database`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "subscriptions-persist.db").also { it.delete() }
        fun open() = Room.databaseBuilder(context, MnyboxdDatabase::class.java, file.path)
            .addCallback(MnyboxdDatabaseCallback(clock))
            .allowMainThreadQueries()
            .build()
        val first = open()
        val repo = SubscriptionRepository(first, clock, { zone })
        val cat = first.categoryDao().getAll().first { it.key == "bills" }.id
        val id = (repo.create(SubscriptionInput("Airtel", 999_00, BillingFrequency.MONTHLY, LocalDate.of(2026, 12, 5), cat, null, "", 1)) as WriteResult.Ok).id
        repo.markPaid(id, today, 999_00)
        first.close()

        val second = open()
        val reopened = SubscriptionRepository(second, clock, { zone })
        val s = reopened.observe(id).first()!!.subscription
        assertEquals("Airtel", s.name)
        assertEquals("2027-01-05", s.nextDue)
        assertEquals(1, s.remindDaysBefore)
        assertEquals(1, reopened.observePayments(id).first().size)
        second.close()
        file.delete()
    }
}
