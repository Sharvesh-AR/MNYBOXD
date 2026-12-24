// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.plan

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.prefs.Feature
import io.github.sharveshar.mnyboxd.data.prefs.ForecastPrefs
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.data.prefs.UserPreferences
import io.github.sharveshar.mnyboxd.domain.insights.Forecast
import io.github.sharveshar.mnyboxd.domain.insights.PlannedMove
import io.github.sharveshar.mnyboxd.ui.budgets.KeepTodayCurrent
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.common.Today
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.LocalHideBalances
import io.github.sharveshar.mnyboxd.ui.components.LocalReducedMotion
import io.github.sharveshar.mnyboxd.ui.components.MoneyText
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SectionHeader
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.settings.SwitchRow
import io.github.sharveshar.mnyboxd.ui.theme.AmountStyle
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
import kotlinx.coroutines.launch
import java.time.LocalDate

@Immutable
data class ForecastUiState(val forecast: Forecast? = null, val lowMarkPaise: Long = ForecastPrefs.DEFAULT_LOW)

@OptIn(ExperimentalCoroutinesApi::class)
class ForecastViewModel(repos: Repositories, prefs: PreferencesRepository) : ViewModel() {
    val state: StateFlow<ForecastUiState> = combine(
        Today.date,
        prefs.preferences.map { Triple(it.has(Feature.REPEATING), it.forecastEveryday, it.forecastLowPaise) }.distinctUntilChanged(),
    ) { today, p -> today to p }.flatMapLatest { (today, p) ->
        repos.forecast.observe(today, repeating = p.first, everyday = p.second).map { ForecastUiState(it, p.third) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ForecastUiState())
}

object ForecastWords {
    fun day(d: LocalDate, today: LocalDate): String = when (d) {
        today -> "today"
        today.plusDays(1) -> "tomorrow"
        else -> d.format(Formats.dayHeader)
    }

    /** "Below ₹1,000 on Mon, 28 Dec", "Runs out on …" or "Stays above ₹1,000". */
    fun summary(f: Forecast, mark: Long): String {
        val out = f.firstBelow(0)
        val low = f.firstBelow(mark)
        return when {
            out != null -> "Runs out ${on(out, f.today)}"
            low != null -> "Below ${Money.format(mark)} ${on(low, f.today)}"
            mark > 0 -> "Stays above ${Money.format(mark)} for 30 days"
            else -> "Lasts the next 30 days"
        }
    }

    fun on(d: LocalDate, today: LocalDate) = if (d == today || d == today.plusDays(1)) day(d, today) else "on ${day(d, today)}"
}

@Composable
fun ForecastScreen(viewModel: ForecastViewModel, prefs: PreferencesRepository, onBack: () -> Unit, onRepeating: (() -> Unit)?, onSubscriptions: () -> Unit) {
    KeepTodayCurrent()
    val state by viewModel.state.collectAsStateWithLifecycle()
    SubScreen("Money forecast", onBack) {
        val f = state.forecast ?: return@SubScreen
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.xxxl)) {
            item(key = "hero") { ForecastHero(f, state.lowMarkPaise, Modifier.padding(horizontal = Space.gutter, vertical = Space.sm)) }
            item(key = "ahead") { SectionHeader("What's coming up", Modifier.padding(horizontal = Space.gutter)) }
            if (f.moves.isEmpty()) {
                item(key = "none") {
                    Column(Modifier.padding(horizontal = Space.gutter)) {
                        Text(
                            "Nothing yet. Add your salary and rent as repeating transactions, and your subscriptions, and the forecast fills in.",
                            style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted,
                        )
                        Spacer(Modifier.height(Space.md))
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            if (onRepeating != null) SelectChip(false, "Repeating", onRepeating)
                            SelectChip(false, "Subscriptions", onSubscriptions)
                        }
                    }
                }
            } else {
                itemsIndexed(f.moves, key = { i, _ -> "m$i" }) { _, m -> MoveRow(m, f.today) }
            }
            item(key = "prefs-h") { SectionHeader("Your forecast", Modifier.padding(horizontal = Space.gutter).padding(top = Space.md)) }
            item(key = "prefs") { ForecastPreferences(prefs) }
            item(key = "notes") {
                Text(
                    "Worked out on your phone from what you've recorded. It counts your bank accounts, cash and wallets. " +
                        "Things paid by credit card count when the card's bill is due, and the next bill is what has built up so far. " +
                        "Money lent, borrowed or saved in goals isn't treated separately.",
                    style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted,
                    modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.md),
                )
            }
        }
    }
}

@Composable
private fun ForecastHero(f: Forecast, mark: Long, modifier: Modifier) {
    val c = Mnyboxd.colors
    val bad = f.firstBelow(0) != null
    val low = f.firstBelow(mark) != null
    SectionCard(modifier, padding = Space.xl) {
        Text("Lowest in the next 30 days", style = MaterialTheme.typography.labelLarge, color = c.muted)
        MoneyText(f.lowestPaise, MaterialTheme.typography.displaySmall, color = if (f.lowestPaise < 0) c.negative else MaterialTheme.colorScheme.onSurface)
        Text(
            ForecastWords.summary(f, mark),
            style = MaterialTheme.typography.bodyMedium,
            color = if (bad) c.negative else if (low) c.warning else c.positive,
        )
        Spacer(Modifier.height(Space.lg))
        ForecastChart(f, mark, Modifier.fillMaxWidth().height(150.dp))
        Spacer(Modifier.height(Space.xs))
        Row {
            Text("Today", style = MaterialTheme.typography.labelSmall, color = c.muted, modifier = Modifier.weight(1f))
            Text(f.endDate.format(Formats.dayHeader), style = MaterialTheme.typography.labelSmall, color = c.muted)
        }
        Spacer(Modifier.height(Space.lg))
        Line("Now", Money.format(f.startPaise))
        Line("Coming in", "+ " + Money.format(f.inPaise))
        Line("Going out", "− " + Money.format(f.outPaise))
        if (f.everydayPaise > 0) Line("Everyday spending", "− ${Money.format(f.everydayPaise)} a day")
        Line("On ${f.endDate.format(Formats.dayHeader)}", Money.format(f.endPaise))
    }
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted, modifier = Modifier.weight(1f))
        Text(value, style = AmountStyle.compact)
    }
}

/** The balance day by day: a line that draws itself in, the low mark dashed, and its lowest point marked. */
@Composable
private fun ForecastChart(f: Forecast, mark: Long, modifier: Modifier) {
    val c = Mnyboxd.colors
    val reduced = LocalReducedMotion.current
    val drawn = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { drawn.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val color = if (f.lowestPaise < 0) c.negative else if (f.lowestPaise < mark) c.warning else c.accent
    val words = "Balance forecast: ${Money.format(f.startPaise)} now, lowest ${Money.format(f.lowestPaise)} ${ForecastWords.on(f.lowestDate, f.today)}, ${Money.format(f.endPaise)} at the end."
    Canvas(modifier.clearAndSetSemantics { contentDescription = words }) {
        val pad = 8.dp.toPx()
        val top = maxOf(f.balances.max(), mark, 0L).toDouble()
        val bottom = minOf(f.balances.min(), 0L).toDouble()
        val span = (top - bottom).coerceAtLeast(1.0)
        fun y(v: Long) = (pad + (size.height - 2 * pad) * (1 - (v - bottom) / span)).toFloat()
        fun x(i: Int) = pad + (size.width - 2 * pad) * i / (f.balances.size - 1)
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        drawLine(c.hairline, Offset(0f, y(0)), Offset(size.width, y(0)), 1.dp.toPx())
        if (mark > 0) drawLine(c.warning.copy(alpha = 0.5f), Offset(0f, y(mark)), Offset(size.width, y(mark)), 1.dp.toPx(), pathEffect = dash)
        val line = Path().apply {
            f.balances.forEachIndexed { i, v -> if (i == 0) moveTo(x(0), y(v)) else lineTo(x(i), y(v)) }
        }
        val under = Path().apply { addPath(line); lineTo(x(f.balances.size - 1), y(0)); lineTo(x(0), y(0)); close() }
        clipRect(right = size.width * drawn.value) {
            drawPath(under, Brush.verticalGradient(listOf(color.copy(alpha = 0.18f), Color.Transparent)))
            drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            val at = Offset(x(f.balances.indexOf(f.lowestPaise)), y(f.lowestPaise))
            drawCircle(color.copy(alpha = 0.25f), 8.dp.toPx(), at)
            drawCircle(color, 4.dp.toPx(), at)
        }
    }
}

private fun PlannedMove.Kind.icon(): ImageVector = when (this) {
    PlannedMove.Kind.REPEATING -> Icons.Rounded.Repeat
    PlannedMove.Kind.SUBSCRIPTION -> Icons.Rounded.Subscriptions
    PlannedMove.Kind.CARD_BILL -> Icons.Rounded.CreditCard
}

@Composable
private fun MoveRow(m: PlannedMove, today: LocalDate) {
    val c = Mnyboxd.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Space.gutter, vertical = Space.xs).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(m.kind.icon(), if (m.paise > 0) c.positive else MaterialTheme.colorScheme.secondary, size = 36.dp)
        Spacer(Modifier.width(Space.md))
        Column(Modifier.weight(1f)) {
            Text(m.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(ForecastWords.day(m.date, today).replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
        Text(Money.format(m.paise, signed = true), style = AmountStyle.compact, color = if (m.paise > 0) c.positive else MaterialTheme.colorScheme.onSurface)
    }
}

/** The forecast's choices; the same rows on its page and in Settings. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ForecastPreferences(prefs: PreferencesRepository) {
    val p by prefs.preferences.collectAsStateWithLifecycle(initialValue = UserPreferences())
    val scope = rememberCoroutineScope()
    Column {
        SwitchRow(
            Icons.Rounded.ShoppingBag, "Count everyday spending",
            "A usual day from your last 30, on top of what's planned. Needs two weeks of records",
            checked = p.forecastEveryday,
        ) { scope.launch { prefs.setForecastEveryday(it) } }
        Text("Warn me when I'm heading below", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.sm))
        FlowRow(
            Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.sm),
            horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            ForecastPrefs.LOW_CHOICES.forEach { v ->
                SelectChip(selected = p.forecastLowPaise == v, label = Money.format(v), onClick = { scope.launch { prefs.setForecastLow(v) } })
            }
        }
    }
}

/** Home: only when the balance is heading below the user's mark. */
@Composable
fun ForecastWarningCard(state: ForecastUiState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val f = state.forecast ?: return
    val day = f.warning(state.lowMarkPaise) ?: return
    val c = Mnyboxd.colors
    val out = f.firstBelow(0) != null
    val hidden = LocalHideBalances.current
    SectionCard(modifier, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.WarningAmber, if (out) c.negative else c.warning, size = 36.dp)
            Spacer(Modifier.width(Space.md))
            Column(Modifier.weight(1f)) {
                Text(if (out) "Money may run out" else "Money may run low", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (hidden) "Around ${ForecastWords.day(day, f.today)}. See your forecast"
                    else "${ForecastWords.summary(f, state.lowMarkPaise)}. See your forecast",
                    style = MaterialTheme.typography.bodySmall, color = c.muted,
                )
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = c.muted)
        }
    }
}

@Composable
fun ForecastEntryRow(state: ForecastUiState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val f = state.forecast
    PlanRow(
        Icons.AutoMirrored.Rounded.TrendingUp, "Money forecast",
        if (f == null || LocalHideBalances.current) "Your balance over the next 30 days" else ForecastWords.summary(f, state.lowMarkPaise),
        onClick, modifier,
    )
}

@Composable
fun AffordEntryRow(onClick: () -> Unit, modifier: Modifier = Modifier) =
    PlanRow(Icons.Rounded.ShoppingBag, "Can I afford this?", "Check a price before you buy", onClick, modifier)

@Composable
internal fun PlanRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit, modifier: Modifier) {
    SectionCard(modifier.semantics(mergeDescendants = true) { contentDescription = "$title, $subtitle" }, padding = Space.lg, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon, MaterialTheme.colorScheme.secondary, size = 36.dp)
            Spacer(Modifier.width(Space.md))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Mnyboxd.colors.muted)
        }
    }
}
