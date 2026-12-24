// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import android.content.Context
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.semantics.Role
import io.github.sharveshar.mnyboxd.AppTab
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.ui.navigation.DockOrder
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.shortcut.ShortcutSettings
import io.github.sharveshar.mnyboxd.ui.navigation.LocalAppContainer
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import io.github.sharveshar.mnyboxd.ui.voice.VoiceRecognizer
import io.github.sharveshar.mnyboxd.ui.voice.VoiceState
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class UiTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var db: MnyboxdDatabase
    private lateinit var container: AppContainer
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        db = testDatabase()
        container = AppContainer(context)
        container.databaseManager.useForTesting(db)
        runBlocking { container.preferences.setOnboardingDone() }
    }

    /**
     * The screen goes first: destroying the activity clears its view models, so nothing is still
     * reading the database when it closes (a screen that had just opened could otherwise fail the test).
     */
    @After fun tearDown() {
        runCatching { compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED) }
        db.close()
    }

    /**
     * Room emits on background executors that waitForIdle() doesn't track, so wait for content explicitly.
     * [scroll] brings the text into view first; it needs a scrollable ancestor, so pass false for text in an
     * OriginPopup, whose card merges its content (scroll column included) into one node.
     */
    /** Home is showing: its header is the app's name. */
    private fun onHome() {
        compose.waitUntil(5_000) { compose.onAllNodesWithText("MNYBOXD").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("MNYBOXD").assertIsDisplayed()
    }

    private fun shown(text: String, scroll: Boolean = true) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        val node = compose.onNodeWithText(text)
        if (scroll) node.performScrollTo()
        node.assertIsDisplayed()
    }

    /**
     * Saved preferences, read on an IO thread with a deadline. Never block the main thread on DataStore
     * once UI exists: a write started by a tap finishes on the main thread, so blocking it can deadlock.
     */
    private fun savedPreferences() = runBlocking(Dispatchers.IO) { withTimeout(5_000) { container.preferences.preferences.first() } }

    /**
     * Advances the paused test clock in small steps until [condition] holds. Saving runs on real
     * background threads, which a slow machine may not have finished when the test clock has
     * already run [timeoutMs]: it only gives up once that much real time (and then some) has gone too.
     */
    private fun stepUntil(timeoutMs: Long, condition: () -> Boolean) {
        var waited = 0L
        val deadline = System.nanoTime() + (timeoutMs + 25_000) * 1_000_000
        while (!condition()) {
            check(waited < timeoutMs || System.nanoTime() < deadline) { "Condition not met within $timeoutMs ms" }
            Thread.sleep(2)
            compose.mainClock.advanceTimeBy(50)
            ShadowLooper.idleMainLooper()
            waited += 50
        }
    }

    /** A button in the Quick Add sheet (its title has the same words, and comes first). */
    private fun sheetButton(label: String) = compose.onAllNodesWithText(label).onLast()

    /** A tab in the bottom dock (other text on screen can share its label). */
    private fun dockTab(label: String) = hasContentDescription(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun openShortcutSettings() {
        compose.onNodeWithContentDescription("Settings").performClick()
        shown("Shortcut settings")
        compose.onNodeWithText("Shortcut settings").performClick()
        compose.waitForIdle()
    }

    /** The activity's back dispatcher, for driving back gestures the way the system does. */
    private lateinit var backDispatcher: OnBackPressedDispatcher

    private fun launchApp() {
        compose.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            CompositionLocalProvider(LocalAppContainer provides container) {
                MnyboxdTheme { MnyboxdApp(container, emptyFlow()) }
            }
        }
        // Saved settings are read on another thread, and the splash screen stays until they have been.
        compose.waitUntil(5_000) { compose.onAllNodes(dockTab("Home")).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    /** The + is placed once Home has been laid out, which can be a moment after launch. */
    private fun tapAdd() {
        val add = hasContentDescription("Add expense")
        compose.waitUntil(5_000) { compose.onAllNodes(add).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(add).performClick()
    }

    @Test fun `bottom navigation reaches every tab`() {
        launchApp()
        onHome()
        compose.onNode(dockTab("Activity")).performClick()
        shown("Transactions")
        compose.onNode(dockTab("Accounts")).performClick()
        shown("Net worth")
        compose.onNode(dockTab("Budgets")).performClick()
        shown("Overall budget")
        compose.onNode(dockTab("Insights")).performClick()
        shown("Insights")
        compose.onNode(dockTab("Home")).performClick()
        onHome()
    }

    @Test fun `a back gesture keeps the screen still until it's released, then goes back`() {
        launchApp()
        onHome()
        compose.onNode(dockTab("Accounts")).performClick()
        shown("Net worth")
        fun swipe(progress: Float) = BackEventCompat(touchX = 30f, touchY = 1200f, progress = progress, swipeEdge = BackEventCompat.EDGE_LEFT)
        fun homeComposed() = compose.onAllNodesWithText("MNYBOXD").fetchSemanticsNodes().isNotEmpty()

        // Mid-gesture nothing moves: Navigation's preview used to draw Home under a shrinking screen.
        compose.runOnIdle { backDispatcher.dispatchOnBackStarted(swipe(0f)); backDispatcher.dispatchOnBackProgressed(swipe(0.5f)) }
        compose.waitForIdle()
        assertFalse("Home must not show while the gesture is held", homeComposed())
        compose.onNodeWithText("Net worth").assertIsDisplayed()

        // A cancelled gesture stays put.
        compose.runOnIdle { backDispatcher.dispatchOnBackCancelled() }
        compose.waitForIdle()
        assertFalse(homeComposed())
        shown("Net worth")

        // Released: back to Home.
        compose.runOnIdle {
            backDispatcher.dispatchOnBackStarted(swipe(0f))
            backDispatcher.dispatchOnBackProgressed(swipe(0.7f))
            backDispatcher.onBackPressed()
        }
        onHome()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Net worth").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun `holding a dock tab and dragging it moves it, without opening it, and the order is kept`() {
        launchApp()
        onHome()
        fun x(label: String) = compose.onNode(dockTab(label)).fetchSemanticsNode().boundsInRoot.center.x
        try {
            assertTrue(x("Home") < x("Activity") && x("Budgets") < x("Insights"))
            // Hold Insights (the last tab), then drag it four slots left, onto Home's place.
            compose.onNode(dockTab("Insights")).performTouchInput {
                down(center)
                advanceEventTime(viewConfiguration.longPressTimeoutMillis + 200)
                repeat(24) { moveBy(Offset(-4f * width / 24, 0f)) }
                up()
            }
            compose.waitForIdle()
            stepUntil(5_000) { savedPreferences().dockOrder == listOf(AppTab.INSIGHTS, AppTab.HOME, AppTab.ACTIVITY, AppTab.ACCOUNTS, AppTab.BUDGETS) }
            compose.mainClock.advanceTimeBy(1_000)
            // Insights now sits first and Home second; holding it never navigated anywhere.
            assertTrue(x("Insights") < x("Home") && x("Home") < x("Activity") && x("Accounts") < x("Budgets"))
            onHome()
            assertTrue(compose.onAllNodesWithText("Insights").fetchSemanticsNodes().isEmpty())
            // A fresh read (as after restarting the app) gives the same order.
            assertEquals(listOf(AppTab.INSIGHTS, AppTab.HOME, AppTab.ACTIVITY, AppTab.ACCOUNTS, AppTab.BUDGETS), runBlocking(Dispatchers.IO) { withTimeout(5_000) { PreferencesRepository(context).preferences.first().dockOrder } })
            // A plain tap still navigates straight away.
            compose.onNode(dockTab("Insights")).performClick()
            shown("Insights")
        } finally {
            // DataStore is one instance per JVM, shared with later tests.
            runBlocking(Dispatchers.IO) { withTimeout(5_000) { container.preferences.setDockOrder(DockOrder.DEFAULT) } }
        }
    }

    @Test fun `a short hold that ends before the long-press time is a tap, and a drag released in place changes nothing`() {
        launchApp()
        onHome()
        try {
            compose.onNode(dockTab("Budgets")).performTouchInput {
                down(center)
                advanceEventTime(viewConfiguration.longPressTimeoutMillis + 200)
                moveBy(Offset(width * 0.3f, 0f)) // less than half a slot
                up()
            }
            compose.mainClock.advanceTimeBy(1_000)
            assertEquals(DockOrder.DEFAULT, savedPreferences().dockOrder)
            assertTrue(compose.onAllNodesWithText("Overall budget").fetchSemanticsNodes().isEmpty())
            compose.onNode(dockTab("Budgets")).performTouchInput {
                down(center)
                advanceEventTime(120)
                up()
            }
            shown("Overall budget")
        } finally {
            runBlocking(Dispatchers.IO) { withTimeout(5_000) { container.preferences.setDockOrder(DockOrder.DEFAULT) } }
        }
    }

    @Test fun `empty states are shown on a fresh install`() {
        launchApp()
        shown("Nothing recorded yet")
        compose.onNode(dockTab("Activity")).performClick()
        compose.waitForIdle()
        shown("No transactions yet")
        compose.onNode(dockTab("Budgets")).performClick()
        shown("No category budgets")
    }

    @Test fun `quick add saves an expense with the keypad`() {
        launchApp()
        tapAdd()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("1").performClick()
        compose.onNodeWithContentDescription("2").performClick()
        compose.onNodeWithContentDescription("0").performClick()
        compose.onNodeWithContentDescription("Decimal point").performClick()
        compose.onNodeWithContentDescription("5").performClick()
        pickFood()
        // Step the clock by hand: an auto-advancing clock would play the whole save animation
        // (sheet closing, bill, flight to Activity) inside a single wait and never show the bill.
        compose.mainClock.autoAdvance = false
        sheetButton("Add Expense").performClick()
        // The confirmation shows only after the transaction is committed, worded from what was saved.
        stepUntil(5_000) { compose.onAllNodes(hasContentDescription("Expense Added!", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodes(hasContentDescription("₹120.50 from Food & Dining. Paid with Cash", substring = true)).fetchSemanticsNodes().isNotEmpty())
        compose.mainClock.autoAdvance = true
        val saved = runBlocking { db.transactionDao().getAll() }.single()
        assertEquals(TransactionType.EXPENSE, saved.type)
        assertEquals(12_050L, saved.amountPaise)
        assertEquals("Cash", runBlocking { db.accountDao().getById(saved.accountId)!!.name })
        // Then Quick Add closes by itself and the dashboard is back, with no second sheet.
        compose.waitUntil(5_000) { compose.onAllNodes(isRoot()).fetchSemanticsNodes().size == 1 }
        onHome()
    }

    private val bill = hasContentDescription("Expense Added!", substring = true)
    private fun billShown() = compose.onAllNodes(bill).fetchSemanticsNodes().isNotEmpty()
    private fun sheetOpen() = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size > 1

    /** Picks Food & Dining in Quick Add, once the sheet's tiles have loaded (a slow machine can be a moment behind). */
    private fun pickFood() {
        val tile = androidx.compose.ui.test.hasText("Food & Dining") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        compose.waitUntil(5_000) { compose.onAllNodes(tile).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(tile).performClick()
    }

    /** Adds a ₹5 food expense through Quick Add and stops the clock once its confirmation is up. */
    private fun addFiveRupees() {
        compose.onNodeWithContentDescription("5").performClick()
        pickFood()
        compose.mainClock.autoAdvance = false
        sheetButton("Add Expense").performClick()
        stepUntil(5_000) { billShown() }
    }

    @Test fun `add more opens the next entry without waiting for the bill to leave`() {
        launchApp()
        tapAdd()
        compose.waitForIdle()
        addFiveRupees()
        stepUntil(3_000) { !sheetOpen() }
        stepUntil(3_000) { runCatching { compose.onNodeWithText("Add more").assertIsEnabled() }.isSuccess }
        assertTrue(billShown())
        compose.onNodeWithText("Add more").performClick()
        stepUntil(1_000) { sheetOpen() }
        stepUntil(1_500) { !billShown() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        addFiveRupees()
        compose.mainClock.autoAdvance = true
        compose.waitUntil(5_000) { !sheetOpen() && !billShown() }
        assertEquals(2, runBlocking { db.transactionDao().getAll() }.size)
    }

    @Test fun `the app stays usable under a bill, and a tap on the bill sends it off early`() {
        launchApp()
        tapAdd()
        compose.waitForIdle()
        addFiveRupees()
        stepUntil(3_000) { !sheetOpen() }
        compose.onNode(dockTab("Accounts")).performClick()
        stepUntil(2_000) { compose.onAllNodesWithText("Net worth").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(billShown())
        compose.onNode(bill).performTouchInput { down(center); advanceEventTime(60); up() }
        // Well before the bill's own time is up.
        stepUntil(900) { !billShown() }
        compose.mainClock.autoAdvance = true
    }

    @Test fun `bills can be switched off in settings, and a transaction keeps its bill either way`() {
        try {
            launchApp()
            compose.onNodeWithContentDescription("Settings").performClick()
            shown("Print a bill")
            compose.onNodeWithText("Print a bill").performClick()
            stepUntil(5_000) { !savedPreferences().billsEnabled }
            compose.onNodeWithContentDescription("Back").performClick()
            onHome()
            tapAdd()
            compose.waitForIdle()
            addFiveRupees()
            // The quick confirmation in the sheet, and no bill.
            assertTrue(compose.onAllNodesWithText("Add more").fetchSemanticsNodes().isEmpty())
            compose.mainClock.autoAdvance = true
            compose.waitUntil(5_000) { !sheetOpen() }
            assertTrue(compose.onAllNodesWithText("Add more").fetchSemanticsNodes().isEmpty())

            compose.onNode(dockTab("Activity")).performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Food & Dining", substring = true) or androidx.compose.ui.test.hasText("Food & Dining")).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodes(hasContentDescription("Food & Dining", substring = true) or androidx.compose.ui.test.hasText("Food & Dining")).onLast().performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("View bill").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Expense bill", substring = true).fetchSemanticsNodes().isNotEmpty() }
            assertTrue(compose.onAllNodesWithText("₹5.00", substring = true).fetchSemanticsNodes().isNotEmpty())
        } finally {
            runBlocking(Dispatchers.IO) { withTimeout(5_000) { container.preferences.setBillsEnabled(true) } }
        }
    }

    private fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `the eye on home covers balances everywhere, and uncovers them`() {
        try {
            launchApp()
            compose.onNodeWithContentDescription("Hide balances").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Balance hidden").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(savedPreferences().hideBalances)
            compose.onNode(dockTab("Accounts")).performClick()
            shown("Net worth")
            // Net worth, assets, owed on cards, and the Cash account's row.
            assertEquals(4, compose.onAllNodesWithContentDescription("Balance hidden").fetchSemanticsNodes().size)
            assertTrue(compose.onAllNodes(hasContentDescription("Cash", substring = true) and hasContentDescription("rupees", substring = true)).fetchSemanticsNodes().isEmpty())
            compose.onNode(dockTab("Home")).performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Show balances").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Balance hidden").fetchSemanticsNodes().isEmpty() }
        } finally {
            runBlocking(Dispatchers.IO) { withTimeout(5_000) { container.preferences.setHideBalances(false) } }
        }
    }

    @Test fun `can I afford this answers as a price is typed, and opens quick add with it`() {
        launchApp()
        compose.onNode(dockTab("Budgets")).performClick()
        shown("Overall budget")
        compose.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(hasContentDescription("Can I afford this?", substring = true))
        // Clear of the dock, which floats over the bottom of the list.
        compose.onRoot().performTouchInput { swipeUp(startY = height * 0.6f, endY = height * 0.35f) }
        compose.waitForIdle()
        compose.onNode(hasContentDescription("Can I afford this?", substring = true)).performClick()
        waitFor("Type a price")
        compose.onNode(hasSetTextAction()).performTextInput("250")
        // Nothing in the seeded Cash wallet yet.
        waitFor("Not right now")
        waitFor("₹250 more than you have")
        compose.onNodeWithText("I bought it: add").performScrollTo().performClick()
        compose.waitUntil(5_000) { sheetOpen() }
        waitFor("₹250")
        assertTrue(runBlocking { db.transactionDao().getAll() }.isEmpty())
    }

    @Test fun `bill speed is chosen in settings`() {
        try {
            launchApp()
            compose.onNodeWithContentDescription("Settings").performClick()
            shown("Print a bill")
            compose.onNodeWithContentDescription("Printing speed: Fast").performScrollTo().performClick()
            stepUntil(5_000) { savedPreferences().billSpeed == io.github.sharveshar.mnyboxd.data.prefs.BillSpeed.FAST }
        } finally {
            runBlocking(Dispatchers.IO) { withTimeout(5_000) { container.preferences.setBillSpeed(io.github.sharveshar.mnyboxd.data.prefs.BillSpeed.NORMAL) } }
        }
    }

    @Test fun `quick add validation blocks empty and categoryless entries`() {
        launchApp()
        tapAdd()
        compose.waitForIdle()
        sheetButton("Add Expense").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithText("Enter an amount").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("5").performClick()
        sheetButton("Add Expense").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithText("Choose a category").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(runBlocking { db.transactionDao().getAll() }.isEmpty())
    }

    @Test fun `every clickable element has an accessible label`() {
        launchApp()
        val labelled = hasContentDescriptionAny() or hasTextAny() or hasAnyDescendantLabel()
        for (tab in listOf("Home", "Activity", "Accounts", "Budgets", "Insights")) {
            compose.onNode(dockTab(tab)).performClick()
            compose.waitForIdle()
            val unlabeled = compose.onAllNodes(hasClickAction() and !labelled, useUnmergedTree = false).fetchSemanticsNodes()
            assertTrue("Unlabelled clickable nodes on $tab: ${unlabeled.map { it.config }}", unlabeled.isEmpty())
        }
    }

    @Test fun `settings switches the add-expense app icon on and off`() {
        launchApp()
        openShortcutSettings()
        shown("\u201CAdd expense\u201D app icon")

        assertFalse(ShortcutSettings.isAppIconOn(context))
        compose.onNodeWithText("\u201CAdd expense\u201D app icon").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(ShortcutSettings.isAppIconOn(context))
        compose.onNodeWithText("\u201CAdd expense\u201D app icon").performClick()
        compose.waitForIdle()
        assertFalse(ShortcutSettings.isAppIconOn(context))
    }

    @Test fun `shortcut settings offer no volume-button shortcut`() {
        launchApp()
        openShortcutSettings()
        shown("\u201CAdd expense\u201D app icon")
        assertTrue(compose.onAllNodesWithText("volume", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun `voice entry reports a missing speech service instead of failing silently`() {
        // Simulates a device with no speech recognition service (e.g. some de-Googled phones).
        val recognizer = VoiceRecognizer(context, serviceAvailable = { false })
        recognizer.start()
        val state = recognizer.state.value
        assertTrue(state is VoiceState.Failed)
        assertTrue((state as VoiceState.Failed).message.contains("keypad"))
    }

    private fun hasContentDescriptionAny() = SemanticsMatcher("has content description") {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { d -> d.isNotBlank() } == true
    }

    private fun hasTextAny() = SemanticsMatcher("has text") {
        it.config.getOrNull(SemanticsProperties.Text)?.any { t -> t.isNotBlank() } == true
    }

    private fun hasAnyDescendantLabel() = SemanticsMatcher("has labelled descendant") { node ->
        fun walk(n: androidx.compose.ui.semantics.SemanticsNode): Boolean =
            n.config.getOrNull(SemanticsProperties.Text)?.isNotEmpty() == true ||
                n.config.getOrNull(SemanticsProperties.ContentDescription)?.isNotEmpty() == true ||
                n.children.any(::walk)
        walk(node)
    }

    @Test fun `reset needs two confirmations and the exact phrase, then starts fresh`() {
        runBlocking { io.github.sharveshar.mnyboxd.DebugTools.loadSampleData(container.repositories) }
        fun txCount() = runBlocking { db.transactionDao().getAll().size }
        val before = txCount()
        assertTrue(before > 0)
        launchApp()
        compose.onNodeWithContentDescription("Settings").performClick()
        shown("Reset MNYBOXD")

        // Step 1, cancelled: nothing happens.
        compose.onNodeWithText("Reset MNYBOXD").performClick()
        shown("Reset MNYBOXD?", scroll = false)
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(before, txCount())

        // Step 1, continued: the separate confirmation screen.
        compose.onNodeWithText("Reset MNYBOXD").performScrollTo().performClick()
        shown("Reset MNYBOXD?", scroll = false)
        compose.onNodeWithText("Continue").performClick()
        shown("This will permanently delete all your MNYBOXD data.")
        val delete = compose.onNodeWithText("Delete everything permanently")
        delete.assertIsNotEnabled()

        // Anything but the exact phrase keeps the button disabled and deletes nothing.
        val field = compose.onNode(hasSetTextAction())
        for (wrong in listOf("delete everything", "DELETE  EVERYTHING", "DELETE EVERYTHIN", "DELETE EVERYTHING ")) {
            field.performTextReplacement(wrong)
            compose.waitForIdle()
            delete.assertIsNotEnabled()
        }
        delete.performClick()
        compose.waitForIdle()
        assertEquals(before, txCount())

        // The exact phrase enables it; deleting returns to first run with only the defaults.
        field.performTextReplacement("DELETE EVERYTHING")
        compose.waitForIdle()
        delete.assertIsEnabled()
        delete.performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Get started").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, txCount())
        assertEquals(listOf("Cash"), runBlocking { db.accountDao().getAll() }.map { it.name })
        assertFalse(savedPreferences().onboardingDone)
    }

    @Test fun `an overall budget can be set per day and Home then shows today's`() {
        runBlocking {
            val cash = db.accountDao().getAll().single().id
            val food = db.categoryDao().getAll().first { it.key == "food" }.id
            container.repositories.transactions.save(
                io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft(TransactionType.EXPENSE, 120_00, cash, null, food, null, null, null, "Tea", System.currentTimeMillis()),
                "daily-budget-test", null,
            )
        }
        launchApp()
        compose.onNode(dockTab("Budgets")).performClick()
        shown("Overall budget")
        compose.onNodeWithText("Not set").performClick()
        shown("Budget for each", scroll = false)
        compose.onNodeWithText("Day").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Limit per day").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Limit per day").performTextInput("500")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("About ₹1", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Save").performClick()

        compose.waitUntil(5_000) { runBlocking { db.budgetDao().getOverall()?.period == io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod.DAILY } }
        assertEquals(500_00L, runBlocking { db.budgetDao().getOverall()?.amountPaise })
        shown("Daily budget")
        shown("left to spend today")
        shown("Every day")

        compose.onNode(dockTab("Home")).performClick()
        shown("Today's budget")
        shown("₹380 left of ₹500")
    }

    @Test fun `deleting a transaction offers undo, and undo brings it back`() {
        runBlocking {
            val cash = db.accountDao().getAll().single().id
            val food = db.categoryDao().getAll().first { it.key == "food" }.id
            container.repositories.transactions.save(
                io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft(TransactionType.EXPENSE, 250_00, cash, null, food, null, null, null, "Lunch", System.currentTimeMillis()),
                "undo-test", null,
            )
        }
        launchApp()
        compose.onNode(dockTab("Activity")).performClick()
        shown("Lunch")
        compose.onNodeWithText("Lunch").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Delete transaction").performClick()
        shown("Delete this transaction?", scroll = false)
        compose.onAllNodesWithText("Delete").onLast().performClick()
        compose.waitUntil(5_000) { runBlocking { db.transactionDao().getAll().isEmpty() } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(5_000) { runBlocking { db.transactionDao().getAll().size == 1 } }
        assertEquals(250_00L, runBlocking { db.transactionDao().getAll().single().amountPaise })
    }
}
