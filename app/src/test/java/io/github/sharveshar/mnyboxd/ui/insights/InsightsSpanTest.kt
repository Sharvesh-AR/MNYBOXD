// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.insights

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.time.DateSpan
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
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
import java.time.YearMonth
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes

/** Insights for any days: what they add up to, and what a month shows that they don't. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class InsightsSpanTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private val db = testDatabase()
    private val repos = Repositories(db)
    private val today: LocalDate = LocalDate.now()
    private val span = DateSpan(today.minusDays(9), today.minusDays(4))
    private val collectors = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After fun tearDown() {
        collectors.cancel()
        // One left running would take the next test's recap request.
        viewModels.forEach { it.viewModelScope.cancel() }
        InsightsRequest.month.value = null
        runCatching { compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED) }
        db.close()
    }

    private fun seed() = runBlocking {
        val bank = (repos.accounts.create(AccountInput("SBI", "", AccountType.SAVINGS, 50_000_00, null, null, 1)) as WriteResult.Ok).id
        val categories = db.categoryDao().getAll().associate { it.key to it.id }
        suspend fun add(type: TransactionType, rupees: Long, category: String?, day: LocalDate, hour: Int, minute: Int, note: String, channel: PaymentChannel? = PaymentChannel.NET_BANKING, refundOf: Long? = null): Long {
            val at = day.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val draft = TransactionDraft(type, rupees * 100, bank, categoryId = category?.let(categories::getValue), channel = channel, description = note, occurredAt = at, refundOfId = refundOf)
            return (repos.transactions.save(draft, "$note $day") as SaveResult.Saved).id
        }
        val dinner = add(TransactionType.EXPENSE, 500, "food", span.from, 0, 0, "Swiggy")
        add(TransactionType.REFUND, 200, "food", span.to, 10, 0, "cold", refundOf = dinner)
        add(TransactionType.EXPENSE, 400, "shopping", span.to, 23, 59, "Shoes", channel = null)
        add(TransactionType.INCOME, 9_000, null, span.from.plusDays(1), 9, 0, "Freelance", channel = null)
        add(TransactionType.EXPENSE, 5_000, "food", span.from.minusDays(1), 23, 59, "Swiggy")
        add(TransactionType.EXPENSE, 7_000, "shopping", span.to.plusDays(1), 0, 0, "Shoes")
    }

    private fun await(until: () -> Boolean) = compose.waitUntil(10_000) { ShadowLooper.idleMainLooper(); until() }

    private val viewModels = mutableListOf<InsightsViewModel>()

    private fun viewModel(handle: SavedStateHandle = SavedStateHandle()) = InsightsViewModel(repos, handle).also { vm ->
        viewModels += vm
        collectors.launch { vm.span.collect { } }
        collectors.launch { vm.spanPlaces.collect { } }
        collectors.launch { vm.state.collect { } }
    }

    @Test fun `only the days picked count, with refunds taken off`() {
        seed()
        val vm = viewModel()
        vm.setSpan(span)
        await { vm.span.value?.hasData == true && vm.spanPlaces.value.isNotEmpty() }
        val s = vm.span.value!!
        assertEquals(span, s.span)
        assertEquals(700_00L, s.spent)
        assertEquals(9_000_00L, s.income)
        assertEquals("over six days, to the nearest paisa", 116_67L, s.dailyAverage)
        assertEquals(listOf(400_00L, 300_00L), s.categories.map { it.second })
        assertEquals(s.categories.map { it.first!!.id }, s.categories.map { (c, _) -> s.names.getValue(c!!.id).id })
        // Payment methods count what was paid, before refunds, as they do for a month.
        assertEquals(mapOf(PaymentChannel.NET_BANKING to 500_00L, null to 400_00L), s.channels.toMap())
        assertEquals(mapOf("Shoes" to 400_00L, "Swiggy" to 300_00L), vm.spanPlaces.value.associate { it.place.name to it.spentPaise })
    }

    @Test fun `the days are kept when the app is restored, and a recap notification's month replaces them`() {
        seed()
        val handle = SavedStateHandle()
        viewModel(handle).also { it.setSpan(span) }.viewModelScope.cancel()
        val restored = viewModel(handle)
        assertEquals(span, restored.picked.value)
        await { restored.span.value != null }

        val last = YearMonth.now().minusMonths(1)
        InsightsRequest.month.value = last
        await { restored.picked.value == null && restored.state.value.month == last }
        assertNull(restored.span.value)
    }

    /** Whether the page has this anywhere, on screen or further down. */
    private fun has(text: String): Boolean {
        val page = compose.onAllNodes(hasScrollToNodeAction()).onFirst()
        return runCatching { page.performScrollToNode(hasText(text, substring = true)) }.isSuccess
    }

    private fun appears(text: String) = compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
    private fun gone(text: String) = compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty() }

    @Test fun `days picked take the place of the month, and closing them brings the same month back`() {
        seed()
        val vm = viewModel()
        vm.previousMonth()
        val month = YearMonth.now().minusMonths(1).format(Formats.monthYear)
        compose.setContent { MnyboxdTheme { InsightsScreen(vm, PaddingValues(), onYear = {}, onPlaces = {}) } }
        appears(month)
        assertTrue(has("Weekly spending"))
        assertTrue(has("Choose dates"))

        compose.onNodeWithText("Choose dates").performClick()
        appears("Apply")
        compose.onNodeWithText("Cancel").performScrollTo().performClick()
        gone("Apply")
        assertNull(vm.picked.value)

        vm.setSpan(span)
        appears(Formats.span(span, today, MonthStart.FIRST))
        await { vm.span.value?.hasData == true }
        compose.waitForIdle()
        compose.onNodeWithText("₹700").assertIsDisplayed()
        assertTrue(compose.onAllNodes(hasContentDescription("Previous month")).fetchSemanticsNodes().isEmpty())
        assertTrue(has("By category"))
        assertTrue(has("Top places"))
        assertTrue(has("By payment method"))
        listOf("Weekly spending", "Income vs spending", "This week", "recap").forEach { assertFalse(it, has(it)) }

        assertTrue(has("Back to months"))
        compose.onNodeWithText("Back to months").performClick()
        appears(month)
        assertTrue(has("Weekly spending"))
    }

    @Test fun `days with nothing recorded say so`() {
        val vm = viewModel()
        compose.setContent { MnyboxdTheme { InsightsScreen(vm, PaddingValues()) } }
        vm.setSpan(span)
        appears("Nothing in these dates")
        assertFalse(has("By category"))
    }
}
