// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.budgets

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.insights.SafeToSpend
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import io.github.sharveshar.mnyboxd.ui.common.CategoryUi
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.common.Today
import io.github.sharveshar.mnyboxd.ui.components.BudgetBar
import io.github.sharveshar.mnyboxd.ui.components.CategoryIcons
import io.github.sharveshar.mnyboxd.ui.components.DetailRow
import io.github.sharveshar.mnyboxd.ui.components.EmptyState
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.MoneyText
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SectionHeader
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.theme.AmountStyle
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.ZoneId

/** How Safe to spend talks about a budget's period and days. */
object SafeWords {
    /** "₹1,500 a day for the 12 days left" / "₹380 left for today". */
    fun line(s: SafeToSpend): String = when {
        s.remainingPaise <= 0 -> if (s.remainingPaise == 0L) "Budget used up ${BudgetWords.now(s.period)}" else "${Money.format(-s.remainingPaise)} over budget ${BudgetWords.now(s.period)}"
        s.lastDay -> "${Money.format(s.dailyPaise)} for today"
        else -> "${Money.format(s.dailyPaise)} a day for ${days(s.daysLeft)}"
    }

    fun days(n: Int) = if (n == 1) "1 day" else "$n days"

    /** "this month (1–30 Nov)", "this week (24–30 Nov)", "today". */
    fun span(s: SafeToSpend): String {
        val first = s.window.start
        val last = s.lastDate
        return when (s.period) {
            BudgetPeriod.DAILY -> "today"
            else -> "${BudgetWords.now(s.period)} (${range(first, last)})"
        }
    }

    private fun range(a: LocalDate, b: LocalDate): String =
        if (a.month == b.month) "${a.dayOfMonth}–${b.dayOfMonth} ${b.format(Formats.shortMonth)}"
        else "${a.dayOfMonth} ${a.format(Formats.shortMonth)} – ${b.dayOfMonth} ${b.format(Formats.shortMonth)}"
}

@Immutable
data class SafeToSpendUiState(
    val loading: Boolean = true,
    val today: LocalDate = LocalDate.now(),
    val report: SafeToSpendReport = SafeToSpendReport(),
    val categories: Map<Long, CategoryUi> = emptyMap(),
)

/** Recalculates whenever the budgets, the spending in the period or the date change. */
@OptIn(ExperimentalCoroutinesApi::class)
class SafeToSpendViewModel(repos: Repositories, private val zone: () -> ZoneId = { ZoneId.systemDefault() }) : ViewModel() {
    val state: StateFlow<SafeToSpendUiState> = combine(Today.date, repos.monthStart, ::Pair).flatMapLatest { (today, start) ->
        combine(
            repos.transactions.observeSpendRecords(safeToSpendRange(today, zone(), start)),
            repos.budgets.observeBook(),
            repos.categories.observeAll(),
        ) { records, book, cats ->
            SafeToSpendUiState(
                loading = false,
                today = today,
                report = book.safeToSpend(records, today, zone(), start),
                categories = cats.associate { it.id to CategoryUi.from(it) },
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SafeToSpendUiState())
}

/**
 * Keeps [Today] on the real local date while a Safe to spend figure is showing: each time the
 * screen comes back, at midnight, and when the date, time or time zone is changed on the phone.
 * The figures follow, because [SafeToSpendViewModel] and Home are driven by [Today.date].
 */
@Composable
fun KeepTodayCurrent() {
    LifecycleResumeEffect(Unit) { Today.refresh(); onPauseOrDispose { } }
    val context = LocalContext.current
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = Today.refresh()
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        // System broadcasts still arrive with NOT_EXPORTED; other apps can't trigger it.
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
}

/** Safe to spend, in full: the figure, and how it's worked out. */
@Composable
fun SafeToSpendScreen(viewModel: SafeToSpendViewModel, onBack: () -> Unit, onSetBudget: () -> Unit) {
    KeepTodayCurrent()
    val state by viewModel.state.collectAsStateWithLifecycle()
    SubScreen("Safe to spend", onBack) {
        val o = state.report.overall
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.xxxl)) {
            if (o == null) {
                if (!state.loading) item(key = "none") {
                    EmptyState(
                        Icons.Rounded.Speed,
                        "Not enough budget information",
                        "Safe to spend is worked out from your overall budget, and there isn't one this month. " +
                            "Your account balances aren't used: not all of that money is for spending.",
                    ) { Button(onClick = onSetBudget) { Text("Set a budget") } }
                }
            } else {
                item(key = "hero") { Hero(o, Modifier.padding(horizontal = Space.gutter, vertical = Space.sm)) }
                item(key = "how-h") { SectionHeader("How it's worked out", Modifier.padding(horizontal = Space.gutter)) }
                item(key = "how") { Breakdown(o, Modifier.padding(horizontal = Space.gutter)) }
            }
            val cats = state.report.categories.mapNotNull { (id, s) -> state.categories[id]?.let { it to s } }
            if (cats.isNotEmpty()) {
                item(key = "cat-h") { SectionHeader("Category budgets", Modifier.padding(horizontal = Space.gutter).padding(top = Space.md)) }
                item(key = "cat-note") {
                    Text(
                        "Each on its own. They're part of your overall spending, so they aren't taken off the figure above.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Mnyboxd.colors.muted,
                        modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.xs),
                    )
                }
                items(cats, key = { it.first.id }) { (c, s) -> CategoryRow(c, s) }
            }
        }
    }
}

@Composable
private fun Hero(s: SafeToSpend, modifier: Modifier) {
    val c = Mnyboxd.colors
    val over = s.remainingPaise < 0
    SectionCard(modifier.semantics(mergeDescendants = true) { contentDescription = "Safe to spend: ${SafeWords.line(s)}" }, padding = Space.xl) {
        Text(
            if (s.lastDay) "Safe to spend today" else "Safe to spend each day",
            style = MaterialTheme.typography.labelLarge,
            color = c.muted,
        )
        MoneyText(s.dailyPaise, MaterialTheme.typography.displaySmall, color = if (s.remainingPaise <= 0) c.negative else MaterialTheme.colorScheme.onSurface)
        Text(
            when {
                over -> "You're ${Money.format(-s.remainingPaise)} over the budget ${BudgetWords.now(s.period)}. It starts over ${startsOver(s)}."
                s.remainingPaise == 0L -> "The budget ${BudgetWords.now(s.period)} is used up. It starts over ${startsOver(s)}."
                s.lastDay -> if (s.period == BudgetPeriod.DAILY) "What's left of today's budget." else "Last day of the ${s.period.unit}: this is what's left."
                else -> "For each of the ${s.daysLeft} days left, today included."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (s.remainingPaise <= 0) c.negative else c.muted,
        )
        Spacer(Modifier.height(Space.lg))
        BudgetBar(s.status.fraction, s.status.level, height = 8.dp)
        Spacer(Modifier.height(Space.sm))
        Row {
            Text("${Money.format(s.status.spentPaise)} of ${Money.format(s.limitPaise)} spent", style = AmountStyle.compact, color = c.muted, modifier = Modifier.weight(1f))
            Text(SafeWords.days(s.daysLeft) + " left", style = MaterialTheme.typography.labelMedium, color = c.muted)
        }
    }
}

private fun startsOver(s: SafeToSpend): String = when (s.period) {
    BudgetPeriod.DAILY -> "tomorrow"
    BudgetPeriod.WEEKLY -> "on Monday"
    BudgetPeriod.MONTHLY -> "on " + s.window.end.format(Formats.date)
}

@Composable
private fun Breakdown(s: SafeToSpend, modifier: Modifier) {
    val c = Mnyboxd.colors
    Column(modifier) {
        DetailRow(
            "${BudgetWords.title(s.period)}${if (s.custom) " (this month only)" else ""}",
            Money.format(s.limitPaise),
        )
        DetailRow("Spent ${SafeWords.span(s)}", "− " + Money.format(s.status.spentPaise))
        DetailRow("Remaining budget", if (s.remainingPaise < 0) "−" + Money.format(-s.remainingPaise) else Money.format(s.remainingPaise))
        DetailRow("Days left, today included", s.daysLeft.toString())
        DetailRow(
            "Safe to spend per day",
            if (s.remainingPaise <= 0) Money.format(0) else "${Money.format(s.remainingPaise)} ÷ ${s.daysLeft} = ${Money.format(s.dailyPaise)}",
        )
        Spacer(Modifier.height(Space.sm))
        val notes = buildList {
            add("Spending is your expenses in the period, less any refunds of them: the same figure as your budget. Income and transfers between your accounts aren't spending, so they're left out.")
            if (s.roundedDown) add("Rounded down to the rupee, so following it never takes you over.")
            if (s.remainingPaise <= 0) add("With nothing left, the safe amount is ₹0 rather than a negative figure.")
            add("Your account balances aren't used: not all of that money is for spending. Savings goals don't change it either.")
        }
        notes.forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = c.muted, modifier = Modifier.padding(vertical = Space.xxs))
        }
    }
}

@Composable
private fun CategoryRow(c: CategoryUi, s: SafeToSpend) {
    val color = Mnyboxd.colors.categoryPalette[c.colorIndex.coerceIn(0, 9)]
    Row(
        Modifier
            .padding(horizontal = Space.gutter, vertical = Space.sm)
            .semantics(mergeDescendants = true) { contentDescription = "${c.name}: ${SafeWords.line(s)}" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(CategoryIcons.forKey(c.iconKey), color, size = 36.dp)
        Spacer(Modifier.width(Space.md))
        Column(Modifier.weight(1f)) {
            Text(c.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${Money.format(s.status.spentPaise)} of ${BudgetWords.amount(s.limitPaise, s.period)} ${BudgetWords.now(s.period)}",
                style = AmountStyle.compact,
                color = Mnyboxd.colors.muted,
            )
        }
        Spacer(Modifier.width(Space.sm))
        Text(
            SafeWords.line(s),
            style = MaterialTheme.typography.labelMedium,
            color = if (s.remainingPaise <= 0) Mnyboxd.colors.negative else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            modifier = Modifier.weight(0.9f),
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
        )
    }
}

/** The way in from the Budgets tab: one quiet row with today's figure. */
@Composable
fun SafeToSpendEntryRow(s: SafeToSpend?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    KeepTodayCurrent()
    val subtitle = s?.let(SafeWords::line) ?: "Needs an overall budget"
    SectionCard(
        modifier.semantics(mergeDescendants = true) { contentDescription = "Safe to spend, $subtitle" },
        padding = Space.lg,
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.Speed, MaterialTheme.colorScheme.secondary, size = 36.dp)
            Spacer(Modifier.width(Space.md))
            Column(Modifier.weight(1f)) {
                Text("Safe to spend", style = MaterialTheme.typography.bodyLarge)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (s != null && s.remainingPaise < 0) Mnyboxd.colors.negative else Mnyboxd.colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Mnyboxd.colors.muted)
        }
    }
}
