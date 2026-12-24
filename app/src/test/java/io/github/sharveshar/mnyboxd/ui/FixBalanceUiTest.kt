// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import androidx.activity.ComponentActivity
import io.github.sharveshar.mnyboxd.ui.navigation.LocalAppContainer
import io.github.sharveshar.mnyboxd.AppContainer
import androidx.test.core.app.ApplicationProvider
import androidx.compose.runtime.CompositionLocalProvider
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.ui.accounts.AccountDetailScreen
import io.github.sharveshar.mnyboxd.ui.accounts.AccountsViewModel
import io.github.sharveshar.mnyboxd.ui.insights.SpendingCalendarCard
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import io.github.sharveshar.mnyboxd.ui.transactions.TransactionsViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth
import kotlin.time.Duration.Companion.minutes

/** Fixing a balance from an account's page, and moving the calendar between months. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class FixBalanceUiTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private val db = testDatabase()
    private val repos = Repositories(db)

    @After fun tearDown() {
        runCatching { compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED) }
        db.close()
    }

    private fun open(type: AccountType, opening: Long): Long {
        val id = runBlocking { (repos.accounts.create(AccountInput("Mine", "", type, opening, null, null, 1)) as WriteResult.Ok).id }
        val accounts = AccountsViewModel(repos)
        val txs = TransactionsViewModel(repos, SavedStateHandle(), fixedAccountId = id)
        val container = AppContainer(ApplicationProvider.getApplicationContext<Context>()).apply { databaseManager.useForTesting(db) }
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides container) { MnyboxdTheme { AccountDetailScreen(id, accounts, txs, {}, {}, {}, {}) } }
        }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Fix balance")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Fix balance").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        return id
    }
    private fun confirm() = compose.onAllNodes(hasText("Fix balance") and hasClickAction()).let { all -> all[all.fetchSemanticsNodes().lastIndex] }

    @Test fun `typing the real balance records the difference`() {
        val id = open(AccountType.SAVINGS, 8_400_00)
        compose.onNodeWithText("MNYBOXD says ₹8,400. What does your bank really have?").assertIsDisplayed()
        confirm().assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("7950")
        compose.onNodeWithText("Count it as spending").assertIsDisplayed()
        compose.onNodeWithText("₹450 is added today", substring = true).assertIsDisplayed()
        confirm().performClick()
        compose.waitUntil(10_000) { runBlocking { db.accountDao().balanceOf(id) } == 7_950_00L }
        assertEquals(450_00L, runBlocking { db.transactionDao().getAll() }.single().amountPaise)
    }

    @Test fun `owing less on a card never becomes income`() {
        val id = open(AccountType.CREDIT_CARD, 1_000_00)
        compose.onNode(hasSetTextAction()).performTextInput("400")
        compose.onNodeWithText("add that as a transfer instead", substring = true).assertIsDisplayed()
        confirm().performClick()
        compose.waitUntil(10_000) { runBlocking { db.accountDao().balanceOf(id) } == -400_00L }
        assertEquals(0, runBlocking { db.transactionDao().getAll() }.size)
    }

    @Test fun `the calendar's arrows move a month at a time, and stop at this one`() {
        val month = mutableStateOf(YearMonth.of(2026, 12))
        compose.setContent {
            MnyboxdTheme {
                SpendingCalendarCard(
                    month.value, MonthStart.FIRST, List(month.value.lengthOfMonth()) { 0L }, LocalDate.of(2026, 12, 24), emptyMap(),
                    onPrevious = { month.value = month.value.minusMonths(1) }, onNext = { month.value = month.value.plusMonths(1) },
                )
            }
        }
        compose.onNodeWithContentDescription("Next month").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Previous month").performClick()
        compose.onNodeWithText("Nov 2026").assertIsDisplayed()
        compose.onNodeWithContentDescription("30 November, no spending").assertIsDisplayed()
        compose.onNodeWithContentDescription("Next month").performClick()
        compose.onNodeWithText("Dec 2026").assertIsDisplayed()
    }
}
