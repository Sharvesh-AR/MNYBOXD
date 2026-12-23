// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.DebugTools
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.repo.GoalInput
import io.github.sharveshar.mnyboxd.data.repo.LoanInput
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.SubscriptionInput
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.entry.EntryScreen
import io.github.sharveshar.mnyboxd.ui.entry.EntryViewModel
import io.github.sharveshar.mnyboxd.ui.navigation.LocalAppContainer
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import io.github.sharveshar.mnyboxd.ui.theme.Palettes
import io.github.sharveshar.mnyboxd.widget.WidgetKind
import io.github.sharveshar.mnyboxd.widget.WidgetRenderer
import io.github.sharveshar.mnyboxd.widget.WidgetSnapshot
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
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
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes

/**
 * Renders the README's pictures from the real app with fictional sample data. Opt-in:
 *   MNYBOXD_SCREENSHOT_DIR=/tmp/shots ./gradlew testDebugUnitTest --tests '*ScreenshotTest*'
 *   python3 tools/readme_images.py /tmp/shots
 * The script rounds the corners, scales them down and makes the bill animation in docs/screenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
@OptIn(ExperimentalMaterial3Api::class)
class ScreenshotTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(5.minutes)
    @get:Rule(order = 1) val compose = createComposeRule()

    private var dark by mutableStateOf(true)

    /** Quick Add is a dialog window, which Robolectric can't capture, so its picture shows the same screen in the activity. */
    private var sheet by mutableStateOf(false)
    private var entry: EntryViewModel? = null

    private fun outputDir(): File {
        val dir = System.getenv("MNYBOXD_SCREENSHOT_DIR")
        assumeTrue("Set MNYBOXD_SCREENSHOT_DIR to capture screenshots", !dir.isNullOrBlank())
        return File(dir!!).apply { mkdirs() }
    }

    private fun sampleApp(): Pair<AppContainer, MnyboxdDatabase> {
        val db = testDatabase()
        val container = AppContainer(ApplicationProvider.getApplicationContext<Context>())
        container.databaseManager.useForTesting(db)
        runBlocking {
            container.preferences.setOnboardingDone()
            container.preferences.setBillsEnabled(true)
            DebugTools.loadSampleData(container.repositories)
            addGoalsBillsAndLoans(container.repositories)
        }
        return container to db
    }

    /** More fictional records, for the screens [DebugTools] leaves empty. */
    private suspend fun addGoalsBillsAndLoans(repos: Repositories) {
        val today = LocalDate.now()
        val categories = repos.categories.observeAll().first().associateBy { it.key }
        fun category(key: String) = categories.getValue(key).id
        fun ok(r: WriteResult) = (r as WriteResult.Ok).id
        val bank = repos.accounts.observeWithBalances().first().first { it.account.name == "SBI Salary" }.account.id

        // A big week before this one, so the weekly comparison isn't just "rent was due".
        val at = today.minusDays(7).atTime(16, 20).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val flight = TransactionDraft(TransactionType.EXPENSE, 24_600_00, bank, null, category("shopping"), PaymentChannel.NET_BANKING, null, null, "New laptop", at)
        check(repos.transactions.save(flight, "readme-laptop") is SaveResult.Saved)

        ok(repos.goals.create(GoalInput("New phone", 80_000_00, "", "phone", today.plusMonths(5)), 46_000_00))
        ok(repos.goals.create(GoalInput("Emergency fund", 1_00_000_00, "Six months of rent and bills", "protection"), 64_500_00))
        ok(repos.goals.create(GoalInput("Goa trip", 30_000_00, "", "beach", today.plusMonths(2)), 21_000_00))

        suspend fun subscription(name: String, paise: Long, every: BillingFrequency, inDays: Long, key: String) =
            ok(repos.subscriptions.create(SubscriptionInput(name, paise, every, today.plusDays(inDays), category(key), bank, remindDaysBefore = 1)))
        subscription("Netflix", 649_00, BillingFrequency.MONTHLY, 2, "entertainment")
        subscription("Phone plan", 859_00, BillingFrequency.QUARTERLY, 6, "bills")
        subscription("Home internet", 999_00, BillingFrequency.MONTHLY, 11, "bills")
        subscription("Spotify", 119_00, BillingFrequency.MONTHLY, 17, "entertainment")
        subscription("Cloud storage", 1_300_00, BillingFrequency.YEARLY, 74, "bills")

        val arjun = ok(repos.loans.create(LoanInput(LoanKind.LENT, "Arjun", 8_000_00, today.minusDays(24), today.plusDays(12), "Concert tickets")))
        ok(repos.loans.addRepayment(arjun, 3_000_00, today.minusDays(6), null))
        ok(repos.loans.create(LoanInput(LoanKind.LENT, "Meera", 2_500_00, today.minusDays(9), null, "Dinner and cab")))
        ok(repos.loans.create(LoanInput(LoanKind.BORROWED, "Dad", 15_000_00, today.minusDays(40), today.plusDays(50), "Laptop")))
    }

    private fun launch(container: AppContainer) = compose.setContent {
        // Robolectric can't run framework ripple animations to completion; disable them for clean captures.
        CompositionLocalProvider(LocalAppContainer provides container, LocalRippleConfiguration provides null) {
            MnyboxdTheme(dark = dark) {
                Box {
                    MnyboxdApp(container, emptyFlow())
                    if (sheet) EntryScreen(entry!!, startVoice = false, onClose = { sheet = false }, onAddAccount = {})
                }
            }
        }
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(2_000)
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
        compose.waitForIdle()
    }

    /** ₹180 on food: within every sample budget, so no warning joins the bill. */
    private fun typeExpense() {
        for (digit in "180") compose.onNodeWithContentDescription(digit.toString()).performClick()
        // The sheet's tile, not anything on the screen under it.
        compose.onAllNodesWithText("Food & Dining").onLast().performClick()
        settle()
    }

    @Test fun captureScreens() {
        val out = outputDir()
        val (container, db) = sampleApp()
        launch(container)
        fun shot(name: String) { settle(); compose.captureScreen().savePng(File(out, "$name.png")) }
        fun tap(text: String) { compose.onAllNodesWithText(text).onFirst().performScrollTo().performClick(); settle() }
        fun back() { compose.onNodeWithContentDescription("Back").performClick(); settle() }

        shot("home")
        entry = EntryViewModel(container.repositories, container.preferences, SavedStateHandle())
        sheet = true
        settle()
        typeExpense(); shot("quick-add")
        sheet = false
        settle()
        compose.onNode(tab("Activity")).performClick(); shot("activity")
        compose.onNode(tab("Accounts")).performClick(); shot("accounts")
        compose.onNode(tab("Insights")).performClick(); shot("insights")
        compose.onNode(tab("Budgets")).performClick(); shot("budgets")
        tap("Safe to spend"); shot("safe-to-spend"); back()
        // Clear of the dock, which floats over the bottom of the list.
        fun open(text: String) {
            compose.onAllNodesWithText(text).onFirst().performScrollTo()
            compose.onRoot().performTouchInput { swipeUp(startY = height * 0.6f, endY = height * 0.35f) }
            settle()
            compose.onAllNodesWithText(text).onFirst().performClick()
            settle()
        }
        open("Savings goals"); shot("goals"); back()
        open("Subscriptions"); shot("subscriptions"); back()
        open("Lent & borrowed"); shot("loans"); back()
        dark = false
        compose.onNode(tab("Home")).performClick(); shot("home-light")
        db.close()
    }

    /** The planning screens and the year, with the sample data. */
    @Test fun capturePlanScreens() {
        val out = outputDir()
        val (container, db) = sampleApp()
        launch(container)
        fun shot(name: String) { settle(); compose.captureScreen().savePng(File(out, "$name.png")) }
        fun back() { compose.onNodeWithContentDescription("Back").performClick(); settle() }
        fun open(label: String) {
            val row = hasContentDescription(label, substring = true) and androidx.compose.ui.test.hasClickAction() and !SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
            compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).onFirst().performScrollToNode(row)
            compose.onRoot().performTouchInput { swipeUp(startY = height * 0.6f, endY = height * 0.35f) }
            settle()
            compose.onNode(row).performClick()
            settle()
        }
        compose.onNode(tab("Budgets")).performClick(); settle()
        open("Can I afford this?")
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("3000")
        shot("afford"); back()
        open("Money forecast"); shot("forecast"); back()
        compose.onNode(tab("Insights")).performClick(); settle()
        open("Your ${LocalDate.now().year}")
        for (i in 1..5) { shot("year-$i"); if (i < 5) compose.onNodeWithText("Next").performClick() }
        back()
        val zone = java.time.ZoneId.systemDefault()
        val records = runBlocking { container.repositories.transactions.observeSpendRecords(io.github.sharveshar.mnyboxd.domain.insights.YearMath.range(LocalDate.now().year, zone)).first() }
        val story = io.github.sharveshar.mnyboxd.domain.insights.YearMath.story(records, LocalDate.now().year, LocalDate.now(), zone)!!
        for (amounts in listOf(true, false)) {
            File(out, "year-share-$amounts.png").outputStream().use {
                io.github.sharveshar.mnyboxd.ui.insights.YearShare.render(story, "Shopping", amounts).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        compose.onNode(tab("Home")).performClick(); shot("home-new")
        compose.onNodeWithContentDescription("Settings").performClick(); shot("settings-new")
        db.close()
    }

    /** One frame every 48 ms, from tapping Add Expense to the bill landing in Activity. */
    @Test fun captureBillFrames() {
        val out = File(outputDir(), "bill").apply { mkdirs() }
        val (container, db) = sampleApp()
        launch(container)
        settle()
        compose.onNodeWithContentDescription("Add expense").performClick()
        settle()
        typeExpense()
        compose.mainClock.autoAdvance = false
        var frame = 0
        fun frames(count: Int) = repeat(count) {
            compose.captureScreen().savePng(File(out, "%03d.png".format(frame++)))
            repeat(3) { compose.mainClock.advanceTimeBy(16); ShadowLooper.idleMainLooper() }
        }
        compose.onAllNodesWithText("Add Expense").onLast().performClick()
        frames(84)
        db.close()
    }

    /** The four widgets on a clear background, at a typical launcher size. */
    @Test fun captureWidgets() {
        val out = outputDir()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (container, db) = sampleApp()
        val data = runBlocking { WidgetSnapshot.load(container.repositories) }
        val density = context.resources.displayMetrics.density
        for (kind in WidgetKind.entries) {
            val size = WidgetRenderer.sizesFor(kind).maxBy { it.minWidth * 1_000 + it.minHeight }
            val view = WidgetRenderer.layout(context, kind, 3, size, data, Palettes.Mono).apply(context, FrameLayout(context))
            val w = (330 * density).toInt()
            val h = ((if (size.minHeight >= 140f) 230 else 160) * density).toInt()
            view.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
            view.layout(0, 0, w, h)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            bitmap.savePng(File(out, "widget-${kind.name.lowercase()}.png"))
        }
        db.close()
    }

    /** A tab in the bottom dock (icons only; the name is its description). */
    private fun tab(label: String) = hasContentDescription(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
}
