// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.components.AppMessages
import io.github.sharveshar.mnyboxd.ui.components.LocalAppMessages
import io.github.sharveshar.mnyboxd.ui.settings.CategoriesScreen
import io.github.sharveshar.mnyboxd.ui.settings.CategoriesViewModel
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.minutes

/** Settings → Categories: merging one into another, and putting them in order. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class CategoriesUiTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private val db = testDatabase()
    private val repos = Repositories(db)

    @After fun tearDown() {
        runCatching { compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED) }
        db.close()
    }

    private fun ok(r: WriteResult) = (r as WriteResult.Ok).id
    private fun names(kind: CategoryKind = CategoryKind.EXPENSE) = runBlocking { repos.categories.observeAll().first() }.filter { it.kind == kind && !it.archived }.map { it.name }
    private fun id(name: String) = runBlocking { db.categoryDao().getAll() }.single { it.name == name }.id
    private fun shows(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    private fun await(text: String) = compose.waitUntil(5_000) { shows(text) }

    private fun open() {
        val vm = CategoriesViewModel(repos)
        compose.setContent {
            val host = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()
            CompositionLocalProvider(LocalAppMessages provides remember { AppMessages(host, scope) }) {
                MnyboxdTheme { Box { CategoriesScreen(vm) {}; SnackbarHost(host) } }
            }
        }
        await("Food & Dining")
    }

    /** Part of its row for TalkBack, so it's looked for inside it. */
    private fun handle(name: String) = compose.onNodeWithTag("move-${id(name)}", useUnmergedTree = true)

    private fun act(name: String, action: String) {
        val node = compose.onNode(hasText(name) and hasClickAction()).fetchSemanticsNode()
        val a = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().single { it.label == action }
        compose.runOnUiThread { a.action() }
    }

    @Test fun `a merge says what it does, does it, and can be undone`() {
        val snacks = runBlocking {
            val bank = ok(repos.accounts.create(AccountInput("Bank", "", AccountType.SAVINGS, 5_000_00, null, null, 1)))
            val snacks = ok(repos.categories.create("Snacks", CategoryKind.EXPENSE, "restaurant", 3))
            repeat(2) { repos.transactions.save(TransactionDraft(TransactionType.EXPENSE, 100_00, bank, categoryId = snacks, occurredAt = System.currentTimeMillis()), "t$it") }
            repos.budgets.setLimit(snacks, 2_000_00)
            repos.budgets.setLimit(id("Food & Dining"), 8_000_00)
            repos.categories.reorder(CategoryKind.EXPENSE, listOf(id("Food & Dining"), snacks))
            snacks
        }
        val food = id("Food & Dining")
        fun filed() = runBlocking { db.transactionDao().getAll() }.map { it.categoryId }
        open()
        compose.onNode(hasText("Snacks") and hasClickAction()).performClick()
        await("Merge into another category")
        compose.onNodeWithText("Merge into another category").performScrollTo().performClick()
        await("Merge Snacks into…")
        compose.onNode(hasText("Food & Dining") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        await("2 transactions move to Food & Dining.")
        compose.onNodeWithText("The two budgets are added up: Food & Dining gets ₹10,000 a month.").assertIsDisplayed()
        assertEquals("nothing yet", listOf(snacks, snacks), filed())

        compose.onNode(hasText("Merge") and hasClickAction()).performClick()
        await("Snacks merged into Food & Dining")
        assertEquals(listOf(food, food), filed())
        compose.waitUntil(5_000) { !shows("Snacks") }
        compose.onNodeWithText("Undo").performClick()
        await("Snacks")
        assertEquals(listOf(snacks, snacks), filed())
        assertEquals(8_000_00L to BudgetPeriod.MONTHLY, runBlocking { db.budgetDao().getForCategory(food) }!!.let { it.amountPaise to it.period })
    }

    @Test fun `the only category of its kind has nothing to merge into`() {
        runBlocking { db.categoryDao().getAll().filter { it.kind == CategoryKind.INCOME && it.name != "Salary" }.forEach { repos.categories.setArchived(it.id, true) } }
        open()
        compose.onNodeWithText("Income").performClick()
        await("Salary")
        compose.onNode(hasText("Salary") and hasClickAction()).performClick()
        await("Edit category")
        assertEquals(false, shows("Merge into another category"))
        assertEquals("nor anywhere to move", 0, compose.onAllNodes(androidx.compose.ui.test.hasTestTag("move-${id("Salary")}"), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun `TalkBack's actions move a category, and the order is saved`() {
        val before = names()
        open()
        act(before[1], "Move up")
        compose.waitUntil(5_000) { names().take(2) == listOf(before[1], before[0]) }
        compose.waitForIdle()
        act(before[1], "Move down")
        compose.waitUntil(5_000) { names() == before }
        assertEquals(listOf("Move down"), compose.onNode(hasText(before[0]) and hasClickAction()).fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label })
    }

    @Test fun `dragging a handle moves the row, and letting go saves it`() {
        val before = names()
        open()
        val row = compose.onNode(hasText(before[0]) and hasClickAction()).fetchSemanticsNode().size.height.toFloat()
        handle(before[0]).performTouchInput {
            down(center)
            repeat(30) { moveBy(androidx.compose.ui.geometry.Offset(0f, row * 3.2f / 30)) }
        }
        compose.waitForIdle()
        assertEquals("only once it's let go", before, names())
        handle(before[0]).performTouchInput { up() }
        val after = before.drop(1).take(3) + before[0] + before.drop(4)
        compose.waitUntil(5_000) { names() == after }
        // And back up past the first.
        compose.waitForIdle()
        handle(before[0]).performTouchInput {
            down(center)
            repeat(30) { moveBy(androidx.compose.ui.geometry.Offset(0f, -row * 3.4f / 30)) }
            up()
        }
        compose.waitUntil(5_000) { names() == before }
    }

    @Test fun `dragging past the bottom scrolls on to the last one`() {
        val before = names()
        open()
        val list = compose.onNode(androidx.compose.ui.test.hasScrollToIndexAction()).fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        val handle = handle(before[0])
        handle.performTouchInput {
            down(center)
            repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(0f, list.height / 20)) }
        }
        compose.mainClock.advanceTimeBy(6_000)
        handle.performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitUntil(5_000) { names().last() == before[0] }
        assertEquals(before.drop(1) + before[0], names())
    }
}
