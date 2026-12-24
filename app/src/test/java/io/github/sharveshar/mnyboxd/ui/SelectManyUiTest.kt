// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.BulkResult
import io.github.sharveshar.mnyboxd.data.repo.TripInput
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.components.AppMessages
import io.github.sharveshar.mnyboxd.ui.components.LocalAppMessages
import io.github.sharveshar.mnyboxd.ui.navigation.LocalAppContainer
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import io.github.sharveshar.mnyboxd.ui.transactions.BulkWords
import io.github.sharveshar.mnyboxd.ui.transactions.TransactionsScreen
import io.github.sharveshar.mnyboxd.ui.transactions.TransactionsViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.time.Duration.Companion.minutes

/** Activity: touch and hold a transaction, choose others, then change or delete them together. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class SelectManyUiTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private val db = testDatabase()
    private val repos = Repositories(db)
    private lateinit var vm: TransactionsViewModel
    private val opened = mutableListOf<Long>()
    private var bank = 0L
    private var second = 0L

    @Before fun setUp(): Unit = runBlocking {
        bank = ok(repos.accounts.create(AccountInput("Bank", "", AccountType.SAVINGS, 5_000_00, null, null, 1)))
        second = ok(repos.accounts.create(AccountInput("Second", "", AccountType.SAVINGS, 5_000_00, null, null, 1)))
        add("Lunch", 100_00, TransactionType.EXPENSE, "food")
        add("Tea", 20_00, TransactionType.EXPENSE, "food")
        add("Pay", 500_00, TransactionType.INCOME, "salary")
        add("Move", 50_00, TransactionType.TRANSFER, null)
        Unit
    }

    @After fun tearDown() {
        runCatching { compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED) }
        db.close()
    }

    private fun ok(r: WriteResult) = (r as WriteResult.Ok).id
    private fun category(key: String) = runBlocking { db.categoryDao().getAll() }.single { it.key == key }.id
    private suspend fun add(note: String, paise: Long, type: TransactionType, key: String?) = repos.transactions.save(
        TransactionDraft(type, paise, bank, if (type == TransactionType.TRANSFER) second else null, key?.let { k -> db.categoryDao().getAll().single { it.key == k }.id }, description = note, occurredAt = System.currentTimeMillis()),
        note,
    )
    private fun rows() = runBlocking { db.transactionDao().getAll() }.associateBy { it.description }
    private fun shows(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    private fun await(text: String) = compose.waitUntil(5_000) { shows(text) }
    private fun row(note: String) = compose.onNode(hasContentDescription("$note,", substring = true) and hasClickAction())
    /** The bar comes once the database has been asked what can be chosen; until then a tap still opens a row. */
    private fun hold(note: String) {
        row(note).performTouchInput { longClick() }
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Stop selecting")).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }
    private fun pick(chip: String, option: String) {
        compose.onNode(hasText(chip) and hasClickAction() and hasAnyAncestor(isDialog()).not()).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(option) and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(option) and hasClickAction() and hasAnyAncestor(isDialog())).performScrollTo().performClick()
    }

    private fun open(first: String = "Lunch") {
        vm = TransactionsViewModel(repos, SavedStateHandle())
        val container = AppContainer(ApplicationProvider.getApplicationContext<Context>()).apply { databaseManager.useForTesting(db) }
        compose.setContent {
            val host = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()
            CompositionLocalProvider(LocalAppContainer provides container, LocalAppMessages provides remember { AppMessages(host, scope) }) {
                MnyboxdTheme { Box { TransactionsScreen(vm, PaddingValues(top = 24.dp, bottom = 100.dp)) { opened += it }; SnackbarHost(host) } }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("$first,", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun `holding a row starts choosing, tapping adds and removes, and Back stops`() {
        open()
        hold("Lunch")
        await("1 selected")
        row("Lunch").assertIsSelected()
        row("Pay").performClick()
        await("2 selected")
        compose.onNodeWithText("+₹400").assertExists()
        row("Move").performClick()
        await("3 selected")
        compose.onNodeWithText("+₹400").assertExists()
        row("Pay").performClick()
        await("2 selected")
        assertEquals("nothing was opened meanwhile", emptyList<Long>(), opened)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5_000) { !shows("2 selected") }
        row("Lunch").performClick()
        assertEquals(listOf(rows().getValue("Lunch").id), opened)
    }

    @Test fun `everything shown can be chosen, and a filter lets go of what it hides`() {
        open()
        hold("Lunch")
        compose.onNodeWithText("Select all").performClick()
        await("4 selected")
        compose.runOnUiThread { vm.setType(TransactionType.EXPENSE) }
        await("2 selected")
        compose.runOnUiThread { vm.setType(null) }
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Pay,", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("it doesn't come back by itself", true, shows("2 selected"))
    }

    @Test fun `a category for many, with undo`() {
        open()
        val before = rows()
        hold("Lunch"); row("Tea").performClick(); row("Move").performClick(); await("3 selected")
        pick("Change category", "Travel")
        await("2 changed, 1 left as it was")
        assertEquals(listOf(category("travel"), category("travel"), null), listOf("Lunch", "Tea", "Move").map { rows().getValue(it).categoryId })
        assertEquals("choosing is over", false, shows("3 selected"))
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(5_000) { rows() == before }
    }

    @Test fun `a trip and another account for many`() {
        val goa = runBlocking { ok(repos.trips.create(TripInput("Goa", null, LocalDate.now(), null, null))) }
        open()
        hold("Lunch"); row("Tea").performClick(); await("2 selected")
        pick("Set trip", "Goa")
        await("2 changed")
        assertEquals(goa to goa, rows().getValue("Lunch").tripId to rows().getValue("Tea").tripId)
        hold("Lunch"); row("Tea").performClick(); await("2 selected")
        pick("Move to account", "Second")
        compose.waitUntil(5_000) { rows().getValue("Tea").accountId == second }
        assertEquals(5_000_00L + 50_00 - 120_00, runBlocking { db.accountDao().balanceOf(second) })
    }

    @Test fun `deleting many asks first, and can be undone`() {
        open()
        val before = rows()
        hold("Lunch"); compose.onNodeWithText("Select all").performClick(); await("4 selected")
        compose.onNode(hasContentDescription("Delete selected")).performClick()
        await("Delete 4 transactions?")
        assertEquals(4, rows().size)
        compose.onNode(hasText("Delete") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        await("4 deleted")
        assertEquals(0, rows().size)
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(5_000) { rows() == before }
    }

    @Test fun `the row being held doesn't move when the bar appears or goes`() {
        runBlocking { repeat(30) { add("Bus $it", 10_00, TransactionType.EXPENSE, "transport") } }
        open("Bus 29")
        compose.onAllNodes(hasScrollToIndexAction())[0].performScrollToIndex(12)
        compose.waitForIdle()
        val note = "Bus 18"
        fun top() = row(note).fetchSemanticsNode().boundsInRoot.top
        val before = top()
        hold(note); await("1 selected"); compose.waitForIdle()
        assertEquals(before, top(), 1f)
        row(note).performClick()
        compose.waitUntil(5_000) { !shows("1 selected") }
        compose.waitForIdle()
        assertEquals(before, top(), 1f)
    }

    @Test fun `the words`() {
        fun r(changed: Int, left: Int) = BulkResult(changed, left, null)
        assertEquals("1,200 changed", BulkWords.changed(r(1_200, 0)))
        assertEquals("12 changed, 2 left as they were", BulkWords.changed(r(12, 2)))
        assertEquals("Nothing to change there", BulkWords.changed(r(0, 2)))
        assertEquals("3 deleted, 1 kept because it has a refund", BulkWords.deleted(r(3, 1)))
        assertEquals("Nothing deleted, as they have refunds. Select the refund too", BulkWords.deleted(r(0, 2)))
    }
}
