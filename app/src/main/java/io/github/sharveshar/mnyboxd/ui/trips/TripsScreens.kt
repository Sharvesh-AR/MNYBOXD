// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.trips

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.core.money.AmountInput
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.core.time.SelectableRange
import io.github.sharveshar.mnyboxd.data.db.TransactionRow
import io.github.sharveshar.mnyboxd.data.db.TripEntity
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.data.repo.TripInput
import io.github.sharveshar.mnyboxd.data.repo.TripSummary
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.currency.Currencies
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.common.Today
import io.github.sharveshar.mnyboxd.ui.components.AmountField
import io.github.sharveshar.mnyboxd.ui.components.BudgetBar
import io.github.sharveshar.mnyboxd.ui.components.CalendarPicker
import io.github.sharveshar.mnyboxd.ui.components.EmptyState
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.components.TransactionListItem
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import io.github.sharveshar.mnyboxd.domain.insights.BudgetLevel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

class TripsViewModel(repos: Repositories) : ViewModel() {
    val trips: StateFlow<List<TripSummary>?> = repos.trips.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

private fun dates(t: TripEntity, today: LocalDate): String {
    val start = LocalDate.parse(t.startDate)
    val end = t.endDate?.let(LocalDate::parse)
    return when {
        end == null -> "From ${Formats.relativeDay(start, today)}"
        else -> "${Formats.relativeDay(start, today)} – ${Formats.relativeDay(end, today)}"
    }
}

@Composable
fun TripsScreen(viewModel: TripsViewModel, onBack: () -> Unit, onOpen: (Long) -> Unit, onAdd: () -> Unit) {
    val trips by viewModel.trips.collectAsStateWithLifecycle()
    val today by Today.date.collectAsStateWithLifecycle()
    SubScreen("Trips", onBack, actions = { IconButton(onClick = onAdd) { Icon(Icons.Rounded.Add, contentDescription = "New trip") } }) {
        val list = trips ?: return@SubScreen
        LazyColumn(Modifier.weight(1f)) {
            if (list.isEmpty()) {
                item {
                    EmptyState(
                        Icons.Rounded.FlightTakeoff,
                        "No trips yet",
                        "Start a trip and what you add while it's on is counted towards it, in rupees and in the local currency.",
                        action = { Button(onClick = onAdd) { Text("Start a trip") } },
                    )
                }
            }
            items(list, key = { it.trip.id }) { t ->
                SectionCard(Modifier.animateItem().padding(horizontal = Space.gutter, vertical = Space.xs), padding = Space.lg, onClick = { onOpen(t.trip.id) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(Icons.Rounded.FlightTakeoff, if (t.isOn(today)) MaterialTheme.colorScheme.primary else Mnyboxd.colors.muted, size = 36.dp)
                        Spacer(Modifier.width(Space.md))
                        Column(Modifier.weight(1f)) {
                            Text(t.trip.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                (if (t.isOn(today)) "On now · " else if (t.trip.archived) "Archived · " else "") + dates(t.trip, today) + (t.trip.currency?.let { " · $it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(Money.format(t.spentPaise), style = MaterialTheme.typography.bodyLarge)
                    }
                    t.trip.budgetPaise?.let { b ->
                        Spacer(Modifier.height(Space.sm))
                        BudgetBar((t.spentPaise.toFloat() / b).coerceIn(0f, 1f), level(t.spentPaise, b))
                    }
                }
            }
            item { Spacer(Modifier.height(Space.xxxl)) }
        }
    }
}

private fun level(spent: Long, budget: Long): BudgetLevel = when {
    spent > budget -> BudgetLevel.EXCEEDED
    spent * 100 >= budget * 80 -> BudgetLevel.WARNING
    else -> BudgetLevel.OK
}

@Composable
fun TripsEntryRow(trips: List<TripSummary>?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val today = LocalDate.now()
    val on = trips.orEmpty().firstOrNull { it.isOn(today) }
    val subtitle = when {
        on != null -> "${on.trip.name} is on · ${Money.format(on.spentPaise)} so far"
        trips.orEmpty().isNotEmpty() -> "${trips.orEmpty().size} trips · what each one cost"
        else -> "Count a trip's spending, in any currency"
    }
    SectionCard(modifier.semantics(mergeDescendants = true) { contentDescription = "Trips, $subtitle" }, padding = Space.lg, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.FlightTakeoff, MaterialTheme.colorScheme.primary, size = 36.dp)
            Spacer(Modifier.width(Space.md))
            Column(Modifier.weight(1f)) {
                Text("Trips", style = MaterialTheme.typography.bodyLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Mnyboxd.colors.muted)
        }
    }
}

// --- One trip --------------------------------------------------------------------------------

@Immutable
data class TripDetailState(
    val trip: TripEntity? = null,
    val rows: List<TransactionRow> = emptyList(),
    val spentPaise: Long = 0,
    /** Spent in the trip's currency, from what was typed in it (hundredths). */
    val spentForeign: Long = 0,
    val byCategory: List<Pair<String, Long>> = emptyList(),
)

class TripDetailViewModel(private val repos: Repositories, handle: SavedStateHandle) : ViewModel() {
    private val id = handle.get<Long>("id") ?: 0L
    val state: StateFlow<TripDetailState> = combine(repos.trips.observe(id), repos.trips.observeTransactions(id)) { trip, rows ->
        fun net(r: TransactionRow) = when (r.type) { TransactionType.EXPENSE -> r.amountPaise; TransactionType.REFUND -> -r.amountPaise; else -> 0 }
        fun netForeign(r: TransactionRow) = if (r.foreignCurrency != trip?.currency || r.foreignAmount == null) 0 else when (r.type) {
            TransactionType.EXPENSE -> r.foreignAmount; TransactionType.REFUND -> -r.foreignAmount; else -> 0
        }
        TripDetailState(
            trip, rows, rows.sumOf(::net), rows.sumOf(::netForeign),
            rows.groupBy { it.categoryName ?: "Other" }.map { (k, v) -> k to v.sumOf(::net) }.filter { it.second > 0 }.sortedByDescending { it.second },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TripDetailState())

    fun delete(onDone: () -> Unit) = viewModelScope.launch { repos.trips.delete(id); onDone() }
    fun setArchived(on: Boolean) = viewModelScope.launch { repos.trips.setArchived(id, on) }
}

@Composable
fun TripDetailScreen(viewModel: TripDetailViewModel, onBack: () -> Unit, onEdit: (Long) -> Unit, onOpenTransaction: (Long) -> Unit) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val today by Today.date.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf(false) }
    val anchor = rememberOriginAnchor()
    val trip = s.trip
    SubScreen(trip?.name ?: "Trip", onBack, actions = {
        if (trip != null) {
            IconButton(onClick = { onEdit(trip.id) }) { Icon(Icons.Rounded.Edit, contentDescription = "Edit trip") }
            IconButton(onClick = { confirm = true }, modifier = Modifier.originAnchor(anchor)) { Icon(Icons.Rounded.Delete, contentDescription = "Delete trip") }
        }
    }) {
        if (trip == null) return@SubScreen
        LazyColumn(Modifier.weight(1f)) {
            item {
                SectionCard(Modifier.padding(horizontal = Space.gutter, vertical = Space.md)) {
                    Text(dates(trip, today), style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                    Spacer(Modifier.height(Space.xs))
                    Text(Money.format(s.spentPaise), style = MaterialTheme.typography.headlineMedium)
                    if (trip.currency != null && s.spentForeign != 0L) {
                        Text("${Currencies.format(trip.currency, s.spentForeign)} paid in ${trip.currency}", style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted)
                    }
                    val days = ((trip.endDate?.let(LocalDate::parse)?.let { minOf(it, today) } ?: today).toEpochDay() - LocalDate.parse(trip.startDate).toEpochDay() + 1).coerceAtLeast(1)
                    if (s.spentPaise > 0) Text("${Money.format(s.spentPaise / days)} a day over $days ${if (days == 1L) "day" else "days"}", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                    trip.budgetPaise?.let { b ->
                        Spacer(Modifier.height(Space.md))
                        BudgetBar((s.spentPaise.toFloat() / b).coerceIn(0f, 1f), level(s.spentPaise, b))
                        Spacer(Modifier.height(Space.xs))
                        Text(
                            if (s.spentPaise <= b) "${Money.format(b - s.spentPaise)} left of ${Money.format(b)}" else "${Money.format(s.spentPaise - b)} over the ${Money.format(b)} budget",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (s.spentPaise > b) Mnyboxd.colors.negative else Mnyboxd.colors.muted,
                        )
                    }
                }
            }
            if (s.byCategory.isNotEmpty()) {
                item {
                    SectionCard(Modifier.padding(horizontal = Space.gutter, vertical = Space.xs)) {
                        Text("By category", style = MaterialTheme.typography.titleMedium)
                        s.byCategory.forEach { (name, v) ->
                            Row(Modifier.fillMaxWidth().padding(top = Space.sm)) {
                                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Text(Money.format(v), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
            if (s.rows.isEmpty()) {
                item {
                    Text(
                        "Nothing yet. While the trip is on, Quick Add puts what you add in it; you can also pick the trip under Details.",
                        style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted, modifier = Modifier.padding(Space.gutter),
                    )
                }
            }
            items(s.rows, key = { it.id }) { r -> TransactionListItem(r, onClick = { onOpenTransaction(r.id) }) }
            item {
                TextButton(onClick = { viewModel.setArchived(!trip.archived) }, modifier = Modifier.padding(Space.gutter)) { Text(if (trip.archived) "Bring back" else "Archive this trip") }
                Spacer(Modifier.height(Space.xxxl))
            }
        }
    }
    OriginPopup(visible = confirm, anchor = anchor, onDismissRequest = { confirm = false }) {
        Column(Modifier.padding(Space.xl)) {
            Text("Delete this trip?", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(Space.sm))
            Text("Its transactions stay; they just won't be part of a trip.", style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.align(Alignment.End).padding(top = Space.lg)) {
                TextButton(onClick = { confirm = false }) { Text("Keep it") }
                TextButton(onClick = { confirm = false; viewModel.delete(onBack) }) { Text("Delete", color = Mnyboxd.colors.negative) }
            }
        }
    }
}

// --- Editing ---------------------------------------------------------------------------------

@Immutable
data class TripEditState(
    val name: String = "",
    val currency: String? = null,
    val start: LocalDate = LocalDate.now(),
    val end: LocalDate? = null,
    val budgetText: String = "",
    val editing: Boolean = false,
    val error: String? = null,
)

class TripEditViewModel(private val repos: Repositories, handle: SavedStateHandle) : ViewModel() {
    private val id = handle.get<Long>("id")?.takeIf { it > 0 }
    private val _state = MutableStateFlow(TripEditState(editing = id != null))
    val state: StateFlow<TripEditState> = _state
    private val _done = Channel<Unit>(Channel.BUFFERED)
    val done = _done.receiveAsFlow()

    init {
        if (id != null) viewModelScope.launch {
            repos.trips.observe(id).first()?.let { t ->
                _state.value = _state.value.copy(
                    name = t.name, currency = t.currency, start = LocalDate.parse(t.startDate), end = t.endDate?.let(LocalDate::parse),
                    budgetText = t.budgetPaise?.let { AmountInput.fromPaise(it).text }.orEmpty(),
                )
            }
        }
    }

    fun setName(v: String) { _state.value = _state.value.copy(name = v.take(60), error = null) }
    fun setCurrency(v: String?) { _state.value = _state.value.copy(currency = v) }
    fun setStart(v: LocalDate) { _state.value = _state.value.copy(start = v, end = _state.value.end?.takeIf { !it.isBefore(v) }) }
    fun setEnd(v: LocalDate?) { _state.value = _state.value.copy(end = v) }
    fun setBudget(v: String) { _state.value = _state.value.copy(budgetText = v) }

    fun save() {
        val s = _state.value
        val budget = s.budgetText.replace(",", "").takeIf { it.isNotBlank() }?.let { AmountInput(it).paise ?: -1L }
        if (budget == -1L) { _state.value = s.copy(error = "Enter a budget, or leave it empty"); return }
        val input = TripInput(s.name, s.currency, s.start, s.end, budget)
        viewModelScope.launch {
            when (val r = if (id == null) repos.trips.create(input) else repos.trips.update(id, input)) {
                is WriteResult.Ok -> _done.send(Unit)
                is WriteResult.Rejected -> _state.value = _state.value.copy(error = r.reason)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TripEditScreen(viewModel: TripEditViewModel, onClose: () -> Unit) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val today by Today.date.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf<String?>(null) }
    val startAnchor = rememberOriginAnchor()
    val endAnchor = rememberOriginAnchor()
    LaunchedEffect(Unit) { viewModel.done.collect { onClose() } }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Close without saving") }
            Text(if (s.editing) "Edit trip" else "New trip", style = MaterialTheme.typography.titleMedium)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            OutlinedTextField(
                value = s.name, onValueChange = viewModel::setName, label = { Text("Name") }, placeholder = { Text("e.g. Goa, Dubai 2027") },
                singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words), modifier = Modifier.fillMaxWidth(),
            )
            Column {
                Text("Dates", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
                Spacer(Modifier.height(Space.sm))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    OutlinedButton(onClick = { picking = "start" }, modifier = Modifier.originAnchor(startAnchor)) { Text("From " + Formats.relativeDay(s.start, today)) }
                    OutlinedButton(onClick = { picking = "end" }, modifier = Modifier.originAnchor(endAnchor)) { Text(s.end?.let { "To " + Formats.relativeDay(it, today) } ?: "No end yet") }
                }
            }
            Column {
                Text("Currency spent in", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
                Spacer(Modifier.height(Space.sm))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    SelectChip(s.currency == null, "₹ Rupees", { viewModel.setCurrency(null) })
                    Currencies.ALL.forEach { c -> SelectChip(s.currency == c.code, "${c.symbol} ${c.code}", { viewModel.setCurrency(c.code) }) }
                }
                Spacer(Modifier.height(Space.xs))
                Text("Quick Add then offers this currency while the trip is on. You type the rate from your card statement or exchange receipt.", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
            }
            AmountField(s.budgetText, viewModel::setBudget, "Budget in rupees (optional)")
            s.error?.let { Text(it, color = Mnyboxd.colors.negative) }
            Spacer(Modifier.height(Space.lg))
        }
        Button(onClick = viewModel::save, modifier = Modifier.fillMaxWidth().padding(Space.gutter).height(56.dp), shape = RoundedCornerShape(18.dp)) {
            Text(if (s.editing) "Save changes" else "Start the trip", style = MaterialTheme.typography.titleMedium)
        }
    }
    OriginPopup(visible = picking != null, anchor = if (picking == "end") endAnchor else startAnchor, onDismissRequest = { picking = null }) {
        val forEnd = picking == "end"
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = Space.lg)) {
            Text(if (forEnd) "Last day" else "First day", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Space.xl))
            CalendarPicker(
                selected = if (forEnd) s.end ?: s.start else s.start,
                today = today,
                range = if (forEnd) SelectableRange(s.start, today.plusYears(3)) else SelectableRange(today.minusYears(5), today.plusYears(3)),
                onSelect = { if (forEnd) viewModel.setEnd(it) else viewModel.setStart(it); picking = null },
            )
            Row(Modifier.align(Alignment.End).padding(end = Space.lg)) {
                if (forEnd && s.end != null) TextButton(onClick = { viewModel.setEnd(null); picking = null }) { Text("No end yet") }
                TextButton(onClick = { picking = null }) { Text("Cancel") }
            }
        }
    }
}
