// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.MnyboxdApplication
import io.github.sharveshar.mnyboxd.QuickAddActivity
import io.github.sharveshar.mnyboxd.appContainer
import io.github.sharveshar.mnyboxd.data.db.DatabaseState
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.prefs.Feature
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.shortcut.SharedMessage
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import org.robolectric.shadows.ShadowLooper

/** From another app's share sheet to a saved transaction, through the real pop-up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = MnyboxdApplication::class)
class ShareMessageUiTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createEmptyComposeRule()
    private lateinit var db: MnyboxdDatabase
    private var scenario: ActivityScenario<QuickAddActivity>? = null
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp(): Unit = runBlocking {
        db = testDatabase()
        val container = context.appContainer
        // The real app is opening its encrypted database, which can't work here: let it give up first.
        withTimeout(10_000) { container.databaseManager.state.first { it !is DatabaseState.Opening } }
        container.databaseManager.useForTesting(db)
        container.preferences.clearAll()
        container.preferences.setOnboardingDone()
        check(container.repositories.accounts.create(AccountInput("Salary", "HDFC Bank", AccountType.SAVINGS, 1_000_00, null, null, 0, lastDigits = "1234")) is WriteResult.Ok)
    }

    @After fun tearDown() {
        runCatching { scenario?.moveToState(Lifecycle.State.DESTROYED) }
        context.appContainer.appScope.cancel()
        db.close()
    }

    private fun send(text: String) = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).setClass(context, QuickAddActivity::class.java)

    private fun await(text: String, substring: Boolean = false) = compose.waitUntil(10_000) {
        ShadowLooper.idleMainLooper()
        compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }

    private fun rows() = runBlocking { db.transactionDao().getAll() }

    // Everything a route could trip over: %, &, /, ?, #, +, quotes, a new line, ₹ and another script.
    private val awkward = "₹500 debited from HDFC Bank A/c XX1234 on 23-12-26\nto SWIGGY. 100% safe & \"fast\"? #1 +info a=b/c நன்றி"

    @Test fun `a shared message opens Quick Add filled in, and Save records it`() {
        scenario = ActivityScenario.launch(send(awkward))
        await("From your message")
        compose.onNodeWithText(awkward.replace('\n', ' ')).assertExists()
        // Tapping the strip shows it all, on its own lines.
        compose.onNodeWithText("From your message").performScrollTo().performClick()
        await(awkward)
        compose.onNodeWithText("Salary").assertExists()
        assertTrue("nothing is saved yet", rows().isEmpty())

        compose.onAllNodes(hasText("Add Expense") and hasClickAction()).onLast().performClick()
        compose.waitUntil(10_000) { ShadowLooper.idleMainLooper(); rows().isNotEmpty() }
        val t = rows().single()
        assertEquals(500_00L, t.amountPaise)
        assertEquals("Swiggy", t.description)
    }

    @Test fun `a second message replaces the first, and another launch doesn't`() {
        scenario = ActivityScenario.launch(send("Rs.500 debited from HDFC Bank A/c XX1234 to SWIGGY"))
        await("Rs.500 debited", substring = true)
        scenario!!.onActivity { it.startActivitySingleTop(send("Rs.80 debited from A/c XX9999 to RAPIDO")) }
        await("Rs.80 debited", substring = true)
        compose.waitUntil(10_000) { ShadowLooper.idleMainLooper(); compose.onAllNodesWithText("Rs.500 debited", substring = true).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("• Choose the account ending 9999. MNYBOXD will remember it.").assertExists()

        scenario!!.onActivity { it.startActivitySingleTop(QuickAddActivity.launchIntent(context)) }
        ShadowLooper.idleMainLooper()
        compose.waitForIdle()
        compose.onNodeWithText("Rs.80 debited", substring = true).assertExists()

        // Turned on its side: still the second one.
        scenario!!.recreate()
        await("Rs.80 debited", substring = true)
        compose.onNodeWithContentDescription("Close the message").performScrollTo().performClick()
        compose.waitUntil(10_000) { ShadowLooper.idleMainLooper(); compose.onAllNodesWithText("Rs.80 debited", substring = true).fetchSemanticsNodes().isEmpty() }
        assertTrue(rows().isEmpty())
    }

    @Test fun `the switch in Settings takes MNYBOXD out of the share sheet`() {
        fun waitUntilOffered(on: Boolean) = runBlocking { withTimeout(5_000) { while (SharedMessage.isOffered(context) != on) { ShadowLooper.idleMainLooper(); delay(10) } } }
        val prefs = context.appContainer.preferences
        waitUntilOffered(true)
        runBlocking(Dispatchers.IO) { prefs.setFeature(Feature.BANK_MESSAGES, false) }
        waitUntilOffered(false)
        runBlocking(Dispatchers.IO) { prefs.setFeature(Feature.BANK_MESSAGES, true) }
        waitUntilOffered(true)
    }

    /** What Android does for a singleTask activity that's already open. */
    private fun QuickAddActivity.startActivitySingleTop(intent: Intent) {
        val m = android.app.Activity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java).apply { isAccessible = true }
        m.invoke(this, intent)
    }
}
