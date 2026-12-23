// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.accounts

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.AmountInput
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.ledger.BalanceCalculator
import io.github.sharveshar.mnyboxd.domain.message.AccountDigits
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.ui.cards.DayOfMonthPicker
import io.github.sharveshar.mnyboxd.ui.cards.ordinal
import io.github.sharveshar.mnyboxd.ui.common.AccountUi
import io.github.sharveshar.mnyboxd.ui.components.AmountField
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.icon
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import io.github.sharveshar.mnyboxd.ui.theme.Space
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AccountEditState(
    val editing: Boolean = false,
    val name: String = "",
    val institution: String = "",
    val type: AccountType = AccountType.SAVINGS,
    val amountText: String = "",
    val linkedAccountId: Long? = null,
    val creditLimitText: String = "",
    val colorIndex: Int = 0,
    val statementDay: Int? = null,
    val dueDay: Int? = null,
    val billReminders: Boolean = true,
    /** "1234, 5678": how bank messages name this account. */
    val lastDigits: String = "",
    /** Adding from bank messages is on, so the last digits are asked for. */
    val messagesEnabled: Boolean = true,
    /** Credit card tools are on, so bill dates are asked for. */
    val cardsEnabled: Boolean = false,
    val archived: Boolean = false,
    val referenced: Boolean = false,
    val banks: List<AccountUi> = emptyList(),
    val error: String? = null,
    val busy: Boolean = false,
)

sealed interface AccountEditEvent {
    data object Done : AccountEditEvent
    data object Deleted : AccountEditEvent
}

class AccountEditViewModel(
    private val repos: Repositories,
    handle: SavedStateHandle,
    cardsEnabled: Flow<Boolean> = flowOf(false),
    messagesEnabled: Flow<Boolean> = flowOf(true),
) : ViewModel() {
    // Read by key so the same screen serves AccountEditRoute and AccountEditSheetRoute (both have `id`).
    private val id = handle.get<Long>("id")?.takeIf { it > 0 }
    private val startType = handle.get<String>("type")
    private val form = MutableStateFlow(
        (if (handle.get<Boolean>("loaded") == true) restore(handle) else null) ?: AccountEditState(editing = id != null),
    )
    private val savedHandle = handle
    private val _events = Channel<AccountEditEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    val state: StateFlow<AccountEditState> = combine(form, repos.accounts.observeWithBalances(), cardsEnabled, messagesEnabled) { f, rows, cards, messages ->
        f.copy(banks = AccountUi.from(rows).filter { it.type.isBank && !it.archived && it.id != id }, cardsEnabled = cards, messagesEnabled = messages)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), form.value)

    init {
        if (savedHandle.get<Boolean>("loaded") != true) viewModelScope.launch { load() }
    }

    private suspend fun load() {
        if (id != null) {
            val a = repos.accounts.getById(id) ?: return
            val signed = a.openingBalancePaise
            // Fixing a balance can take a starting amount to the other side of zero. This field can't
            // show that, so it's left empty, and saving keeps the amount unless something is typed.
            val opening = if (a.type == AccountType.CREDIT_CARD) BalanceCalculator.outstanding(signed) else signed.coerceAtLeast(0)
            val text = if (opening == 0L) "" else AmountInput.fromPaise(opening).text
            savedHandle["loadedAmount"] = text
            update(
                form.value.copy(
                    name = a.name,
                    institution = a.institution,
                    type = a.type,
                    amountText = text,
                    linkedAccountId = a.linkedAccountId,
                    creditLimitText = a.creditLimitPaise?.let { AmountInput.fromPaise(it).text }.orEmpty(),
                    colorIndex = a.colorIndex,
                    statementDay = a.statementDay,
                    dueDay = a.dueDay,
                    billReminders = a.billReminders,
                    lastDigits = AccountDigits.shown(a.lastDigits),
                    archived = a.archived,
                    referenced = repos.accounts.isReferenced(id),
                ),
            )
        } else {
            val count = repos.accounts.observeWithBalances().first().size
            val type = AccountType.entries.firstOrNull { it.name == startType } ?: form.value.type
            update(form.value.copy(colorIndex = count % 10, type = type))
        }
    }

    private fun update(s: AccountEditState) {
        form.value = s.copy(error = null)
        savedHandle["loaded"] = true
        savedHandle["name"] = s.name
        savedHandle["institution"] = s.institution
        savedHandle["type"] = s.type.name
        savedHandle["amount"] = s.amountText
        savedHandle["linked"] = s.linkedAccountId
        savedHandle["limit"] = s.creditLimitText
        savedHandle["color"] = s.colorIndex
        savedHandle["statementDay"] = s.statementDay
        savedHandle["dueDay"] = s.dueDay
        savedHandle["billReminders"] = s.billReminders
        savedHandle["lastDigits"] = s.lastDigits
        savedHandle["archived"] = s.archived
        savedHandle["referenced"] = s.referenced
    }

    private fun restore(h: SavedStateHandle): AccountEditState? = runCatching {
        AccountEditState(
            editing = id != null,
            name = h["name"] ?: "",
            institution = h["institution"] ?: "",
            type = AccountType.valueOf(h["type"] ?: AccountType.SAVINGS.name),
            amountText = h["amount"] ?: "",
            linkedAccountId = h["linked"],
            creditLimitText = h["limit"] ?: "",
            colorIndex = h["color"] ?: 0,
            statementDay = h["statementDay"],
            dueDay = h["dueDay"],
            billReminders = h["billReminders"] ?: true,
            lastDigits = h["lastDigits"] ?: "",
            archived = h["archived"] ?: false,
            referenced = h["referenced"] ?: false,
        )
    }.getOrNull()

    fun setName(v: String) = update(form.value.copy(name = v.take(40)))
    fun setInstitution(v: String) = update(form.value.copy(institution = v.take(40)))
    fun setLastDigits(v: String) = update(form.value.copy(lastDigits = v.filter { it.isDigit() || it in ", " }.take(40)))
    fun setType(t: AccountType) = update(form.value.copy(type = t, amountText = if (t == AccountType.DEBIT_CARD) "" else form.value.amountText))
    fun setAmount(v: String) = update(form.value.copy(amountText = v))
    fun setLinked(id: Long) = update(form.value.copy(linkedAccountId = id))
    fun setLimit(v: String) = update(form.value.copy(creditLimitText = v))
    fun setColor(i: Int) = update(form.value.copy(colorIndex = i))
    fun setStatementDay(d: Int?) = update(form.value.copy(statementDay = d))
    fun setDueDay(d: Int?) = update(form.value.copy(dueDay = d))
    fun setBillReminders(on: Boolean) = update(form.value.copy(billReminders = on))
    fun clearBillDays() = update(form.value.copy(statementDay = null, dueDay = null))

    fun save() {
        val f = form.value
        if (f.busy) return
        val amount = if (f.amountText.isBlank()) 0L else Money.parseRupees(f.amountText)
        if (amount == null) { form.value = f.copy(error = "Enter a valid amount, for example 1250.50"); return }
        val limit = if (f.creditLimitText.isBlank()) null else Money.parseRupees(f.creditLimitText)
        if (f.creditLimitText.isNotBlank() && limit == null) { form.value = f.copy(error = "Enter a valid credit limit"); return }
        form.value = f.copy(busy = true)
        viewModelScope.launch {
            val input = AccountInput(f.name, f.institution, f.type, amount, f.linkedAccountId, limit, f.colorIndex, f.statementDay, f.dueDay, f.billReminders, keepOpening = id != null && f.amountText == savedHandle.get<String>("loadedAmount"), lastDigits = f.lastDigits)
            val r = if (id == null) repos.accounts.create(input) else repos.accounts.update(id, input)
            when (r) {
                is WriteResult.Ok -> _events.send(AccountEditEvent.Done)
                is WriteResult.Rejected -> form.value = form.value.copy(busy = false, error = r.reason)
            }
        }
    }

    fun setArchived(archived: Boolean) {
        val target = id ?: return
        viewModelScope.launch {
            repos.accounts.setArchived(target, archived)
            _events.send(AccountEditEvent.Done)
        }
    }

    fun delete() {
        val target = id ?: return
        viewModelScope.launch {
            when (val r = repos.accounts.deleteIfUnused(target)) {
                is WriteResult.Ok -> _events.send(AccountEditEvent.Deleted)
                is WriteResult.Rejected -> form.value = form.value.copy(error = r.reason)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccountEditScreen(viewModel: AccountEditViewModel, onDone: () -> Unit, onDeleted: () -> Unit) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val deleteAnchor = rememberOriginAnchor()
    LaunchedEffect(Unit) {
        viewModel.events.collect { e -> if (e is AccountEditEvent.Deleted) onDeleted() else onDone() }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDone) { Icon(Icons.Rounded.Close, contentDescription = "Close without saving") }
            Text(if (s.editing) "Edit account" else "New account", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            Text("Type", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                AccountType.entries.forEach { t ->
                    SelectChip(
                        selected = s.type == t,
                        label = t.label,
                        icon = t.icon(),
                        onClick = { viewModel.setType(t) },
                        enabled = !s.referenced || s.type == t,
                    )
                }
            }
            if (s.referenced) {
                Text("The type can't change once an account has transactions.", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
            }
            OutlinedTextField(
                value = s.name,
                onValueChange = viewModel::setName,
                label = { Text("Name") },
                placeholder = { Text(if (s.type == AccountType.CREDIT_CARD) "e.g. ICICI Coral" else "e.g. HDFC Savings") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
            )
            if (s.type != AccountType.CASH) {
                OutlinedTextField(
                    value = s.institution,
                    onValueChange = viewModel::setInstitution,
                    label = { Text("Bank or provider (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (s.messagesEnabled) OutlinedTextField(
                    value = s.lastDigits,
                    onValueChange = viewModel::setLastDigits,
                    label = { Text("Last digits (optional)") },
                    placeholder = { Text("e.g. 1234") },
                    supportingText = { Text("How your bank's messages name it. With more than one, put a comma between them. Never the whole number.") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            AnimatedVisibility(s.type == AccountType.DEBIT_CARD) {
                Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Text("Linked bank account", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
                    if (s.banks.isEmpty()) {
                        Text("Add a savings or current account first. Debit card payments come out of that account.", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.warning)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        s.banks.forEach { b -> SelectChip(selected = s.linkedAccountId == b.id, label = b.name, onClick = { viewModel.setLinked(b.id) }) }
                    }
                }
            }
            AnimatedVisibility(s.type != AccountType.DEBIT_CARD) {
                AmountField(
                    value = s.amountText,
                    onValueChange = viewModel::setAmount,
                    label = if (s.type == AccountType.CREDIT_CARD) "Amount currently owed" else "Current balance",
                    supporting = if (s.type == AccountType.CREDIT_CARD) "Your card's outstanding today. Purchases add to it; payments reduce it." else "Your balance right now. MNYBOXD tracks changes from here.",
                )
            }
            AnimatedVisibility(s.type == AccountType.CREDIT_CARD) {
                AmountField(value = s.creditLimitText, onValueChange = viewModel::setLimit, label = "Credit limit (optional)")
            }
            AnimatedVisibility(s.type == AccountType.CREDIT_CARD && s.cardsEnabled) {
                CardBillFields(s, viewModel)
            }
            Text("Colour", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.md), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Mnyboxd.colors.categoryPalette.forEachIndexed { i, c ->
                    val selected = s.colorIndex == i
                    val ring by animateColorAsState(if (selected) MaterialTheme.colorScheme.onSurface else androidx.compose.ui.graphics.Color.Transparent, label = "ring")
                    val inner by animateDpAsState(if (selected) 26.dp else 30.dp, label = "swatch")
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .border(2.dp, ring, CircleShape)
                            .selectable(selected = selected, role = Role.RadioButton) { viewModel.setColor(i) }
                            .semantics { contentDescription = "Colour ${i + 1}" },
                        contentAlignment = Alignment.Center,
                    ) { Box(Modifier.size(inner).clip(CircleShape).background(c)) }
                }
            }
            Text(
                "MNYBOXD never asks for passwords, PINs, OTPs, CVVs or full card numbers. Don't enter them anywhere in the app.",
                style = MaterialTheme.typography.bodySmall,
                color = Mnyboxd.colors.muted,
            )
            s.error?.let { Text(it, color = Mnyboxd.colors.negative, style = MaterialTheme.typography.bodyMedium) }
            if (s.editing) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    OutlinedButton(onClick = { viewModel.setArchived(!s.archived) }) { Text(if (s.archived) "Restore account" else "Archive") }
                    if (!s.referenced) {
                        TextButton(onClick = { confirmDelete = true }, modifier = Modifier.originAnchor(deleteAnchor)) {
                            Text("Delete", color = Mnyboxd.colors.negative)
                        }
                    }
                }
                Text(
                    if (s.referenced) "Archiving hides the account from new entries but keeps its history and balance."
                    else "This account has no transactions, so it can be deleted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Mnyboxd.colors.muted,
                )
            }
            Spacer(Modifier.height(Space.lg))
        }
        Button(
            onClick = viewModel::save,
            enabled = !s.busy,
            modifier = Modifier.fillMaxWidth().padding(Space.gutter).height(56.dp),
            shape = RoundedCornerShape(18.dp),
        ) { Text(if (s.editing) "Save changes" else "Add account", style = MaterialTheme.typography.titleMedium) }
    }

    OriginPopup(visible = confirmDelete, anchor = deleteAnchor, onDismissRequest = { confirmDelete = false }) {
        Column(Modifier.padding(Space.xxl)) {
            Text("Delete ${s.name}?", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(Space.md))
            Text("This account has no transactions. Deleting it can't be undone.", color = Mnyboxd.colors.muted)
            Spacer(Modifier.height(Space.xl))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { confirmDelete = false }) { Text("Keep") }
                Spacer(Modifier.width(Space.sm))
                Button(
                    onClick = { confirmDelete = false; viewModel.delete() },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) { Text("Delete") }
            }
        }
    }
}

/** Credit cards with credit card tools on: when the statement is made and the bill is due. */
@Composable
private fun CardBillFields(s: AccountEditState, viewModel: AccountEditViewModel) {
    var picking by rememberSaveable { mutableStateOf(0) } // 0 none, 1 statement day, 2 due day
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text("Bill dates", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
        Text(
            "Find these on your card statement. The bill is worked out on the statement day and reminders come before the due day.",
            style = MaterialTheme.typography.bodySmall,
            color = Mnyboxd.colors.muted,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            OutlinedButton(onClick = { picking = if (picking == 1) 0 else 1 }, modifier = Modifier.weight(1f)) {
                Text(s.statementDay?.let { "Statement: ${ordinal(it)}" } ?: "Statement day")
            }
            OutlinedButton(onClick = { picking = if (picking == 2) 0 else 2 }, modifier = Modifier.weight(1f)) {
                Text(s.dueDay?.let { "Due: ${ordinal(it)}" } ?: "Due day")
            }
        }
        AnimatedVisibility(picking == 1) {
            DayOfMonthPicker(s.statementDay, { viewModel.setStatementDay(it); picking = if (s.dueDay == null) 2 else 0 }, "Statement day")
        }
        AnimatedVisibility(picking == 2) {
            DayOfMonthPicker(s.dueDay, { viewModel.setDueDay(it); picking = 0 }, "Due day")
        }
        if (s.statementDay != null && s.dueDay != null) {
            Text(
                "Statement on the ${ordinal(s.statementDay)} of each month, due on the ${ordinal(s.dueDay)}" +
                    if (s.dueDay <= s.statementDay) " of the next month." else ".",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (s.statementDay != null || s.dueDay != null) {
            TextButton(onClick = { viewModel.clearBillDays(); picking = 0 }) { Text("Clear bill dates") }
        }
        Row(
            Modifier.fillMaxWidth().toggleable(value = s.billReminders, role = Role.Switch, onValueChange = viewModel::setBillReminders),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Bill reminders for this card", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Switch(checked = s.billReminders, onCheckedChange = null)
        }
    }
}
