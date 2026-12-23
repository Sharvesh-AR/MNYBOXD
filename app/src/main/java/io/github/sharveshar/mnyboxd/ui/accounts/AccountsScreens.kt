// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.accounts

import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.FlowRow
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.ui.components.HIDDEN_SPOKEN
import io.github.sharveshar.mnyboxd.ui.components.LocalHideBalances
import io.github.sharveshar.mnyboxd.ui.common.netWorth
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.insights.BudgetLevel
import io.github.sharveshar.mnyboxd.domain.ledger.BalanceCalculator
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.ui.common.AccountUi
import io.github.sharveshar.mnyboxd.ui.components.BudgetBar
import io.github.sharveshar.mnyboxd.ui.components.EmptyState
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.AnimatedMoney
import io.github.sharveshar.mnyboxd.ui.components.LabeledAmount
import io.github.sharveshar.mnyboxd.ui.components.LabeledValue
import io.github.sharveshar.mnyboxd.ui.components.MoneyText
import io.github.sharveshar.mnyboxd.ui.components.SectionHeader
import io.github.sharveshar.mnyboxd.ui.components.icon
import io.github.sharveshar.mnyboxd.ui.components.sharedContainer
import io.github.sharveshar.mnyboxd.ui.components.spokenAmount
import io.github.sharveshar.mnyboxd.ui.theme.AmountStyle
import io.github.sharveshar.mnyboxd.ui.components.staggered
import io.github.sharveshar.mnyboxd.ui.theme.Space
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.transactions.TransactionsViewModel
import io.github.sharveshar.mnyboxd.ui.transactions.transactionGroups
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class AccountsUiState(val loading: Boolean = true, val accounts: List<AccountUi> = emptyList()) {
    private val active get() = accounts.filter { !it.archived }
    val banks get() = active.filter { it.type.isBank }
    val cashAndWallets get() = active.filter { it.type == AccountType.CASH || it.type == AccountType.WALLET }
    val cards get() = active.filter { it.type == AccountType.CREDIT_CARD || it.type == AccountType.DEBIT_CARD }
    val archived get() = accounts.filter { it.archived }
    /** Debit cards share their bank's balance, so they are excluded to avoid double counting. */
    val netWorth get() = accounts.netWorth()
}

class AccountsViewModel(private val repos: Repositories) : ViewModel() {
    val state: StateFlow<AccountsUiState> = repos.accounts.observeWithBalances()
        .map { AccountsUiState(false, AccountUi.from(it)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountsUiState())

    /** Null when it worked, or why it didn't. */
    suspend fun fixBalance(account: AccountUi, actualPaise: Long, record: Boolean, clientRef: String): String? =
        (repos.balances.fix(account.id, actualPaise, account.balancePaise, record, clientRef) as? WriteResult.Rejected)?.reason
}

@Composable
fun AccountsScreen(
    viewModel: AccountsViewModel,
    contentPadding: PaddingValues,
    onOpen: (Long) -> Unit,
    onAdd: () -> Unit,
    cardsEnabled: Boolean = false,
    onCards: (() -> Unit)? = null,
    onTurnOnCards: (() -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showArchived by rememberSaveable { mutableStateOf(false) }
    val stagger = io.github.sharveshar.mnyboxd.ui.components.rememberStagger()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item(key = "title") {
            Row(Modifier.fillMaxWidth().padding(start = Space.gutter, end = Space.sm, top = Space.lg), verticalAlignment = Alignment.CenterVertically) {
                Text("Accounts", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f).semantics { heading() })
                IconButton(onClick = onAdd) { Icon(Icons.Rounded.Add, contentDescription = "Add account") }
            }
        }
        item(key = "networth") {
            val nw = state.netWorth
            Column(Modifier.staggered(stagger, 0).padding(horizontal = Space.gutter, vertical = Space.lg)) {
                Text("Net worth", style = MaterialTheme.typography.labelLarge, color = Mnyboxd.colors.muted)
                MoneyText(nw.netPaise, MaterialTheme.typography.displayMedium, isBalance = true, color = if (nw.netPaise < 0) Mnyboxd.colors.negative else MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(Space.md))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xxl)) {
                    LabeledAmount("Assets", nw.assetsPaise, isBalance = true)
                    LabeledAmount("Owed on cards", nw.liabilitiesPaise, isBalance = true, valueColor = if (nw.liabilitiesPaise > 0) Mnyboxd.colors.negative else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        fun section(title: String, list: List<AccountUi>) {
            if (list.isEmpty()) return
            item(key = "h-$title") { SectionHeader(title, Modifier.padding(horizontal = Space.gutter)) }
            items(list, key = { it.id }) { a -> AccountRow(a, onClick = { onOpen(a.id) }, modifier = Modifier.animateItem()) }
        }
        section("Bank accounts", state.banks)
        section("Cash & wallets", state.cashAndWallets)
        section("Cards", state.cards)
        // Credit cards: the bills page when the tools are on, otherwise a one-tap way to turn them on.
        if (state.cards.any { it.type == AccountType.CREDIT_CARD }) {
            if (cardsEnabled && onCards != null) {
                item(key = "cards-page") {
                    TextButton(onClick = onCards, modifier = Modifier.padding(horizontal = Space.sm)) { Text("Credit card bills and limits") }
                }
            } else if (!cardsEnabled && onTurnOnCards != null) {
                item(key = "cards-off") {
                    io.github.sharveshar.mnyboxd.ui.cards.CardsOffHint(onTurnOnCards, Modifier.padding(horizontal = Space.gutter, vertical = Space.sm))
                }
            }
        }
        if (!state.loading && state.banks.isEmpty() && state.cards.isEmpty()) {
            item(key = "hint") {
                EmptyState(
                    Icons.AutoMirrored.Rounded.ReceiptLong,
                    "Add your bank accounts and cards",
                    "MNYBOXD never asks for passwords, PINs or card numbers. Just a name and your current balance.",
                    action = { FilledTonalButton(onClick = onAdd) { Text("Add account") } },
                )
            }
        }
        if (state.archived.isNotEmpty()) {
            item(key = "archived-toggle") {
                Row(
                    Modifier.fillMaxWidth().clickable { showArchived = !showArchived }.heightIn(min = 48.dp).padding(horizontal = Space.gutter),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Archived (${state.archived.size})", style = MaterialTheme.typography.titleSmall, color = Mnyboxd.colors.muted, modifier = Modifier.weight(1f))
                    Icon(if (showArchived) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = if (showArchived) "Hide archived" else "Show archived", tint = Mnyboxd.colors.muted)
                }
            }
            if (showArchived) items(state.archived, key = { it.id }) { a -> AccountRow(a, onClick = { onOpen(a.id) }, modifier = Modifier.animateItem()) }
        }
    }
}

@Composable
private fun AccountRow(a: AccountUi, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val color = Mnyboxd.colors.categoryPalette[a.colorIndex.coerceIn(0, 9)]
    val hidden = LocalHideBalances.current
    val (value, label, valueColor) = when (a.type) {
        AccountType.CREDIT_CARD -> Triple(Money.format(a.outstandingPaise), if (a.balancePaise > 0) "credit" else "owed", if (a.outstandingPaise > 0) Mnyboxd.colors.negative else MaterialTheme.colorScheme.onSurface)
        AccountType.DEBIT_CARD -> Triple("", "", MaterialTheme.colorScheme.onSurface)
        else -> Triple(Money.format(a.balancePaise), "", if (a.balancePaise < 0) Mnyboxd.colors.negative else MaterialTheme.colorScheme.onSurface)
    }
    Row(
        modifier
            .sharedContainer("account-${a.id}")
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = Space.gutter, vertical = Space.sm)
            .semantics(mergeDescendants = true) {
                contentDescription = "${a.name}, ${a.subtitle}" + if (a.type == AccountType.DEBIT_CARD) "" else if (hidden) ", $HIDDEN_SPOKEN" else ", ${spokenAmount(if (a.type == AccountType.CREDIT_CARD) a.outstandingPaise else a.balancePaise)} $label"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(a.type.icon(), color)
        Spacer(Modifier.width(Space.md))
        Column(Modifier.weight(1f)) {
            Text(a.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(a.subtitle, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (value.isNotEmpty()) {
            Column(horizontalAlignment = Alignment.End) {
                AnimatedMoney(if (a.type == AccountType.CREDIT_CARD) a.outstandingPaise else a.balancePaise, AmountStyle.row, color = valueColor, isBalance = true)
                if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.labelSmall, color = Mnyboxd.colors.muted)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun AccountDetailScreen(
    accountId: Long,
    accountsViewModel: AccountsViewModel,
    transactionsViewModel: TransactionsViewModel,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onAddHere: () -> Unit,
    onOpenTransaction: (Long) -> Unit,
    cardsViewModel: io.github.sharveshar.mnyboxd.ui.cards.CardsViewModel? = null,
    onPayBill: ((Long, Long) -> Unit)? = null,
) {
    val deleteWithUndo = io.github.sharveshar.mnyboxd.ui.transactions.rememberDeleteWithUndo()
    val accounts by accountsViewModel.state.collectAsStateWithLifecycle()
    val tx by transactionsViewModel.state.collectAsStateWithLifecycle()
    val a = accounts.accounts.firstOrNull { it.id == accountId }
    val hidden = LocalHideBalances.current
    var fixing by rememberSaveable { mutableStateOf(false) }
    val fixAnchor = rememberOriginAnchor()
    if (a != null) FixBalancePopup(fixing, fixAnchor, a, hidden, accountsViewModel) { fixing = false }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
            Spacer(Modifier.weight(1f))
            if (a != null) IconButton(onClick = onEdit) { Icon(Icons.Rounded.Edit, contentDescription = "Edit account") }
        }
        if (a == null) {
            if (!accounts.loading) Text("This account no longer exists.", Modifier.padding(Space.gutter), color = Mnyboxd.colors.muted)
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item(key = "header") {
                val color = Mnyboxd.colors.categoryPalette[a.colorIndex.coerceIn(0, 9)]
                Column(
                    Modifier
                        .padding(horizontal = Space.gutter)
                        .sharedContainer("account-${a.id}")
                        .clip(RoundedCornerShape(24.dp))
                        .background(Mnyboxd.colors.card)
                        .padding(Space.xl)
                        .fillMaxWidth(),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(a.type.icon(), color)
                        Spacer(Modifier.width(Space.md))
                        Column(Modifier.weight(1f)) {
                            Text(a.name, style = MaterialTheme.typography.titleMedium)
                            Text(a.subtitle + if (a.archived) " · Archived" else "", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                        }
                    }
                    Spacer(Modifier.height(Space.lg))
                    when (a.type) {
                        AccountType.CREDIT_CARD -> {
                            Text("Outstanding", style = MaterialTheme.typography.labelLarge, color = Mnyboxd.colors.muted)
                            MoneyText(a.outstandingPaise, MaterialTheme.typography.displaySmall, isBalance = true, color = if (a.outstandingPaise > 0) Mnyboxd.colors.negative else MaterialTheme.colorScheme.onSurface)
                            a.creditLimitPaise?.takeIf { it > 0 && !hidden }?.let { limit ->
                                Spacer(Modifier.height(Space.md))
                                val used = a.outstandingPaise
                                val level = when {
                                    used >= limit -> BudgetLevel.EXCEEDED
                                    used * 100 >= limit * 80 -> BudgetLevel.WARNING
                                    else -> BudgetLevel.OK
                                }
                                BudgetBar((used.toDouble() / limit).toFloat(), level)
                                Spacer(Modifier.height(Space.sm))
                                Text("${Money.format((limit - used).coerceAtLeast(0))} available of ${Money.format(limit)}", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                            }
                            if (a.balancePaise > 0 && !hidden) Text("Credit balance ${Money.format(a.balancePaise)}", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.positive)
                        }
                        AccountType.DEBIT_CARD -> {
                            Text("Payments come from ${a.linkedAccountName ?: "its linked bank"}", style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted)
                            Spacer(Modifier.height(Space.xs))
                            MoneyText(a.balancePaise, MaterialTheme.typography.displaySmall, isBalance = true)
                        }
                        else -> {
                            Text("Balance", style = MaterialTheme.typography.labelLarge, color = Mnyboxd.colors.muted)
                            MoneyText(a.balancePaise, MaterialTheme.typography.displaySmall, isBalance = true, color = if (a.balancePaise < 0) Mnyboxd.colors.negative else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    AnimatedVisibility(!a.archived) {
                        Column {
                            Spacer(Modifier.height(Space.lg))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                                FilledTonalButton(onClick = onAddHere, modifier = Modifier.sharedContainer("entry-account-add", 24)) {
                                    Icon(Icons.Rounded.Add, contentDescription = null)
                                    Spacer(Modifier.width(Space.sm))
                                    Text("Add transaction")
                                }
                                // A debit card's balance is its bank's.
                                if (a.type != AccountType.DEBIT_CARD) OutlinedButton(onClick = { fixing = true }, modifier = Modifier.originAnchor(fixAnchor)) { Text("Fix balance") }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(Space.md))
            }
            if (a.type == AccountType.CREDIT_CARD && cardsViewModel != null && onPayBill != null) {
                item(key = "card-bill") {
                    val cards by cardsViewModel.state.collectAsStateWithLifecycle()
                    val card = cards.cards.firstOrNull { it.id == a.id }
                    if (cards.enabled && card != null) {
                        io.github.sharveshar.mnyboxd.ui.cards.CardBillSection(card, cards.today, cards.categories, cardsViewModel, onPayBill, onEdit)
                        Spacer(Modifier.height(Space.md))
                    }
                }
            }
            transactionGroups(tx, onOpenTransaction, onDelete = deleteWithUndo)
            if (!tx.loading && tx.groups.isEmpty()) {
                item(key = "empty") { EmptyState(Icons.AutoMirrored.Rounded.ReceiptLong, "No transactions", "Transactions for this account will show up here.") }
            }
            item(key = "bottom") { Spacer(Modifier.height(Space.xxxl)) }
        }
    }
}
