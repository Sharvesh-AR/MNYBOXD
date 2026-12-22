// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.EditCalendar
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.core.money.AmountInput
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.repo.CardState
import io.github.sharveshar.mnyboxd.data.repo.CardTotals
import io.github.sharveshar.mnyboxd.domain.cards.BillStatus
import io.github.sharveshar.mnyboxd.domain.cards.CardBill
import io.github.sharveshar.mnyboxd.domain.cards.CardMath
import io.github.sharveshar.mnyboxd.domain.insights.BudgetLevel
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.components.AmountField
import io.github.sharveshar.mnyboxd.ui.components.AnimatedMoney
import io.github.sharveshar.mnyboxd.ui.components.BudgetBar
import io.github.sharveshar.mnyboxd.ui.components.CategoryIcons
import io.github.sharveshar.mnyboxd.ui.components.EmptyState
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.LabeledAmount
import io.github.sharveshar.mnyboxd.ui.components.MoneyText
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SectionHeader
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.theme.AmountStyle
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import java.time.LocalDate

// ---------- Shared wording and colours ----------

/** One short line about a bill: "₹12,340 due in 4 days", "Paid", "Overdue by 2 days". */
fun billLine(bill: CardBill, today: LocalDate): String = when (bill.status) {
    BillStatus.NOTHING_DUE -> "No bill this cycle"
    BillStatus.PAID -> if (bill.markedPaid) "Bill marked as paid" else "Bill paid"
    else -> "${Money.format(bill.leftPaise)} · ${CardMath.dueText(bill.due, today).replaceFirstChar { it.lowercase() }}"
}

@Composable
fun billColor(status: BillStatus?): Color = when (status) {
    BillStatus.OVERDUE, BillStatus.DUE_TODAY -> Mnyboxd.colors.negative
    BillStatus.DUE_SOON -> Mnyboxd.colors.warning
    BillStatus.PAID -> Mnyboxd.colors.positive
    else -> Mnyboxd.colors.muted
}

private fun limitLevel(used: Int?): BudgetLevel = when {
    used == null -> BudgetLevel.OK
    used >= 100 -> BudgetLevel.EXCEEDED
    used >= 80 -> BudgetLevel.WARNING
    else -> BudgetLevel.OK
}

/** "Owed ₹12,000 of ₹1,00,000 · 12% used", the card's limit bar. */
@Composable
private fun LimitBar(card: CardState) {
    val limit = card.limitPaise ?: return
    val used = card.utilisation ?: 0
    BudgetBar((card.outstandingPaise.toDouble() / limit).toFloat(), limitLevel(used))
    Spacer(Modifier.height(Space.xs))
    Text(
        "${Money.format(card.availablePaise ?: 0)} available of ${Money.format(limit)} · $used% used",
        style = MaterialTheme.typography.bodySmall,
        color = Mnyboxd.colors.muted,
    )
}

// ---------- Credit cards page ----------

@Composable
fun CardsScreen(
    viewModel: CardsViewModel,
    onBack: () -> Unit,
    onOpen: (Long) -> Unit,
    onAdd: () -> Unit,
    onSettings: () -> Unit,
    onPayBill: (cardId: Long, amountPaise: Long) -> Unit,
) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); viewModel.consumeMessage() } }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        SubScreen(
            "Credit cards",
            onBack,
            actions = {
                IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, contentDescription = "Credit card settings") }
                IconButton(onClick = onAdd) { Icon(Icons.Rounded.Add, contentDescription = "Add credit card") }
            },
        ) {
            LazyColumn(Modifier.fillMaxSize()) {
                if (!s.loading && s.cards.isEmpty()) {
                    item(key = "empty") {
                        EmptyState(
                            Icons.Rounded.CreditCard,
                            "No credit cards yet",
                            "Add each card you use with its limit, statement day and due day. MNYBOXD tracks what you owe and reminds you before bills are due. It never asks for card numbers.",
                            action = { FilledTonalButton(onClick = onAdd) { Text("Add credit card") } },
                        )
                    }
                }
                if (s.active.isNotEmpty()) {
                    item(key = "totals") { TotalsCard(s.totals, Modifier.padding(horizontal = Space.gutter, vertical = Space.md)) }
                }
                if (s.unpaid.isNotEmpty()) {
                    item(key = "due-h") { SectionHeader("Bills to pay", Modifier.padding(horizontal = Space.gutter)) }
                    items(s.unpaid, key = { "due-${it.id}" }) { c ->
                        DueRow(c, s.today, onPay = { onPayBill(c.id, c.bill!!.leftPaise) }, onPaid = { viewModel.setPaid(c, true) }, onOpen = { onOpen(c.id) })
                    }
                }
                if (s.active.isNotEmpty()) {
                    item(key = "cards-h") { SectionHeader(if (s.active.size == 1) "Your card" else "Your ${s.active.size} cards", Modifier.padding(horizontal = Space.gutter)) }
                    items(s.active, key = { it.id }) { c ->
                        CardTile(c, s.today, Modifier.padding(horizontal = Space.gutter, vertical = Space.xs).animateItem()) { onOpen(c.id) }
                    }
                }
                if (s.archived.isNotEmpty()) {
                    item(key = "arch") {
                        TextButton(onClick = { showArchived = !showArchived }, modifier = Modifier.padding(horizontal = Space.md)) {
                            Text(if (showArchived) "Hide archived cards" else "Archived cards (${s.archived.size})")
                        }
                    }
                    if (showArchived) items(s.archived, key = { it.id }) { c ->
                        CardTile(c, s.today, Modifier.padding(horizontal = Space.gutter, vertical = Space.xs)) { onOpen(c.id) }
                    }
                }
                item(key = "bottom") { Spacer(Modifier.height(Space.xxxl)) }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(Space.lg))
    }
}

@Composable
private fun TotalsCard(t: CardTotals, modifier: Modifier = Modifier) {
    SectionCard(modifier, padding = Space.xl) {
        Text("Owed on all cards", style = MaterialTheme.typography.labelLarge, color = Mnyboxd.colors.muted)
        MoneyText(t.owedPaise, MaterialTheme.typography.displaySmall, color = if (t.owedPaise > 0) Mnyboxd.colors.negative else MaterialTheme.colorScheme.onSurface)
        if (t.limitPaise > 0) {
            Spacer(Modifier.height(Space.md))
            BudgetBar((t.owedPaise.toDouble() / t.limitPaise).toFloat(), limitLevel(t.utilisation))
            Spacer(Modifier.height(Space.md))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xxl)) {
                LabeledAmount("Available", t.availablePaise)
                LabeledAmount("Total limit", t.limitPaise)
            }
            Spacer(Modifier.height(Space.xs))
            Text("${t.utilisation ?: 0}% of your credit used", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
        }
        if (t.dueSoonPaise > 0) {
            Spacer(Modifier.height(Space.sm))
            Text("${Money.format(t.dueSoonPaise)} in bills still to pay", style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.warning)
        }
    }
}

@Composable
private fun DueRow(c: CardState, today: LocalDate, onPay: () -> Unit, onPaid: () -> Unit, onOpen: () -> Unit) {
    val bill = c.bill ?: return
    SectionCard(Modifier.padding(horizontal = Space.gutter, vertical = Space.xs), padding = Space.lg, onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(c.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    CardMath.dueText(bill.due, today) + " · " + bill.due.format(Formats.dayHeader),
                    style = MaterialTheme.typography.bodySmall,
                    color = billColor(bill.status),
                )
            }
            AnimatedMoney(bill.leftPaise, AmountStyle.row)
        }
        Spacer(Modifier.height(Space.sm))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Button(onClick = onPay) { Text("Pay bill") }
            OutlinedButton(onClick = onPaid) { Text("Mark as paid") }
        }
    }
}

@Composable
private fun CardTile(c: CardState, today: LocalDate, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val color = Mnyboxd.colors.categoryPalette[c.account.colorIndex.coerceIn(0, 9)]
    SectionCard(
        modifier.semantics(mergeDescendants = true) { contentDescription = "${c.name}, ${Money.format(c.outstandingPaise)} owed" },
        padding = Space.lg,
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.CreditCard, color, size = 36.dp)
            Spacer(Modifier.width(Space.md))
            Column(Modifier.weight(1f)) {
                Text(c.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val line = c.bill?.let { billLine(it, today) } ?: "Set the statement and due days to track bills"
                Text(line, style = MaterialTheme.typography.bodySmall, color = billColor(c.bill?.status), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                AnimatedMoney(c.outstandingPaise, AmountStyle.row, color = if (c.outstandingPaise > 0) Mnyboxd.colors.negative else MaterialTheme.colorScheme.onSurface)
                Text("owed", style = MaterialTheme.typography.labelSmall, color = Mnyboxd.colors.muted)
            }
        }
        if (c.limitPaise != null) {
            Spacer(Modifier.height(Space.md))
            LimitBar(c)
        }
        Spacer(Modifier.height(Space.xs))
        Text(
            "Spent ${Money.format(c.cycle.spentPaise)} this cycle" + if (c.cycle.purchases > 0) " · ${c.cycle.purchases} purchase${if (c.cycle.purchases == 1) "" else "s"}" else "",
            style = MaterialTheme.typography.bodySmall,
            color = Mnyboxd.colors.muted,
        )
    }
}

// ---------- A card's own page: bill, cycle, limit ----------

@OptIn(ExperimentalLayoutApi::class)
/**
 * The bill section on a credit card's page (credit card tools on). Statement and due days come from
 * the card's editor ([onEditCard]); the rest can be changed here.
 */
@Composable
fun CardBillSection(
    card: CardState,
    today: LocalDate,
    categories: Map<Long, io.github.sharveshar.mnyboxd.ui.common.CategoryUi>,
    viewModel: CardsViewModel,
    onPayBill: (Long, Long) -> Unit,
    onEditCard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var editBill by rememberSaveable { mutableStateOf(false) }
    Column(modifier.padding(horizontal = Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        val bill = card.bill
        if (bill == null) {
            SectionCard(padding = Space.lg, onClick = onEditCard) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Rounded.EditCalendar, MaterialTheme.colorScheme.secondary, size = 36.dp)
                    Spacer(Modifier.width(Space.md))
                    Column(Modifier.weight(1f)) {
                        Text("Set your bill dates", style = MaterialTheme.typography.bodyLarge)
                        Text("Add the statement day and due day to see each bill and get reminders before it's due.", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                    }
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Mnyboxd.colors.muted)
                }
            }
        } else {
            SectionCard(padding = Space.xl) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Current bill", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                    StatusPill(bill, today)
                }
                Spacer(Modifier.height(Space.sm))
                MoneyText(bill.leftPaise, MaterialTheme.typography.displaySmall, color = if (bill.unpaid) MaterialTheme.colorScheme.onSurface else Mnyboxd.colors.positive)
                Text(
                    if (bill.unpaid) "left to pay by ${bill.due.format(Formats.dayHeaderYear)}" else "nothing left to pay on this bill",
                    style = MaterialTheme.typography.bodySmall,
                    color = Mnyboxd.colors.muted,
                )
                Spacer(Modifier.height(Space.md))
                BillFact("Statement", bill.statement.format(Formats.date))
                BillFact("Due date", bill.due.format(Formats.date))
                BillFact(if (bill.amountEdited) "Bill (as on statement)" else "Bill (worked out)", Money.format(bill.amountPaise))
                bill.minimumPaise?.takeIf { it > 0 }?.let { BillFact("Minimum due", Money.format(it)) }
                BillFact("Paid since statement", Money.format(bill.paidPaise))
                Spacer(Modifier.height(Space.md))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    if (bill.unpaid) {
                        Button(onClick = { onPayBill(card.id, bill.leftPaise) }) { Text("Pay bill") }
                        OutlinedButton(onClick = { viewModel.setPaid(card, true) }) { Text("Mark as paid") }
                    } else if (bill.markedPaid) {
                        OutlinedButton(onClick = { viewModel.setPaid(card, false) }) { Text("Not paid yet") }
                    }
                    TextButton(onClick = { editBill = true }) { Text("Edit bill") }
                }
                if (!bill.amountEdited) {
                    Text(
                        "Worked out from what you recorded on this card up to the statement date. If your statement says something else, tap Edit bill.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Mnyboxd.colors.muted,
                    )
                }
            }
        }

        // This cycle's spending.
        SectionCard(padding = Space.xl) {
            Text("This cycle", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(
                "${card.cycle.start.format(Formats.date)} to ${card.cycle.nextStatement.format(Formats.date)}" + if (card.bill == null) " (calendar month)" else "",
                style = MaterialTheme.typography.bodySmall,
                color = Mnyboxd.colors.muted,
            )
            Spacer(Modifier.height(Space.sm))
            MoneyText(card.cycle.spentPaise, MaterialTheme.typography.headlineSmall)
            Text("spent in ${card.cycle.purchases} purchase${if (card.cycle.purchases == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
            val top = card.cycle.byCategory.take(5)
            if (top.isNotEmpty()) {
                Spacer(Modifier.height(Space.md))
                top.forEach { (id, paise) ->
                    val cat = id?.let { categories[it] }
                    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(CategoryIcons.forKey(cat?.iconKey), Mnyboxd.colors.categoryPalette[(cat?.colorIndex ?: 9).coerceIn(0, 9)], size = 28.dp)
                        Spacer(Modifier.width(Space.md))
                        Text(cat?.name ?: "Transfers & cash", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Money.format(paise), style = AmountStyle.compact)
                    }
                }
            }
            if (card.limitPaise != null) {
                Spacer(Modifier.height(Space.md))
                LimitBar(card)
            }
        }

        // This card's reminders.
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .toggleable(value = card.account.billReminders, role = Role.Switch) { viewModel.setReminders(card, it) }
                .padding(vertical = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Bill reminders for this card", style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (card.bill == null) "Comes on once the bill dates are set" else "When and how often is in Settings → Credit cards",
                    style = MaterialTheme.typography.bodySmall,
                    color = Mnyboxd.colors.muted,
                )
            }
            Spacer(Modifier.width(Space.lg))
            Switch(checked = card.account.billReminders, onCheckedChange = null)
        }
    }

    val bill = card.bill
    if (bill != null) EditBillPopup(editBill, bill, onClose = { editBill = false }) { amount, minimum ->
        if (viewModel.setBill(card, amount, minimum)) editBill = false
    }
}

@Composable
private fun BillFact(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = Space.xxs)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun StatusPill(bill: CardBill, today: LocalDate) {
    val color = billColor(bill.status)
    val text = when (bill.status) {
        BillStatus.NOTHING_DUE -> "Nothing due"
        BillStatus.PAID -> "Paid"
        BillStatus.OVERDUE -> "Overdue"
        else -> CardMath.dueText(bill.due, today)
    }
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = color,
        modifier = Modifier.clip(CircleShape).background(color.copy(alpha = 0.14f)).padding(horizontal = Space.md, vertical = Space.xs),
    )
}

@Composable
private fun EditBillPopup(visible: Boolean, bill: CardBill, onClose: () -> Unit, onSave: (String, String) -> Unit) {
    var amount by rememberSaveable(visible) { mutableStateOf(if (bill.amountEdited) AmountInput.fromPaise(bill.amountPaise).text else "") }
    var minimum by rememberSaveable(visible) { mutableStateOf(bill.minimumPaise?.let { AmountInput.fromPaise(it).text }.orEmpty()) }
    OriginPopup(visible = visible, anchor = null, onDismissRequest = onClose) {
        Column(Modifier.padding(Space.xxl).verticalScroll(rememberScrollState())) {
            Text("Bill of ${bill.statement.format(Formats.date)}", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(Space.sm))
            Text(
                "Enter the amounts on your statement. Leave the bill empty to let MNYBOXD work it out from what you recorded" +
                    if (bill.amountEdited) "." else " (${Money.format(bill.amountPaise)} now).",
                style = MaterialTheme.typography.bodyMedium,
                color = Mnyboxd.colors.muted,
            )
            Spacer(Modifier.height(Space.lg))
            AmountField(amount, { amount = it }, "Total amount due")
            Spacer(Modifier.height(Space.md))
            AmountField(minimum, { minimum = it }, "Minimum amount due (optional)")
            Spacer(Modifier.height(Space.xl))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onClose) { Text("Cancel") }
                Spacer(Modifier.width(Space.sm))
                Button(onClick = { onSave(amount, minimum) }) { Text("Save") }
            }
        }
    }
}

// ---------- Entry points ----------

/** The Credit cards row on the Budgets tab. */
@Composable
fun CardsEntryRow(state: CardsUiState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val next = state.nextDue
    val subtitle = when {
        next != null -> "${next.name}: ${billLine(next.bill!!, state.today)}"
        state.active.isNotEmpty() -> "${Money.format(state.totals.owedPaise)} owed on ${state.active.size} card${if (state.active.size == 1) "" else "s"}"
        else -> "Limits, bills and due-date reminders"
    }
    SectionCard(
        modifier.semantics(mergeDescendants = true) { contentDescription = "Credit cards, $subtitle" },
        padding = Space.lg,
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.CreditCard, MaterialTheme.colorScheme.secondary, size = 36.dp)
            Spacer(Modifier.width(Space.md))
            Column(Modifier.weight(1f)) {
                Text("Credit cards", style = MaterialTheme.typography.bodyLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = if (next != null) billColor(next.bill?.status) else Mnyboxd.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Mnyboxd.colors.muted)
        }
    }
}

/** Home's credit card glance: what's owed, how much limit is left, and the next bill. */
@Composable
fun CardsHomeCard(state: CardsUiState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val t = state.totals
    val next = state.nextDue
    SectionCard(
        modifier.semantics(mergeDescendants = true) { contentDescription = "Credit cards, ${Money.format(t.owedPaise)} owed" },
        padding = Space.lg,
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Credit cards", style = MaterialTheme.typography.labelLarge, color = Mnyboxd.colors.muted)
                AnimatedMoney(t.owedPaise, AmountStyle.summary, color = if (t.owedPaise > 0) Mnyboxd.colors.negative else MaterialTheme.colorScheme.onSurface)
                Text("owed on ${t.cards} card${if (t.cards == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
            }
            if (t.limitPaise > 0) {
                Column(horizontalAlignment = Alignment.End) {
                    Text("Available", style = MaterialTheme.typography.labelLarge, color = Mnyboxd.colors.muted)
                    AnimatedMoney(t.availablePaise, AmountStyle.row)
                    Text("${t.utilisation ?: 0}% used", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                }
            }
        }
        if (t.limitPaise > 0) {
            Spacer(Modifier.height(Space.sm))
            BudgetBar((t.owedPaise.toDouble() / t.limitPaise).toFloat(), limitLevel(t.utilisation), height = 4.dp)
        }
        if (next != null) {
            Spacer(Modifier.height(Space.sm))
            Text("${next.name}: ${billLine(next.bill!!, state.today)}", style = MaterialTheme.typography.bodySmall, color = billColor(next.bill.status), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Home's pop-up for bills that are overdue or due soon. */
@Composable
fun CardDuePopup(visible: Boolean, bills: List<CardState>, today: LocalDate, onPay: (CardState) -> Unit, onPaid: (CardState) -> Unit, onLater: () -> Unit) {
    OriginPopup(visible = visible, anchor = null, onDismissRequest = onLater) {
        Column(Modifier.padding(Space.xxl)) {
            val overdue = bills.any { it.bill?.status == BillStatus.OVERDUE }
            Text(
                if (overdue) "A card bill is overdue" else if (bills.size == 1) "A card bill is due soon" else "Card bills are due soon",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(Space.sm))
            Text("Paying the full bill by the due date avoids late fees and interest.", style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted)
            Spacer(Modifier.height(Space.lg))
            bills.take(4).forEach { c ->
                val bill = c.bill ?: return@forEach
                Column(Modifier.fillMaxWidth().padding(vertical = Space.xs)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(CardMath.dueText(bill.due, today) + " · " + bill.due.format(Formats.dayHeader), style = MaterialTheme.typography.bodySmall, color = billColor(bill.status))
                        }
                        Text(Money.format(bill.leftPaise), style = AmountStyle.row)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        TextButton(onClick = { onPay(c) }) { Text("Pay bill") }
                        TextButton(onClick = { onPaid(c) }) { Text("Mark as paid") }
                    }
                }
            }
            Spacer(Modifier.height(Space.sm))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(onClick = onLater) { Text("Remind me later") }
            }
        }
    }
}

// ---------- Day of month picker (card editor) ----------

/** A compact 1 to 31 grid for a day of the month. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DayOfMonthPicker(selected: Int?, onSelect: (Int) -> Unit, label: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs), maxItemsInEachRow = 7) {
            (1..31).forEach { d ->
                val on = d == selected
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (on) MaterialTheme.colorScheme.primary else Mnyboxd.colors.card)
                        .clickable(role = Role.RadioButton) { onSelect(d) }
                        .semantics { contentDescription = "$label $d" + if (on) ", selected" else "" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("$d", style = MaterialTheme.typography.bodyMedium, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** "20th", "1st", "22nd". */
fun ordinal(day: Int): String {
    val suffix = if (day % 100 in 11..13) "th" else when (day % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
    return "$day$suffix"
}

/** Shown in places that only make sense with credit card tools on. */
@Composable
fun CardsOffHint(onTurnOn: () -> Unit, modifier: Modifier = Modifier) {
    run {
        SectionCard(modifier, padding = Space.lg, onClick = onTurnOn) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Rounded.CreditCard, MaterialTheme.colorScheme.secondary, size = 36.dp)
                Spacer(Modifier.width(Space.md))
                Column(Modifier.weight(1f)) {
                    Text("Track card bills and due dates", style = MaterialTheme.typography.bodyLarge)
                    Text("Turn on credit card tools for bills, reminders and limit warnings. You can turn them off in Settings.", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                }
                Spacer(Modifier.width(Space.sm))
                TextButton(onClick = onTurnOn) { Text("Turn on") }
            }
        }
    }
}
