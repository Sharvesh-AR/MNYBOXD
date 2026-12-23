// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.prefs.BillSpeed
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.SubscriptionInput
import io.github.sharveshar.mnyboxd.data.repo.SubscriptionRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.PaymentProvider
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.entry.EntryEvent
import io.github.sharveshar.mnyboxd.ui.entry.EntryViewModel
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import org.robolectric.shadows.ShadowLooper

/** Quick Add form logic: voice pre-fill, edit, refund and process-death restore. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EntryViewModelTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private lateinit var db: MnyboxdDatabase
    private lateinit var repos: Repositories
    private lateinit var prefs: PreferencesRepository
    private var sbi = 0L
    private var cc = 0L
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() = runBlocking {
        db = testDatabase()
        repos = Repositories(db)
        prefs = PreferencesRepository(context)
        sbi = (repos.accounts.create(AccountInput("SBI Savings", "State Bank of India", AccountType.SAVINGS, 10_000_00, null, null, 0)) as WriteResult.Ok).id
        cc = (repos.accounts.create(AccountInput("ICICI Coral", "ICICI Bank", AccountType.CREDIT_CARD, 0, null, null, 1)) as WriteResult.Ok).id
    }

    /** Keeps each ViewModel's state flow subscribed so its combine() pipeline runs. */
    private val collectors = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After fun tearDown() {
        collectors.cancel()
        db.close()
    }

    private fun handle(editId: Long = 0, refundOf: Long = 0, type: String = "EXPENSE", subscriptionPayment: Long = 0) = SavedStateHandle(
        mapOf("editId" to editId, "refundOf" to refundOf, "startVoice" to false, "type" to type, "accountId" to 0L, "origin" to "", "subscriptionPayment" to subscriptionPayment),
    )

    /** Waits for the ViewModel's initial load (Room + DataStore run on background threads). */
    private fun EntryViewModel.awaitReady(): EntryViewModel = apply {
        runBlocking {
            withTimeout(5_000) {
                while (!(state.value.form.initialized && state.value.accounts.isNotEmpty() && state.value.categories.isNotEmpty())) {
                    ShadowLooper.idleMainLooper()
                    kotlinx.coroutines.delay(20)
                }
            }
        }
    }

    private fun EntryViewModel.saveAndAwait(): EntryEvent.Saved = runBlocking {
        save()
        withTimeout(5_000) {
            var event: EntryEvent? = null
            val job = collectors.launch { event = events.first() }
            while (event == null) { ShadowLooper.idleMainLooper(); kotlinx.coroutines.delay(20) }
            job.cancel()
            event as EntryEvent.Saved
        }
    }

    private fun newVm(h: SavedStateHandle = handle()) = EntryViewModel(repos, prefs, h).also { vm ->
        collectors.launch { vm.state.collect { } }
    }

    @Test fun `voice phrase pre-fills the form and nothing is saved until confirmed`() {
        val vm = newVm().awaitReady()
        vm.applyVoice("Spent 500 on petrol using PhonePe from SBI")
        ShadowLooper.idleMainLooper()
        val f = vm.state.value.form
        assertEquals("500", f.amountText)
        assertEquals(sbi, f.accountId)
        assertEquals(PaymentChannel.UPI, f.channel)
        assertEquals(PaymentProvider.PHONEPE, f.provider)
        assertEquals("Petrol", f.note)
        assertEquals("Spent 500 on petrol using PhonePe from SBI", f.voiceTranscript)
        assertTrue("nothing saved before confirmation", runBlocking { db.transactionDao().getAll() }.isEmpty())

        vm.saveAndAwait()
        val t = runBlocking { db.transactionDao().getAll() }.single()
        assertEquals(50_000L, t.amountPaise)
        assertEquals(sbi, t.accountId)
        assertEquals(PaymentProvider.PHONEPE, t.provider)
        assertEquals("fuel", runBlocking { db.categoryDao().getById(t.categoryId!!) }!!.key)
    }

    @Test fun `a new bill shows the balance it leaves, unless that's switched off or balances are hidden`() {
        fun printed(account: Long = sbi): EntryEvent.Saved {
            val vm = newVm().awaitReady()
            vm.digit('5'); vm.digit('0')
            vm.setAccount(account)
            vm.setCategory(runBlocking { db.categoryDao().getAll() }.first { it.key == "food" }.id)
            ShadowLooper.idleMainLooper()
            return vm.saveAndAwait()
        }
        try {
            assertEquals("Balance now" to "₹9,950.00", printed().bill!!.balance!!.let { it.label to it.value })
            assertEquals("Owed on card" to "₹50.00", printed(cc).bill!!.balance!!.let { it.label to it.value })
            runBlocking { prefs.setHideBalances(true) }
            assertNull(printed().bill!!.balance)
            runBlocking { prefs.setHideBalances(false); prefs.setBillBalance(false); prefs.setBillSpeed(BillSpeed.FAST) }
            printed().let { assertNull(it.bill!!.balance); assertEquals(BillSpeed.FAST, it.pace.speed) }
        } finally {
            runBlocking { prefs.setHideBalances(false); prefs.setBillBalance(true); prefs.setBillSpeed(BillSpeed.NORMAL) }
        }
    }

    @Test fun `quick add opened from a price check starts with the price and category`() {
        val shopping = runBlocking { db.categoryDao().getAll() }.first { it.key == "shopping" }.id
        val h = handle().apply { set("amountPaise", 1_250_50L); set("categoryId", shopping) }
        val f = newVm(h).awaitReady().state.value.form
        assertEquals("1250.5" to shopping, f.amountText to f.categoryId)
    }

    @Test fun `form survives process death via SavedStateHandle`() {
        val h = handle()
        val vm = newVm(h).awaitReady()
        vm.digit('7'); vm.digit('5'); vm.decimal(); vm.digit('5')
        vm.setNote("Auto")
        val restored = newVm(h).awaitReady()
        assertEquals("75.5", restored.state.value.form.amountText)
        assertEquals("Auto", restored.state.value.form.note)
        assertEquals(vm.state.value.form.clientRef, restored.state.value.form.clientRef)
    }

    @Test fun `editing updates the existing record instead of inserting`() {
        val food = runBlocking { db.categoryDao().getAll() }.first { it.key == "food" }.id
        val id = runBlocking {
            (repos.transactions.save(TransactionDraft(TransactionType.EXPENSE, 100_00, sbi, null, food, null, null, null, "Lunch", System.currentTimeMillis() - 60_000), "orig") as SaveResult.Saved).id
        }
        val vm = newVm(handle(editId = id)).awaitReady()
        assertEquals("100", vm.state.value.form.amountText)
        assertTrue(vm.state.value.isEdit)
        vm.clearAmount(); vm.digit('2'); vm.digit('5'); vm.digit('0')
        val saved = vm.saveAndAwait()
        assertTrue(saved.wasEdit)
        val all = runBlocking { db.transactionDao().getAll() }
        assertEquals(1, all.size)
        assertEquals(250_00L, all.single().amountPaise)
        assertEquals(9_750_00L, runBlocking { db.accountDao().observeWithBalances().first() }.first { it.account.id == sbi }.balancePaise)
    }

    @Test fun `refund form is prefilled with the refundable amount and links the original`() {
        val shopping = runBlocking { db.categoryDao().getAll() }.first { it.key == "shopping" }.id
        val id = runBlocking {
            (repos.transactions.save(TransactionDraft(TransactionType.EXPENSE, 2_000_00, cc, null, shopping, PaymentChannel.CREDIT_CARD, null, null, "Shoes", System.currentTimeMillis() - 60_000), "orig") as SaveResult.Saved).id
        }
        val vm = newVm(handle(refundOf = id)).awaitReady()
        val f = vm.state.value.form
        assertEquals(TransactionType.REFUND, f.type)
        assertEquals("2000", f.amountText)
        assertEquals(cc, f.accountId)
        assertEquals(2_000_00L, vm.state.value.refundLimitPaise)
        vm.clearAmount(); vm.digit('5'); vm.digit('0'); vm.digit('0')
        vm.saveAndAwait()
        val refund = runBlocking { db.transactionDao().getAll() }.single { it.type == TransactionType.REFUND }
        assertEquals(id, refund.refundOfId)
        assertEquals(500_00L, refund.amountPaise)
        assertEquals(shopping, refund.categoryId)
        assertEquals(1_500_00L, runBlocking { repos.transactions.refundableAmount(id) })
    }

    @Test fun `changing to a cash account switches the method to cash and clears the app`() {
        val vm = newVm().awaitReady()
        val cash = vm.state.value.accounts.first { it.type == AccountType.CASH }.id
        vm.setAccount(sbi); vm.setChannel(PaymentChannel.UPI); vm.setProvider(PaymentProvider.GOOGLE_PAY)
        vm.setAccount(cash)
        ShadowLooper.idleMainLooper()
        assertEquals(PaymentChannel.CASH, vm.state.value.form.channel)
        assertNull(vm.state.value.form.provider)
    }

    @Test fun `Quick Add opened on Income (the income widgets) starts on Income with income categories`() {
        val vm = newVm(handle(type = TransactionType.INCOME.name)).awaitReady()
        assertEquals(TransactionType.INCOME, vm.state.value.form.type)
        val names = vm.state.value.categories.map { it.name }
        assertTrue("Salary" in names)
        assertTrue("Food & Dining" !in names)
    }

    @Test fun `a paid subscription opens filled in, and its expense can only be saved once`() {
        val entertainment = runBlocking { db.categoryDao().getAll() }.first { it.key == "entertainment" }.id
        val today = java.time.LocalDate.now()
        val (subscriptionId, paymentId) = runBlocking {
            val subs = repos.subscriptions
            val id = (subs.create(SubscriptionInput("Netflix", 649_00, BillingFrequency.MONTHLY, today, entertainment, cc)) as WriteResult.Ok).id
            id to (subs.markPaid(id, today, 649_00) as WriteResult.Ok).id
        }
        // Two forms opened for the same payment (a double tap, or the screen opened twice).
        val a = newVm(handle(subscriptionPayment = paymentId)).awaitReady()
        val b = newVm(handle(subscriptionPayment = paymentId)).awaitReady()
        val f = a.state.value.form
        assertEquals(TransactionType.EXPENSE, f.type)
        assertEquals("649", f.amountText)
        assertEquals(cc, f.accountId)
        assertEquals(entertainment, f.categoryId)
        assertEquals("Netflix", f.note)
        assertEquals(SubscriptionRepository.expenseRef(paymentId), f.clientRef)
        assertTrue("nothing saved until the user taps Save", runBlocking { db.transactionDao().getAll() }.isEmpty())

        a.saveAndAwait()
        b.saveAndAwait()
        val t = runBlocking { db.transactionDao().getAll() }.single()
        assertEquals(649_00L, t.amountPaise)
        assertEquals(t.id, runBlocking { repos.subscriptions.observePayments(subscriptionId).first() }.single().expenseId)

        // Opening it again once recorded shows the form can't be used.
        val c = newVm(handle(subscriptionPayment = paymentId))
        runBlocking { withTimeout(5_000) { while (!c.state.value.loadFailed) { ShadowLooper.idleMainLooper(); kotlinx.coroutines.delay(20) } } }
    }

    private fun category(key: String) = runBlocking { db.categoryDao().getAll() }.single { it.key == key }.id
    private fun spent(note: String, key: String) = runBlocking {
        repos.transactions.save(TransactionDraft(TransactionType.EXPENSE, 100_00, sbi, categoryId = category(key), description = note, occurredAt = System.currentTimeMillis()), "n-$note")
    }
    private fun EntryViewModel.note(text: String) { setNote(text); ShadowLooper.idleMainLooper() }
    /** The past notes are read in the background, after the form shows. */
    private fun EntryViewModel.awaitGuess(text: String, expected: Long) = runBlocking {
        withTimeout(5_000) { while (true) { note(text); if (form().categoryId == expected) break; kotlinx.coroutines.delay(20) } }
    }
    private fun EntryViewModel.form() = state.value.form

    @Test fun `smart category follows the note until the user picks one`() {
        spent("Raju", "shopping")
        val vm = newVm().awaitReady()
        vm.awaitGuess("raju", category("shopping"))
        assertTrue(vm.form().categoryGuessed)
        // Never filed before: what the word usually means.
        vm.note("Swiggy")
        assertEquals(category("food"), vm.form().categoryId)
        vm.note("zzz")
        assertNull(vm.form().categoryId)
        vm.setCategory(category("fuel"))
        vm.note("raju")
        assertEquals("the user's choice stays", category("fuel"), vm.form().categoryId)
        assertEquals(false, vm.form().categoryGuessed)
    }

    @Test fun `smart category leaves edits alone and can be switched off`() {
        spent("Raju", "shopping")
        val id = runBlocking { db.transactionDao().getAll() }.single().id
        val edit = newVm(handle(editId = id)).awaitReady()
        edit.note("Swiggy")
        assertEquals(category("shopping"), edit.form().categoryId)
        runBlocking { prefs.setFeature(io.github.sharveshar.mnyboxd.data.prefs.Feature.SMART_CATEGORY, false) }
        try {
            val vm = newVm().awaitReady()
            runBlocking { repeat(10) { ShadowLooper.idleMainLooper(); kotlinx.coroutines.delay(20) } }
            vm.note("Swiggy")
            assertNull(vm.form().categoryId)
        } finally {
            runBlocking { prefs.setFeature(io.github.sharveshar.mnyboxd.data.prefs.Feature.SMART_CATEGORY, true) }
        }
    }

    private fun EntryViewModel.awaitFavourite() = runBlocking {
        withTimeout(5_000) { while (state.value.favourites.isEmpty()) { ShadowLooper.idleMainLooper(); kotlinx.coroutines.delay(20) } }
        state.value.favourites.single().id
    }
    private fun EntryViewModel.saved(act: () -> Unit) = runBlocking {
        act()
        withTimeout(5_000) {
            var event: EntryEvent? = null
            val job = collectors.launch { event = events.first() }
            while (event == null) { ShadowLooper.idleMainLooper(); kotlinx.coroutines.delay(20) }
            job.cancel()
        }
    }

    @Test fun `an entry saved as a favourite is one tap next time, or fills the form in`() {
        val vm = newVm().awaitReady()
        vm.digit('1'); vm.digit('5')
        vm.setNote("Tea")
        vm.setCategory(category("food"))
        vm.setFavourite("Tea")
        vm.saveAndAwait()

        val next = newVm().awaitReady()
        val id = next.awaitFavourite()
        next.saved { next.addFavourite(id) }
        val all = runBlocking { db.transactionDao().getAll() }
        assertEquals(listOf(15_00L, 15_00L), all.map { it.amountPaise })
        assertEquals(listOf("Tea", "Tea"), all.map { it.description })

        val third = newVm().awaitReady()
        third.fillFrom(third.awaitFavourite())
        ShadowLooper.idleMainLooper()
        assertEquals("15", third.form().amountText)
        assertEquals(category("food"), third.form().categoryId)
        assertEquals("only filled in", 2, runBlocking { db.transactionDao().getAll() }.size)
    }

    private fun copyOf(id: Long) = newVm(handle().also { it["copyOf"] = id }).awaitReady()

    @Test fun `add again fills in a new entry dated now and leaves the old one alone`() {
        val food = category("food")
        val old = System.currentTimeMillis() - 40L * 24 * 60 * 60 * 1000
        val id = runBlocking {
            (repos.transactions.save(TransactionDraft(TransactionType.EXPENSE, 320_00, sbi, categoryId = food, channel = PaymentChannel.UPI, provider = PaymentProvider.PHONEPE, description = "Haircut", occurredAt = old), "old") as SaveResult.Saved).id
        }
        val vm = copyOf(id)
        assertNull("a new entry, not an edit", vm.form().editId)
        assertEquals("nothing is saved yet", 1, runBlocking { db.transactionDao().getAll() }.size)
        vm.saveAndAwait()
        val (first, second) = runBlocking { db.transactionDao().getAll() }
        assertEquals(old, first.occurredAt)
        assertTrue(second.occurredAt > System.currentTimeMillis() - 60_000)
        assertEquals(first.copy(id = 0, occurredAt = 0, createdAt = 0, updatedAt = 0, clientRef = ""), second.copy(id = 0, occurredAt = 0, createdAt = 0, updatedAt = 0, clientRef = ""))
    }

    @Test fun `add again leaves an archived account to choose`() {
        val id = runBlocking { (repos.transactions.save(TransactionDraft(TransactionType.EXPENSE, 100_00, sbi, categoryId = category("food"), channel = PaymentChannel.UPI, occurredAt = System.currentTimeMillis()), "x") as SaveResult.Saved).id }
        runBlocking { repos.accounts.setArchived(sbi, true) }
        val f = copyOf(id).form()
        assertNull(f.accountId)
        assertEquals("100", f.amountText)
    }

    @Test fun `past notes are offered while typing, and picking one files it as before`() {
        spent("Swiggy", "shopping")
        val vm = newVm().awaitReady()
        runBlocking { withTimeout(5_000) { while (!vm.state.value.hasNotes) { ShadowLooper.idleMainLooper(); kotlinx.coroutines.delay(20) } } }
        vm.note("sw")
        assertEquals(listOf("Swiggy"), vm.state.value.noteSuggestions)
        vm.note("Swiggy")
        assertEquals(emptyList<String>(), vm.state.value.noteSuggestions)
        assertEquals(category("shopping"), vm.form().categoryId)
    }
}
