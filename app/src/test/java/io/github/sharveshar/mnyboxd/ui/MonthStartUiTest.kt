// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.time.DateSpan
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.insights.BudgetView
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.budgets.BudgetWords
import io.github.sharveshar.mnyboxd.ui.budgets.BudgetsViewModel
import io.github.sharveshar.mnyboxd.ui.budgets.SafeToSpendViewModel
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.common.MonthChoice
import io.github.sharveshar.mnyboxd.ui.home.HomeViewModel
import io.github.sharveshar.mnyboxd.ui.insights.InsightsScreen
import io.github.sharveshar.mnyboxd.ui.insights.InsightsViewModel
import io.github.sharveshar.mnyboxd.ui.insights.PlaceViewModel
import io.github.sharveshar.mnyboxd.ui.insights.YearViewModel
import io.github.sharveshar.mnyboxd.ui.settings.MonthStartPicker
import io.github.sharveshar.mnyboxd.ui.settings.MonthStartWords
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import io.github.sharveshar.mnyboxd.ui.transactions.DatePreset
import io.github.sharveshar.mnyboxd.ui.transactions.TransactionsViewModel
import io.github.sharveshar.mnyboxd.widget.WidgetSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

/** Months that start on salary day: every screen means the same days by the same name. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class MonthStartUiTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private val db = testDatabase()
    private val zone = ZoneId.systemDefault()
    private val today: LocalDate = LocalDate.now()

    /** Salary came in nine or ten days ago, so the month is running and isn't the calendar's. */
    private val payday: LocalDate = today.minusDays(9).let { if (it.dayOfMonth == 1) it.minusDays(1) else it }
    private val salary = MonthStart(payday.dayOfMonth)
    private val month = salary.monthOf(today)
    private val setting = MutableStateFlow(salary)
    private val repos = Repositories(db, monthStart = setting)
    private val collectors = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val viewModels = mutableListOf<ViewModel>()

    @After fun tearDown() {
        collectors.cancel()
        viewModels.forEach { it.viewModelScope.cancel() }
        runCatching { compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED) }
        db.close()
    }

    /** ₹20 the day before payday, ₹100 the day after it, ₹300 today. A ₹1,000 monthly budget. */
    private fun seed(): Long = runBlocking {
        val cash = db.accountDao().getAll().first { it.type == AccountType.CASH }.id
        val food = db.categoryDao().getAll().first { it.key == "food" }.id
        listOf(20L to payday.minusDays(1), 100L to payday.plusDays(1), 300L to today).forEach { (rupees, day) ->
            val at = day.atTime(0, 0).atZone(zone).toInstant().toEpochMilli()
            assertEquals(true, repos.transactions.save(TransactionDraft(TransactionType.EXPENSE, rupees * 100, cash, categoryId = food, description = "Tea", occurredAt = at), "t$rupees") is SaveResult.Saved)
        }
        repos.budgets.setLimit(null, 1_000_00, BudgetPeriod.MONTHLY)
        food
    }

    private fun <T : ViewModel> T.keep(): T = also { viewModels += it }
    private fun <T> StateFlow<T>.await(until: (T) -> Boolean): T {
        collectors.launch { collect { } }
        compose.waitUntil(10_000) { ShadowLooper.idleMainLooper(); until(value) }
        return value
    }

    @Test fun `every screen, the widgets and Activity give the same month`() {
        seed()
        val spent = 400_00L

        val home = HomeViewModel(repos).keep().state.await { !it.loading }
        assertEquals(month to spent, home.month to home.spentInMonth)
        assertEquals(DateSpan(payday, today).days, home.monthToDate.size)
        assertEquals(spent, home.monthToDate.last())
        assertEquals(spent, (home.budget as BudgetView.Live).status.spentPaise)
        assertEquals(spent, home.safe!!.spentPaise)

        val budgets = BudgetsViewModel(repos, SavedStateHandle()).keep().state.await { !it.loading }
        assertEquals(month to spent, budgets.month to budgets.spent)
        assertEquals(spent, (budgets.overall as BudgetView.Live).status.spentPaise)
        assertEquals(true, budgets.isCurrentMonth)

        val safe = SafeToSpendViewModel(repos).keep().state.await { !it.loading }.report.overall!!
        assertEquals(DateSpan(today, salary.last(month)).days, safe.daysLeft)

        val insights = InsightsViewModel(repos, SavedStateHandle()).keep()
        val shown = insights.state.await { !it.loading }
        assertEquals(month to spent, shown.month to shown.spent)
        assertEquals(20_00L, shown.previousSpent)
        assertEquals(salary.days(month), shown.daily.size)
        assertEquals(payday to spent, shown.monthRecap!!.start to shown.monthRecap.spentPaise)
        assertEquals(20_00L to spent, shown.trendSpent[4] to shown.trendSpent[5])
        assertEquals(spent, insights.places.await { it != null }!!.rows.single().spentPaise)
        assertEquals(spent, PlaceViewModel(repos, "tea", month).keep().state.await { !it.loading }.spent)

        val widget = runBlocking { WidgetSnapshot.load(repos) }
        assertEquals(spent to spent, widget.spentMonthPaise to widget.budgetSpentPaise)
        assertEquals("Spent since ${payday.dayOfMonth} ${payday.format(Formats.shortMonth)}", widget.spentLabel)

        val activity = TransactionsViewModel(repos, SavedStateHandle()).keep()
        fun total(p: DatePreset) = activity.also { it.setPreset(p) }.state.await { it.datePreset == p }.groups.sumOf { g -> -g.netPaise }
        assertEquals(spent, total(DatePreset.THIS_MONTH))
        assertEquals(20_00L, total(DatePreset.LAST_MONTH))
        assertEquals(spent + 20_00L, total(DatePreset.LAST_3_MONTHS))

        val year = YearViewModel(repos, month.year).keep().state.await { !it.loading }
        assertEquals(spent, year.story!!.spentIn(month))
        assertEquals(Formats.span(salary.year(month.year), today, salary), year.dates)
    }

    @Test fun `Insights names the month with its dates, and a category opens exactly those days`() {
        val food = seed()
        var opened: Pair<Long, DateSpan>? = null
        val vm = InsightsViewModel(repos, SavedStateHandle()).keep()
        compose.setContent { MnyboxdTheme { InsightsScreen(vm, PaddingValues(), onCategory = { id, span -> opened = id to span }) } }
        val dates = Formats.monthDates(month, salary)!!
        compose.waitUntil(10_000) { ShadowLooper.idleMainLooper(); compose.onAllNodesWithText(dates).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(month.format(Formats.monthYear)).assertIsDisplayed()
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("By category"))
        compose.onAllNodesWithText("Food & Dining").onFirst().performScrollTo().performClick()
        compose.waitUntil(10_000) { opened != null }
        assertEquals(food to salary.span(month), opened)
    }

    @Test fun `a screen on this month moves on by itself, and one on another month stays`() {
        val choice = MonthChoice(SavedStateHandle(), setting)
        fun now() = runBlocking { choice.shown.first() }
        assertEquals(month, now().month)
        // The 1st again: whatever month that makes it.
        setting.value = MonthStart.FIRST
        assertEquals(YearMonth.from(today), now().month)
        choice.step(-1)
        val before = YearMonth.from(today).minusMonths(1)
        assertEquals(before, now().month)
        setting.value = salary
        assertEquals(before, now().month)
        setting.value = MonthStart.FIRST
        now()
        // Back at this month, nothing is kept.
        val handle = SavedStateHandle()
        MonthChoice(handle, setting).run { runBlocking { shown.first() }; step(-1); step(1) }
        assertNull(handle.get<String>("month"))
    }

    @Test fun `the setting says what this month becomes before it's saved`() {
        var saved: MonthStart? = null
        val christmasEve = LocalDate.of(2026, 12, 24)
        compose.setContent { MnyboxdTheme { MonthStartPicker(MonthStart.FIRST, christmasEve, {}) { saved = it } } }
        compose.onNodeWithContentDescription("The 1st").assertIsSelected()
        compose.onNodeWithText("Now it's December: the 1st to the 31st").assertIsDisplayed()
        compose.onNodeWithContentDescription("The 25th").performClick()
        compose.onNodeWithText("Now it's December: 25 Nov – 24 Dec").assertIsDisplayed()
        compose.onNodeWithContentDescription("The 31st").performClick()
        compose.onNodeWithText("Shorter months start on their last day.", substring = true).assertIsDisplayed()
        assertNull(saved)
        compose.onNodeWithText("Save").performClick()
        assertEquals(MonthStart(31), saved)
    }

    @Test fun `words for months that don't start on the 1st`() {
        val d = LocalDate.of(2026, 12, 24)
        val s = MonthStart(25)
        assertEquals("The 25th. Now it's December: 25 Nov – 24 Dec", MonthStartWords.row(s, d))
        assertEquals("This month · 25 Nov – 24 Dec", DatePreset.THIS_MONTH.option(d, s))
        assertEquals("Last 3 months · 25 Sept – 24 Dec".replace("Sept", LocalDate.of(2026, 9, 25).format(Formats.shortMonth)), DatePreset.LAST_3_MONTHS.option(d, s))
        assertEquals("This year · 25 Dec 2025 – 24 Dec 2026", DatePreset.THIS_YEAR.option(d, s))
        assertEquals(listOf("All time", "Choose dates"), listOf(DatePreset.ALL, DatePreset.CUSTOM).map { it.option(d, s) })
        assertEquals(DatePreset.entries.map { it.label }, DatePreset.entries.map { it.option(d, MonthStart.FIRST) })
        // "December 2026" would be other days to this user.
        assertEquals("1–31 Dec", Formats.span(DateSpan.month(YearMonth.of(2026, 12)), d, s))
        assertEquals("Starts over on the 1st of every month.", BudgetWords.rhythm(BudgetPeriod.MONTHLY, MonthStart.FIRST))
        assertEquals("Starts over on the 31st of every month, or its last day.", BudgetWords.rhythm(BudgetPeriod.MONTHLY, MonthStart(31)))
    }
}
