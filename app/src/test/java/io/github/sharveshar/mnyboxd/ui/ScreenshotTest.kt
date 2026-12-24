// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import androidx.activity.ComponentActivity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.swipeDown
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
import io.github.sharveshar.mnyboxd.data.repo.RecurringInput
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.SubscriptionInput
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.security.AppLock
import io.github.sharveshar.mnyboxd.ui.entry.EntryScreen
import io.github.sharveshar.mnyboxd.ui.entry.EntryViewModel
import io.github.sharveshar.mnyboxd.ui.lock.AppLockGate
import io.github.sharveshar.mnyboxd.ui.navigation.LocalAppContainer
import io.github.sharveshar.mnyboxd.ui.settings.CsvImportScreen
import io.github.sharveshar.mnyboxd.ui.settings.CsvImportViewModel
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
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    private var dark by mutableStateOf(true)

    /** Quick Add over the app with an [entry] of our own, so it can be filled in from a message or without typing. */
    private var sheet by mutableStateOf(false)
    private var entry: EntryViewModel? = null

    /** A screen drawn over the app: the lock, or one that first needs a file from outside MNYBOXD. */
    private var over by mutableStateOf<(@Composable () -> Unit)?>(null)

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

        // Room for that and the rent, so the pictures show a month that's going well.
        repos.budgets.setLimit(null, 95_000_00)
        repos.budgets.setLimit(category("shopping"), 40_000_00)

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
                    over?.invoke()
                }
            }
        }
    }

    /** Lets the database answer, which happens on other threads in real time, and every animation finish. */
    private fun settle() {
        repeat(8) {
            Thread.sleep(30)
            compose.mainClock.advanceTimeBy(300)
            ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        }
        compose.waitForIdle()
    }

    /** Scrolls the page until [text] is near the top, clear of the dock at the bottom. */
    private fun bringUp(text: String) {
        val list = compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).onFirst()
        list.performScrollToNode(androidx.compose.ui.test.hasText(text))
        settle()
        val by = compose.onAllNodesWithText(text).onFirst().fetchSemanticsNode().boundsInRoot.top - compose.onRoot().fetchSemanticsNode().size.height * 0.07f
        list.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, by) }
        settle()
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
        compose.onNode(tab("Insights")).performClick(); settle()
        bringUp("By category"); shot("insights")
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
        closeApp(db)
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
        val records = runBlocking { container.repositories.transactions.observeSpendRecords(io.github.sharveshar.mnyboxd.domain.insights.YearMath.range(LocalDate.now().year, zone, MonthStart.FIRST)).first() }
        val story = io.github.sharveshar.mnyboxd.domain.insights.YearMath.story(records, LocalDate.now().year, LocalDate.now(), zone, MonthStart.FIRST)!!
        for (amounts in listOf(true, false)) {
            File(out, "year-share-$amounts.png").outputStream().use {
                io.github.sharveshar.mnyboxd.ui.insights.YearShare.render(story, "Shopping", amounts).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        compose.onNode(tab("Home")).performClick(); shot("home-new")
        compose.onNodeWithContentDescription("Settings").performClick(); shot("settings-new")
        closeApp(db)
    }

    /** Top places: the card in Insights, the list and one place. */
    @Test fun capturePlaces() {
        val out = outputDir()
        val (container, db) = sampleApp()
        launch(container)
        fun shot(name: String) { settle(); compose.captureScreen().savePng(File(out, "$name.png")) }
        compose.onNode(tab("Insights")).performClick(); settle()
        compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).onFirst().performScrollToNode(hasContentDescription("Top places") or androidx.compose.ui.test.hasText("Top places"))
        compose.onRoot().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.4f, durationMillis = 1_000) }
        shot("places-card")
        compose.onNodeWithText("See ", substring = true).performClick(); shot("places")
        compose.onAllNodesWithText("Lunch").onFirst().performClick(); shot("place")
        closeApp(db)
    }

    /** Fix balance, Add again, note suggestions and an earlier month in the calendar. */
    @Test fun captureEveryday() {
        val out = outputDir()
        val (container, db) = sampleApp()
        launch(container)
        fun shot(name: String) { settle(); compose.captureScreen().savePng(File(out, "$name.png")) }
        compose.onNode(tab("Insights")).performClick(); settle()
        bringUp("Calendar")
        compose.onAllNodes(hasContentDescription("Previous month")).onLast().performClick(); shot("calendar-previous")
        compose.onNode(tab("Accounts")).performClick(); settle()
        compose.onAllNodes(hasContentDescription("HDFC Savings", substring = true)).onFirst().performClick(); shot("account")
        compose.onAllNodes(hasContentDescription("Lunch", substring = true)).onFirst().performClick(); shot("add-again")
        compose.onNodeWithContentDescription("Back").performClick(); settle()
        compose.onNodeWithContentDescription("Back").performClick(); settle()
        entry = EntryViewModel(container.repositories, container.preferences, SavedStateHandle())
        sheet = true
        settle()
        for (d in "120") entry!!.digit(d)
        compose.onAllNodesWithText("Details").onLast().performScrollTo().performClick(); settle()
        compose.onAllNodesWithText("Add a note").onLast().performScrollTo().performTextInput("m"); shot("note-suggestions")
        closeApp(db)
    }

    /** A bank's message in Quick Add, choosing many, the calendar, credit cards and a trip abroad. */
    @Test fun captureNewest() {
        val out = outputDir()
        val (container, db) = sampleApp()
        val repos = container.repositories
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        runBlocking {
            container.preferences.setCardsEnabled(true)
            container.preferences.setFeature(io.github.sharveshar.mnyboxd.data.prefs.Feature.CURRENCY, true)
            val accounts = repos.accounts.observeWithBalances().first().associateBy { it.account.name }
            val categories = repos.categories.observeAll().first().associateBy { it.key }
            repos.cards.setBillDays(accounts.getValue("ICICI Coral").account.id, today.minusDays(6).dayOfMonth.coerceAtMost(28), today.plusDays(9).dayOfMonth.coerceAtMost(28), true)
            repos.accounts.create(io.github.sharveshar.mnyboxd.data.repo.AccountInput("Axis Ace", "Axis Bank", io.github.sharveshar.mnyboxd.domain.model.AccountType.CREDIT_CARD, 11_240_00, null, 80_000_00, 6, statementDay = 12, dueDay = 28))
            val trip = (repos.trips.create(io.github.sharveshar.mnyboxd.data.repo.TripInput("Bangkok", "THB", today.minusDays(3), today.plusDays(2), 45_000_00)) as WriteResult.Ok).id
            val spent = listOf(
                Triple("Hotel", 5_200, "travel") to 3L, Triple("Street food", 380, "food") to 3L, Triple("Train to the city", 45, "transport") to 3L,
                Triple("Boat on the river", 600, "entertainment") to 2L, Triple("Night market", 1_250, "shopping") to 1L, Triple("Pad thai", 160, "food") to 1L,
            )
            for ((what, daysAgo) in spent) {
                val (note, baht, key) = what
                val at = today.minusDays(daysAgo).atTime(13, 10).atZone(zone).toInstant().toEpochMilli()
                val draft = TransactionDraft(TransactionType.EXPENSE, baht * 265L, accounts.getValue("SBI Salary").account.id, null, categories.getValue(key).id, null, null, null, note, at, trip, "THB", baht * 100L)
                check(repos.transactions.save(draft, "readme-trip-$note") is SaveResult.Saved)
            }
        }
        launch(container)
        fun shot(name: String) { settle(); compose.captureScreen().savePng(File(out, "$name.png")) }
        fun back() { compose.onNodeWithContentDescription("Back").performClick(); settle() }
        val clickable = androidx.compose.ui.test.hasClickAction()
        val list = androidx.compose.ui.test.hasScrollToNodeAction()
        fun open(label: String) {
            val row = hasContentDescription(label, substring = true) and clickable and !SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
            compose.onAllNodes(list).onFirst().performScrollToNode(row)
            compose.onRoot().performTouchInput { swipeUp(startY = height * 0.6f, endY = height * 0.35f) }
            settle()
            compose.onNode(row).performClick()
            settle()
        }
        try {
            settle()
            val message = "Sent Rs.480.00\nFrom HDFC Bank A/C *1234\nTo SWIGGY LIMITED\nOn ${today.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yy"))}\nRef 100000000001"
            entry = EntryViewModel(repos, container.preferences, SavedStateHandle(mapOf("message" to message)))
            sheet = true
            shot("bank-message")
            sheet = false
            settle()

            compose.onNode(tab("Activity")).performClick(); settle()
            val rows = hasContentDescription(", Expense, ", substring = true) and clickable
            compose.onAllNodes(rows)[0].performTouchInput { longClick() }; settle()
            for (i in listOf(1, 3, 4)) compose.onAllNodes(rows)[i].performClick()
            shot("select-many")
            compose.onNodeWithContentDescription("Stop selecting").performClick(); settle()

            compose.onNode(tab("Insights")).performClick(); settle()
            bringUp("Calendar")
            shot("calendar")

            compose.onNode(tab("Budgets")).performClick(); settle()
            open("Credit cards, ")
            compose.onRoot().performTouchInput { swipeDown(startY = height * 0.4f, endY = height * 0.8f) }
            shot("cards"); back()
            open("Trips, "); shot("trips")
            compose.onAllNodesWithText("Bangkok").onFirst().performClick(); shot("trip")
        } finally {
            runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                container.preferences.setCardsEnabled(false)
                container.preferences.setFeature(io.github.sharveshar.mnyboxd.data.prefs.Feature.CURRENCY, false)
            }
        }
        closeApp(db)
    }

    /** The spending calendar on every shade, with something due, in both themes. */
    @Test fun captureCalendar() {
        val out = outputDir()
        val month = java.time.YearMonth.of(2026, 12)
        val daily = (1..31).map { d -> if (d > 24 || d % 6 == 0) 0L else (d * 7 % 23 + 1) * 100_00L }
        val events = listOf(5, 9, 28).associate { month.atDay(it) to listOf(io.github.sharveshar.mnyboxd.ui.insights.CalendarEvent("Netflix renews", 649_00)) }
        compose.setContent {
            MnyboxdTheme(dark = dark) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                    io.github.sharveshar.mnyboxd.ui.insights.SpendingCalendarCard(month, MonthStart.FIRST, daily, month.atDay(24), events)
                }
            }
        }
        for (d in listOf(true, false)) { dark = d; settle(); compose.captureScreen().savePng(File(out, "calendar-$d.png")) }
    }

    /** Favourites in Quick Add and in Settings, the category guess, and Automatic backup. */
    @Test fun captureQuickScreens() {
        val out = outputDir()
        val (container, db) = sampleApp()
        val repos = container.repositories
        runBlocking {
            val food = repos.categories.observeAll().first().single { it.key == "food" }.id
            val account = repos.accounts.observeWithBalances().first().first { it.account.name == "SBI Salary" }.account.id
            for ((n, p) in listOf("Tea" to 15_00L, "Bus ticket" to 25_00L, "Milk" to 32_00L, "Office lunch" to 120_00L)) {
                repos.favourites.create(io.github.sharveshar.mnyboxd.data.repo.FavouriteInput(n, TransactionType.EXPENSE, p, account, food))
            }
        }
        launch(container)
        fun shot(name: String) { settle(); compose.captureScreen().savePng(File(out, "$name.png")) }
        fun row(text: String) {
            compose.onAllNodesWithText(text).onFirst().performScrollTo().performClick()
            settle()
        }
        entry = EntryViewModel(repos, container.preferences, SavedStateHandle())
        sheet = true
        settle()
        for (d in "249") entry!!.digit(d); entry!!.setNote("Swiggy"); shot("favourites-quick-add")
        sheet = false
        settle()
        compose.onNodeWithContentDescription("Settings").performClick(); settle()
        try {
            row("Automatic backup"); shot("auto-backup-off")
            runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                container.preferences.setBackupPassword("x"); container.preferences.setBackupFolder("content://none/tree/x", "MNYBOXD backups")
                container.preferences.setBackupDone(System.currentTimeMillis(), "f", emptyList(), saved = true)
            }
            shot("auto-backup-on")
            compose.onNodeWithContentDescription("Back").performClick(); settle()
            row("Favourites"); shot("favourites")
        } finally {
            runBlocking(kotlinx.coroutines.Dispatchers.IO) { container.preferences.clearAutoBackup() }
        }
        closeApp(db)
    }

    /** Categories and merging, what repeats, splitting, other dates and months, fixing a balance, a statement and the lock. */
    @Test fun captureTheRest() {
        val out = outputDir()
        val (container, db) = sampleApp()
        val repos = container.repositories
        val context = ApplicationProvider.getApplicationContext<Context>()
        val today = LocalDate.now()
        val accounts = runBlocking { repos.accounts.observeWithBalances().first().associate { it.account.name to it.account.id } }
        val hdfc = accounts.getValue("HDFC Savings")
        runBlocking {
            val categories = repos.categories.observeAll().first().associate { it.key to it.id }
            fun ok(r: WriteResult) = (r as WriteResult.Ok).id

            // A category that means the same as another, next to it.
            val snacks = ok(repos.categories.create("Snacks", CategoryKind.EXPENSE, "snacks", 1))
            val order = repos.categories.observeAll().first().filter { it.kind == CategoryKind.EXPENSE && !it.archived && it.id != snacks }.sortedBy { it.sortOrder }.map { it.id }
            repos.categories.reorder(CategoryKind.EXPENSE, order.take(1) + snacks + order.drop(1))
            for ((i, what) in listOf("Samosa", "Ice cream", "Biscuits", "Bhel puri", "Popcorn", "Juice").withIndex()) {
                val at = today.minusDays(3L * i + 1).atTime(17, 5).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                val draft = TransactionDraft(TransactionType.EXPENSE, (40 + 15L * i) * 100, hdfc, null, snacks, PaymentChannel.UPI, null, null, what, at)
                check(repos.transactions.save(draft, "readme-snack-$i") is SaveResult.Saved)
            }

            val next = today.plusMonths(1)
            suspend fun repeats(name: String, paise: Long, key: String, every: RepeatEvery, on: LocalDate, type: TransactionType = TransactionType.EXPENSE, asks: Boolean = false) =
                ok(repos.recurring.create(RecurringInput(type, paise, if (type == TransactionType.INCOME) accounts.getValue("SBI Salary") else hdfc, categoryId = categories.getValue(key), description = name, every = every, start = on, autoAdd = !asks)))
            repeats("Salary", 92_000_00, "salary", RepeatEvery.MONTHLY, next.withDayOfMonth(1), TransactionType.INCOME)
            repeats("Rent", 18_000_00, "rent", RepeatEvery.MONTHLY, next.withDayOfMonth(2))
            repeats("House help", 3_500_00, "bills", RepeatEvery.MONTHLY, next.withDayOfMonth(5))
            repeats("Gym", 1_500_00, "health", RepeatEvery.MONTHLY, next.withDayOfMonth(7), asks = true)
            repeats("Vegetables", 360_00, "groceries", RepeatEvery.WEEKLY, today.plusDays(3))
            repeats("Bike insurance", 2_400_00, "transport", RepeatEvery.YEARLY, today.plusDays(68))
        }
        launch(container)
        fun shot(name: String) { settle(); compose.captureScreen().savePng(File(out, "$name.png")) }
        fun back() { compose.onNodeWithContentDescription("Back").performClick(); settle() }
        val clickable = hasClickAction()
        val inPopup = hasAnyAncestor(isDialog())
        fun tap(what: SemanticsMatcher) { compose.onAllNodes(what and clickable).onFirst().performClick(); settle() }
        fun setting(name: String) { compose.onAllNodes(hasText(name) and clickable).onFirst().performScrollTo().performClick(); settle() }
        try {
            settle()
            tap(hasContentDescription("Hide balances")); shot("hidden"); tap(hasContentDescription("Show balances"))

            compose.onNode(tab("Insights")).performClick(); shot("recap")
            tap(hasText("Choose dates"))
            val spoken = java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM yyyy")
            for (day in listOf(maxOf(today.withDayOfMonth(1), today.minusDays(17)), maxOf(today.withDayOfMonth(1), today.minusDays(4)))) tap(hasContentDescription(day.format(spoken)) and inPopup)
            shot("dates"); tap(hasText("Cancel") and inPopup)

            compose.onNode(tab("Activity")).performClick(); settle()
            compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput("petrol"); shot("search")

            compose.onNode(tab("Accounts")).performClick(); settle()
            tap(hasContentDescription("HDFC Savings", substring = true))
            tap(hasText("Fix balance"))
            compose.onNode(hasSetTextAction() and inPopup).performTextInput("14200"); shot("fix-balance")
            tap(hasText("Cancel") and inPopup); back()

            compose.onNode(tab("Budgets")).performClick(); settle()
            val repeating = hasContentDescription("Repeating transactions, ", substring = true) and clickable
            compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(repeating)
            compose.onRoot().performTouchInput { swipeUp(startY = height * 0.6f, endY = height * 0.35f) }
            settle()
            tap(repeating); shot("repeating"); back()

            // As on a phone with a screen lock and a fingerprint, with notifications, App lock and Automatic backup switched on.
            org.robolectric.Shadows.shadowOf(compose.activity.application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            org.robolectric.Shadows.shadowOf(context.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true)
            org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowBiometricManager>(context.getSystemService(android.hardware.biometrics.BiometricManager::class.java)).setCanAuthenticate(true)
            runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                container.preferences.setAppLockPin(AppLock.hash("2580"))
                container.preferences.setBackupPassword("x"); container.preferences.setBackupFolder("content://none/tree/x", "MNYBOXD backups")
                container.preferences.setBackupDone(System.currentTimeMillis(), "f", emptyList(), saved = true)
            }
            compose.onNode(tab("Home")).performClick(); settle()
            tap(hasContentDescription("Settings"))
            val privacy = compose.onNodeWithText("Privacy").performScrollTo()
            val by = privacy.fetchSemanticsNode().boundsInRoot.top - compose.onRoot().fetchSemanticsNode().size.height * 0.08f
            compose.onAllNodes(hasScrollAction()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, by) }
            shot("privacy")
            setting("Month starts on")
            tap(hasContentDescription("The 25th") and inPopup); shot("month-start"); tap(hasText("Cancel") and inPopup)
            setting("Features"); shot("features"); back()
            setting("Themes"); shot("themes"); back()
            setting("Categories"); shot("categories")
            tap(hasText("Snacks"))
            compose.onNodeWithText("Merge into another category").performScrollTo().performClick(); settle()
            tap(hasText("Food & Dining") and inPopup); shot("merge")
            tap(hasText("Merge") and inPopup)

            entry = EntryViewModel(repos, container.preferences, SavedStateHandle())
            sheet = true
            settle()
            for (d in "2400") entry!!.digit(d)
            compose.onAllNodesWithText("Food & Dining").onLast().performClick(); settle()
            compose.onAllNodesWithText("Split").onLast().performClick(); settle()
            for (friend in listOf("Arjun", "Meera")) entry!!.addFriend(friend)
            shot("split"); tap(hasText("Done") and inPopup)
            sheet = false

            val statement = Uri.parse("content://statements/latest")
            val day = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yy")
            val lines = listOf(
                "Salary" to 92_000, "Rent" to -18_000, "UPI Fresh Mart" to -1_284, "Electricity board" to -1_640, "UPI Metro recharge" to -500,
                "UPI Corner bakery" to -215, "Card City pharmacy" to -742, "UPI Book shop" to -899, "Fuel station" to -2_100, "UPI Tea stall" to -40,
            ).mapIndexed { i, (what, rupees) -> "${today.minusDays(2L * i + 1).format(day)},$what,${if (rupees < 0) "${-rupees}.00" else ""},${if (rupees > 0) "$rupees.00" else ""}" }
            org.robolectric.Shadows.shadowOf(context.contentResolver).apply {
                registerInputStream(statement, (listOf("Date,Narration,Withdrawal Amt.,Deposit Amt.") + lines).joinToString("\n").byteInputStream())
                setCursor(statement, org.robolectric.fakes.RoboCursor().apply { setColumnNames(listOf(android.provider.OpenableColumns.DISPLAY_NAME)); setResults(arrayOf(arrayOf<Any>("Bank statement.csv"))) })
            }
            val csv = CsvImportViewModel(repos)
            // On the app's own surface, which sets the text's colour.
            over = { Surface(color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) { CsvImportScreen(csv, onBack = {}) } }
            settle()
            csv.setAccount(hdfc)
            csv.open(context, statement); shot("csv-import")

            container.lock.lockNow()
            over = { AppLockGate(container) {} }
            settle()
            for (d in "25") compose.onAllNodes(hasContentDescription("$d") and clickable).onLast().performClick()
            // In Mono Dark, "Enter your PIN" has no colour of its own yet and comes out black on black.
            dark = false; shot("app-lock"); dark = true
        } finally {
            runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                container.preferences.setAppLockPin(null); container.preferences.setHideBalances(false); container.preferences.clearAutoBackup()
            }
        }
        closeApp(db)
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
        closeApp(db)
    }

    /** The five widgets on a clear background, at a typical launcher size. */
    @Test fun captureWidgets() {
        val out = outputDir()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (container, db) = sampleApp()
        val data = runBlocking { WidgetSnapshot.load(container.repositories) }.copy(favourites = listOf("Tea" to 15_00L, "Bus ticket" to 25_00L, "Milk" to 32_00L, "Office lunch" to 120_00L).mapIndexed { i, (n, p) -> io.github.sharveshar.mnyboxd.widget.WidgetFavourite(i + 1L, n, p) })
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
        closeApp(db)
    }

    /** The screen goes first, so none of its view models is still reading the database when it closes. */
    private fun closeApp(db: MnyboxdDatabase) {
        runCatching { compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.DESTROYED) }
        db.close()
    }

    /** A tab in the bottom dock (icons only; the name is its description). */
    private fun tab(label: String) = hasContentDescription(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
}
