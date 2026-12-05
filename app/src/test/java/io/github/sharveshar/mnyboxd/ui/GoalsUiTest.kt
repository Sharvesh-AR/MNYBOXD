// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.repo.GoalInput
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.model.ContributionKind
import io.github.sharveshar.mnyboxd.domain.model.GoalStatus
import io.github.sharveshar.mnyboxd.ui.navigation.LocalAppContainer
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class GoalsUiTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createComposeRule()

    private lateinit var db: MnyboxdDatabase
    private lateinit var container: AppContainer
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private var dark by mutableStateOf(true)

    @Before fun setUp() {
        db = testDatabase()
        container = AppContainer(context)
        container.databaseManager.useForTesting(db)
        runBlocking { container.preferences.setOnboardingDone() }
    }

    @After fun tearDown() = db.close()

    private fun launchApp() {
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides container) {
                MnyboxdTheme(dark = dark) { MnyboxdApp(container, emptyFlow()) }
            }
        }
        compose.waitForIdle()
    }

    private fun waitFor(text: String, substring: Boolean = false) =
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    private fun shown(text: String, scroll: Boolean = true) {
        waitFor(text)
        val node = compose.onAllNodesWithText(text).onLast()
        if (scroll) node.performScrollTo()
        node.assertIsDisplayed()
    }

    private fun dockTab(label: String) = hasContentDescription(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun openGoals() {
        compose.onNode(dockTab("Budgets")).performClick()
        shown("Savings goals")
        compose.onNodeWithText("Savings goals").performClick()
        compose.waitForIdle()
    }

    private fun goal() = runBlocking { container.repositories.goals.observeAll().first() }

    @Test fun `a goal is created from Budgets, filled, completed and deleted without touching transactions`() {
        launchApp()
        openGoals()
        shown("No savings goals yet")
        compose.onNodeWithText("New goal").performClick()
        shown("Create goal", scroll = false)

        // Validation: a target is required.
        compose.onNodeWithText("Goal name").performTextInput("New iPhone")
        compose.onNodeWithText("Create goal").performClick()
        shown("Enter a target amount, for example 80000")
        assertTrue(goal().isEmpty())

        compose.onNodeWithText("Target amount").performTextInput("80000")
        compose.onNodeWithText("Already saved (optional)").performTextInput("20000")
        compose.onNodeWithText("Create goal").performClick()
        compose.waitUntil(5_000) { goal().size == 1 }
        assertEquals(20_000_00L, goal().single().savedPaise)
        assertEquals(80_000_00L, goal().single().goal.targetPaise)

        // Its page shows the progress and the starting entry.
        shown("of ₹80,000")
        shown("25%")
        shown("₹60,000 to go")
        shown("Starting amount")

        // A partial withdrawal, then money in to reach the target.
        compose.onNodeWithText("Withdraw").performClick()
        shown("₹20,000 saved", scroll = false)
        compose.onNodeWithText("Amount").performTextInput("25000")
        compose.onAllNodesWithText("Withdraw").onLast().performClick()
        shown("Only ₹20,000 is saved in this goal", scroll = false)
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Add money").performClick()
        shown("₹60,000 to go", scroll = false)
        compose.onNodeWithText("Amount").performTextInput("60000")
        compose.onNodeWithText("Note (optional)").performTextInput("Bonus")
        compose.onNodeWithText("Add").performClick()
        compose.waitUntil(5_000) { goal().single().savedPaise == 80_000_00L }
        shown("Target reached")
        shown("100%")
        shown("Bonus")

        compose.onAllNodesWithText("Mark as completed").onLast().performClick()
        compose.waitUntil(5_000) { goal().single().goal.status == GoalStatus.COMPLETED }
        shown("Completed. Reopen it to add more.")
        compose.onNodeWithText("Add money").assertIsNotEnabled()

        // Delete asks first.
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performClick()
        shown("Delete New iPhone?", scroll = false)
        compose.onNodeWithText("Keep").performClick()
        compose.waitForIdle()
        assertEquals(1, goal().size)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performClick()
        shown("Delete goal", scroll = false)
        compose.onNodeWithText("Delete goal").performClick()
        compose.waitUntil(5_000) { goal().isEmpty() }
        shown("No savings goals yet")
        assertTrue(runBlocking { db.goalDao().getAllContributions() }.isEmpty())
        assertTrue(runBlocking { db.transactionDao().getAll() }.isEmpty())
    }

    @Test fun `editing keeps what's saved, and archived goals are tucked away`() {
        val id = runBlocking {
            val r = container.repositories.goals.create(GoalInput("Emergency Fund", 1_00_000_00, "Six months of rent", "protection"), 40_000_00)
            (r as WriteResult.Ok).id
        }
        launchApp()
        openGoals()
        shown("Emergency Fund")
        shown("₹40,000 saved across 1 goal")
        compose.onNodeWithText("Emergency Fund").performClick()
        shown("Six months of rent")
        compose.onNodeWithContentDescription("Edit goal").performClick()
        shown("Saved so far")
        shown("₹40,000")
        compose.onNodeWithText("100000").performTextReplacement("120000")
        compose.onNodeWithText("Save changes").performClick()
        compose.waitUntil(5_000) { goal().single().goal.targetPaise == 1_20_000_00L }
        assertEquals(40_000_00L, goal().single().savedPaise)

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Archive").performClick()
        compose.waitUntil(5_000) { goal().single().goal.archived }
        shown("Archived goals keep their history. Restore it to add or withdraw money.")
        compose.onNodeWithContentDescription("Back").performClick()
        shown("Archived (1)")
        assertEquals(0, compose.onAllNodesWithText("Emergency Fund").fetchSemanticsNodes().size)
        compose.onNodeWithText("Archived (1)").performClick()
        shown("Emergency Fund")
        assertEquals(id, goal().single().goal.id)
    }

    /**
     * Visual check of the goal screens in Mono Dark and Mono Light. Opt-in:
     *   MNYBOXD_GOAL_SHOTS=$PWD/build/goal-shots ./gradlew testDebugUnitTest --tests '*GoalsUiTest*'
     */
    @Test fun captureGoalScreens() {
        val dir = System.getenv("MNYBOXD_GOAL_SHOTS")
        assumeTrue("Set MNYBOXD_GOAL_SHOTS to capture goal screens", !dir.isNullOrBlank())
        val out = File(dir!!).apply { mkdirs() }
        val today = LocalDate.now()
        runBlocking {
            val g = container.repositories.goals
            val phone = (g.create(GoalInput("New iPhone", 80_000_00, "", "phone", today.plusMonths(5)), 32_000_00) as WriteResult.Ok).id
            g.addContribution(phone, ContributionKind.DEPOSIT, 8_000_00, "November salary")
            g.addContribution(phone, ContributionKind.WITHDRAWAL, 2_500_00, "Phone repair")
            g.create(GoalInput("Emergency Fund", 1_00_000_00, "Six months of rent and bills", "protection"), 64_500_00)
            val bike = (g.create(GoalInput("New Bike", 1_50_000_00, "", "bike", today.plusYears(1)), 12_000_00) as WriteResult.Ok).id
            g.setStatus(bike, GoalStatus.PAUSED)
            val trip = (g.create(GoalInput("Goa trip", 30_000_00, "", "beach"), 30_000_00) as WriteResult.Ok).id
            g.setStatus(trip, GoalStatus.COMPLETED)
        }
        launchApp()
        fun shot(name: String) {
            compose.mainClock.advanceTimeBy(2_000)
            compose.waitForIdle()
            compose.captureScreen().savePng(File(out, "$name.png"))
        }
        for (theme in listOf("dark", "light")) {
            dark = theme == "dark"
            compose.onNode(dockTab("Budgets")).performClick()
            shown("Savings goals")
            compose.onNodeWithText("Savings goals").performScrollTo()
            shot("$theme-1-budgets")
            compose.onNodeWithText("Savings goals").performClick()
            shown("New iPhone")
            shot("$theme-2-goals")
            compose.onNodeWithText("New iPhone").performClick()
            shown("November salary")
            shot("$theme-3-detail")
            compose.onNodeWithContentDescription("Edit goal").performClick()
            shown("Save changes", scroll = false)
            shot("$theme-5-edit")
            compose.onNodeWithContentDescription("Close without saving").performClick()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNodeWithText("Goa trip").performScrollTo().performClick()
            shown("Target reached")
            shot("$theme-6-reached")
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNode(dockTab("Home")).performClick()
            compose.mainClock.advanceTimeBy(1_000)
        }
    }
}
