// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.common.Today
import io.github.sharveshar.mnyboxd.ui.navigation.LocalAppContainer
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/** Safe to spend in the running app: Home's line, the details screen, live updates and both themes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class SafeToSpendUiTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createComposeRule()

    private lateinit var db: MnyboxdDatabase
    private lateinit var container: AppContainer
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private var dark by mutableStateOf(true)
    private var bank = 0L
    private var cash = 0L
    private var food = 0L
    private var salary = 0L
    private var ref = 0

    @Before fun setUp() {
        Today.refresh()
        db = testDatabase()
        container = AppContainer(context)
        container.databaseManager.useForTesting(db)
        runBlocking {
            container.preferences.setOnboardingDone()
            bank = (container.repositories.accounts.create(AccountInput("HDFC", "", AccountType.SAVINGS, 2_00_000_00, null, null, 1)) as WriteResult.Ok).id
            cash = db.accountDao().getAll().first { it.type == AccountType.CASH }.id
            val cats = db.categoryDao().getAll()
            food = cats.first { it.key == "food" }.id
            salary = cats.first { it.key == "salary" }.id
        }
    }

    @After fun tearDown() {
        Today.refresh()
        db.close()
    }

    private fun launchApp() {
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides container) {
                MnyboxdTheme(dark = dark) { MnyboxdApp(container, emptyFlow()) }
            }
        }
        compose.waitForIdle()
    }

    private fun count(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size

    private fun waitFor(text: String) = compose.waitUntil(5_000) { count(text) > 0 }

    private fun shown(text: String, scroll: Boolean = true) {
        waitFor(text)
        val node = compose.onAllNodesWithText(text, substring = true).onLast()
        if (scroll) node.performScrollTo()
        node.assertIsDisplayed()
    }

    private fun heroSays(text: String) = compose.waitUntil(5_000) {
        compose.onAllNodesWithContentDescription("Safe to spend: $text", substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun dockTab(label: String) = hasContentDescription(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun save(type: TransactionType, paise: Long, category: Long?, to: Long? = null, editing: Long? = null): Long = runBlocking {
        val draft = TransactionDraft(type, paise, bank, to, category, null, null, null, "", System.currentTimeMillis())
        (container.repositories.transactions.save(draft, "safe-ui-${ref++}", editingId = editing) as SaveResult.Saved).id
    }

    /** Days from [on] to the end of its month, [on] included. */
    private fun daysLeft(on: LocalDate) = on.lengthOfMonth() - on.dayOfMonth + 1

    /** The whole-rupee daily figure the screen should show. */
    private fun daily(remainingPaise: Long, days: Int) = Money.format(remainingPaise / days / 100 * 100)

    private fun line(remainingPaise: Long, days: Int) =
        if (days == 1) "${daily(remainingPaise, days)} for today" else "${daily(remainingPaise, days)} a day for $days days"

    private fun daysText(n: Int) = if (n == 1) "1 day left" else "$n days left"

    @Test fun `without an overall budget there's no figure, only a way to set one`() {
        launchApp()
        // Home has no Safe to spend line: there's nothing to work it out from.
        shown("Set a budget")
        assertEquals(0, count("a day for"))

        compose.onNode(dockTab("Budgets")).performClick()
        shown("Needs an overall budget")
        compose.onNodeWithText("Needs an overall budget", substring = true).performClick()
        shown("Not enough budget information", scroll = false)
        shown("Your account balances aren't used", scroll = false)
        compose.onAllNodesWithText("Set a budget").onLast().performClick()
        shown("Needs an overall budget")
    }

    @Test fun `Home opens the details, which follow every change to expenses and budgets`() {
        val today = LocalDate.now()
        val days = daysLeft(today)
        runBlocking { container.repositories.budgets.setLimit(null, 30_000_00) }
        val lunch = save(TransactionType.EXPENSE, 3_000_00, food)
        // Neither of these is spending.
        save(TransactionType.INCOME, 50_000_00, salary)
        save(TransactionType.TRANSFER, 10_000_00, null, to = cash)

        launchApp()
        shown(line(27_000_00, days))
        compose.onNodeWithText("Safe to spend", substring = true).performClick()

        heroSays(line(27_000_00, days))
        shown(daysText(days), scroll = false)
        shown("₹3,000 of ₹30,000 spent", scroll = false)
        shown("Monthly budget")
        shown("− ₹3,000")
        shown("Remaining budget")
        shown("₹27,000")
        shown("Income and transfers between your accounts aren't spending")

        // An edit, a deletion and budget changes all show at once.
        save(TransactionType.EXPENSE, 6_000_00, food, editing = lunch)
        shown("− ₹6,000")
        heroSays(line(24_000_00, days))

        runBlocking { container.repositories.transactions.delete(lunch) }
        shown("− ₹0")
        heroSays(line(30_000_00, days))

        runBlocking { container.repositories.budgets.setLimit(null, 2_000_00) }
        heroSays(line(2_000_00, days))
        save(TransactionType.EXPENSE, 2_000_00, food)
        heroSays("Budget used up this month")
        save(TransactionType.EXPENSE, 500_00, food)
        heroSays("₹500 over budget this month")
        shown("You're ₹500 over the budget this month", scroll = false)
        shown("With nothing left, the safe amount is ₹0")

        // Nothing was written by Safe to spend itself.
        assertEquals(4, runBlocking { db.transactionDao().getAll() }.size)
    }

    @Test fun `a change of date on the phone moves the days left on`() {
        val today = LocalDate.now()
        // Any other day of this month: the same budget and spending, a different number of days.
        val other = if (today.dayOfMonth == 1) today.withDayOfMonth(2) else today.withDayOfMonth(1)
        runBlocking { container.repositories.budgets.setLimit(null, 30_000_00) }
        launchApp()
        shown("Safe to spend")
        compose.onNodeWithText("Safe to spend", substring = true).performClick()
        heroSays(line(30_000_00, daysLeft(today)))

        setToday(other)
        heroSays(line(30_000_00, daysLeft(other)))
        shown(daysText(daysLeft(other)), scroll = false)

        // The phone says the date changed: the screen goes back to the real date.
        context.sendBroadcast(Intent(Intent.ACTION_DATE_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()
        heroSays(line(30_000_00, daysLeft(today)))
        assertEquals(today, Today.date.value)
    }

    @Test fun `the details read in Mono Dark and Mono Light`() {
        val days = daysLeft(LocalDate.now())
        runBlocking { container.repositories.budgets.setLimit(null, 30_000_00) }
        save(TransactionType.EXPENSE, 12_000_00, food)
        launchApp()
        shown(line(18_000_00, days))
        val shots = System.getenv("MNYBOXD_SCREENSHOT_DIR")?.let(::File)?.also { it.mkdirs() }
        shots?.let { compose.captureScreen().savePng(File(it, "safe-to-spend-home.png")) }
        compose.onNodeWithText("Safe to spend", substring = true).performClick()
        heroSays(line(18_000_00, days))

        val darkShot = compose.captureScreen()
        shots?.let { darkShot.savePng(File(it, "safe-to-spend-dark.png")) }
        dark = false
        compose.waitForIdle()
        heroSays(line(18_000_00, days))
        shown("Remaining budget")
        val lightShot = compose.captureScreen()
        shots?.let { lightShot.savePng(File(it, "safe-to-spend-light.png")) }

        // The screen's background follows the theme: near black in Mono Dark, near white in Mono Light.
        fun brightness(c: Int) = (Color.red(c) + Color.green(c) + Color.blue(c)) / 3
        val x = 4
        val y = darkShot.height / 2
        assertTrue("dark background", brightness(darkShot.getPixel(x, y)) < 60)
        assertTrue("light background", brightness(lightShot.getPixel(x, y)) > 200)
    }

    /** Stands in for the phone's clock having moved to [date]. */
    @Suppress("UNCHECKED_CAST")
    private fun setToday(date: LocalDate) {
        val field = Today::class.java.getDeclaredField("_date").apply { isAccessible = true }
        (field.get(Today) as MutableStateFlow<LocalDate>).value = date
    }
}
