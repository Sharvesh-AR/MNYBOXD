// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import android.content.Context
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.core.time.DateSpan
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.navigation.LocalAppContainer
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes

/** In the running app: a category in Insights leads to the payments behind it, and Back leads out again. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class CategoryToActivityTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createComposeRule()
    private lateinit var db: MnyboxdDatabase
    private lateinit var container: AppContainer
    private lateinit var back: OnBackPressedDispatcher
    private var food = 0L
    private val foodName = "Food & Dining"
    private val month = YearMonth.now().format(Formats.monthYear)

    /** This month: food 500, 200 of it refunded, and shoes 300. Last month: food 900. */
    @Before fun setUp() {
        db = testDatabase()
        container = AppContainer(ApplicationProvider.getApplicationContext<Context>())
        container.databaseManager.useForTesting(db)
        runBlocking {
            container.preferences.setOnboardingDone()
            val cash = (container.repositories.accounts.create(AccountInput("Cash", "", AccountType.CASH, 50_000_00, null, null, 1)) as WriteResult.Ok).id
            val categories = db.categoryDao().getAll().associate { it.key to it.id }
            food = categories.getValue("food")
            suspend fun add(note: String, rupees: Long, category: Long, at: Long = System.currentTimeMillis(), refundOf: Long? = null) = (
                container.repositories.transactions.save(
                    TransactionDraft(if (refundOf == null) TransactionType.EXPENSE else TransactionType.REFUND, rupees * 100, cash, categoryId = category, description = note, occurredAt = at, refundOfId = refundOf), note,
                ) as SaveResult.Saved
            ).id
            val dinner = add("Dinner out", 500, food)
            add("It was cold", 200, food, refundOf = dinner)
            add("Running shoes", 300, categories.getValue("shopping"))
            add("Old lunch", 900, food, LocalDate.now().withDayOfMonth(1).minusDays(5).atTime(13, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        }
    }

    @After fun tearDown() = db.close()

    private fun launchApp() {
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            CompositionLocalProvider(LocalAppContainer provides container) { MnyboxdTheme { MnyboxdApp(container, emptyFlow()) } }
        }
        compose.waitForIdle()
    }

    private fun count(m: SemanticsMatcher) = compose.onAllNodes(m).fetchSemanticsNodes().size
    private fun appears(m: SemanticsMatcher) = compose.waitUntil(10_000) { count(m) > 0 }

    private fun tab(label: String) = hasContentDescription(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun openTab(label: String) {
        compose.onNode(tab(label)).performClick()
        compose.waitForIdle()
    }

    private fun scrollTo(m: SemanticsMatcher) = compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(m)

    private val foodRow = hasText(foodName) and hasText("₹300")

    private fun on(label: String) = appears(tab(label) and isSelected())

    private fun openFood() {
        openTab("Insights")
        appears(hasText("Choose dates"))
        compose.waitUntil(10_000) { runCatching { scrollTo(foodRow) }.isSuccess }
        compose.onNode(foodRow).performClick()
        compose.waitForIdle()
    }

    private fun showsFoodThisMonth() {
        on("Activity")
        appears(hasText("Dinner out"))
        assertEquals("the category is an ordinary filter", 1, count(hasText(foodName) and isSelected()))
        assertEquals("and so are the dates", 1, count(hasText(month) and isSelected()))
        compose.onNode(hasText("It was cold", substring = true)).assertIsDisplayed()
        assertEquals(0, count(hasText("Running shoes")))
        assertEquals(0, count(hasText("Old lunch")))
        // 500 less the 200 refund: what its row in Insights said.
        compose.onNode(hasText("−₹300") or hasText("-₹300")).assertIsDisplayed()
    }

    @Test fun `a row opens its payments, which add up to it, and Back returns to Insights`() {
        launchApp()
        openFood()
        showsFoodThisMonth()
        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
        on("Insights")
        assertEquals("where it was left", 1, count(foodRow))
    }

    @Test fun `an earlier search and filters go first`() {
        launchApp()
        openTab("Activity")
        compose.onNode(hasSetTextAction()).performTextInput("nothing like this")
        appears(hasText("No matches"))
        openFood()
        showsFoodThisMonth()
    }

    @Test fun `an archived category opens too`() {
        runBlocking { container.repositories.categories.setArchived(food, true) }
        launchApp()
        openFood()
        showsFoodThisMonth()
    }

    @Test fun `after going elsewhere from the dock, Back is the usual one`() {
        launchApp()
        openFood()
        on("Activity")
        openTab("Home")
        openTab("Activity")
        on("Activity")
        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
        on("Home")
    }

    @Test fun `a slice of the ring still only stands out`() {
        launchApp()
        openTab("Insights")
        appears(hasText("Choose dates"))
        val ring = hasContentDescription("Spent ₹600.", substring = true)
        compose.waitUntil(10_000) { runCatching { scrollTo(foodRow) }.isSuccess }
        compose.onNode(ring).performScrollTo().performTouchInput { click(Offset(centerX + width * 0.3f, centerY - height * 0.3f)) }
        compose.waitForIdle()
        on("Insights")
        compose.onNode(foodRow).assertExists()
    }

    @Test fun `days picked in Insights carry over`() {
        launchApp()
        openTab("Insights")
        appears(hasText("Choose dates"))
        compose.onNode(hasText("Choose dates")).performClick()
        appears(hasText("Apply"))
        compose.onNode(hasText("To ", substring = true) and isSelected().not()).performClick()
        val today = LocalDate.now()
        compose.onNode(hasText("Apply")).performClick()
        val span = Formats.span(DateSpan.of(today.withDayOfMonth(1), today), today, MonthStart.FIRST)
        appears(hasText(span))
        compose.waitUntil(10_000) { runCatching { scrollTo(foodRow) }.isSuccess }
        compose.onNode(foodRow).performClick()
        on("Activity")
        appears(hasText("Dinner out"))
        assertEquals(1, count(hasText(span) and isSelected()))
    }
}
