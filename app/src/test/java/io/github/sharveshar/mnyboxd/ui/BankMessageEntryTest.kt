// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.prefs.Feature
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.ledger.ValidationError
import io.github.sharveshar.mnyboxd.domain.message.MessageKind
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.entry.EntryEvent
import io.github.sharveshar.mnyboxd.ui.entry.EntryForm
import io.github.sharveshar.mnyboxd.ui.entry.EntryViewModel
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Quick Add filled in from a bank's message. The messages are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BankMessageEntryTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private lateinit var db: MnyboxdDatabase
    private lateinit var repos: Repositories
    private lateinit var prefs: PreferencesRepository
    private var cash = 0L
    private var hdfc = 0L
    private var sbi = 0L
    private var coral = 0L
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.systemDefault()
    private val now = LocalDateTime.of(2026, 12, 24, 10, 30).atZone(zone).toInstant().toEpochMilli()
    private val collectors = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val models = mutableListOf<EntryViewModel>()

    @Before fun setUp(): Unit = runBlocking {
        db = testDatabase()
        repos = Repositories(db)
        prefs = PreferencesRepository(context)
        prefs.clearAll()
        cash = db.accountDao().getAll().single { it.type == AccountType.CASH }.id
        hdfc = account("Salary", "HDFC Bank", AccountType.SAVINGS, "1234")
        sbi = account("SBI Savings", "State Bank of India", AccountType.SAVINGS, null)
        coral = account("Coral", "ICICI Bank", AccountType.CREDIT_CARD, "4455")
        // The account used last: a message must never fall back to it quietly.
        prefs.rememberPaymentChoice(sbi, PaymentChannel.UPI, null)
    }

    private suspend fun account(name: String, bank: String, type: AccountType, digits: String?) =
        (repos.accounts.create(AccountInput(name, bank, type, 0, null, null, 0, lastDigits = digits)) as WriteResult.Ok).id

    @After fun tearDown() {
        models.forEach { it.viewModelScope.cancel() }
        collectors.cancel()
        db.close()
    }

    private fun share(message: String, handle: SavedStateHandle = SavedStateHandle(mapOf("message" to message))): EntryViewModel {
        val vm = EntryViewModel(repos, prefs, handle, clock = { now })
        models += vm
        collectors.launch { vm.state.collect { } }
        waitFor { vm.state.value.form.initialized && vm.state.value.accounts.isNotEmpty() && vm.state.value.categories.isNotEmpty() }
        return vm
    }

    private fun waitFor(condition: () -> Boolean) = runBlocking {
        withTimeout(5_000) { while (!condition()) { ShadowLooper.idleMainLooper(); kotlinx.coroutines.delay(10) } }
    }

    private val EntryViewModel.form: EntryForm get() { ShadowLooper.idleMainLooper(); return state.value.form }

    private fun EntryViewModel.saveAndAwait() {
        var event: EntryEvent? = null
        val job = collectors.launch { event = events.first() }
        save()
        waitFor { event != null }
        job.cancel()
    }

    private fun digits(id: Long) = runBlocking { repos.accounts.getById(id)?.lastDigits }
    private fun rows() = runBlocking { db.transactionDao().getAll() }
    private fun category(id: Long?) = id?.let { runBlocking { db.categoryDao().getById(it) }?.key }
    private fun at(millis: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone).toString()

    private val swiggy = "Sent Rs.500.00\nFrom HDFC Bank A/C *1234\nTo SWIGGY LIMITED\nOn 23/12/26\nRef 100000000001\nNot You?\nCall 18000000000/SMS BLOCK UPI to 7000000000"

    @Test fun `a message fills everything in, and nothing is saved until Save`() {
        val vm = share(swiggy)
        val f = vm.form
        assertEquals(TransactionType.EXPENSE, f.type)
        assertEquals("500", f.amountText)
        assertEquals(hdfc, f.accountId)
        assertEquals("Swiggy", f.note)
        assertEquals("food", category(f.categoryId))
        assertTrue(f.categoryGuessed)
        assertEquals(PaymentChannel.UPI, f.channel)
        assertNull(f.provider)
        // Another day without a time is noon.
        assertEquals("2026-12-23T12:00", at(f.occurredAt))
        assertEquals(MessageKind.PAYMENT, f.messageKind)
        assertEquals(swiggy, f.message)
        assertEquals(emptyList<String>(), f.messageNotes)
        assertTrue("nothing is saved by itself", rows().isEmpty())

        vm.saveAndAwait()
        val t = rows().single()
        assertEquals(500_00L, t.amountPaise)
        assertEquals(hdfc, t.accountId)
        assertEquals("Swiggy", t.description)
        assertEquals(PaymentChannel.UPI, t.channel)
    }

    @Test fun `the message itself is never stored`() {
        share(swiggy).saveAndAwait()
        val stored = StringBuilder()
        val tables = db.openHelper.readableDatabase.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        for (t in tables) db.openHelper.readableDatabase.query("SELECT * FROM `$t`").use { c -> while (c.moveToNext()) for (i in 0 until c.columnCount) stored.append(runCatching { c.getString(i) }.getOrNull()).append('\n') }
        assertTrue(stored.contains("Swiggy"))
        for (part in listOf("100000000001", "SWIGGY LIMITED", "Not You", "7000000000", "HDFC Bank A/C")) assertFalse(part, stored.contains(part))
        val settings = context.filesDir.walkTopDown().filter { it.isFile && it.name.endsWith("preferences_pb") }.joinToString { it.readBytes().toString(Charsets.ISO_8859_1) }
        assertFalse(settings.contains("100000000001"))
    }

    @Test fun `an account it doesn't know is left to choose, then remembered`() {
        val text = "Rs.500 debited from A/C *9999 on 24-12-26 to SWIGGY"
        val vm = share(text)
        assertNull(vm.form.accountId)
        assertEquals("9999", vm.form.messageDigits)
        assertEquals("the message's method is kept for when the account is chosen", "500", vm.form.amountText)
        vm.save()
        waitFor { vm.state.value.errors.isNotEmpty() }
        assertEquals(listOf(ValidationError.ACCOUNT_MISSING), vm.state.value.errors)
        assertTrue(rows().isEmpty())

        vm.setAccount(sbi)
        vm.saveAndAwait()
        assertEquals("9999", digits(sbi))
        assertEquals(sbi, share("Rs.80 debited from A/C *9999 on 24-12-26 to RAPIDO").form.accountId)
    }

    @Test fun `putting it in another account moves the digits`() {
        val vm = share(swiggy)
        vm.setAccount(sbi)
        vm.saveAndAwait()
        assertNull(digits(hdfc))
        assertEquals("1234", digits(sbi))
    }

    @Test fun `a bank's only account is found without digits, and learns them`() {
        val vm = share("Dear UPI user A/C X5678 debited by 80.0 on date 24Dec26 trf to RAPIDO Refno 100000000002 -SBI")
        assertEquals(sbi, vm.form.accountId)
        assertNull("not until it's saved", digits(sbi))
        vm.saveAndAwait()
        assertEquals("5678", digits(sbi))
    }

    @Test fun `the same payment twice is pointed out and can still be saved`() {
        share(swiggy).saveAndAwait()
        val vm = share(swiggy)
        assertEquals(listOf("₹500 is already recorded that day: Swiggy, Salary."), vm.form.messageNotes)
        vm.saveAndAwait()
        assertEquals(2, rows().size)
        // Another amount, or another day, is another payment.
        assertEquals(emptyList<String>(), share(swiggy.replace("500.00", "501.00")).form.messageNotes)
        assertEquals(emptyList<String>(), share(swiggy.replace("23/12/26", "22/12/26")).form.messageNotes)
    }

    @Test fun `cash and card bills are transfers`() {
        val atm = share("Rs.2000 withdrawn from HDFC Bank A/c XX1234 at ATM on 24-12-26").form
        assertEquals(listOf(TransactionType.TRANSFER, hdfc, cash, "Cash withdrawal"), listOf(atm.type, atm.accountId, atm.toAccountId, atm.note))
        assertNull(atm.channel)
        val paidIn = share("Rs.2000 credited to your HDFC Bank A/c XX1234 by cash deposit on 24-12-26").form
        assertEquals(listOf(TransactionType.TRANSFER, cash, hdfc, "Cash deposit"), listOf(paidIn.type, paidIn.accountId, paidIn.toAccountId, paidIn.note))

        val bill = share("Payment of Rs 5,000.00 has been received on your ICICI Bank Credit Card XX4455 on 24-DEC-26.")
        assertEquals(listOf(TransactionType.TRANSFER, null, coral, "Coral bill"), listOf(bill.form.type, bill.form.accountId, bill.form.toAccountId, bill.form.note))
        bill.setAccount(sbi)
        bill.saveAndAwait()
        // The digits are the card's, not those of the account that paid.
        assertNull(digits(sbi))
        assertEquals("4455", digits(coral))
        assertEquals(coral, rows().single().toAccountId)
    }

    @Test fun `money between your own accounts is a transfer and says so`() {
        runBlocking { repos.accounts.learnDigits(sbi, "7777") }
        val f = share("Your HDFC Bank A/c XX1234 is debited for Rs.300.00 on 24-12-26 and credited to A/c XX7777").form
        assertEquals(listOf(TransactionType.TRANSFER, hdfc, sbi), listOf(f.type, f.accountId, f.toAccountId))
        assertEquals(listOf("Both accounts are yours, so it's a transfer and not spending."), f.messageNotes)
    }

    @Test fun `income knows a salary, and a refund says how to record it better`() {
        val pay = share("INR 50,000.00 deposited in HDFC Bank A/c XX1234 on 01-DEC-26 for NEFT Cr-ABCD0000001-ACME TEXTILES PVT LTD-SALARY DEC.Avl bal INR 1,23,456.00").form
        assertEquals(TransactionType.INCOME, pay.type)
        assertEquals("50000", pay.amountText)
        assertEquals(hdfc, pay.accountId)
        assertEquals("Acme Textiles", pay.note)
        assertEquals("salary", category(pay.categoryId))
        assertEquals(PaymentChannel.BANK_TRANSFER, pay.channel)

        val back = share("Refund of Rs.499.00 from MYNTRA credited to your ICICI Bank Credit Card XX4455 on 24-Dec-26.").form
        assertEquals(TransactionType.INCOME, back.type)
        assertEquals("Myntra", back.note)
        assertEquals(1, back.messageNotes.size)
        assertTrue(back.messageNotes.single().contains("Refund"))
    }

    @Test fun `what isn't a payment is still filled in and says what it is`() {
        val otp = share("123456 is SECRET OTP for txn of INR 500.00 at SWIGGY on HDFC Bank card ending 1234. Do not share OTP with anyone.").form
        assertEquals(MessageKind.CODE, otp.messageKind)
        assertEquals("500", otp.amountText)
        val chat = share("Lunch tomorrow?").form
        assertEquals(MessageKind.UNKNOWN, chat.messageKind)
        assertEquals("", chat.amountText)
        assertNull(chat.accountId)
        assertEquals(now, chat.occurredAt)
    }

    @Test fun `dates and times are the message's, but never later than now`() {
        assertEquals("2026-12-24T09:05", at(share("INR 120.00 debited\nA/c no. XX1234\n24-12-26, 09:05:10\nUPI/P2M/100000000003/RAPIDO").form.occurredAt))
        assertEquals(now, share("INR 120.00 debited\nA/c no. XX1234\n24-12-26, 22:05:10\nUPI/P2M/100000000003/RAPIDO").form.occurredAt)
        assertEquals(now, share("Rs.120 debited from A/c XX1234 on 24-12-26 to RAPIDO").form.occurredAt)
        assertEquals("2026-12-20T18:22", at(share("Rs.120 debited from A/c XX1234 on 20-12-26 18:22:01 to RAPIDO").form.occurredAt))
    }

    @Test fun `the category is the one you use for that place`() {
        val gifts = runBlocking { db.categoryDao().getAll().single { it.key == "gifts" }.id }
        runBlocking { repeat(2) { repos.transactions.save(TransactionDraft(TransactionType.EXPENSE, 100, hdfc, null, gifts, PaymentChannel.UPI, null, null, "Swiggy", now - 90_000_000L * (it + 5)), "g$it") } }
        assertEquals("gifts", category(share(swiggy).form.categoryId))
        runBlocking(Dispatchers.IO) { prefs.setFeature(Feature.SMART_CATEGORY, false) }
        assertNull(share(swiggy).form.categoryId)
    }

    @Test fun `it survives MNYBOXD being closed by Android, with what was changed`() {
        val handle = SavedStateHandle(mapOf("message" to swiggy))
        val vm = share(swiggy, handle)
        vm.setNote("Team lunch")
        val again = share(swiggy, handle)
        assertEquals("Team lunch", again.form.note)
        assertEquals(swiggy, again.form.message)
        again.dismissMessage()
        assertNull(again.form.message)
        // Closing the strip doesn't stop it learning.
        assertEquals("1234", again.form.messageDigits)
    }

    @Test fun `switched off, it's an ordinary Quick Add`() {
        runBlocking(Dispatchers.IO) { prefs.setFeature(Feature.BANK_MESSAGES, false) }
        val f = share(swiggy).form
        assertNull(f.message)
        assertEquals("", f.amountText)
        assertEquals(sbi, f.accountId)
    }
}
