// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.loans

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.core.money.AmountInput
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.core.time.SelectableRange
import io.github.sharveshar.mnyboxd.data.db.LoanRepaymentRow
import io.github.sharveshar.mnyboxd.domain.loans.LoanRules
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.ui.common.AccountUi
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.components.AmountField
import io.github.sharveshar.mnyboxd.ui.components.CalendarPicker
import io.github.sharveshar.mnyboxd.ui.components.DetailRow
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.LocalAppMessages
import io.github.sharveshar.mnyboxd.ui.components.MoneyText
import io.github.sharveshar.mnyboxd.ui.components.OriginAnchor
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SectionHeader
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import io.github.sharveshar.mnyboxd.ui.components.spokenAmount
import io.github.sharveshar.mnyboxd.ui.goals.GoalBar
import io.github.sharveshar.mnyboxd.ui.theme.AmountStyle
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.launch
import java.time.LocalDate

/** One record of money lent or borrowed: what's left, repayments, and the history. */
@Composable
fun LoanDetailScreen(viewModel: LoanDetailViewModel, onBack: () -> Unit, onEdit: () -> Unit, onDeleted: () -> Unit) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val messages = LocalAppMessages.current
    LaunchedEffect(Unit) {
        viewModel.events.collect { e ->
            when (e) {
                LoanDetailEvent.Deleted -> { messages?.show("Record deleted"); onDeleted() }
                is LoanDetailEvent.Message -> messages?.show(e.text)
            }
        }
    }
    var repaying by remember { mutableStateOf(false) }
    var settling by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<LoanRepaymentRow?>(null) }
    var removingShown by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val repayAnchor = rememberOriginAnchor()
    val settleAnchor = rememberOriginAnchor()
    val menuAnchor = rememberOriginAnchor()

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        val l = s.loan
        Row(Modifier.fillMaxWidth().padding(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
            Spacer(Modifier.weight(1f))
            if (l != null) {
                IconButton(onClick = onEdit) { Icon(Icons.Rounded.Edit, contentDescription = "Edit record") }
                Column(Modifier.originAnchor(menuAnchor)) {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "More options") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, shape = RoundedCornerShape(16.dp), containerColor = Mnyboxd.colors.cardElevated) {
                        DropdownMenuItem(text = { Text("Delete", color = Mnyboxd.colors.negative) }, onClick = { menuOpen = false; confirmDelete = true })
                    }
                }
            }
        }
        if (l == null) {
            if (!s.loading) Text("This record no longer exists.", Modifier.padding(Space.gutter), color = Mnyboxd.colors.muted)
            return@Column
        }
        val b = l.balance
        LazyColumn(Modifier.fillMaxSize()) {
            item(key = "header") {
                SectionCard(Modifier.padding(horizontal = Space.gutter), padding = Space.xl) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(LoanWords.icon(l.kind), if (b.settled) Mnyboxd.colors.muted else MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(Space.md))
                        Column(Modifier.weight(1f)) {
                            Text(l.person, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(if (l.kind == LoanKind.LENT) "Money lent" else "Money borrowed", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                        }
                    }
                    Spacer(Modifier.height(Space.lg))
                    Column(
                        Modifier.semantics(mergeDescendants = true) {
                            contentDescription = if (b.settled) "${LoanWords.title(l)}, settled" else "${LoanWords.owes(l)} ${Money.format(b.remainingPaise)}"
                        },
                    ) {
                        Text(if (b.settled) "Settled" else LoanWords.owes(l), style = MaterialTheme.typography.labelLarge, color = Mnyboxd.colors.muted)
                        MoneyText(if (b.settled) b.amountPaise else b.remainingPaise, MaterialTheme.typography.displaySmall, color = if (b.settled) Mnyboxd.colors.muted else MaterialTheme.colorScheme.onSurface)
                        Text(
                            "of ${Money.format(b.amountPaise)} · ${Money.format(b.repaidPaise)} repaid",
                            style = AmountStyle.compact,
                            color = Mnyboxd.colors.muted,
                        )
                        Spacer(Modifier.height(Space.lg))
                        GoalBar(b.fraction, height = 8.dp)
                        Spacer(Modifier.height(Space.sm))
                        Text(LoanWords.statusLine(l, s.today), style = MaterialTheme.typography.labelMedium, color = loanStatusColor(l.status(s.today)))
                    }
                }
            }
            item(key = "actions") {
                Column(Modifier.padding(horizontal = Space.gutter, vertical = Space.lg)) {
                    if (!b.settled) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            Button(onClick = { repaying = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).originAnchor(repayAnchor)) { Text("Add repayment") }
                            OutlinedButton(onClick = { settling = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).originAnchor(settleAnchor)) { Text("Settle in full") }
                        }
                        Spacer(Modifier.height(Space.sm))
                    }
                    Text(
                        if (l.kind == LoanKind.LENT) "Money lent and paid back isn't spending or income, so it stays out of your reports and budgets."
                        else "Money borrowed and repaid isn't income or spending, so it stays out of your reports and budgets.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Mnyboxd.colors.muted,
                    )
                }
            }
            item(key = "details") {
                Column(Modifier.padding(horizontal = Space.gutter)) {
                    DetailRow(if (l.kind == LoanKind.LENT) "Lent on" else "Borrowed on", LoanWords.date(l.date, s.today))
                    DetailRow("Due", l.dueDate?.let { LoanWords.date(it, s.today) } ?: "No due date")
                    DetailRow(if (l.kind == LoanKind.LENT) "Paid from" else "Received in", accountText(l.accountId, l.accountName))
                    if (l.description.isNotBlank()) {
                        Text(l.description, style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted, modifier = Modifier.padding(vertical = Space.sm))
                    }
                }
            }
            item(key = "history-h") { SectionHeader("Repayments", Modifier.padding(horizontal = Space.gutter).padding(top = Space.lg)) }
            if (s.repayments.isEmpty()) {
                item(key = "history-empty") {
                    Text("None yet.", style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted, modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.sm))
                }
            }
            items(s.repayments, key = { it.repayment.id }) { r ->
                RepaymentRow(r, s.today, Modifier.animateItem()) { removing = r; removingShown = true }
            }
            item(key = "end") { Spacer(Modifier.height(Space.xxxl)) }
        }

        RepaymentPopup(
            visible = repaying,
            anchor = repayAnchor,
            loan = l,
            settle = false,
            today = s.today,
            accounts = s.accounts,
            onSave = { amount, date, account, note -> viewModel.repay(amount, date, account, note) },
            onDismiss = { repaying = false },
        )
        RepaymentPopup(
            visible = settling,
            anchor = settleAnchor,
            loan = l,
            settle = true,
            today = s.today,
            accounts = s.accounts,
            onSave = { _, date, account, _ -> viewModel.settle(date, account) },
            onDismiss = { settling = false },
        )

        OriginPopup(visible = removingShown, anchor = null, onDismissRequest = { removingShown = false }) {
            val r = removing
            Column(Modifier.padding(Space.xxl)) {
                Text("Remove this repayment?", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(Space.md))
                if (r != null) {
                    Text(
                        "${Money.format(r.repayment.amountPaise)} on ${LoanWords.date(LocalDate.parse(r.repayment.date), s.today)} goes back to being owed." +
                            if (r.repayment.accountId != null) " Its transfer is removed from your accounts too." else "",
                        color = Mnyboxd.colors.muted,
                    )
                }
                Spacer(Modifier.height(Space.xl))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { removingShown = false }) { Text("Keep") }
                    Spacer(Modifier.width(Space.sm))
                    Button(
                        onClick = { removingShown = false; r?.let { viewModel.deleteRepayment(it.repayment.id) } },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    ) { Text("Remove") }
                }
            }
        }

        OriginPopup(visible = confirmDelete, anchor = menuAnchor, onDismissRequest = { confirmDelete = false }) {
            Column(Modifier.padding(Space.xxl)) {
                Text("Delete this record?", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(Space.md))
                Text(
                    "${LoanWords.title(l)} and its ${s.repayments.size} " + (if (s.repayments.size == 1) "repayment" else "repayments") +
                        " will be deleted, with the transfers made for them, so your balances go back to how they were. This can't be undone.",
                    color = Mnyboxd.colors.muted,
                )
                Spacer(Modifier.height(Space.xl))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { confirmDelete = false }) { Text("Keep") }
                    Spacer(Modifier.width(Space.sm))
                    Button(
                        onClick = { confirmDelete = false; viewModel.delete() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    ) { Text("Delete record") }
                }
            }
        }
    }
}

/** "HDFC", or why there's none: never picked, or since deleted. */
fun accountText(accountId: Long?, name: String?): String = when {
    accountId == null -> "No account (balances unchanged)"
    name == null -> "Deleted account"
    else -> name
}

@Composable
private fun RepaymentRow(r: LoanRepaymentRow, today: LocalDate, modifier: Modifier, onRemove: () -> Unit) {
    val p = r.repayment
    val day = Formats.relativeDay(LocalDate.parse(p.date), today)
    val sub = listOfNotNull(day, r.accountName ?: if (p.accountId != null) "Deleted account" else null, p.note.takeIf { it.isNotBlank() }).joinToString(" · ")
    Row(
        modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Remove repayment", onClick = onRemove)
            .heightIn(min = 56.dp)
            .padding(horizontal = Space.gutter, vertical = Space.sm)
            .semantics(mergeDescendants = true) { contentDescription = "Repaid ${spokenAmount(p.amountPaise)}, $sub" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Repaid", style = MaterialTheme.typography.bodyLarge)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(Space.sm))
        Text(Money.format(p.amountPaise), style = AmountStyle.row)
    }
}

/** A repayment (amount, day, account, note), or settling in full (what's left, day, account). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RepaymentPopup(
    visible: Boolean,
    anchor: OriginAnchor?,
    loan: LoanUi,
    settle: Boolean,
    today: LocalDate,
    accounts: List<AccountUi>,
    onSave: suspend (String, LocalDate, Long?, String) -> String?,
    onDismiss: () -> Unit,
) {
    val remaining = loan.balance.remainingPaise
    var amount by remember(visible) { mutableStateOf(AmountInput.fromPaise(remaining).text) }
    var note by remember(visible) { mutableStateOf("") }
    var date by remember(visible) { mutableStateOf(today) }
    var account by remember(visible) { mutableStateOf(loan.accountId?.takeIf { id -> accounts.any { it.id == id } }) }
    var picking by remember(visible) { mutableStateOf(false) }
    var error by remember(visible) { mutableStateOf<String?>(null) }
    var busy by remember(visible) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    OriginPopup(visible = visible, anchor = anchor, onDismissRequest = onDismiss) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(Space.xxl)) {
            Text(if (settle) "Settle in full" else "Add repayment", style = MaterialTheme.typography.titleLarge)
            Text(LoanWords.title(loan), style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(Space.lg))
            if (settle) {
                DetailRow("Still owed", Money.format(remaining))
                Text(
                    "Recorded as one last repayment of this amount.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Mnyboxd.colors.muted,
                )
                error?.let { Text(it, color = Mnyboxd.colors.negative, style = MaterialTheme.typography.bodySmall) }
            } else {
                AmountField(amount, { amount = it; error = null }, "Amount repaid", error = error, supporting = "${Money.format(remaining)} still owed")
            }
            Spacer(Modifier.height(Space.sm))
            TextButton(onClick = { picking = !picking }) { Text("Date · " + Formats.relativeDay(date, today)) }
            AnimatedVisibility(picking) {
                CalendarPicker(
                    selected = date,
                    today = today,
                    range = SelectableRange(minOf(loan.date, today), today),
                    onSelect = { date = it; picking = false },
                )
            }
            Text(
                if (loan.kind == LoanKind.LENT) "Received in" else "Paid from",
                style = MaterialTheme.typography.labelMedium,
                color = Mnyboxd.colors.muted,
                modifier = Modifier.padding(top = Space.sm, bottom = Space.xs),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                SelectChip(account == null, "No account", { account = null })
                accounts.forEach { a -> SelectChip(account == a.id, a.name, { account = a.id }) }
            }
            if (!settle) {
                Spacer(Modifier.height(Space.sm))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(LoanRules.MAX_NOTE) },
                    label = { Text("Note (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(Space.lg))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(Modifier.width(Space.sm))
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            val e = onSave(amount, date, account, note)
                            busy = false
                            if (e == null) onDismiss() else error = e
                        }
                    },
                ) { Text(if (settle) "Settle" else "Add") }
            }
        }
    }
}
