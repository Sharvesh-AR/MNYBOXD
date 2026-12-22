// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.cards

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.data.prefs.UserPreferences
import io.github.sharveshar.mnyboxd.data.repo.CardState
import io.github.sharveshar.mnyboxd.data.repo.CardTotals
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.cards.BillStatus
import io.github.sharveshar.mnyboxd.ui.common.CategoryUi
import io.github.sharveshar.mnyboxd.ui.common.Today
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

data class CardsUiState(
    val loading: Boolean = true,
    val enabled: Boolean = false,
    val cards: List<CardState> = emptyList(),
    val categories: Map<Long, CategoryUi> = emptyMap(),
    val today: LocalDate = LocalDate.now(),
    val prefs: UserPreferences = UserPreferences(),
) {
    val active: List<CardState> get() = cards.filter { !it.account.archived }
    val archived: List<CardState> get() = cards.filter { it.account.archived }
    val totals: CardTotals get() = CardTotals.of(cards)

    /** Unpaid bills, soonest due first. */
    val unpaid: List<CardState> get() = active.filter { it.bill?.unpaid == true }.sortedBy { it.bill!!.due }

    /** The bill to mention first: overdue or soonest due. */
    val nextDue: CardState? get() = unpaid.firstOrNull()

    /** Bills the Home pop-up is about: overdue, or due within the user's window. */
    fun popupBills(): List<CardState> = unpaid.filter { val b = it.bill!!; b.status == BillStatus.OVERDUE || b.daysLeft <= prefs.cardPopupDays }
}

/** Shared by the Credit cards page, its entry on Budgets, Home's card and a card's own page. */
class CardsViewModel(private val repos: Repositories, private val preferences: PreferencesRepository) : ViewModel() {
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val state: StateFlow<CardsUiState> = combine(
        repos.cards.observe(Today.date),
        repos.categories.observeAll().map { list -> list.associate { it.id to CategoryUi.from(it) } },
        preferences.preferences,
        Today.date,
    ) { cards, categories, prefs, today ->
        CardsUiState(loading = false, enabled = prefs.cardsEnabled, cards = cards, categories = categories, today = today, prefs = prefs)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CardsUiState())

    fun consumeMessage() { _message.value = null }

    private fun report(r: WriteResult, ok: String?) {
        _message.value = when (r) {
            is WriteResult.Ok -> ok
            is WriteResult.Rejected -> r.reason
        }
    }

    fun setPaid(card: CardState, paid: Boolean) {
        val bill = card.bill ?: return
        viewModelScope.launch { report(repos.cards.setPaid(card.id, bill.statement, paid), if (paid) "Bill marked as paid" else "Bill marked as not paid") }
    }

    /** Blank [amountText] goes back to the bill MNYBOXD works out. */
    fun setBill(card: CardState, amountText: String, minimumText: String): Boolean {
        val bill = card.bill ?: return false
        val amount = if (amountText.isBlank()) null else Money.parseRupees(amountText)
        val minimum = if (minimumText.isBlank()) null else Money.parseRupees(minimumText)
        if (amountText.isNotBlank() && amount == null) { _message.value = "Enter a valid bill amount"; return false }
        if (minimumText.isNotBlank() && minimum == null) { _message.value = "Enter a valid minimum due"; return false }
        if (amount != null && minimum != null && minimum > amount) { _message.value = "The minimum due can't be more than the bill"; return false }
        viewModelScope.launch { report(repos.cards.setBillAmount(card.id, bill.statement, amount, minimum), "Bill updated") }
        return true
    }

    fun setReminders(card: CardState, on: Boolean) {
        viewModelScope.launch { report(repos.cards.setReminders(card.id, on), null) }
    }

    fun setBillDays(card: CardState, statementDay: Int?, dueDay: Int?) {
        viewModelScope.launch { report(repos.cards.setBillDays(card.id, statementDay, dueDay, card.account.billReminders), "Bill dates saved") }
    }

    fun setEnabled(on: Boolean) { viewModelScope.launch { preferences.setCardsEnabled(on) } }

    fun markPopupShown(day: LocalDate) { viewModelScope.launch { preferences.setCardPopupShownDay(day.toString()) } }
}

/** Settings → Credit cards. */
class CardSettingsViewModel(private val preferences: PreferencesRepository) : ViewModel() {
    val prefs: StateFlow<UserPreferences> = preferences.preferences.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserPreferences())

    private fun edit(block: suspend PreferencesRepository.() -> Unit) { viewModelScope.launch { preferences.block() } }

    fun setEnabled(on: Boolean) = edit { setCardsEnabled(on) }
    fun toggleDay(day: Int) {
        val days = prefs.value.cardAlerts.daysBefore
        edit { setCardReminderDays(if (day in days) days - day else days + day) }
    }
    fun setStatementAlert(on: Boolean) = edit { setCardStatementAlert(on) }
    fun setOverdueAlert(on: Boolean) = edit { setCardOverdueAlert(on) }
    fun setHour(hour: Int) = edit { setCardReminderHour(hour) }
    fun setLimitAlert(percent: Int?) = edit { setCardLimitAlert(percent) }
    fun setPopup(on: Boolean) = edit { setCardPopup(on) }
    fun setPopupDays(days: Int) = edit { setCardPopupDays(days) }
    fun setOnHome(on: Boolean) = edit { setCardsOnHome(on) }
}
