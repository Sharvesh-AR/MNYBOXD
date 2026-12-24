// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.insights

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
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
import java.time.YearMonth
import kotlin.time.Duration.Companion.minutes

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class PlacesUiTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private val db = testDatabase()
    private val repos = Repositories(db)

    @After fun tearDown() {
        runCatching { compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED) }
        db.close()
    }

    private fun seed() = runBlocking {
        val cash = (repos.accounts.create(AccountInput("Cash", "", AccountType.CASH, 10_000_00, null, null, 1)) as WriteResult.Ok).id
        val food = db.categoryDao().getAll().single { it.key == "food" }.id
        val now = System.currentTimeMillis()
        suspend fun add(ref: String, note: String, rupees: Long, refundOf: Long? = null) = (
            repos.transactions.save(
                TransactionDraft(if (refundOf == null) TransactionType.EXPENSE else TransactionType.REFUND, rupees * 100, cash, categoryId = food, description = note, occurredAt = now, refundOfId = refundOf), ref,
            ) as SaveResult.Saved
        ).id
        add("a", "Swiggy", 300)
        val dinner = add("b", "Swiggy dinner", 500)
        add("c", "cold food", 200, refundOf = dinner)
        repeat(3) { add("t$it", "Tea", 15) }
        add("d", "", 90)
    }

    @Test fun `a refund follows what it refunds, whatever its own note says`() = runBlocking {
        seed()
        val book = repos.transactions.observePlaces().first()
        assertEquals(setOf("swiggy", "tea"), book.places.map { it.key }.toSet())
        assertEquals(600_00L, book.find("swiggy")!!.records.sumOf { it.signedPaise })
    }

    @Test fun `the list sorts both ways and opens a place`() {
        seed()
        var opened: String? = null
        val vm = PlacesViewModel(repos, SavedStateHandle())
        compose.setContent { MnyboxdTheme { PlacesScreen(vm, onBack = {}, onOpen = { k, _ -> opened = k }) } }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Swiggy")).fetchSemanticsNodes().isNotEmpty() }
        fun top(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        assert(top("Swiggy") < top("Tea"))
        compose.onNodeWithText("2 times", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("₹90 in 1 payment had no note", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Most often").performClick()
        compose.waitForIdle()
        assert(top("Tea") < top("Swiggy"))
        compose.onNodeWithText("Tea").performClick()
        assertEquals("tea", opened)
    }

    @Test fun `a place shows its total and every payment`() {
        seed()
        val vm = PlaceViewModel(repos, "swiggy", YearMonth.now())
        var opened = 0L
        compose.setContent { MnyboxdTheme { PlaceScreen(vm, onBack = {}, onOpenTransaction = { opened = it }) } }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("₹600")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("2 times · usually about ₹400").assertIsDisplayed()
        compose.onNodeWithText("₹600 in the last 12 months, 2 times").assertIsDisplayed()
        val date = java.time.LocalDate.now().format(io.github.sharveshar.mnyboxd.ui.common.Formats.dayHeader)
        assertEquals("every payment starts with its date", 3, compose.onAllNodes(hasText("$date · ", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithText("Swiggy dinner", substring = true).performClick()
        assert(opened > 0)
    }
}
