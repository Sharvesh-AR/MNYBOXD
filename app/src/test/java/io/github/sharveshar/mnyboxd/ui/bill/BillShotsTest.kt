// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.bill

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.DebugTools
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.ui.MnyboxdApp
import io.github.sharveshar.mnyboxd.ui.captureScreen
import io.github.sharveshar.mnyboxd.ui.navigation.LocalAppContainer
import io.github.sharveshar.mnyboxd.ui.savePng
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import io.github.sharveshar.mnyboxd.ui.theme.Palettes
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import kotlin.time.Duration.Companion.minutes

/** The bill from save to Activity, frame by frame. Opt-in: MNYBOXD_REVIEW_DIR, as in ReviewShotsTest. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class BillShotsTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(3.minutes)
    @get:Rule(order = 1) val compose = createComposeRule()

    private fun capture(prefix: String, start: io.github.sharveshar.mnyboxd.ui.theme.MnyboxdPalette, steps: List<Long>) {
        val dir = System.getenv("MNYBOXD_REVIEW_DIR")
        assumeTrue("Set MNYBOXD_REVIEW_DIR to capture review shots", !dir.isNullOrBlank())
        val out = File(dir!!).apply { mkdirs() }
        val container = AppContainer(ApplicationProvider.getApplicationContext<Context>())
        val db = testDatabase()
        container.databaseManager.useForTesting(db)
        runBlocking {
            container.preferences.setOnboardingDone()
            container.preferences.setBillsEnabled(true)
            DebugTools.loadSampleData(container.repositories)
        }
        var palette by mutableStateOf(start)
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides container) { MnyboxdTheme(palette) { MnyboxdApp(container, emptyFlow()) } }
        }
        fun settle() { compose.mainClock.advanceTimeBy(1_500); ShadowLooper.idleMainLooper(); compose.waitForIdle() }
        settle()
        compose.onNodeWithContentDescription("Add expense").performClick(); settle()
        for (d in "450") compose.onNodeWithContentDescription(d.toString()).performClick()
        compose.onAllNodesWithText("Food & Dining").onLast().performClick()
        settle()
        compose.mainClock.autoAdvance = false
        compose.onAllNodesWithText("Add Expense").onLast().performClick()
        var waited = 0
        while (compose.onAllNodes(hasContentDescription("Expense Added!", substring = true)).fetchSemanticsNodes().isEmpty() && waited < 3_000) {
            compose.mainClock.advanceTimeBy(16); ShadowLooper.idleMainLooper(); waited += 16
        }
        var at = 0L
        for (step in steps) {
            while (at < step) { compose.mainClock.advanceTimeBy(16); ShadowLooper.idleMainLooper(); at += 16 }
            compose.captureScreen().savePng(File(out, "$prefix-%04d.png".format(step)))
        }
        db.close()
    }

    @Test fun captureDark() = capture("bill-dark", Palettes.Mono, listOf(160L, 208L, 240L, 400L, 600L, 800L, 1_000L, 3_840L, 3_936L, 4_000L, 4_064L, 4_128L, 4_192L, 4_240L, 4_288L, 4_352L))

    @Test fun captureLight() = capture("bill-light", Palettes.Light, listOf(480L, 1_400L))

    /** Where a bill lives afterwards (a transaction's page), and the switch for printing them. */
    @Test fun captureSavedBillAndSetting() {
        val dir = System.getenv("MNYBOXD_REVIEW_DIR")
        assumeTrue("Set MNYBOXD_REVIEW_DIR to capture review shots", !dir.isNullOrBlank())
        val out = File(dir!!).apply { mkdirs() }
        val container = AppContainer(ApplicationProvider.getApplicationContext<Context>())
        val db = testDatabase()
        container.databaseManager.useForTesting(db)
        runBlocking {
            container.preferences.setOnboardingDone()
            DebugTools.loadSampleData(container.repositories)
        }
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides container) { MnyboxdTheme(Palettes.Mono) { MnyboxdApp(container, emptyFlow()) } }
        }
        fun shot(name: String) {
            compose.mainClock.advanceTimeBy(1_500); ShadowLooper.idleMainLooper(); compose.waitForIdle()
            compose.captureScreen().savePng(File(out, "$name.png"))
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Settings").performClick(); shot("bill-setting")
        compose.onNodeWithContentDescription("Back").performClick(); compose.waitForIdle()
        compose.onNode(hasContentDescription("Activity")).performClick(); shot("bill-activity")
        compose.onAllNodesWithText("Petrol").onLast().performClick(); compose.waitForIdle()
        compose.onNodeWithContentDescription("View bill").performClick(); shot("bill-saved")
        db.close()
    }

    /** Landscape leaves little height: the bill must shrink and Add more must stay on screen. */
    @Config(sdk = [35], qualifiers = "w852dp-h393dp-land-xhdpi")
    @Test fun captureLandscape() {
        val dir = System.getenv("MNYBOXD_REVIEW_DIR")
        assumeTrue("Set MNYBOXD_REVIEW_DIR to capture review shots", !dir.isNullOrBlank())
        val long = Bill(
            7, io.github.sharveshar.mnyboxd.domain.model.TransactionType.EXPENSE, 1, "Expense bill", "5 Dec 2026", "1:24 PM",
            listOf(
                BillLine("Category", "Food & Dining"), BillLine("Paid with", "HDFC Millennia Credit Card ending 4242"), BillLine("Method", "Credit card"),
                BillLine("App", "Google Pay"), BillLine("Note", "Dinner with the whole team after the release, plus dessert and the taxi home"),
            ),
            "Total", "₹99,99,99,999.99",
        )
        val printer = BillPrinter()
        printer.print(long, "spoken", null)
        compose.mainClock.autoAdvance = false
        compose.setContent { MnyboxdTheme(Palettes.Mono) { BillPrinterHost(printer, onAddMore = {}) } }
        compose.mainClock.advanceTimeBy(1_500)
        compose.captureScreen().savePng(File(File(dir!!).apply { mkdirs() }, "bill-land.png"))
    }
}
