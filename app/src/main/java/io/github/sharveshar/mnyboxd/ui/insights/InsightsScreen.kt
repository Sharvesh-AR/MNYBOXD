// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.insights

import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.domain.insights.PlacesReport
import io.github.sharveshar.mnyboxd.domain.insights.Places
import io.github.sharveshar.mnyboxd.domain.insights.PlaceMonth
import io.github.sharveshar.mnyboxd.core.time.DateSpan
import io.github.sharveshar.mnyboxd.domain.insights.SpendRecord
import io.github.sharveshar.mnyboxd.domain.insights.range
import io.github.sharveshar.mnyboxd.ui.common.MonthChoice
import io.github.sharveshar.mnyboxd.ui.components.DateSpanPopup
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.StaggerState
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.insights.Insights
import io.github.sharveshar.mnyboxd.domain.insights.Recap
import io.github.sharveshar.mnyboxd.domain.insights.TimeRange
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.ui.common.CategoryUi
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.common.Today
import io.github.sharveshar.mnyboxd.ui.components.BarChart
import io.github.sharveshar.mnyboxd.ui.components.CategoryIcons
import io.github.sharveshar.mnyboxd.ui.components.DonutChart
import io.github.sharveshar.mnyboxd.ui.components.EmptyState
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.MonthSwitcher
import io.github.sharveshar.mnyboxd.ui.components.PairedBarChart
import io.github.sharveshar.mnyboxd.ui.components.ProportionRow
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SectionHeader
import io.github.sharveshar.mnyboxd.ui.components.Slice
import io.github.sharveshar.mnyboxd.ui.components.compactAxisDescription
import io.github.sharveshar.mnyboxd.ui.components.staggered
import io.github.sharveshar.mnyboxd.ui.theme.Space
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

@Immutable
data class InsightsUiState(
    val loading: Boolean = true,
    val month: YearMonth = YearMonth.now(),
    /** The day months start on. */
    val start: MonthStart = MonthStart.FIRST,
    val isCurrentMonth: Boolean = true,
    val spent: Long = 0,
    val income: Long = 0,
    val previousSpent: Long = 0,
    val dailyAverage: Long = 0,
    val daily: List<Long> = emptyList(),
    val weeklyLabels: List<String> = emptyList(),
    val weekly: List<Long> = emptyList(),
    val trendLabels: List<String> = emptyList(),
    val trendSpent: List<Long> = emptyList(),
    val trendIncome: List<Long> = emptyList(),
    val categories: List<Pair<CategoryUi?, Long>> = emptyList(),
    val channels: List<Pair<PaymentChannel?, Long>> = emptyList(),
    val hasData: Boolean = false,
    /** The week up to today (or the month's last week) and the month, each against the period before. */
    val week: Recap? = null,
    val monthRecap: Recap? = null,
    val today: LocalDate = LocalDate.now(),
    val names: Map<Long, CategoryUi> = emptyMap(),
) {
    val change: Int? get() = Insights.percentChange(spent, previousSpent)
}

/** What any run of days comes to: the parts of Insights that don't need a whole month. */
@Immutable
data class SpanInsights(
    val span: DateSpan,
    /** "1–24 Dec" */
    val label: String,
    val spent: Long,
    val income: Long,
    val dailyAverage: Long,
    val categories: List<Pair<CategoryUi?, Long>>,
    val channels: List<Pair<PaymentChannel?, Long>>,
    val names: Map<Long, CategoryUi>,
    val hasData: Boolean,
) {
    companion object {
        /** [records] are those of [span] and no others. */
        fun of(span: DateSpan, today: LocalDate, start: MonthStart, records: List<SpendRecord>, categories: List<CategoryUi>): SpanInsights {
            val names = categories.associateBy { it.id }
            val spent = Insights.netSpend(records)
            return SpanInsights(
                span = span,
                label = Formats.span(span, today, start),
                spent = spent,
                income = Insights.income(records),
                dailyAverage = Insights.dailyAverage(spent, span, today),
                categories = Insights.byCategory(records).map { (id, v) -> id?.let(names::get) to v },
                channels = Insights.byChannel(records),
                names = names,
                hasData = records.isNotEmpty(),
            )
        }
    }
}

/** A month for Insights to open on, from outside (the monthly recap notification). */
object InsightsRequest {
    val month = kotlinx.coroutines.flow.MutableStateFlow<YearMonth?>(null)
}

@OptIn(ExperimentalCoroutinesApi::class)
class InsightsViewModel(repos: Repositories, private val handle: SavedStateHandle) : ViewModel() {
    private val choice = MonthChoice(handle, repos.monthStart)
    private val spanFlow = handle.getStateFlow<String?>("span", null)

    init {
        // The monthly recap notification asks for last month.
        viewModelScope.launch {
            InsightsRequest.month.collect { m -> if (m != null) { choice.show(m); setSpan(null); InsightsRequest.month.value = null } }
        }
    }

    val state: StateFlow<InsightsUiState> = choice.shown
        .flatMapLatest { shown ->
            val (month, today, start) = shown
            val zone = ZoneId.systemDefault()
            val firstMonth = month.minusMonths(5)
            // 8 weeks ending with the week that contains the month's last relevant day.
            val lastDay = if (shown.current == month) today else start.last(month)
            val weekEnd = lastDay.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
            val weekStart = weekEnd.minusWeeks(8).plusDays(1)
            val from = minOf(start.range(firstMonth, zone).startMillis, TimeRange.day(weekStart, zone).startMillis)
            val to = maxOf(start.range(month, zone).endMillis, TimeRange.day(weekEnd, zone).endMillis)
            combine(repos.transactions.observeSpendRecords(TimeRange(from, to)), repos.categories.observeAll()) { records, cats ->
                val range = start.range(month, zone)
                val prevRange = start.range(month.minusMonths(1), zone)
                val monthRecords = records.filter { it.occurredAt in range }
                val spent = Insights.netSpend(monthRecords)
                val months = (0..5).map { firstMonth.plusMonths(it.toLong()) }
                val trend = Insights.monthlyTotals(records, months, zone, start)
                val days = Insights.dailyNetSpend(records, weekStart, 56, zone)
                val catById = cats.associateBy { it.id }
                InsightsUiState(
                    loading = false,
                    month = month,
                    start = start,
                    isCurrentMonth = shown.current == month,
                    spent = spent,
                    income = Insights.income(monthRecords),
                    previousSpent = Insights.netSpend(records.filter { it.occurredAt in prevRange }),
                    dailyAverage = Insights.dailyAverage(spent, start.span(month), today),
                    daily = Insights.dailyNetSpend(records, start.first(month), start.days(month), zone),
                    weekly = days.chunked(7).map { it.sum() },
                    weeklyLabels = (0 until 8).map { weekStart.plusWeeks(it.toLong()).let { d -> "${d.dayOfMonth}/${d.monthValue}" } },
                    trendLabels = months.map { it.format(Formats.shortMonth) },
                    trendSpent = trend.map { it.spentPaise.coerceAtLeast(0) },
                    trendIncome = trend.map { it.incomePaise },
                    categories = Insights.byCategory(monthRecords).map { (id, v) -> id?.let { catById[it] }?.let(CategoryUi::from) to v },
                    channels = Insights.byChannel(monthRecords),
                    hasData = monthRecords.isNotEmpty(),
                    week = Insights.weekRecap(records, lastDay, zone),
                    monthRecap = Insights.monthRecap(records, month, today, zone, start),
                    today = today,
                    names = cats.associate { it.id to CategoryUi.from(it) },
                )
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InsightsUiState())

    /** Bills, renewals and repeating transactions in the month shown, for the calendar. */
    val events: StateFlow<Map<LocalDate, List<CalendarEvent>>> = combine(
        choice.shown, repos.recurring.observeAll(), repos.subscriptions.observeAll(), repos.accounts.observeWithBalances(),
    ) { s, rules, subs, accounts ->
        CalendarMath.events(s.start.span(s.month), rules, subs.map { it.subscription }, accounts.map { it.account })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Where the money went in the month shown. */
    val places: StateFlow<PlacesReport?> = combine(choice.shown, repos.transactions.observePlaces()) { s, book ->
        Places.report(book, s.month, s.today, ZoneId.systemDefault(), s.start)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The days picked with "Choose dates". They take the place of the month, which is kept for later; null shows it. */
    val picked: StateFlow<DateSpan?> = spanFlow.map(DateSpan::parse).stateIn(viewModelScope, SharingStarted.Eagerly, DateSpan.parse(spanFlow.value))

    /** What the days [picked] come to. */
    val span: StateFlow<SpanInsights?> = combine(picked, Today.date, repos.monthStart, ::Triple).flatMapLatest { (s, today, start) ->
        if (s == null) flowOf(null)
        else combine(repos.transactions.observeSpendRecords(TimeRange.span(s, ZoneId.systemDefault())), repos.categories.observeAll()) { records, cats ->
            SpanInsights.of(s, today, start, records, cats.map(CategoryUi::from))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Where the money went in the days [picked]. Apart from [span], so it isn't worked out while Top places is off. */
    val spanPlaces: StateFlow<List<PlaceMonth>> = combine(picked, repos.transactions.observePlaces()) { s, book ->
        if (s == null) emptyList() else Places.within(book, TimeRange.span(s, ZoneId.systemDefault()))
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setSpan(span: DateSpan?) { handle["span"] = span?.encode() }

    fun previousMonth() = choice.step(-1)
    fun nextMonth() = choice.step(1)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InsightsScreen(viewModel: InsightsViewModel, contentPadding: PaddingValues, showCalendar: Boolean = true, canShare: Boolean = true, onYear: ((Int) -> Unit)? = null, onPlaces: ((YearMonth) -> Unit)? = null, onPlace: (String, YearMonth) -> Unit = { _, _ -> }, onCategory: ((Long, DateSpan) -> Unit)? = null) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val events by viewModel.events.collectAsStateWithLifecycle()
    // Not collected, so not worked out, while Top places is switched off.
    val places = if (onPlaces != null) viewModel.places.collectAsStateWithLifecycle().value else null
    val picked by viewModel.picked.collectAsStateWithLifecycle()
    val span by viewModel.span.collectAsStateWithLifecycle()
    val spanPlaces = if (onPlaces != null) viewModel.spanPlaces.collectAsStateWithLifecycle().value else emptyList()
    val today by Today.date.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf(false) }
    val datesAnchor = rememberOriginAnchor()
    val stagger = io.github.sharveshar.mnyboxd.ui.components.rememberStagger()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item(key = "title") {
            // As tall as the month switcher, so nothing moves when it goes. With large text on a narrow phone the switcher takes a line of its own.
            FlowRow(
                Modifier.fillMaxWidth().padding(start = Space.gutter, end = Space.xs, top = Space.lg).heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Insights", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                if (picked == null) MonthSwitcher(state.month.format(Formats.monthYear), viewModel::previousMonth, viewModel::nextMonth, canGoNext = !state.isCurrentMonth, detail = Formats.monthDates(state.month, state.start))
            }
        }
        item(key = "dates") {
            FlowRow(Modifier.padding(horizontal = Space.gutter, vertical = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                SelectChip(picked != null, picked?.let { Formats.span(it, today, state.start) } ?: "Choose dates", { choosing = true }, Modifier.originAnchor(datesAnchor), icon = Icons.Rounded.DateRange)
                if (picked != null) SelectChip(false, "Back to months", { viewModel.setSpan(null) })
            }
        }
        if (picked != null) {
            val s = span ?: return@LazyColumn
            if (!s.hasData) {
                item(key = "empty") { EmptyState(Icons.Rounded.Insights, "Nothing in these dates", "No spending or income is recorded for ${s.label}. Pick other dates, or go back to months.") }
                return@LazyColumn
            }
            item(key = "span") { SpanRecapCard(s, Modifier.staggered(stagger, 0).padding(horizontal = Space.gutter, vertical = Space.sm)) }
            breakdown(
                s.span.encode(), s.categories, s.channels, "Refunds cancelled out the spending in these dates.", stagger,
                onCategory = onCategory?.let { open -> { id -> open(id, s.span) } },
                places = if (spanPlaces.isEmpty()) null else { m -> SpanPlacesCard(spanPlaces, s.names, { onPlace(it, state.start.monthOf(s.span.to)) }, m) },
            )
            return@LazyColumn
        }
        val week = state.week
        val monthRecap = state.monthRecap
        if (week != null && monthRecap != null) {
            item(key = "recap") {
                RecapPager(week, monthRecap, state.month, state.today, state.names, Modifier.staggered(stagger, 0).padding(top = Space.md, bottom = Space.sm), canShare = canShare)
            }
        }
        if (onYear != null && !state.loading) {
            item(key = "year") {
                YearEntryRow(state.month.year, running = state.month.year == state.start.monthOf(state.today).year, { onYear(state.month.year) }, Modifier.staggered(stagger, 1).padding(horizontal = Space.gutter, vertical = Space.sm))
            }
        }
        if (!state.loading && !state.hasData) {
            item(key = "empty") {
                EmptyState(Icons.Rounded.Insights, "No activity in ${state.month.format(Formats.month)}", "Insights are built from what you record. Add expenses and income to see trends here.")
            }
        }
        if (showCalendar && !state.loading && state.daily.isNotEmpty()) {
            item(key = "calendar") {
                SpendingCalendarCard(state.month, state.start, state.daily, state.today, events, Modifier.staggered(stagger, 1).padding(horizontal = Space.gutter, vertical = Space.sm), onPrevious = viewModel::previousMonth, onNext = viewModel::nextMonth)
            }
        }
        if (state.hasData) {
            breakdown(
                state.month.toString(), state.categories, state.channels, "Refunds cancelled out this month's spending.", stagger,
                onCategory = onCategory?.let { open -> { id -> open(id, state.start.span(state.month)) } },
                places = if (onPlaces == null || places == null || places.rows.isEmpty()) null
                else { m -> TopPlacesCard(places, state.names, { onPlaces(places.month) }, { onPlace(it, places.month) }, m) },
            )
        }
        item(key = "weekly") {
            SectionHeader("Weekly spending", Modifier.padding(horizontal = Space.gutter, vertical = Space.xs))
            SectionCard(Modifier.padding(horizontal = Space.gutter, vertical = Space.sm)) {
                BarChart(state.weekly, state.weeklyLabels, highlight = 7, height = 110.dp, description = compactAxisDescription("Weekly spending, weeks starting", state.weeklyLabels, state.weekly))
                Spacer(Modifier.height(Space.sm))
                Text("Weeks run Monday to Sunday; labels show each week's start.", style = MaterialTheme.typography.labelSmall, color = Mnyboxd.colors.muted)
            }
        }
        item(key = "trend") {
            SectionHeader("Income vs spending", Modifier.padding(horizontal = Space.gutter, vertical = Space.xs))
            SectionCard(Modifier.padding(horizontal = Space.gutter, vertical = Space.sm)) {
                PairedBarChart(
                    state.trendSpent, state.trendIncome, state.trendLabels,
                    description = "Last six months. " + state.trendLabels.indices.joinToString { i -> "${state.trendLabels[i]}: spent ${Money.format(state.trendSpent[i])}, income ${Money.format(state.trendIncome[i])}" },
                )
            }
        }
    }
    // Opens on the days already picked, or on the month being looked at.
    DateSpanPopup(choosing, datesAnchor, picked ?: state.start.span(state.month), today, state.start, { choosing = false }) {
        viewModel.setSpan(it)
        choosing = false
    }
}

/** By category, Top places and By payment method: the same for a month and for days picked. */
private fun LazyListScope.breakdown(
    /** The month or days shown. A category highlighted in one isn't in the next. */
    period: String,
    categories: List<Pair<CategoryUi?, Long>>,
    channels: List<Pair<PaymentChannel?, Long>>,
    allRefunded: String,
    stagger: StaggerState,
    /** Opens a category's payments. */
    onCategory: ((Long) -> Unit)?,
    places: (@Composable (Modifier) -> Unit)?,
) {
    item(key = "cats") {
        SectionCard(Modifier.staggered(stagger, 2).padding(horizontal = Space.gutter, vertical = Space.sm)) {
            Text("By category", style = MaterialTheme.typography.titleMedium)
            Text(if (onCategory == null) "Tap a slice or a row to focus it" else "Tap a slice to focus it, or a row to see its payments", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
            Spacer(Modifier.height(Space.lg))
            val total = categories.sumOf { it.second }
            if (total > 0) CategoryBreakdown(categories, total, period, onCategory)
            else Text(allRefunded, color = Mnyboxd.colors.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (places != null) item(key = "places") { places(Modifier.staggered(stagger, 3).padding(horizontal = Space.gutter, vertical = Space.sm)) }
    if (channels.isNotEmpty()) {
        item(key = "channels") {
            SectionCard(Modifier.staggered(stagger, 3).padding(horizontal = Space.gutter, vertical = Space.sm)) {
                Text("By payment method", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(Space.sm))
                val total = channels.sumOf { it.second }
                channels.forEach { (ch, v) -> ProportionRow(ch?.label ?: "Not specified", v, total, MaterialTheme.colorScheme.secondary) }
            }
        }
    }
}

/**
 * The spending of a month, or of days picked, by category: a donut whose slices use the theme's validated chart colours
 * in order (largest first), so neighbouring slices are always easy to tell apart, and below it
 * every category with the same colour, its amount and share. The largest [CHART_SLOTS]
 * categories get their own colour; the rest share a grey "Everything else" slice.
 */
@Composable
private fun CategoryBreakdown(categories: List<Pair<CategoryUi?, Long>>, total: Long, period: String, onCategory: ((Long) -> Unit)?) {
    val colors = Mnyboxd.colors.chartPalette
    val other = Mnyboxd.colors.muted
    val haptics = LocalHapticFeedback.current
    var focused by rememberSaveable(period) { mutableStateOf<Int?>(null) }
    val slots = minOf(colors.size, CHART_SLOTS)
    // Only one leftover category: show it by name rather than as "Everything else".
    val own = if (categories.size == slots + 1) slots + 1 else slots
    val top = categories.take(own)
    val rest = categories.drop(own).sumOf { it.second }
    fun colorAt(i: Int) = if (i < slots) colors[i] else other
    val slices = top.mapIndexed { i, (c, v) -> Slice(c?.name ?: "Uncategorised", v, colorAt(i)) } +
        (if (rest > 0) listOf(Slice("Everything else", rest, other)) else emptyList())
    fun focus(i: Int?) {
        if (i != focused) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        focused = i
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        DonutChart(
            slices,
            centerLabel = "Spent",
            centerValue = Money.formatCompact(total),
            selected = focused?.takeIf { it in slices.indices },
            onSelect = ::focus,
        )
    }
    Spacer(Modifier.height(Space.lg))
    categories.forEachIndexed { i, (c, v) ->
        val slice = if (i < top.size) i else top.size
        val color = if (i < top.size) colorAt(i) else other
        ProportionRow(
            c?.name ?: "Uncategorised", v, total, color,
            leading = { IconBadge(CategoryIcons.forKey(c?.iconKey), color, size = 32.dp) },
            emphasised = focused == null || focused == slice,
            onClickLabel = if (c != null && onCategory != null) "See its payments" else null,
            // Spending without a category can't be filtered for, so its row only stands out.
            onClick = { if (c != null && onCategory != null) onCategory(c.id) else focus(if (focused == slice) null else slice) },
        )
    }
}

/** Categories that get their own colour in the breakdown; the rest share "Everything else". */
private const val CHART_SLOTS = 6
