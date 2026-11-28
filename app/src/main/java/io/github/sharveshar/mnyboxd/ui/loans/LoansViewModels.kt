// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.loans

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.AmountInput
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.LoanRepaymentRow
import io.github.sharveshar.mnyboxd.data.db.LoanRow
import io.github.sharveshar.mnyboxd.data.repo.LoanInput
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.loans.LoanBalance
import io.github.sharveshar.mnyboxd.domain.loans.LoanStatus
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.ui.common.AccountUi
import io.github.sharveshar.mnyboxd.ui.common.Today
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

@Immutable
data class LoanUi(
    val id: Long,
    val kind: LoanKind,
    val person: String,
    val date: LocalDate,
    val dueDate: LocalDate?,
    val description: String,
    val accountId: Long?,
    /** Null when no account was picked, or the account has been deleted. */
    val accountName: String?,
    val balance: LoanBalance,
    val repayments: Int,
) {
    fun status(today: LocalDate): LoanStatus = balance.status(dueDate, today)

    companion object {
        fun from(r: LoanRow) = LoanUi(
            id = r.loan.id,
            kind = r.loan.kind,
            person = r.loan.person,
            date = LocalDate.parse(r.loan.date),
            dueDate = r.loan.dueDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            description = r.loan.description,
            accountId = r.loan.accountId,
            accountName = r.accountName,
            balance = LoanBalance(r.loan.amountPaise, r.repaidPaise),
            repayments = r.repaymentCount,
        )
    }
}

/** Which records the list shows, by status. */
enum class LoanFilter(val label: String) {
    ALL("All"),
    OUTSTANDING("Outstanding"),
    OVERDUE("Overdue"),
    SETTLED("Settled"),
}

/** The one line the Budgets tab shows: what others owe the user, and what the user owes. */
@Immutable
data class LoansSummary(val receivablePaise: Long = 0, val payablePaise: Long = 0, val total: Int = 0)

@Immutable
data class LoansUiState(
    val loading: Boolean = true,
    val today: LocalDate = LocalDate.now(),
    val all: List<LoanUi> = emptyList(),
    val kind: LoanKind = LoanKind.LENT,
    val query: String = "",
    val filter: LoanFilter = LoanFilter.ALL,
) {
    /** Outstanding receivables: what's still owed on money lent. */
    val receivablePaise: Long get() = all.filter { it.kind == LoanKind.LENT }.sumOf { it.balance.remainingPaise }

    /** Outstanding payables: what's still owed on money borrowed. */
    val payablePaise: Long get() = all.filter { it.kind == LoanKind.BORROWED }.sumOf { it.balance.remainingPaise }

    val summary: LoansSummary get() = LoansSummary(receivablePaise, payablePaise, all.size)

    /** This kind's records that match the search and the status filter. */
    private val shown: List<LoanUi>
        get() = all.filter { l ->
            l.kind == kind &&
                (query.isBlank() || l.person.contains(query.trim(), ignoreCase = true)) &&
                when (filter) {
                    LoanFilter.ALL -> true
                    LoanFilter.OUTSTANDING -> !l.balance.settled
                    LoanFilter.OVERDUE -> l.status(today) == LoanStatus.OVERDUE
                    LoanFilter.SETTLED -> l.balance.settled
                }
        }

    /** Still owed: overdue first, then by due date (none last), then newest. */
    val outstanding: List<LoanUi>
        get() = shown.filter { !it.balance.settled }
            .sortedWith(compareBy<LoanUi>({ it.status(today) != LoanStatus.OVERDUE }, { it.dueDate ?: LocalDate.MAX }).thenByDescending { it.date })

    val settled: List<LoanUi> get() = shown.filter { it.balance.settled }.sortedByDescending { it.date }

    val hasAny: Boolean get() = all.any { it.kind == kind }
}

class LoansViewModel(repos: Repositories) : ViewModel() {
    private val kind = MutableStateFlow(LoanKind.LENT)
    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(LoanFilter.ALL)

    val state: StateFlow<LoansUiState> = combine(
        repos.loans.observeAll(),
        Today.date,
        kind,
        query,
        filter,
    ) { rows, today, k, q, f ->
        LoansUiState(loading = false, today = today, all = rows.map(LoanUi::from), kind = k, query = q, filter = f)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LoansUiState())

    val summary: StateFlow<LoansSummary> = state.map { it.summary }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LoansSummary())

    fun setKind(k: LoanKind) { kind.value = k }
    fun setQuery(q: String) { query.value = q.take(40) }
    fun setFilter(f: LoanFilter) { filter.value = f }
}

@Immutable
data class LoanDetailUiState(
    val loading: Boolean = true,
    val today: LocalDate = LocalDate.now(),
    val loan: LoanUi? = null,
    val repayments: List<LoanRepaymentRow> = emptyList(),
    /** Accounts a repayment can go into or come from. */
    val accounts: List<AccountUi> = emptyList(),
)

sealed interface LoanDetailEvent {
    data object Deleted : LoanDetailEvent
    data class Message(val text: String) : LoanDetailEvent
}

class LoanDetailViewModel(private val repos: Repositories, handle: SavedStateHandle) : ViewModel() {
    private val id: Long = handle.get<Long>("id") ?: 0L
    private val _events = Channel<LoanDetailEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    val state: StateFlow<LoanDetailUiState> = combine(
        repos.loans.observe(id),
        repos.loans.observeRepayments(id),
        Today.date,
        loanAccounts(repos),
    ) { l, repayments, today, accounts ->
        LoanDetailUiState(loading = false, today = today, loan = l?.let(LoanUi::from), repayments = repayments, accounts = accounts)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LoanDetailUiState())

    /** Records a repayment. Returns null on success, or what's wrong. */
    suspend fun repay(amountText: String, date: LocalDate, accountId: Long?, note: String): String? {
        val paise = Money.parseRupees(amountText)?.takeIf(Money::isValidAmount) ?: return "Enter a valid amount, for example 2000"
        return when (val r = repos.loans.addRepayment(id, paise, date, accountId, note)) {
            is WriteResult.Ok -> { viewModelScope.launch { _events.send(LoanDetailEvent.Message("Repayment added")) }; null }
            is WriteResult.Rejected -> r.reason
        }
    }

    /** Records what's left as repaid: the record is settled. Returns null on success, or what's wrong. */
    suspend fun settle(date: LocalDate, accountId: Long?): String? = when (val r = repos.loans.settle(id, date, accountId)) {
        is WriteResult.Ok -> { viewModelScope.launch { _events.send(LoanDetailEvent.Message("Settled")) }; null }
        is WriteResult.Rejected -> r.reason
    }

    fun deleteRepayment(repaymentId: Long) = viewModelScope.launch {
        when (val r = repos.loans.deleteRepayment(repaymentId)) {
            is WriteResult.Ok -> _events.send(LoanDetailEvent.Message("Repayment removed"))
            is WriteResult.Rejected -> _events.send(LoanDetailEvent.Message(r.reason))
        }
    }

    fun delete() = viewModelScope.launch {
        when (val r = repos.loans.delete(id)) {
            is WriteResult.Ok -> _events.send(LoanDetailEvent.Deleted)
            is WriteResult.Rejected -> _events.send(LoanDetailEvent.Message(r.reason))
        }
    }
}

/**
 * Accounts money can come from or go to: active ones that hold a balance, never the
 * "Lent & borrowed" account itself. [keep] stays listed even if archived (it's the current choice).
 */
fun loanAccounts(repos: Repositories, keep: () -> Long? = { null }) =
    repos.accounts.observeWithBalances().map { rows ->
        // Read with each change: the ledger account is made (as an account) by the first booked loan.
        val ledger = repos.loans.ledgerAccountId()
        AccountUi.from(rows).filter { it.id != ledger && it.type.holdsBalance && (!it.archived || it.id == keep()) }
    }

data class LoanEditState(
    val editing: Boolean = false,
    val kind: LoanKind = LoanKind.LENT,
    val person: String = "",
    val amountText: String = "",
    val date: LocalDate? = null,
    val dueDate: LocalDate? = null,
    val description: String = "",
    val accountId: Long? = null,
    /** What's been repaid so far (editing only): the amount can't go below it. */
    val repaidPaise: Long = 0,
    val error: String? = null,
    val busy: Boolean = false,
)

class LoanEditViewModel(private val repos: Repositories, private val handle: SavedStateHandle) : ViewModel() {
    private val id = handle.get<Long>("id")?.takeIf { it > 0 }
    private val startKind = runCatching { LoanKind.valueOf(handle.get<String>("kind") ?: "") }.getOrDefault(LoanKind.LENT)
    private val _state = MutableStateFlow(restore() ?: LoanEditState(editing = id != null, kind = startKind))
    val state: StateFlow<LoanEditState> = _state
    private val _done = Channel<Long>(Channel.BUFFERED)

    /** The saved record's id. */
    val done = _done.receiveAsFlow()

    val accounts: StateFlow<List<AccountUi>> = loanAccounts(repos) { _state.value.accountId }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        if (handle.get<Boolean>(K_LOADED) != true) viewModelScope.launch {
            if (id != null) {
                val l = repos.loans.observe(id).first()?.let(LoanUi::from) ?: return@launch
                update(
                    _state.value.copy(
                        kind = l.kind,
                        person = l.person,
                        amountText = AmountInput.fromPaise(l.balance.amountPaise).text,
                        date = l.date,
                        dueDate = l.dueDate,
                        description = l.description,
                        accountId = l.accountId,
                        repaidPaise = l.balance.repaidPaise,
                    ),
                )
            } else {
                update(_state.value.copy(date = Today.date.value))
            }
        }
    }

    private fun update(s: LoanEditState) {
        _state.value = s.copy(error = null)
        handle[K_LOADED] = true
        handle["kindName"] = s.kind.name
        handle["person"] = s.person
        handle["amount"] = s.amountText
        handle["date"] = s.date?.toString()
        handle["due"] = s.dueDate?.toString()
        handle["description"] = s.description
        handle["account"] = s.accountId ?: 0L
        handle["repaid"] = s.repaidPaise
    }

    private fun restore(): LoanEditState? {
        if (handle.get<Boolean>(K_LOADED) != true) return null
        fun day(key: String) = handle.get<String>(key)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return LoanEditState(
            editing = id != null,
            kind = runCatching { LoanKind.valueOf(handle["kindName"] ?: "") }.getOrDefault(startKind),
            person = handle["person"] ?: "",
            amountText = handle["amount"] ?: "",
            date = day("date"),
            dueDate = day("due"),
            description = handle["description"] ?: "",
            accountId = handle.get<Long>("account")?.takeIf { it > 0 },
            repaidPaise = handle["repaid"] ?: 0L,
        )
    }

    fun setKind(k: LoanKind) { if (!_state.value.editing) update(_state.value.copy(kind = k)) }
    fun setPerson(v: String) = update(_state.value.copy(person = v.take(40)))
    fun setAmount(v: String) = update(_state.value.copy(amountText = v))
    fun setDate(d: LocalDate) = update(_state.value.copy(date = d, dueDate = _state.value.dueDate?.takeIf { !it.isBefore(d) }))
    fun setDueDate(d: LocalDate?) = update(_state.value.copy(dueDate = d))
    fun setDescription(v: String) = update(_state.value.copy(description = v.take(200)))
    fun setAccount(id: Long?) = update(_state.value.copy(accountId = id))

    fun save() {
        val s = _state.value
        if (s.busy) return
        if (s.person.isBlank()) { _state.value = s.copy(error = "Enter the person's name"); return }
        val amount = Money.parseRupees(s.amountText)?.takeIf(Money::isValidAmount)
        if (amount == null) { _state.value = s.copy(error = "Enter an amount, for example 10000"); return }
        val date = s.date ?: run { _state.value = s.copy(error = "Choose the date"); return }
        _state.value = s.copy(busy = true, error = null)
        viewModelScope.launch {
            val input = LoanInput(s.kind, s.person, amount, date, s.dueDate, s.description, s.accountId)
            when (val r = if (id == null) repos.loans.create(input) else repos.loans.update(id, input)) {
                is WriteResult.Ok -> _done.send(r.id)
                is WriteResult.Rejected -> _state.value = _state.value.copy(busy = false, error = r.reason)
            }
        }
    }

    private companion object { const val K_LOADED = "loaded" }
}
