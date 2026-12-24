// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.time.DateSpan
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.navigation.LocalAppContainer
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import io.github.sharveshar.mnyboxd.ui.transactions.DatePreset
import io.github.sharveshar.mnyboxd.ui.transactions.TransactionsScreen
import io.github.sharveshar.mnyboxd.ui.transactions.TransactionsUiState
import io.github.sharveshar.mnyboxd.ui.transactions.TransactionsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.time.Duration.Companion.minutes

/** Activity's own dates: which payments they let through, and picking them from the calendar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class DateSpanUiTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private val db = testDatabase()
    private val repos = Repositories(db)
    private val today: LocalDate = LocalDate.now()
    private val from = today.minusDays(9)
    private val to = today.minusDays(4)

    @After fun tearDown() {
        collectors.cancel()
        runCatching { compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED) }
        db.close()
    }

    /** One payment on each end of the dates, late and early, and one just outside each. */
    private fun seed() = runBlocking {
        val cash = (repos.accounts.create(AccountInput("Cash", "", AccountType.CASH, 10_000_00, null, null, 1)) as WriteResult.Ok).id
        val food = db.categoryDao().getAll().single { it.key == "food" }.id
        suspend fun add(note: String, day: LocalDate, hour: Int, minute: Int) {
            val at = day.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            assertTrue(repos.transactions.save(TransactionDraft(TransactionType.EXPENSE, 100_00, cash, categoryId = food, description = note, occurredAt = at), note) is SaveResult.Saved)
        }
        add("Too early", from.minusDays(1), 23, 59)
        add("First minute", from, 0, 0)
        add("Last minute", to, 23, 59)
        add("Too late", to.plusDays(1), 0, 0)
    }

    /** Keeps the state subscribed so its flow runs; the main looper has to keep turning for it. */
    private val collectors = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private fun TransactionsViewModel.await(until: (TransactionsUiState) -> Boolean): TransactionsUiState {
        collectors.launch { state.collect { } }
        compose.waitUntil(10_000) { ShadowLooper.idleMainLooper(); !state.value.loading && until(state.value) }
        return state.value
    }

    private fun notes(s: TransactionsUiState) = s.groups.flatMap { g -> g.rows.map { it.description } }.toSet()

    @Test fun `both end days are included and the days either side aren't`() {
        seed()
        val vm = TransactionsViewModel(repos, SavedStateHandle())
        assertEquals(4, vm.await { true }.totalCount)
        vm.setSpan(DateSpan(from, to))
        val s = vm.await { it.span != null }
        assertEquals(setOf("First minute", "Last minute"), notes(s))
        assertEquals(DatePreset.CUSTOM, s.datePreset)
        assertEquals(Formats.span(DateSpan(from, to), today, MonthStart.FIRST), s.dateLabel)
        assertTrue(s.hasFilters)
    }

    @Test fun `the dates are kept when the app is restored, and go when cleared or replaced`() {
        seed()
        val handle = SavedStateHandle()
        TransactionsViewModel(repos, handle).setSpan(DateSpan(from, to))
        val restored = TransactionsViewModel(repos, handle)
        assertEquals(DateSpan(from, to), restored.await { it.span != null }.span)

        restored.setPreset(DatePreset.THIS_YEAR)
        assertNull(restored.await { it.datePreset == DatePreset.THIS_YEAR }.span)

        restored.setSpan(DateSpan(from, to))
        restored.await { it.span != null }
        restored.clearFilters()
        val cleared = restored.await { it.span == null }
        assertFalse(cleared.hasFilters)
        assertEquals(4, cleared.totalCount)
    }

    private val spoken = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy")

    /** Taps [date] in the calendar, going back through the months to reach it. */
    private fun pick(date: LocalDate) {
        val day = hasContentDescription(date.format(spoken))
        while (compose.onAllNodes(day).fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithContentDescription("Previous month").performClick()
            compose.waitForIdle()
        }
        compose.onNode(day).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun appears(text: String) = compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `the first tap is the first day, the second the last, and Apply filters the list`() {
        seed()
        val vm = TransactionsViewModel(repos, SavedStateHandle())
        val container = AppContainer(ApplicationProvider.getApplicationContext()).apply { databaseManager.useForTesting(db) }
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides container) { MnyboxdTheme { TransactionsScreen(vm, PaddingValues(), onOpen = {}) } }
        }
        appears("Too late")
        compose.onNodeWithText("Date").performScrollTo().performClick()
        appears("Choose dates")
        compose.onNodeWithText("Choose dates").performClick()
        appears("Apply")
        pick(from)
        pick(to)
        val label = Formats.span(DateSpan(from, to), today, MonthStart.FIRST)
        compose.onNodeWithText("$label · 6 days").performScrollTo().assertIsDisplayed()
        // Cancelling leaves the list alone.
        compose.onNodeWithText("Cancel").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Apply")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Too late").assertIsDisplayed()

        compose.onNodeWithText("Date").performScrollTo().performClick()
        appears("Choose dates")
        compose.onNodeWithText("Choose dates").performClick()
        appears("Apply")
        // The other way round: the last day first.
        pick(to)
        pick(from)
        compose.onNodeWithText("Apply").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Too late")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("First minute").assertIsDisplayed()
        compose.onNodeWithText("Last minute").assertIsDisplayed()
        compose.onNodeWithText(label).assertIsDisplayed()
    }
}
