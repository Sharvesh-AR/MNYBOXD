// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.Color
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
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.SubscriptionInput
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.model.SubscriptionStatus
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.components.spokenAmount
import io.github.sharveshar.mnyboxd.ui.navigation.LocalAppContainer
import io.github.sharveshar.mnyboxd.ui.subscriptions.SubscriptionWords
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

/** Subscriptions in the running app: Budgets → Subscriptions, paying through Quick Add, and both themes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class SubscriptionsUiTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createComposeRule()

    private lateinit var db: MnyboxdDatabase
    private lateinit var container: AppContainer
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private var dark by mutableStateOf(true)
    private val today = LocalDate.now()
    private var bank = 0L
    private var entertainment = 0L

    @Before fun setUp() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = testDatabase()
        container = AppContainer(context)
        container.databaseManager.useForTesting(db)
        runBlocking {
            container.preferences.setOnboardingDone()
            bank = (container.repositories.accounts.create(AccountInput("HDFC", "", AccountType.SAVINGS, 50_000_00, null, null, 1)) as WriteResult.Ok).id
            entertainment = db.categoryDao().getAll().first { it.key == "entertainment" }.id
        }
    }

    @After fun tearDown() = db.close()

    private val subs get() = container.repositories.subscriptions

    private fun seed(name: String, paise: Long, frequency: BillingFrequency = BillingFrequency.MONTHLY, due: LocalDate = today): Long = runBlocking {
        (subs.create(SubscriptionInput(name, paise, frequency, due, entertainment, bank)) as WriteResult.Ok).id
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

    private fun shown(text: String, scroll: Boolean = true) {
        compose.waitUntil(5_000) { count(text) > 0 }
        val node = compose.onAllNodesWithText(text, substring = true).onLast()
        if (scroll) node.performScrollTo()
        node.assertIsDisplayed()
    }

    private fun dockTab(label: String) = hasContentDescription(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun openSubscriptions() {
        compose.onNode(dockTab("Budgets")).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Subscriptions,", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasContentDescription("Subscriptions,", substring = true)).performScrollTo().performClick()
        compose.waitForIdle()
    }

    /** Quick Add is open and has loaded the payment (its form fills in from the database). */
    private fun awaitQuickAddFilled(paise: Long) = compose.waitUntil(5_000) {
        compose.onAllNodes(hasContentDescription("Amount ${spokenAmount(paise)}")).fetchSemanticsNodes().isNotEmpty() && count("Add Expense") > 0
    }

    private fun transactions() = runBlocking { db.transactionDao().getAll() }
    private fun payments(id: Long) = runBlocking { subs.observePayments(id).first() }

    @Test fun `a subscription is added from Budgets, and the totals normalise every frequency`() {
        seed("Spotify", 119_00)
        launchApp()
        compose.onNode(dockTab("Budgets")).performClick()
        shown("1 active · ₹119 a month")
        openSubscriptions()
        shown("Spotify")

        compose.onNodeWithContentDescription("New subscription").performClick()
        shown("New subscription", scroll = false)
        compose.onNodeWithText("Name").performTextInput("Amazon Prime")
        compose.onNodeWithText("Amount").performTextInput("1499")
        compose.onNodeWithText("Yearly").performClick()
        compose.onNodeWithText("1 day before").performScrollTo().performClick()
        shown("A notification at 9 AM, once for each payment")
        compose.onAllNodesWithText("Add subscription").onLast().performClick()
        compose.waitUntil(5_000) { runBlocking { subs.getAll() }.size == 2 }
        val prime = runBlocking { subs.getAll() }.first { it.name == "Amazon Prime" }
        assertEquals(1_499_00, prime.amountPaise)
        assertEquals(BillingFrequency.YEARLY, prime.frequency)
        assertEquals(today.toString(), prime.nextDue)
        assertEquals(1, prime.remindDaysBefore)
        assertEquals("bills", runBlocking { db.categoryDao().getById(prime.categoryId!!) }!!.key)

        // Its page: the yearly price spread over a month.
        shown("Amazon Prime")
        shown("Due today")
        shown("Per month")
        shown("₹124.92")
        shown("1 day before, 9 AM")

        // The list adds them by what each costs in a year: ₹119 × 12 + ₹1,499 = ₹2,927, or ₹243.92 a month.
        compose.onNodeWithContentDescription("Back").performClick()
        shown(Money.format(2_927_00))
        shown(Money.format(243_92))
        shown("2 subscriptions active")
        assertTrue("nothing spent by adding subscriptions", transactions().isEmpty())
    }

    @Test fun `marking paid opens Quick Add filled in, and each payment's expense is recorded once`() {
        val id = seed("Netflix", 649_00)
        launchApp()
        openSubscriptions()
        compose.onNodeWithText("Netflix").performClick()
        shown("Due today", scroll = false)

        // Paid, and added as an expense through the usual Quick Add.
        compose.onNodeWithText("Mark as paid").performClick()
        shown("Amount paid", scroll = false)
        compose.onAllNodesWithText("Mark as paid").onLast().performClick()
        awaitQuickAddFilled(649_00)
        assertTrue("Quick Add waits for the user", transactions().isEmpty())
        compose.onAllNodesWithText("Add Expense").onLast().performClick()
        compose.waitUntil(5_000) { transactions().size == 1 }
        val t = transactions().single()
        assertEquals(TransactionType.EXPENSE, t.type)
        assertEquals(649_00, t.amountPaise)
        assertEquals(entertainment, t.categoryId)
        assertEquals(bank, t.accountId)
        assertEquals("Netflix", t.description)
        compose.waitUntil(5_000) { payments(id).singleOrNull()?.expenseId == t.id }
        shown("Expense recorded")
        assertEquals(0, count("Record expense"))
        // The next payment is a month on.
        shown(SubscriptionWords.date(today.plusMonths(1), today), scroll = false)

        // The bill for it lies over the page until it leaves for Activity.
        compose.waitUntil(8_000) { compose.onAllNodesWithText("Add more").fetchSemanticsNodes().isEmpty() }

        // Paid without adding the expense: it can be recorded later from the history.
        compose.onNodeWithText("Mark as paid").performClick()
        shown("Add it to my expenses", scroll = false)
        compose.onNodeWithText("Add it to my expenses").performClick()
        compose.onAllNodesWithText("Mark as paid").onLast().performClick()
        compose.waitUntil(5_000) { payments(id).size == 2 }
        shown("Record expense")
        assertEquals(1, transactions().size)
        compose.onNodeWithText("Record expense").performClick()
        awaitQuickAddFilled(649_00)
        compose.onAllNodesWithText("Add Expense").onLast().performClick()
        compose.waitUntil(5_000) { transactions().size == 2 }
        compose.waitUntil(5_000) { count("Record expense") == 0 }
        assertTrue(payments(id).all { it.expenseId != null })
    }

    @Test fun `pausing, cancelling and deleting ask first and leave transactions alone`() {
        val id = seed("Hotstar", 299_00)
        runBlocking { subs.markPaid(id, today, 299_00) }
        launchApp()
        openSubscriptions()
        compose.onNodeWithText("Hotstar").performClick()
        shown("Mark as paid", scroll = false)

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Pause").performClick()
        compose.waitUntil(5_000) { runBlocking { subs.getAll() }.single().status == SubscriptionStatus.PAUSED }
        shown("Paused: nothing is due")
        assertEquals(0, count("Mark as paid"))

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Mark as cancelled").performClick()
        compose.waitUntil(5_000) { runBlocking { subs.getAll() }.single().status == SubscriptionStatus.CANCELLED }
        shown("Cancelled: nothing is due")

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Make active again").performClick()
        compose.waitUntil(5_000) { runBlocking { subs.getAll() }.single().status == SubscriptionStatus.ACTIVE }
        shown("Mark as paid", scroll = false)

        // Delete asks first.
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performClick()
        shown("Delete Hotstar?", scroll = false)
        shown("Expenses you recorded stay in Transactions", scroll = false)
        compose.onNodeWithText("Keep").performClick()
        compose.waitForIdle()
        assertEquals(1, runBlocking { subs.getAll() }.size)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete subscription").performClick()
        compose.waitUntil(5_000) { runBlocking { subs.getAll() }.isEmpty() }
        shown("No subscriptions yet")
        assertNull(runBlocking { subs.observe(id).first() })
        assertTrue(runBlocking { db.subscriptionDao().getAllPayments() }.isEmpty())
    }

    @Test fun `subscriptions read in Mono Dark and Mono Light`() {
        seed("Netflix", 649_00, due = today.plusDays(2))
        seed("Airtel Fiber", 999_00, due = today.plusDays(12))
        seed("Amazon Prime", 1_499_00, BillingFrequency.YEARLY, due = today.plusMonths(4))
        seed("Jio", 349_00, due = today.minusDays(1))
        launchApp()
        openSubscriptions()
        shown("Next 30 days", scroll = false)
        shown("Overdue by 1 day", scroll = false)

        val shots = System.getenv("MNYBOXD_SCREENSHOT_DIR")?.let(::File)?.also { it.mkdirs() }
        val darkShot = compose.captureScreen()
        shots?.let { darkShot.savePng(File(it, "subscriptions-dark.png")) }
        dark = false
        compose.waitForIdle()
        shown("Later", scroll = false)
        val lightShot = compose.captureScreen()
        shots?.let { lightShot.savePng(File(it, "subscriptions-light.png")) }
        if (shots != null) {
            compose.onNodeWithText("Netflix").performClick()
            shown("Mark as paid", scroll = false)
            compose.captureScreen().savePng(File(shots, "subscription-detail-light.png"))
            dark = true
            compose.waitForIdle()
            compose.captureScreen().savePng(File(shots, "subscription-detail-dark.png"))
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNodeWithContentDescription("New subscription").performClick()
            shown("New subscription", scroll = false)
            compose.captureScreen().savePng(File(shots, "subscription-edit-dark.png"))
            compose.onNodeWithContentDescription("Close without saving").performClick()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.waitForIdle()
            compose.onNode(hasContentDescription("Subscriptions,", substring = true)).performScrollTo()
            compose.captureScreen().savePng(File(shots, "subscriptions-budgets-dark.png"))
        }

        fun brightness(c: Int) = (Color.red(c) + Color.green(c) + Color.blue(c)) / 3
        val x = 4
        val y = darkShot.height / 2
        assertTrue("dark background", brightness(darkShot.getPixel(x, y)) < 60)
        assertTrue("light background", brightness(lightShot.getPixel(x, y)) > 200)
    }
}
