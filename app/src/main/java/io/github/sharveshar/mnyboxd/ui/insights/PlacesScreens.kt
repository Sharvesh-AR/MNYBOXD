// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.insights

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.data.db.TransactionRow
import io.github.sharveshar.mnyboxd.domain.insights.Place
import io.github.sharveshar.mnyboxd.domain.insights.PlaceMonth
import io.github.sharveshar.mnyboxd.domain.insights.Places
import io.github.sharveshar.mnyboxd.domain.insights.PlacesReport
import io.github.sharveshar.mnyboxd.domain.insights.range
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.common.CategoryUi
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.common.MonthChoice
import io.github.sharveshar.mnyboxd.ui.common.Today
import io.github.sharveshar.mnyboxd.ui.components.BarChart
import io.github.sharveshar.mnyboxd.ui.components.CategoryIcons
import io.github.sharveshar.mnyboxd.ui.components.EmptyState
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.MonthSwitcher
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.components.TransactionListItem
import io.github.sharveshar.mnyboxd.ui.theme.AmountStyle
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

object PlacesWords {
    fun times(n: Int) = if (n == 1) "Once" else "$n times"

    /** "11 times · ₹800 more"; nothing to compare with says only how often. */
    fun row(m: PlaceMonth): String = times(m.times) + when {
        m.beforePaise == 0L -> ""
        m.spentPaise > m.beforePaise -> " · ${Money.format(m.spentPaise - m.beforePaise)} more"
        m.spentPaise < m.beforePaise -> " · ${Money.format(m.beforePaise - m.spentPaise)} less"
        else -> " · same as before"
    }

    fun comparison(r: PlacesReport): String {
        val before = r.month.minusMonths(1).format(Formats.month)
        return if (r.sameDays) "More or less than the same days of $before" else "More or less than $before"
    }

    fun unnoted(r: PlacesReport): String? =
        if (r.unnotedPaise <= 0) null
        else "${Money.format(r.unnotedPaise)} in ${if (r.unnotedTimes == 1) "1 payment" else "${r.unnotedTimes} payments"} had no note, so it isn't here. A word like \"Swiggy\" is enough."
}

/** Insights' card: the month's biggest places. */
@Composable
fun TopPlacesCard(report: PlacesReport, names: Map<Long, CategoryUi>, onSeeAll: () -> Unit, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    SectionCard(modifier) {
        Text("Top places", style = MaterialTheme.typography.titleMedium)
        Text(PlacesWords.comparison(report), style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
        Spacer(Modifier.height(Space.sm))
        report.rows.take(CARD_ROWS).forEach { PlaceRow(it, names, onOpen) }
        TextButton(onClick = onSeeAll, modifier = Modifier.align(Alignment.End)) {
            Text(if (report.rows.size > CARD_ROWS) "See all ${report.rows.size}" else "See more")
        }
    }
}

/** The same for days picked. They have no list of their own, so the card itself opens up to every place. */
@Composable
fun SpanPlacesCard(rows: List<PlaceMonth>, names: Map<Long, CategoryUi>, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    var all by rememberSaveable { mutableStateOf(false) }
    SectionCard(modifier) {
        Text("Top places", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(Space.sm))
        (if (all) rows else rows.take(CARD_ROWS)).forEach { PlaceRow(it, names, onOpen) }
        if (rows.size > CARD_ROWS) {
            TextButton(onClick = { all = !all }, modifier = Modifier.align(Alignment.End)) { Text(if (all) "Show fewer" else "Show all ${rows.size}") }
        }
    }
}

private const val CARD_ROWS = 5

@Composable
private fun PlaceRow(m: PlaceMonth, names: Map<Long, CategoryUi>, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "See every payment") { onOpen(m.place.key) }
            .semantics(mergeDescendants = true) {}
            .heightIn(min = 56.dp)
            .padding(vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val palette = Mnyboxd.colors.categoryPalette
        val category = m.place.categoryId?.let(names::get)
        IconBadge(CategoryIcons.forKey(category?.iconKey), palette[(category?.colorIndex ?: 9).coerceIn(0, palette.lastIndex)], size = 36.dp)
        Spacer(Modifier.width(Space.md))
        Column(Modifier.weight(1f)) {
            Text(m.place.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(PlacesWords.row(m), style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
        }
        Spacer(Modifier.width(Space.md))
        Text(Money.format(m.spentPaise), style = AmountStyle.compact)
    }
}

// --- The whole list ----------------------------------------------------------------------------

@Immutable
data class PlacesUiState(val report: PlacesReport? = null, val names: Map<Long, CategoryUi> = emptyMap(), val isCurrentMonth: Boolean = true, val start: MonthStart = MonthStart.FIRST)

class PlacesViewModel(repos: Repositories, handle: SavedStateHandle) : ViewModel() {
    private val choice = MonthChoice(handle, repos.monthStart)

    val state: StateFlow<PlacesUiState> = combine(repos.transactions.observePlaces(), repos.categories.observeAll(), choice.shown) { book, cats, s ->
        PlacesUiState(Places.report(book, s.month, s.today, ZoneId.systemDefault(), s.start), cats.associate { it.id to CategoryUi.from(it) }, s.month >= s.current, s.start)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlacesUiState())

    fun step(months: Long) = choice.step(months)
}

/** Insights → Top places: every place in a month, by money or by how often. */
@Composable
fun PlacesScreen(viewModel: PlacesViewModel, onBack: () -> Unit, onOpen: (String, YearMonth) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var often by rememberSaveable { mutableStateOf(false) }
    SubScreen("Top places", onBack) {
        val r = state.report ?: return@SubScreen
        val rows = if (often) r.rows.sortedByDescending { it.times } else r.rows
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.gutter, end = Space.gutter, bottom = Space.xxxl)) {
            item(key = "month") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    MonthSwitcher(r.month.format(Formats.monthYear), { viewModel.step(-1) }, { viewModel.step(1) }, canGoNext = !state.isCurrentMonth, detail = Formats.monthDates(r.month, state.start))
                }
            }
            if (rows.isEmpty()) {
                item(key = "empty") {
                    EmptyState(Icons.Rounded.Storefront, "No places in ${r.month.format(Formats.month)}", PlacesWords.unnoted(r) ?: "Type a short note when you add an expense, like \"Swiggy\" or \"Tea\", and it shows up here.")
                }
            } else {
                item(key = "sort") {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        SelectChip(!often, "Most spent", { often = false })
                        SelectChip(often, "Most often", { often = true })
                    }
                    Text(PlacesWords.comparison(r), style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, modifier = Modifier.padding(vertical = Space.sm))
                }
                items(rows, key = { "p:" + it.place.key }) { m -> PlaceRow(m, state.names, { onOpen(it, r.month) }, Modifier.animateItem()) }
                item(key = "notes") {
                    Text(
                        listOfNotNull(PlacesWords.unnoted(r), "\"Swiggy dinner\" counts with \"Swiggy\" when you've used both in the same category.").joinToString("\n\n"),
                        style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, modifier = Modifier.padding(vertical = Space.lg),
                    )
                }
            }
        }
    }
}

// --- One place ---------------------------------------------------------------------------------

@Immutable
data class PlaceUiState(
    val loading: Boolean = true,
    val place: Place? = null,
    val month: YearMonth = YearMonth.now(),
    val start: MonthStart = MonthStart.FIRST,
    val spent: Long = 0,
    val times: Int = 0,
    /** What a payment usually comes to, over all of them. */
    val average: Long = 0,
    val yearPaise: Long = 0,
    val yearTimes: Int = 0,
    val monthly: List<Pair<YearMonth, Long>> = emptyList(),
    val rows: List<TransactionRow> = emptyList(),
    val more: Int = 0,
)

@OptIn(ExperimentalCoroutinesApi::class)
class PlaceViewModel(repos: Repositories, key: String, private val month: YearMonth) : ViewModel() {
    val state: StateFlow<PlaceUiState> = combine(repos.transactions.observePlaces(), Today.date, repos.monthStart) { book, today, start -> Triple(book.find(key), today, start) }
        .flatMapLatest { (place, today, start) ->
            if (place == null) flowOf(PlaceUiState(loading = false, month = month))
            else repos.transactions.observeRows(place.records.take(MAX_ROWS).map { it.id }).map { rows -> build(place, today, start, rows) }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlaceUiState(month = month))

    private fun build(place: Place, today: LocalDate, start: MonthStart, rows: List<TransactionRow>): PlaceUiState {
        val zone = ZoneId.systemDefault()
        val now = place.records.filter { it.occurredAt in start.range(month, zone) }
        val from = today.minusYears(1).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val to = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val year = place.records.filter { it.occurredAt in from until to }
        val paid = place.records.filter { it.type == TransactionType.EXPENSE }
        return PlaceUiState(
            loading = false, place = place, month = month, start = start,
            spent = Places.net(now), times = Places.times(now),
            average = if (paid.isEmpty()) 0 else paid.sumOf { it.amountPaise } / paid.size,
            yearPaise = Places.net(year), yearTimes = Places.times(year),
            monthly = Places.monthly(place, month, 6, zone, start),
            rows = rows, more = place.records.size - minOf(place.records.size, MAX_ROWS),
        )
    }

    private companion object { const val MAX_ROWS = 300 }
}

@Composable
fun PlaceScreen(viewModel: PlaceViewModel, onBack: () -> Unit, onOpenTransaction: (Long) -> Unit) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    SubScreen(s.place?.name ?: "Place", onBack) {
        if (s.loading) return@SubScreen
        if (s.place == null) {
            EmptyState(Icons.Rounded.Storefront, "Nothing here any more", "The payments with this note were changed or deleted.")
            return@SubScreen
        }
        val c = Mnyboxd.colors
        val zone = ZoneId.systemDefault()
        val months = s.rows.groupBy { s.start.monthOf(Instant.ofEpochMilli(it.occurredAt).atZone(zone).toLocalDate()) }
        fun named(m: YearMonth) = listOfNotNull(m.format(Formats.monthYear), Formats.monthDates(m, s.start)).joinToString(" · ")
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.xxxl)) {
            item(key = "hero") {
                SectionCard(Modifier.padding(horizontal = Space.gutter, vertical = Space.sm), padding = Space.xl) {
                    Text(named(s.month), style = MaterialTheme.typography.labelLarge, color = c.muted)
                    Text(Money.format(s.spent), style = MaterialTheme.typography.displaySmall)
                    Text(
                        (if (s.times == 0) "No payments" else PlacesWords.times(s.times)) + " · usually about ${Money.format(roundToRupee(s.average))}",
                        style = MaterialTheme.typography.bodyMedium, color = c.muted,
                    )
                    if (s.yearTimes > 0) {
                        Spacer(Modifier.height(Space.md))
                        Text("${Money.format(s.yearPaise)} in the last 12 months, ${PlacesWords.times(s.yearTimes).lowercase()}", style = MaterialTheme.typography.bodyMedium)
                    }
                    Spacer(Modifier.height(Space.lg))
                    BarChart(
                        s.monthly.map { it.second }, s.monthly.map { it.first.format(Formats.shortMonth) }, highlight = s.monthly.lastIndex, height = 110.dp,
                        description = "Month by month. " + s.monthly.joinToString { (m, v) -> "${m.format(Formats.month)}: ${Money.format(v)}" },
                    )
                }
            }
            months.forEach { (m, rows) ->
                item(key = "m:$m") {
                    Text(named(m), style = MaterialTheme.typography.titleSmall, color = c.muted, modifier = Modifier.padding(start = Space.gutter, end = Space.gutter, top = Space.lg, bottom = Space.xs))
                }
                items(rows, key = { it.id }) { r ->
                    Column {
                        TransactionListItem(r, onClick = { onOpenTransaction(r.id) }, showTime = false, date = Instant.ofEpochMilli(r.occurredAt).atZone(zone).format(Formats.dayHeader))
                    }
                }
            }
            if (s.more > 0) {
                item(key = "more") {
                    Text("And ${s.more} older. Search Activity to see them all.", style = MaterialTheme.typography.bodySmall, color = c.muted, modifier = Modifier.padding(Space.gutter))
                }
            }
        }
    }
}

/** "About ₹296", not "about ₹295.71". */
private fun roundToRupee(paise: Long) = if (paise < 100) paise else (paise + 50) / 100 * 100
