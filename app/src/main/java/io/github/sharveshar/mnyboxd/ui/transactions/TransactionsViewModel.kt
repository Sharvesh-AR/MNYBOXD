// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.transactions

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.data.db.TransactionRow
import io.github.sharveshar.mnyboxd.data.repo.BulkResult
import io.github.sharveshar.mnyboxd.data.repo.BulkUndo
import io.github.sharveshar.mnyboxd.data.repo.TransactionFilter
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.common.AccountUi
import io.github.sharveshar.mnyboxd.ui.common.CategoryUi
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.common.Today
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.stateIn
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.core.time.DateSpan
import io.github.sharveshar.mnyboxd.domain.insights.TimeRange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class DatePreset(val label: String) {
    ALL("All time"), THIS_MONTH("This month"), LAST_MONTH("Last month"), LAST_3_MONTHS("Last 3 months"), THIS_YEAR("This year"),
    /** Any days, picked from the calendar: [TransactionsUiState.span]. */
    CUSTOM("Choose dates");

    /** The days it means today, or null for all of them ([CUSTOM] has its own). */
    fun days(today: LocalDate, start: MonthStart): DateSpan? {
        val month = start.monthOf(today)
        return when (this) {
            ALL, CUSTOM -> null
            THIS_MONTH -> start.span(month)
            LAST_MONTH -> start.span(month.minusMonths(1))
            LAST_3_MONTHS -> DateSpan(start.first(month.minusMonths(2)), start.last(month))
            THIS_YEAR -> start.year(month.year)
        }
    }

    /** "This month", with its days when months don't start on the 1st. */
    fun option(today: LocalDate, start: MonthStart): String =
        listOfNotNull(label, days(today, start)?.takeUnless { start.isCalendar }?.let { Formats.span(it, today, start) }).joinToString(" · ")
}

/** A category and dates for Activity to show, from a row in Insights. */
data class ActivityFilter(val categoryId: Long, val span: DateSpan)

/** What Activity should open on, from outside. Taken once, in place of the filters it had. */
object ActivityRequest {
    val filter = MutableStateFlow<ActivityFilter?>(null)
}

@Immutable
data class DayGroup(val date: LocalDate, val label: String, val netPaise: Long, val rows: List<TransactionRow>)

@Immutable
data class TransactionsUiState(
    val loading: Boolean = true,
    val groups: List<DayGroup> = emptyList(),
    val query: String = "",
    val type: TransactionType? = null,
    val accountId: Long? = null,
    val categoryId: Long? = null,
    val datePreset: DatePreset = DatePreset.ALL,
    /** The days picked, with [DatePreset.CUSTOM]. */
    val span: DateSpan? = null,
    /** The day months start on. */
    val start: MonthStart = MonthStart.FIRST,
    /** What the dates shown are called; null for all time. */
    val dateLabel: String? = null,
    val accounts: List<AccountUi> = emptyList(),
    val categories: List<CategoryUi> = emptyList(),
    val totalCount: Int = 0,
    val truncated: Boolean = false,
    val tripId: Long? = null,
    val minPaise: Long? = null,
    val maxPaise: Long? = null,
    /** Trips to filter by (only when there are any). */
    val trips: List<io.github.sharveshar.mnyboxd.data.db.TripEntity> = emptyList(),
) {
    val hasFilters get() = query.isNotBlank() || type != null || accountId != null || categoryId != null || datePreset != DatePreset.ALL || tripId != null || minPaise != null || maxPaise != null
    val amountLabel: String? get() = when {
        minPaise != null && maxPaise != null -> "${Money.formatCompact(minPaise)}–${Money.formatCompact(maxPaise)}"
        minPaise != null -> "Over ${Money.formatCompact(minPaise)}"
        maxPaise != null -> "Under ${Money.formatCompact(maxPaise)}"
        else -> null
    }
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class TransactionsViewModel(
    private val repos: Repositories,
    private val handle: SavedStateHandle,
    /** When set, the list is locked to one account (account detail screen). */
    private val fixedAccountId: Long? = null,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) : ViewModel() {
    private val queryFlow = handle.getStateFlow(KEY_QUERY, "")
    private val typeFlow = handle.getStateFlow<String?>(KEY_TYPE, null)
    private val accountFlow = handle.getStateFlow<Long?>(KEY_ACCOUNT, fixedAccountId)
    private val categoryFlow = handle.getStateFlow<Long?>(KEY_CATEGORY, null)
    /** A preset's name, or the days picked (DateSpan.encode): one value, so the two never disagree. */
    private val datesFlow = handle.getStateFlow(KEY_PRESET, DatePreset.ALL.name)
    private val tripFlow = handle.getStateFlow<Long?>(KEY_TRIP, null)
    private val minFlow = handle.getStateFlow<Long?>(KEY_MIN, null)
    private val maxFlow = handle.getStateFlow<Long?>(KEY_MAX, null)

    private data class Extra(val tripId: Long?, val min: Long?, val max: Long?)
    private data class Dates(val picked: String, val today: LocalDate, val start: MonthStart)
    private data class Criteria(val query: String, val type: TransactionType?, val accountId: Long?, val categoryId: Long?, val preset: DatePreset, val span: DateSpan?, val today: LocalDate, val start: MonthStart, val extra: Extra = Extra(null, null, null))

    private val criteria = combine(
        // Typed text is debounced; an empty query (first load, cleared search) applies immediately.
        queryFlow.debounce { if (it.isEmpty()) 0L else 180L }.distinctUntilChanged(),
        typeFlow, accountFlow, categoryFlow,
        combine(combine(datesFlow, Today.date, repos.monthStart, ::Dates), combine(tripFlow, minFlow, maxFlow, ::Extra), ::Pair),
    ) { q, t, a, c, (picked, extra) ->
        val (dates, today, start) = picked
        val span = DateSpan.parse(dates)
        val preset = if (span != null) DatePreset.CUSTOM else DatePreset.entries.firstOrNull { it.name == dates && it != DatePreset.CUSTOM } ?: DatePreset.ALL
        Criteria(q, t?.let { runCatching { TransactionType.valueOf(it) }.getOrNull() }, a, c, preset, span, today, start, extra)
    }

    val state: StateFlow<TransactionsUiState> = criteria.flatMapLatest { cr ->
        val (from, to) = range(cr.span ?: cr.preset.days(cr.today, cr.start))
        combine(
            repos.transactions.observeFiltered(TransactionFilter(cr.type, cr.accountId, cr.categoryId, from, to, cr.query, cr.extra.tripId, cr.extra.min, cr.extra.max), LIMIT),
            repos.accounts.observeWithBalances().map(AccountUi::from),
            repos.categories.observeAll(),
            queryFlow,
            repos.trips.observeAll(),
        ) { rows, accounts, cats, liveQuery, trips ->
            TransactionsUiState(
                loading = false,
                groups = group(rows, cr.today),
                query = liveQuery,
                type = cr.type,
                accountId = cr.accountId,
                categoryId = cr.categoryId,
                datePreset = cr.preset,
                span = cr.span,
                start = cr.start,
                dateLabel = cr.span?.let { Formats.span(it, cr.today, cr.start) } ?: cr.preset.takeIf { it != DatePreset.ALL }?.label,
                accounts = accounts,
                categories = cats.map(CategoryUi::from),
                totalCount = rows.size,
                truncated = rows.size >= LIMIT,
                tripId = cr.extra.tripId,
                minPaise = cr.extra.min,
                maxPaise = cr.extra.max,
                trips = trips.map { it.trip },
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TransactionsUiState())

    private val picked = MutableStateFlow<Set<Long>>(emptySet())

    /** What's chosen, for a change to many at once. Only ever rows the list shows: what a filter hides is let go. */
    val selection: StateFlow<Selection> = combine(state, picked, repos.categories.observeAll()) { s, ids, categories ->
        if (ids.isEmpty()) return@combine Selection()
        val shown = s.groups.flatMap { it.rows }
        val rows = shown.filter { it.id in ids }
        if (!s.loading && rows.size < ids.size) picked.value = rows.mapTo(HashSet()) { it.id }
        val out = rows.any { it.type == TransactionType.EXPENSE || it.type == TransactionType.REFUND }
        val income = rows.any { it.type == TransactionType.INCOME }
        val ledger = repos.loans.ledgerAccountId()
        Selection(
            ids = rows.mapTo(HashSet()) { it.id },
            netPaise = rows.sumOf(::signed),
            all = rows.size == shown.size,
            categories = categories.filter { !it.archived && if (it.kind == CategoryKind.INCOME) income else out }
                .map { it.id to if (out && income && it.kind == CategoryKind.INCOME) "${it.name} (income)" else it.name },
            trips = s.trips.filter { !it.archived },
            accounts = s.accounts.filter { !it.archived && it.id != ledger },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Selection())

    fun toggle(id: Long) { picked.update { if (id in it) it - id else it + id } }
    fun selectAll() { picked.value = state.value.groups.flatMapTo(HashSet()) { g -> g.rows.map { it.id } } }
    fun clearSelection() { picked.value = emptySet() }

    suspend fun changeCategory(id: Long): BulkResult = withSelected { repos.bulk.setCategory(it, id) }
    suspend fun changeTrip(id: Long?): BulkResult = withSelected { repos.bulk.setTrip(it, id) }
    suspend fun changeAccount(id: Long): BulkResult = withSelected { repos.bulk.setAccount(it, id) }
    suspend fun deleteSelected(): BulkResult = withSelected { repos.bulk.delete(it) }
    suspend fun undo(undo: BulkUndo): Int = repos.bulk.undo(undo)

    /** Exactly what the bar counts, and nothing is chosen afterwards. */
    private suspend fun withSelected(change: suspend (Set<Long>) -> BulkResult): BulkResult =
        change(selection.value.ids).also { clearSelection() }

    private val starts = Channel<Unit>(Channel.CONFLATED)

    /** Once for each [ActivityRequest]: the list starts again from the top. */
    val fromTheTop: Flow<Unit> = starts.receiveAsFlow()

    init {
        // An account's own list shows that account whatever Insights asks for.
        if (fixedAccountId == null) viewModelScope.launch {
            ActivityRequest.filter.collect { f ->
                if (f == null) return@collect
                ActivityRequest.filter.value = null
                clearFilters()
                setCategory(f.categoryId)
                setSpan(f.span)
                starts.trySend(Unit)
            }
        }
    }

    /** Live search text for the field (not debounced). */
    val query: StateFlow<String> = queryFlow

    fun setQuery(q: String) { handle[KEY_QUERY] = q.take(60) }
    fun setType(t: TransactionType?) { handle[KEY_TYPE] = t?.name }
    fun setAccount(id: Long?) { if (fixedAccountId == null) handle[KEY_ACCOUNT] = id }
    fun setCategory(id: Long?) { handle[KEY_CATEGORY] = id }
    /** For [DatePreset.CUSTOM] use [setSpan], which says which days. */
    fun setPreset(p: DatePreset) { if (p != DatePreset.CUSTOM) handle[KEY_PRESET] = p.name }
    fun setSpan(span: DateSpan) { handle[KEY_PRESET] = span.encode() }
    fun setTrip(id: Long?) { handle[KEY_TRIP] = id }
    /** Amount range; ends swap if given the wrong way round. */
    fun setAmountRange(min: Long?, max: Long?) {
        val (lo, hi) = if (min != null && max != null && min > max) max to min else min to max
        handle[KEY_MIN] = lo
        handle[KEY_MAX] = hi
    }
    fun clearFilters() {
        setQuery(""); setType(null); setAccount(null); setCategory(null); setPreset(DatePreset.ALL); setTrip(null); setAmountRange(null, null)
    }

    private fun range(days: DateSpan?): Pair<Long, Long> =
        if (days == null) 0L to Long.MAX_VALUE else TimeRange.span(days, zone()).let { it.startMillis to it.endMillis }

    /** Money in counts up, money out counts down, and a transfer is neither. */
    private fun signed(row: TransactionRow): Long = when (row.type) {
        TransactionType.EXPENSE -> -row.amountPaise
        TransactionType.INCOME, TransactionType.REFUND -> row.amountPaise
        TransactionType.TRANSFER -> 0L
    }

    private fun group(rows: List<TransactionRow>, today: LocalDate): List<DayGroup> {
        val z = zone()
        return rows.groupBy { Instant.ofEpochMilli(it.occurredAt).atZone(z).toLocalDate() }
            .map { (date, list) ->
                DayGroup(date, Formats.relativeDay(date, today), list.sumOf(::signed), list)
            }
    }

    private companion object {
        const val LIMIT = 2_000
        const val KEY_QUERY = "q"
        const val KEY_TYPE = "type"
        const val KEY_ACCOUNT = "account"
        const val KEY_CATEGORY = "category"
        const val KEY_PRESET = "preset"
        const val KEY_TRIP = "tx_trip"
        const val KEY_MIN = "tx_min"
        const val KEY_MAX = "tx_max"
    }
}
