// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RemoveCircle
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.prefs.Feature
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.domain.insights.Afford
import io.github.sharveshar.mnyboxd.domain.insights.AffordReason
import io.github.sharveshar.mnyboxd.domain.insights.Affordability
import io.github.sharveshar.mnyboxd.domain.insights.Forecast
import io.github.sharveshar.mnyboxd.domain.insights.SafeToSpend
import io.github.sharveshar.mnyboxd.domain.model.GoalStatus
import io.github.sharveshar.mnyboxd.ui.budgets.BudgetWords
import io.github.sharveshar.mnyboxd.ui.budgets.KeepTodayCurrent
import io.github.sharveshar.mnyboxd.ui.budgets.SafeToSpendReport
import io.github.sharveshar.mnyboxd.ui.budgets.SafeWords
import io.github.sharveshar.mnyboxd.ui.budgets.safeToSpend
import io.github.sharveshar.mnyboxd.ui.budgets.safeToSpendRange
import io.github.sharveshar.mnyboxd.ui.common.CategoryUi
import io.github.sharveshar.mnyboxd.ui.common.Today
import io.github.sharveshar.mnyboxd.ui.components.AmountField
import io.github.sharveshar.mnyboxd.ui.components.DetailRow
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SectionHeader
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.ZoneId

/** What the answer is worked out from, apart from the price. */
private data class AffordData(val forecast: Forecast, val lowMark: Long, val report: SafeToSpendReport, val setAside: Long, val categories: List<CategoryUi>)

@Immutable
data class AffordUiState(
    val priceText: String = "",
    val categoryId: Long? = null,
    /** Categories with a budget now: the ones that change the answer. */
    val categories: List<CategoryUi> = emptyList(),
    /** Null until a price is typed. */
    val result: Affordability? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class AffordViewModel(repos: Repositories, prefs: PreferencesRepository, private val handle: SavedStateHandle) : ViewModel() {
    private val price = handle.getStateFlow("price", "")
    private val category = handle.getStateFlow("category", 0L)

    private val data = combine(
        Today.date,
        prefs.preferences.map { Triple(it.has(Feature.REPEATING), it.forecastEveryday, it.forecastLowPaise) }.distinctUntilChanged(),
        repos.monthStart,
        ::Triple,
    ).flatMapLatest { (today, p, start) ->
        val zone = ZoneId.systemDefault()
        combine(
            repos.forecast.observe(today, repeating = p.first, everyday = p.second),
            repos.transactions.observeSpendRecords(safeToSpendRange(today, zone, start)),
            repos.budgets.observeBook(),
            repos.goals.observeAll(),
            repos.categories.observeAll(),
        ) { forecast, records, book, goals, categories ->
            val report = book.safeToSpend(records, today, zone, start)
            val budgeted = report.categories.map { it.first }.toSet()
            AffordData(
                forecast, p.third, report,
                setAside = goals.filter { !it.goal.archived && it.goal.status != GoalStatus.COMPLETED }.sumOf { it.savedPaise.coerceAtLeast(0) },
                categories = categories.filter { it.id in budgeted && !it.archived }.map(CategoryUi::from),
            )
        }
    }

    val state: StateFlow<AffordUiState> = combine(price, category, data) { text, cat, d ->
        val paise = Money.parseRupees(text)?.takeIf(Money::isValidAmount)
        AffordUiState(
            text, cat.takeIf { it > 0 }, d.categories,
            paise?.let {
                Affordability(it, d.forecast.startPaise, d.setAside, d.forecast, d.lowMark, d.report.overall, d.report.categories.firstOrNull { c -> c.first == cat }?.second)
            },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AffordUiState(price.value))

    fun setPrice(text: String) { handle["price"] = text }
    fun toggleCategory(id: Long) { handle["category"] = if (category.value == id) 0L else id }
}

object AffordWords {
    fun title(a: Affordability): String = when (a.answer) {
        Afford.YES -> "Yes, you can"
        Afford.CAREFUL -> "You can, but be careful"
        Afford.NO -> "Not right now"
    }

    fun reason(r: AffordReason, a: Affordability): String = when (r) {
        AffordReason.NOT_ENOUGH -> "It's ${Money.format(-a.cashAfterPaise)} more than you have in your accounts."
        AffordReason.RUNS_OUT -> "With what's coming up, you'd run out by ${ForecastWords.day(a.forecast.firstBelow(a.pricePaise) ?: a.forecast.lowestDate, a.forecast.today)}."
        AffordReason.RUNS_LOW -> "You'd be down to ${Money.format(a.lowestAfterPaise)} ${ForecastWords.on(a.forecast.lowestDate, a.forecast.today)}."
        AffordReason.OVER_BUDGET -> "It goes ${Money.format(-a.budgetAfter!!.remainingPaise)} over your budget ${BudgetWords.now(a.budget!!.period)}."
        AffordReason.OVER_CATEGORY -> "It goes ${Money.format(-a.categoryAfter!!.remainingPaise)} over this category's budget."
        AffordReason.USES_SAVINGS -> "It would use ${Money.format(a.setAsidePaise - a.cashAfterPaise)} of what you've set aside for goals."
    }

    /** "₹1,500 a day → ₹1,200 a day". */
    fun change(before: SafeToSpend, after: SafeToSpend): String = "${perDay(before)} → ${perDay(after)}"
    private fun perDay(s: SafeToSpend) = Money.format(s.dailyPaise) + if (s.lastDay) " today" else " a day"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AffordScreen(viewModel: AffordViewModel, onBack: () -> Unit, onForecast: (() -> Unit)?, onAdd: (pricePaise: Long, categoryId: Long) -> Unit) {
    KeepTodayCurrent()
    val state by viewModel.state.collectAsStateWithLifecycle()
    SubScreen("Can I afford this?", onBack) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = Space.gutter)) {
            Spacer(Modifier.height(Space.sm))
            AmountField(state.priceText, viewModel::setPrice, "What does it cost?")
            if (state.categories.isNotEmpty()) {
                Spacer(Modifier.height(Space.md))
                Text("From a category budget? (optional)", style = MaterialTheme.typography.labelLarge, color = Mnyboxd.colors.muted)
                Spacer(Modifier.height(Space.sm))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    state.categories.forEach { c -> SelectChip(state.categoryId == c.id, c.name, { viewModel.toggleCategory(c.id) }) }
                }
            }
            Spacer(Modifier.height(Space.lg))
            val a = state.result
            if (a == null) {
                Text(
                    "Type a price to see what it does to your balance, your budget and the month ahead. Nothing is saved.",
                    style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted,
                )
            } else {
                Verdict(a)
                SectionHeader("What it changes")
                DetailRow("In your accounts", "${Money.format(a.cashPaise)} → ${Money.format(a.cashAfterPaise)}")
                a.budget?.let { DetailRow("Safe to spend", AffordWords.change(it, a.budgetAfter!!)) }
                a.category?.let { DetailRow("Left in the category", "${Money.format(it.remainingPaise)} → ${Money.format(a.categoryAfter!!.remainingPaise)}") }
                DetailRow("Lowest in 30 days", "${Money.format(a.forecast.lowestPaise)} → ${Money.format(a.lowestAfterPaise)}")
                if (a.setAsidePaise > 0) DetailRow("Set aside for goals", Money.format(a.setAsidePaise))
                if (a.budget == null) {
                    Text("Set an overall budget to see your safe-to-spend amount here too.", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, modifier = Modifier.padding(vertical = Space.xs))
                }
                Spacer(Modifier.height(Space.lg))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    OutlinedButton(onClick = { onAdd(a.pricePaise, state.categoryId ?: 0L) }) { Text("I bought it: add") }
                    if (onForecast != null) OutlinedButton(onClick = onForecast) { Text("See forecast") }
                }
                Spacer(Modifier.height(Space.md))
                Text(
                    "This assumes you pay today from your own money, not by credit card. It's arithmetic on what you've recorded, not financial advice.",
                    style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted,
                )
            }
            Spacer(Modifier.height(Space.xxxl))
        }
    }
}

@Composable
private fun Verdict(a: Affordability) {
    val c = Mnyboxd.colors
    val (icon, tint) = when (a.answer) {
        Afford.YES -> Icons.Rounded.CheckCircle to c.positive
        Afford.CAREFUL -> Icons.Rounded.WarningAmber to c.warning
        Afford.NO -> Icons.Rounded.RemoveCircle to c.negative
    }
    SectionCard(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, padding = Space.xl) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(Space.md))
            Text(AffordWords.title(a), style = MaterialTheme.typography.titleLarge)
        }
        Spacer(Modifier.height(Space.sm))
        val lines = a.reasons.map { AffordWords.reason(it, a) }.ifEmpty {
            listOf(a.budgetAfter?.let { "It leaves ${SafeWords.line(it)}." } ?: "It leaves ${Money.format(a.cashAfterPaise)} in your accounts.")
        }
        lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.muted, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) }
    }
}
