// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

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
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.LoanInput
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.navigation.LocalAppContainer
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/** Lent & borrowed in the running app: Budgets → the list, a record, repayments, and both themes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class LoansUiTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createComposeRule()

    private lateinit var db: MnyboxdDatabase
    private lateinit var container: AppContainer
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private var dark by mutableStateOf(true)
    private val today = LocalDate.now()
    private var hdfc = 0L

    @Before fun setUp() {
        db = testDatabase()
        container = AppContainer(context)
        container.databaseManager.useForTesting(db)
        runBlocking {
            container.preferences.setOnboardingDone()
            hdfc = (container.repositories.accounts.create(AccountInput("HDFC", "", AccountType.SAVINGS, 50_000_00, null, null, 1)) as WriteResult.Ok).id
        }
    }

    @After fun tearDown() = db.close()

    private val loans get() = container.repositories.loans

    private fun seed(kind: LoanKind, person: String, paise: Long, repaid: Long = 0, due: LocalDate? = null): Long = runBlocking {
        val date = today.minusDays(20)
        val id = (loans.create(LoanInput(kind, person, paise, date, due)) as WriteResult.Ok).id
        if (repaid > 0) loans.addRepayment(id, repaid, date.plusDays(1), null)
        id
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

    private fun says(description: String) = compose.waitUntil(5_000) {
        compose.onAllNodes(hasContentDescription(description, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun dockTab(label: String) = hasContentDescription(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun openLoans() {
        compose.onNode(dockTab("Budgets")).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Lent and borrowed,", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasContentDescription("Lent and borrowed,", substring = true)).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun balance(id: Long) = runBlocking { db.accountDao().observeWithBalances().first().first { it.account.id == id }.balancePaise }

    @Test fun `money lent from an account is repaid in parts and then settled`() {
        launchApp()
        openLoans()
        shown("Nothing lent or borrowed", scroll = false)
        compose.onNodeWithContentDescription("New record").performClick()
        shown("New record", scroll = false)
        compose.onNodeWithText("Lent to").performTextInput("Rahul")
        compose.onNodeWithText("Amount").performTextInput("10000")
        compose.onNodeWithText("HDFC").performScrollTo().performClick()
        shown("Booked as a transfer between HDFC")
        compose.onNodeWithText("Save record").performClick()
        compose.waitUntil(5_000) { runBlocking { db.loanDao().getAll() }.size == 1 }
        assertEquals(40_000_00L, balance(hdfc))

        says("Rahul owes you ₹10,000")
        shown("Paid from")
        // ₹2,000, then ₹3,000: ₹5,000 left.
        for (part in listOf("2000", "3000")) {
            compose.onNodeWithText("Add repayment").performClick()
            shown("Amount repaid", scroll = false)
            compose.onAllNodesWithText("Amount repaid").onLast().performTextReplacement(part)
            compose.onAllNodesWithText("Add").onLast().performClick()
            // The pop-up (titled "Add repayment" too) has closed.
            compose.waitUntil(5_000) { count("Amount repaid") == 0 }
        }
        says("Rahul owes you ₹5,000")
        shown("of ₹10,000 · ₹5,000 repaid", scroll = false)
        assertEquals(45_000_00L, balance(hdfc))

        // Too much is refused with the amount still owed.
        compose.onNodeWithText("Add repayment").performClick()
        compose.onAllNodesWithText("Amount repaid").onLast().performTextReplacement("6000")
        compose.onAllNodesWithText("Add").onLast().performClick()
        shown("Only ₹5,000 is still owed", scroll = false)
        compose.onNodeWithText("Cancel").performClick()
        compose.waitUntil(5_000) { count("Amount repaid") == 0 }

        compose.onNodeWithText("Settle in full").performClick()
        shown("Still owed", scroll = false)
        compose.onNodeWithText("Settle").performClick()
        says("Lent to Rahul, settled")
        assertEquals(50_000_00L, balance(hdfc))
        assertEquals(0, count("Add repayment"))
        // Nothing of it is income or spending.
        assertTrue(runBlocking { db.transactionDao().getAll() }.all { it.type == TransactionType.TRANSFER })
    }

    @Test fun `the list separates lent and borrowed, and can be searched and filtered`() {
        seed(LoanKind.LENT, "Rahul", 10_000_00, repaid = 5_000_00)
        seed(LoanKind.LENT, "Asha", 2_000_00, due = today.minusDays(2))
        seed(LoanKind.LENT, "Vikram", 1_000_00, repaid = 1_000_00)
        seed(LoanKind.BORROWED, "Priya", 3_000_00, due = today.plusDays(10))
        launchApp()
        compose.onNode(dockTab("Budgets")).performClick()
        shown("₹7,000 to receive · ₹3,000 to pay")
        openLoans()

        says("To receive ₹7,000, to pay ₹3,000")
        shown("To receive", scroll = false)
        shown("Asha", scroll = false)
        shown("Overdue since", scroll = false)
        shown("₹5,000 repaid", scroll = false)
        shown("Settled", scroll = false)
        assertEquals(0, count("Priya"))

        compose.onNodeWithText("Search by name").performTextInput("ash")
        compose.waitUntil(5_000) { count("Rahul") == 0 }
        shown("Asha", scroll = false)
        compose.onNodeWithContentDescription("Clear search").performClick()

        compose.onNodeWithText("Overdue").performClick()
        compose.waitUntil(5_000) { count("Rahul") == 0 && count("Vikram") == 0 }
        compose.onAllNodesWithText("Settled").onLast().performClick()
        compose.waitUntil(5_000) { count("Vikram") > 0 && count("Asha") == 0 }
        compose.onNodeWithText("All").performClick()

        compose.onNodeWithText("Money borrowed").performClick()
        shown("To pay", scroll = false)
        shown("Priya", scroll = false)
        compose.waitUntil(5_000) { count("Rahul") == 0 }
    }

    @Test fun `editing is checked against repayments, and deleting asks first and undoes the transfers`() {
        val id = runBlocking {
            val l = (loans.create(LoanInput(LoanKind.BORROWED, "Priya", 8_000_00, today.minusDays(5), null, "", hdfc)) as WriteResult.Ok).id
            loans.addRepayment(l, 3_000_00, today, hdfc)
            l
        }
        assertEquals(55_000_00L, balance(hdfc))
        launchApp()
        openLoans()
        compose.onNodeWithText("Money borrowed").performClick()
        compose.onNodeWithText("Priya").performClick()
        says("You owe Priya ₹5,000")

        compose.onNodeWithContentDescription("Edit record").performClick()
        shown("Edit money borrowed", scroll = false)
        shown("₹3,000 already repaid")
        compose.onNodeWithText("8000").performTextReplacement("2000")
        compose.onNodeWithText("Save changes").performClick()
        shown("₹3,000 has already been repaid")
        compose.onNodeWithText("2000").performTextReplacement("9000")
        compose.onNodeWithText("Save changes").performClick()
        says("You owe Priya ₹6,000")
        assertEquals(56_000_00L, balance(hdfc))

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performClick()
        shown("Delete this record?", scroll = false)
        compose.onNodeWithText("Keep").performClick()
        compose.waitForIdle()
        assertEquals(1, runBlocking { db.loanDao().getAll() }.size)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete record").performClick()
        compose.waitUntil(5_000) { runBlocking { db.loanDao().getAll() }.isEmpty() }
        shown("Nothing lent or borrowed", scroll = false)
        assertEquals(50_000_00L, balance(hdfc))
        assertTrue(runBlocking { db.transactionDao().getAll() }.isEmpty())
        assertTrue(runBlocking { loans.observe(id).first() } == null)
    }

    @Test fun `lent and borrowed reads in Mono Dark and Mono Light`() {
        val rahul = seed(LoanKind.LENT, "Rahul", 10_000_00, repaid = 5_000_00, due = today.plusDays(12))
        seed(LoanKind.LENT, "Asha", 2_000_00, due = today.minusDays(2))
        seed(LoanKind.LENT, "Vikram", 1_000_00, repaid = 1_000_00)
        seed(LoanKind.BORROWED, "Priya", 3_000_00)
        launchApp()
        openLoans()
        shown("To receive", scroll = false)

        val shots = System.getenv("MNYBOXD_SCREENSHOT_DIR")?.let(::File)?.also { it.mkdirs() }
        val darkShot = compose.captureScreen()
        shots?.let { darkShot.savePng(File(it, "loans-dark.png")) }
        dark = false
        compose.waitForIdle()
        shown("Asha", scroll = false)
        val lightShot = compose.captureScreen()
        shots?.let { lightShot.savePng(File(it, "loans-light.png")) }
        if (shots != null) {
            compose.onNodeWithText("Rahul").performClick()
            says("Rahul owes you")
            compose.captureScreen().savePng(File(shots, "loan-detail-light.png"))
            dark = true
            compose.waitForIdle()
            compose.captureScreen().savePng(File(shots, "loan-detail-dark.png"))
            compose.onNodeWithContentDescription("Edit record").performClick()
            shown("Edit money lent", scroll = false)
            compose.captureScreen().savePng(File(shots, "loan-edit-dark.png"))
        }
        assertTrue(rahul > 0)

        fun brightness(c: Int) = (Color.red(c) + Color.green(c) + Color.blue(c)) / 3
        val y = darkShot.height / 2
        assertTrue("dark background", brightness(darkShot.getPixel(4, y)) < 60)
        assertTrue("light background", brightness(lightShot.getPixel(4, y)) > 200)
    }
}
