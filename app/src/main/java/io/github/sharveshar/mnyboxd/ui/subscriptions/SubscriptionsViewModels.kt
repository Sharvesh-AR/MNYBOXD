// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.subscriptions

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.AmountInput
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.SubscriptionPaymentRow
import io.github.sharveshar.mnyboxd.data.db.SubscriptionRow
import io.github.sharveshar.mnyboxd.data.repo.SubscriptionInput
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.SubscriptionStatus
import io.github.sharveshar.mnyboxd.domain.subscriptions.SubscriptionCost
import io.github.sharveshar.mnyboxd.domain.subscriptions.SubscriptionMath
import io.github.sharveshar.mnyboxd.ui.common.AccountUi
import io.github.sharveshar.mnyboxd.ui.common.CategoryUi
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
data class SubscriptionUi(
    val id: Long,
    val name: String,
    val amountPaise: Long,
    val frequency: BillingFrequency,
    val nextDue: LocalDate,
    val categoryId: Long?,
    /** Null when the category was deleted (or never set). */
    val categoryName: String?,
    val categoryIcon: String?,
    val categoryColor: Int,
    val accountId: Long?,
    val accountName: String?,
    val description: String,
    val remindDaysBefore: Int?,
    val status: SubscriptionStatus,
) {
    val cost: SubscriptionCost get() = SubscriptionMath.cost(amountPaise, frequency)
    val active: Boolean get() = status == SubscriptionStatus.ACTIVE

    companion object {
        fun from(r: SubscriptionRow) = SubscriptionUi(
            id = r.subscription.id,
            name = r.subscription.name,
            amountPaise = r.subscription.amountPaise,
            frequency = r.subscription.frequency,
            nextDue = LocalDate.parse(r.subscription.nextDue),
            categoryId = r.subscription.categoryId,
            categoryName = r.categoryName,
            categoryIcon = r.categoryIcon,
            categoryColor = r.categoryColor ?: 9,
            accountId = r.subscription.accountId,
            accountName = r.accountName,
            description = r.subscription.description,
            remindDaysBefore = r.subscription.remindDaysBefore,
            status = r.subscription.status,
        )
    }
}

/** The one line the Budgets tab shows about subscriptions. */
@Immutable
data class SubscriptionsSummary(val active: Int = 0, val monthlyPaise: Long = 0, val total: Int = 0)

@Immutable
data class SubscriptionsUiState(
    val loading: Boolean = true,
    val today: LocalDate = LocalDate.now(),
    /** Active subscriptions, soonest payment first. */
    val active: List<SubscriptionUi> = emptyList(),
    val paused: List<SubscriptionUi> = emptyList(),
    val cancelled: List<SubscriptionUi> = emptyList(),
) {
    /** Active subscriptions only, each frequency turned into a yearly figure before adding up. */
    val totals: SubscriptionCost get() = SubscriptionMath.total(active.map { it.amountPaise to it.frequency })

    /** Payments due in the next [UPCOMING_DAYS] days, overdue ones included. */
    val upcoming: List<SubscriptionUi> get() = active.filter { !it.nextDue.isAfter(today.plusDays(UPCOMING_DAYS)) }
    val later: List<SubscriptionUi> get() = active.filter { it.nextDue.isAfter(today.plusDays(UPCOMING_DAYS)) }

    val summary: SubscriptionsSummary get() = SubscriptionsSummary(active.size, totals.monthlyPaise, active.size + paused.size + cancelled.size)

    companion object { const val UPCOMING_DAYS = 30L }
}

class SubscriptionsViewModel(repos: Repositories) : ViewModel() {
    val state: StateFlow<SubscriptionsUiState> = combine(repos.subscriptions.observeAll(), Today.date) { rows, today ->
        val all = rows.map(SubscriptionUi::from)
        SubscriptionsUiState(
            loading = false,
            today = today,
            active = all.filter { it.status == SubscriptionStatus.ACTIVE }.sortedWith(compareBy({ it.nextDue }, { it.name.lowercase() })),
            paused = all.filter { it.status == SubscriptionStatus.PAUSED }.sortedBy { it.name.lowercase() },
            cancelled = all.filter { it.status == SubscriptionStatus.CANCELLED }.sortedBy { it.name.lowercase() },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SubscriptionsUiState())

    val summary: StateFlow<SubscriptionsSummary> = state.map { it.summary }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SubscriptionsSummary())
}

@Immutable
data class SubscriptionDetailUiState(
    val loading: Boolean = true,
    val today: LocalDate = LocalDate.now(),
    val subscription: SubscriptionUi? = null,
    val payments: List<SubscriptionPaymentRow> = emptyList(),
)

sealed interface SubscriptionDetailEvent {
    data object Deleted : SubscriptionDetailEvent
    data class Message(val text: String) : SubscriptionDetailEvent

    /** Open Quick Add filled in from this payment, for the user to check and save. */
    data class RecordExpense(val paymentId: Long) : SubscriptionDetailEvent
}

class SubscriptionDetailViewModel(private val repos: Repositories, handle: SavedStateHandle) : ViewModel() {
    private val id: Long = handle.get<Long>("id") ?: 0L
    private val _events = Channel<SubscriptionDetailEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()
    private var marking = false

    val state: StateFlow<SubscriptionDetailUiState> =
        combine(repos.subscriptions.observe(id), repos.subscriptions.observePayments(id), Today.date) { s, payments, today ->
            SubscriptionDetailUiState(loading = false, today = today, subscription = s?.let(SubscriptionUi::from), payments = payments)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SubscriptionDetailUiState())

    /**
     * Marks the payment now due as paid. With [record], Quick Add then opens filled in so the user
     * can save the expense themselves. Returns null on success, or what's wrong.
     */
    suspend fun markPaid(amountText: String, paidOn: LocalDate, record: Boolean): String? {
        if (marking) return null
        val paise = Money.parseRupees(amountText)?.takeIf(Money::isValidAmount) ?: return "Enter the amount paid, for example 649"
        marking = true
        try {
            return when (val r = repos.subscriptions.markPaid(id, paidOn, paise)) {
                is WriteResult.Ok -> {
                    // Sent from viewModelScope (the main thread), whatever thread the write finished on.
                    viewModelScope.launch {
                        _events.send(if (record) SubscriptionDetailEvent.RecordExpense(r.id) else SubscriptionDetailEvent.Message("Marked as paid"))
                    }
                    null
                }
                is WriteResult.Rejected -> r.reason
            }
        } finally {
            marking = false
        }
    }

    fun recordExpense(paymentId: Long) = viewModelScope.launch { _events.send(SubscriptionDetailEvent.RecordExpense(paymentId)) }

    fun deletePayment(paymentId: Long) = viewModelScope.launch {
        when (val r = repos.subscriptions.deletePayment(paymentId)) {
            is WriteResult.Ok -> _events.send(SubscriptionDetailEvent.Message("Payment removed"))
            is WriteResult.Rejected -> _events.send(SubscriptionDetailEvent.Message(r.reason))
        }
    }

    fun setStatus(status: SubscriptionStatus) = viewModelScope.launch {
        repos.subscriptions.setStatus(id, status)
        _events.send(
            SubscriptionDetailEvent.Message(
                when (status) {
                    SubscriptionStatus.ACTIVE -> "Active again"
                    SubscriptionStatus.PAUSED -> "Paused"
                    SubscriptionStatus.CANCELLED -> "Marked as cancelled"
                },
            ),
        )
    }

    fun delete() = viewModelScope.launch {
        if (repos.subscriptions.delete(id) is WriteResult.Ok) _events.send(SubscriptionDetailEvent.Deleted)
    }
}

data class SubscriptionEditState(
    val editing: Boolean = false,
    val name: String = "",
    val amountText: String = "",
    val frequency: BillingFrequency = BillingFrequency.MONTHLY,
    val nextDue: LocalDate? = null,
    val categoryId: Long? = null,
    val accountId: Long? = null,
    val description: String = "",
    val remindDaysBefore: Int? = null,
    val error: String? = null,
    val busy: Boolean = false,
)

class SubscriptionEditViewModel(private val repos: Repositories, private val handle: SavedStateHandle) : ViewModel() {
    private val id = handle.get<Long>("id")?.takeIf { it > 0 }
    private val _state = MutableStateFlow(restore() ?: SubscriptionEditState(editing = id != null))
    val state: StateFlow<SubscriptionEditState> = _state
    private val _done = Channel<Long>(Channel.BUFFERED)

    /** The saved subscription's id. */
    val done = _done.receiveAsFlow()

    /** Expense categories to choose from (an archived one stays if it's the current choice). */
    val categories: StateFlow<List<CategoryUi>> = combine(repos.categories.observeAll(), _state) { cats, s ->
        cats.filter { it.kind == CategoryKind.EXPENSE && (!it.archived || it.id == s.categoryId) }.sortedBy { it.sortOrder }.map(CategoryUi::from)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val accounts: StateFlow<List<AccountUi>> = combine(repos.accounts.observeWithBalances(), _state) { rows, s ->
        AccountUi.from(rows).filter { !it.archived || it.id == s.accountId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        if (handle.get<Boolean>(K_LOADED) != true) viewModelScope.launch {
            if (id != null) {
                val r = repos.subscriptions.observe(id).first() ?: return@launch
                val s = SubscriptionUi.from(r)
                update(
                    _state.value.copy(
                        name = s.name,
                        amountText = AmountInput.fromPaise(s.amountPaise).text,
                        frequency = s.frequency,
                        nextDue = s.nextDue,
                        categoryId = s.categoryId,
                        accountId = s.accountId,
                        description = s.description,
                        remindDaysBefore = s.remindDaysBefore,
                    ),
                )
            } else {
                // Most subscriptions are bills: start there, any category can be picked.
                val bills = repos.categories.observeAll().first().firstOrNull { it.key == "bills" && !it.archived }
                update(_state.value.copy(categoryId = bills?.id, nextDue = Today.date.value))
            }
        }
    }

    private fun update(s: SubscriptionEditState) {
        _state.value = s.copy(error = null)
        handle[K_LOADED] = true
        handle["name"] = s.name
        handle["amount"] = s.amountText
        handle["frequency"] = s.frequency.name
        handle["due"] = s.nextDue?.toString()
        handle["category"] = s.categoryId ?: 0L
        handle["account"] = s.accountId ?: 0L
        handle["description"] = s.description
        handle["remind"] = s.remindDaysBefore ?: -1
    }

    private fun restore(): SubscriptionEditState? {
        if (handle.get<Boolean>(K_LOADED) != true) return null
        return SubscriptionEditState(
            editing = id != null,
            name = handle["name"] ?: "",
            amountText = handle["amount"] ?: "",
            frequency = runCatching { BillingFrequency.valueOf(handle["frequency"] ?: "") }.getOrDefault(BillingFrequency.MONTHLY),
            nextDue = handle.get<String>("due")?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            categoryId = handle.get<Long>("category")?.takeIf { it > 0 },
            accountId = handle.get<Long>("account")?.takeIf { it > 0 },
            description = handle["description"] ?: "",
            remindDaysBefore = handle.get<Int>("remind")?.takeIf { it >= 0 },
        )
    }

    fun setName(v: String) = update(_state.value.copy(name = v.take(40)))
    fun setAmount(v: String) = update(_state.value.copy(amountText = v))
    fun setFrequency(f: BillingFrequency) = update(_state.value.copy(frequency = f))
    fun setNextDue(d: LocalDate) = update(_state.value.copy(nextDue = d))
    fun setCategory(id: Long) = update(_state.value.copy(categoryId = id))
    fun setAccount(id: Long?) = update(_state.value.copy(accountId = id))
    fun setDescription(v: String) = update(_state.value.copy(description = v.take(200)))
    fun setReminder(days: Int?) = update(_state.value.copy(remindDaysBefore = days))

    fun save() {
        val s = _state.value
        if (s.busy) return
        val amount = Money.parseRupees(s.amountText)?.takeIf(Money::isValidAmount)
        if (s.name.isBlank()) { _state.value = s.copy(error = "Enter a name, for example Netflix"); return }
        if (amount == null) { _state.value = s.copy(error = "Enter an amount, for example 649"); return }
        val due = s.nextDue ?: run { _state.value = s.copy(error = "Choose the next payment date"); return }
        _state.value = s.copy(busy = true, error = null)
        viewModelScope.launch {
            val input = SubscriptionInput(s.name, amount, s.frequency, due, s.categoryId, s.accountId, s.description, s.remindDaysBefore)
            val r = if (id == null) repos.subscriptions.create(input) else repos.subscriptions.update(id, input)
            when (r) {
                is WriteResult.Ok -> _done.send(r.id)
                is WriteResult.Rejected -> _state.value = _state.value.copy(busy = false, error = r.reason)
            }
        }
    }

    private companion object { const val K_LOADED = "loaded" }
}
