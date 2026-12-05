// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.goals

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.AmountInput
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.GoalContributionEntity
import io.github.sharveshar.mnyboxd.data.db.GoalWithSaved
import io.github.sharveshar.mnyboxd.data.repo.GoalInput
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.goals.GoalProgress
import io.github.sharveshar.mnyboxd.domain.model.ContributionKind
import io.github.sharveshar.mnyboxd.domain.model.GoalStatus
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
data class GoalUi(
    val id: Long,
    val name: String,
    val description: String,
    val iconKey: String,
    val targetDate: LocalDate?,
    val status: GoalStatus,
    val archived: Boolean,
    val progress: GoalProgress,
) {
    /** Money can be added only to active goals; withdrawals are fine unless archived. */
    val canAdd: Boolean get() = !archived && status == GoalStatus.ACTIVE
    val canWithdraw: Boolean get() = !archived && progress.savedPaise > 0

    companion object {
        fun from(r: GoalWithSaved) = GoalUi(
            id = r.goal.id,
            name = r.goal.name,
            description = r.goal.description,
            iconKey = r.goal.iconKey,
            targetDate = r.goal.targetDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            status = r.goal.status,
            archived = r.goal.archived,
            progress = GoalProgress(r.goal.targetPaise, r.savedPaise),
        )
    }
}

/** The one line the Budgets tab shows about goals. */
@Immutable
data class GoalsSummary(val count: Int = 0, val savedPaise: Long = 0)

@Immutable
data class GoalsUiState(
    val loading: Boolean = true,
    val today: LocalDate = LocalDate.now(),
    /** Active and paused goals, in the order they were made. */
    val current: List<GoalUi> = emptyList(),
    val completed: List<GoalUi> = emptyList(),
    val archived: List<GoalUi> = emptyList(),
) {
    val savedPaise: Long get() = (current + completed).sumOf { it.progress.savedPaise }
    val summary: GoalsSummary get() = GoalsSummary((current + completed).size, savedPaise)
}

class GoalsViewModel(repos: Repositories) : ViewModel() {
    val state: StateFlow<GoalsUiState> = combine(repos.goals.observeAll(), Today.date) { rows, today ->
        val goals = rows.map(GoalUi::from)
        GoalsUiState(
            loading = false,
            today = today,
            current = goals.filter { !it.archived && it.status != GoalStatus.COMPLETED },
            completed = goals.filter { !it.archived && it.status == GoalStatus.COMPLETED },
            archived = goals.filter { it.archived },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GoalsUiState())

    val summary: StateFlow<GoalsSummary> = state.map { it.summary }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GoalsSummary())
}

@Immutable
data class GoalDetailUiState(
    val loading: Boolean = true,
    val today: LocalDate = LocalDate.now(),
    val goal: GoalUi? = null,
    val history: List<GoalContributionEntity> = emptyList(),
)

sealed interface GoalDetailEvent {
    data object Deleted : GoalDetailEvent
    data class Message(val text: String) : GoalDetailEvent
}

class GoalDetailViewModel(private val repos: Repositories, handle: SavedStateHandle) : ViewModel() {
    private val id: Long = handle.get<Long>("id") ?: 0L
    private val _events = Channel<GoalDetailEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    val state: StateFlow<GoalDetailUiState> = combine(repos.goals.observe(id), repos.goals.observeContributions(id), Today.date) { g, history, today ->
        GoalDetailUiState(loading = false, today = today, goal = g?.let(GoalUi::from), history = history)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GoalDetailUiState())

    /** Adds or withdraws money. Returns null on success, or what's wrong. */
    suspend fun contribute(kind: ContributionKind, amountText: String, note: String, date: LocalDate, today: LocalDate): String? {
        val paise = Money.parseRupees(amountText)?.takeIf(Money::isValidAmount) ?: return "Enter a valid amount, for example 1250.50"
        // Today keeps the current time, so the newest entry sorts first; other days are noon.
        val zone = java.time.ZoneId.systemDefault()
        val at = if (date == today) System.currentTimeMillis() else date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        return (repos.goals.addContribution(id, kind, paise, note, at) as? WriteResult.Rejected)?.reason
    }

    fun deleteEntry(entryId: Long) = viewModelScope.launch {
        (repos.goals.deleteContribution(entryId) as? WriteResult.Rejected)?.let { _events.send(GoalDetailEvent.Message(it.reason)) }
    }

    fun setStatus(status: GoalStatus) = viewModelScope.launch { repos.goals.setStatus(id, status) }

    fun setArchived(archived: Boolean) = viewModelScope.launch {
        repos.goals.setArchived(id, archived)
        _events.send(GoalDetailEvent.Message(if (archived) "Goal archived" else "Goal restored"))
    }

    fun delete() = viewModelScope.launch {
        if (repos.goals.delete(id) is WriteResult.Ok) _events.send(GoalDetailEvent.Deleted)
    }
}

data class GoalEditState(
    val editing: Boolean = false,
    val name: String = "",
    val targetText: String = "",
    /** What's saved so far: typed in for a new goal, read-only (from its history) when editing. */
    val savedText: String = "",
    val savedPaise: Long = 0,
    val description: String = "",
    val iconKey: String = "savings",
    val targetDate: LocalDate? = null,
    val error: String? = null,
    val busy: Boolean = false,
)

class GoalEditViewModel(private val repos: Repositories, private val handle: SavedStateHandle) : ViewModel() {
    private val id = handle.get<Long>("id")?.takeIf { it > 0 }
    private val _state = MutableStateFlow(restore() ?: GoalEditState(editing = id != null))
    val state: StateFlow<GoalEditState> = _state
    private val _done = Channel<Long>(Channel.BUFFERED)
    /** The saved goal's id. */
    val done = _done.receiveAsFlow()

    init {
        if (handle.get<Boolean>(K_LOADED) != true && id != null) viewModelScope.launch {
            val g = repos.goals.observe(id).first() ?: return@launch
            update(
                _state.value.copy(
                    name = g.goal.name,
                    targetText = AmountInput.fromPaise(g.goal.targetPaise).text,
                    savedPaise = g.savedPaise,
                    description = g.goal.description,
                    iconKey = g.goal.iconKey,
                    targetDate = g.goal.targetDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                ),
            )
        }
    }

    private fun update(s: GoalEditState) {
        _state.value = s.copy(error = null)
        handle[K_LOADED] = true
        handle["name"] = s.name
        handle["target"] = s.targetText
        handle["saved"] = s.savedText
        handle["savedPaise"] = s.savedPaise
        handle["description"] = s.description
        handle["icon"] = s.iconKey
        handle["date"] = s.targetDate?.toString()
    }

    private fun restore(): GoalEditState? {
        if (handle.get<Boolean>(K_LOADED) != true) return null
        return GoalEditState(
            editing = id != null,
            name = handle["name"] ?: "",
            targetText = handle["target"] ?: "",
            savedText = handle["saved"] ?: "",
            savedPaise = handle["savedPaise"] ?: 0L,
            description = handle["description"] ?: "",
            iconKey = handle["icon"] ?: "savings",
            targetDate = handle.get<String>("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        )
    }

    fun setName(v: String) = update(_state.value.copy(name = v.take(40)))
    fun setTarget(v: String) = update(_state.value.copy(targetText = v))
    fun setSaved(v: String) = update(_state.value.copy(savedText = v))
    fun setDescription(v: String) = update(_state.value.copy(description = v.take(200)))
    fun setIcon(k: String) = update(_state.value.copy(iconKey = k))
    fun setDate(d: LocalDate?) = update(_state.value.copy(targetDate = d))

    fun save() {
        val s = _state.value
        if (s.busy) return
        val target = Money.parseRupees(s.targetText)?.takeIf(Money::isValidAmount)
        if (target == null) { _state.value = s.copy(error = "Enter a target amount, for example 80000"); return }
        val saved = if (s.editing || s.savedText.isBlank()) 0L else Money.parseRupees(s.savedText)
        if (saved == null) { _state.value = s.copy(error = "Enter a valid amount saved so far"); return }
        _state.value = s.copy(busy = true, error = null)
        viewModelScope.launch {
            val input = GoalInput(s.name, target, s.description, s.iconKey, s.targetDate)
            val r = if (id == null) repos.goals.create(input, saved) else repos.goals.update(id, input)
            when (r) {
                is WriteResult.Ok -> _done.send(r.id)
                is WriteResult.Rejected -> _state.value = _state.value.copy(busy = false, error = r.reason)
            }
        }
    }

    private companion object { const val K_LOADED = "loaded" }
}
