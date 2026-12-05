// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.subscriptions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.core.money.AmountInput
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.core.time.SelectableRange
import io.github.sharveshar.mnyboxd.data.db.SubscriptionPaymentRow
import io.github.sharveshar.mnyboxd.domain.model.SubscriptionStatus
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.components.AmountField
import io.github.sharveshar.mnyboxd.ui.components.CalendarPicker
import io.github.sharveshar.mnyboxd.ui.components.DetailRow
import io.github.sharveshar.mnyboxd.ui.components.LocalAppMessages
import io.github.sharveshar.mnyboxd.ui.components.MoneyText
import io.github.sharveshar.mnyboxd.ui.components.OriginAnchor
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SectionHeader
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import io.github.sharveshar.mnyboxd.ui.components.spokenAmount
import io.github.sharveshar.mnyboxd.ui.theme.AmountStyle
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * One subscription: its next payment, "Mark as paid", its details and the payments marked so far.
 * [onRecordExpense] opens Quick Add filled in from a payment; nothing is saved until the user does.
 */
@Composable
fun SubscriptionDetailScreen(
    viewModel: SubscriptionDetailViewModel,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDeleted: () -> Unit,
    onRecordExpense: (Long) -> Unit,
) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val messages = LocalAppMessages.current
    LaunchedEffect(Unit) {
        viewModel.events.collect { e ->
            when (e) {
                SubscriptionDetailEvent.Deleted -> { messages?.show("Subscription deleted"); onDeleted() }
                is SubscriptionDetailEvent.Message -> messages?.show(e.text)
                is SubscriptionDetailEvent.RecordExpense -> onRecordExpense(e.paymentId)
            }
        }
    }
    var paying by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<SubscriptionPaymentRow?>(null) }
    var removingShown by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val payAnchor = rememberOriginAnchor()
    val menuAnchor = rememberOriginAnchor()

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        val sub = s.subscription
        Row(Modifier.fillMaxWidth().padding(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
            Spacer(Modifier.weight(1f))
            if (sub != null) {
                IconButton(onClick = onEdit) { Icon(Icons.Rounded.Edit, contentDescription = "Edit subscription") }
                Column(Modifier.originAnchor(menuAnchor)) {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "More options") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, shape = RoundedCornerShape(16.dp), containerColor = Mnyboxd.colors.cardElevated) {
                        when (sub.status) {
                            SubscriptionStatus.ACTIVE -> {
                                DropdownMenuItem(text = { Text("Pause") }, onClick = { menuOpen = false; viewModel.setStatus(SubscriptionStatus.PAUSED) })
                                DropdownMenuItem(text = { Text("Mark as cancelled") }, onClick = { menuOpen = false; viewModel.setStatus(SubscriptionStatus.CANCELLED) })
                            }
                            SubscriptionStatus.PAUSED -> {
                                DropdownMenuItem(text = { Text("Resume") }, onClick = { menuOpen = false; viewModel.setStatus(SubscriptionStatus.ACTIVE) })
                                DropdownMenuItem(text = { Text("Mark as cancelled") }, onClick = { menuOpen = false; viewModel.setStatus(SubscriptionStatus.CANCELLED) })
                            }
                            SubscriptionStatus.CANCELLED ->
                                DropdownMenuItem(text = { Text("Make active again") }, onClick = { menuOpen = false; viewModel.setStatus(SubscriptionStatus.ACTIVE) })
                        }
                        DropdownMenuItem(text = { Text("Delete", color = Mnyboxd.colors.negative) }, onClick = { menuOpen = false; confirmDelete = true })
                    }
                }
            }
        }
        if (sub == null) {
            if (!s.loading) Text("This subscription no longer exists.", Modifier.padding(Space.gutter), color = Mnyboxd.colors.muted)
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item(key = "header") { Header(sub, s.today, Modifier.padding(horizontal = Space.gutter)) }
            item(key = "actions") {
                Column(Modifier.padding(horizontal = Space.gutter, vertical = Space.lg)) {
                    if (sub.active) {
                        Button(
                            onClick = { paying = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).originAnchor(payAnchor),
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(Space.xs))
                            Text("Mark as paid")
                        }
                        Spacer(Modifier.height(Space.sm))
                    }
                    Text(
                        when (sub.status) {
                            SubscriptionStatus.ACTIVE -> "A subscription is a reminder of what's due, not spending. Mark a payment as paid once you've made it; you can then add it to your expenses."
                            SubscriptionStatus.PAUSED -> "Paused: nothing is due and it isn't in your totals. Resuming moves the next payment to its first date from today."
                            SubscriptionStatus.CANCELLED -> "Cancelled: nothing is due and it isn't in your totals. Its payment history is kept."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Mnyboxd.colors.muted,
                    )
                }
            }
            item(key = "details") { Details(sub, Modifier.padding(horizontal = Space.gutter)) }
            item(key = "history-h") { SectionHeader("Payment history", Modifier.padding(horizontal = Space.gutter).padding(top = Space.lg)) }
            if (s.payments.isEmpty()) {
                item(key = "history-empty") {
                    Text("No payments marked yet.", style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted, modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.sm))
                }
            }
            items(s.payments, key = { it.payment.id }) { p ->
                PaymentRow(
                    p,
                    s.today,
                    Modifier.animateItem(),
                    onRecord = { viewModel.recordExpense(p.payment.id) },
                    onRemove = { removing = p; removingShown = true },
                )
            }
            item(key = "end") { Spacer(Modifier.height(Space.xxxl)) }
        }

        MarkPaidPopup(
            visible = paying,
            anchor = payAnchor,
            subscription = sub,
            today = s.today,
            onSave = { amount, date, record -> viewModel.markPaid(amount, date, record) },
            onDismiss = { paying = false },
        )

        OriginPopup(visible = removingShown, anchor = null, onDismissRequest = { removingShown = false }) {
            val p = removing
            Column(Modifier.padding(Space.xxl)) {
                Text("Remove this payment?", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(Space.md))
                if (p != null) {
                    val due = LocalDate.parse(p.payment.dueDate)
                    Text(
                        "The payment due ${SubscriptionWords.date(due, s.today)} goes back to unpaid if it's the latest one." +
                            if (p.expenseId != null) " The expense you recorded for it stays in Transactions; delete it there if you need to." else "",
                        color = Mnyboxd.colors.muted,
                    )
                }
                Spacer(Modifier.height(Space.xl))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { removingShown = false }) { Text("Keep") }
                    Spacer(Modifier.width(Space.sm))
                    Button(
                        onClick = { removingShown = false; p?.let { viewModel.deletePayment(it.payment.id) } },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    ) { Text("Remove") }
                }
            }
        }

        OriginPopup(visible = confirmDelete, anchor = menuAnchor, onDismissRequest = { confirmDelete = false }) {
            Column(Modifier.padding(Space.xxl)) {
                Text("Delete ${sub.name}?", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(Space.md))
                Text(
                    "The subscription, its reminders and its history of ${s.payments.size} " + (if (s.payments.size == 1) "payment" else "payments") +
                        " will be deleted. Expenses you recorded stay in Transactions. This can't be undone; mark it as cancelled to keep the history.",
                    color = Mnyboxd.colors.muted,
                )
                Spacer(Modifier.height(Space.xl))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { confirmDelete = false }) { Text("Keep") }
                    Spacer(Modifier.width(Space.sm))
                    Button(
                        onClick = { confirmDelete = false; viewModel.delete() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    ) { Text("Delete subscription") }
                }
            }
        }
    }
}

@Composable
private fun Header(sub: SubscriptionUi, today: LocalDate, modifier: Modifier) {
    SectionCard(modifier, padding = Space.xl) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SubscriptionBadge(sub, dim = !sub.active, size = 40.dp)
            Spacer(Modifier.width(Space.md))
            Text(sub.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            SubscriptionStatusTag(sub.status)
        }
        Spacer(Modifier.height(Space.lg))
        Column(Modifier.semantics(mergeDescendants = true) { contentDescription = "${sub.name}, ${SubscriptionWords.price(sub)}" }) {
            MoneyText(sub.amountPaise, MaterialTheme.typography.displaySmall, color = if (sub.active) MaterialTheme.colorScheme.onSurface else Mnyboxd.colors.muted)
            Text(sub.frequency.label, style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted)
        }
        if (sub.active) {
            Spacer(Modifier.height(Space.lg))
            Column(Modifier.semantics(mergeDescendants = true) { }) {
                Text("Next payment", style = MaterialTheme.typography.labelLarge, color = Mnyboxd.colors.muted)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(SubscriptionWords.date(sub.nextDue, today), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text(SubscriptionWords.due(sub.nextDue, today), style = MaterialTheme.typography.labelLarge, color = dueColor(sub.nextDue, today))
                }
            }
        }
    }
}

@Composable
private fun Details(sub: SubscriptionUi, modifier: Modifier) {
    Column(modifier) {
        DetailRow("Billed", "${Money.format(sub.amountPaise)} ${SubscriptionWords.per(sub.frequency)}")
        if (sub.frequency != io.github.sharveshar.mnyboxd.domain.model.BillingFrequency.MONTHLY) DetailRow("Per month", Money.format(sub.cost.monthlyPaise))
        if (sub.frequency != io.github.sharveshar.mnyboxd.domain.model.BillingFrequency.YEARLY) DetailRow("Per year", Money.format(sub.cost.yearlyPaise))
        DetailRow("Category", sub.categoryName ?: "Not set")
        DetailRow("Paid from", sub.accountName ?: "Not set")
        DetailRow("Reminder", SubscriptionWords.reminder(sub.remindDaysBefore))
        if (sub.description.isNotBlank()) {
            Text(sub.description, style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted, modifier = Modifier.padding(vertical = Space.sm))
        }
    }
}

/** A marked payment: which date it was for, when it was paid, and whether its expense is recorded. */
@Composable
private fun PaymentRow(p: SubscriptionPaymentRow, today: LocalDate, modifier: Modifier, onRecord: () -> Unit, onRemove: () -> Unit) {
    val due = LocalDate.parse(p.payment.dueDate)
    val paid = LocalDate.parse(p.payment.paidOn)
    val recorded = p.expenseId != null
    Row(
        modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Remove payment", onClick = onRemove)
            .heightIn(min = 56.dp)
            .padding(horizontal = Space.gutter, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).semantics(mergeDescendants = true) {
                contentDescription = "Paid ${spokenAmount(p.payment.amountPaise)} on ${Formats.relativeDay(paid, today)}, for the payment due ${SubscriptionWords.date(due, today)}, " +
                    if (recorded) "expense recorded" else "no expense recorded"
            },
        ) {
            Text("Paid ${Formats.relativeDay(paid, today)}", style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            Text("For ${SubscriptionWords.date(due, today)}" + if (recorded) " · Expense recorded" else "", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, maxLines = 1)
        }
        Spacer(Modifier.width(Space.sm))
        Column(horizontalAlignment = Alignment.End) {
            Text(Money.format(p.payment.amountPaise), style = AmountStyle.row)
            if (!recorded) TextButton(onClick = onRecord) { Text("Record expense") }
        }
    }
}

/** The payment now due was made: how much, which day, and whether to add it as an expense next. */
@Composable
private fun MarkPaidPopup(
    visible: Boolean,
    anchor: OriginAnchor?,
    subscription: SubscriptionUi,
    today: LocalDate,
    onSave: suspend (String, LocalDate, Boolean) -> String?,
    onDismiss: () -> Unit,
) {
    var amount by remember(visible) { mutableStateOf(AmountInput.fromPaise(subscription.amountPaise).text) }
    var date by remember(visible) { mutableStateOf(today) }
    var record by rememberSaveable(visible) { mutableStateOf(true) }
    var picking by remember(visible) { mutableStateOf(false) }
    var error by remember(visible) { mutableStateOf<String?>(null) }
    var busy by remember(visible) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    OriginPopup(visible = visible, anchor = anchor, onDismissRequest = onDismiss) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(Space.xxl)) {
            Text("Mark as paid", style = MaterialTheme.typography.titleLarge)
            Text(
                "${subscription.name} · due ${SubscriptionWords.date(subscription.nextDue, today)}",
                style = MaterialTheme.typography.bodyMedium,
                color = Mnyboxd.colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(Space.lg))
            AmountField(amount, { amount = it; error = null }, "Amount paid", error = error)
            Spacer(Modifier.height(Space.sm))
            TextButton(onClick = { picking = !picking }) { Text("Paid · " + Formats.relativeDay(date, today)) }
            AnimatedVisibility(picking) {
                CalendarPicker(
                    selected = date,
                    today = today,
                    range = SelectableRange.forTransactions(today),
                    onSelect = { date = it; picking = false },
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = record, role = Role.Switch, onValueChange = { record = it })
                    .padding(vertical = Space.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Add it to my expenses", style = MaterialTheme.typography.bodyLarge)
                    Text("Quick Add opens filled in. Nothing is saved until you tap Save.", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                }
                Spacer(Modifier.width(Space.xl))
                Switch(checked = record, onCheckedChange = null)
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
                            val e = onSave(amount, date, record)
                            busy = false
                            if (e == null) onDismiss() else error = e
                        }
                    },
                ) { Text("Mark as paid") }
            }
        }
    }
}
