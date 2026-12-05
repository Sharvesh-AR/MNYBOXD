// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.loans

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Handshake
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SouthWest
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.loans.LoanStatus
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.components.EmptyState
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.LabeledValue
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SectionHeader
import io.github.sharveshar.mnyboxd.ui.components.SegmentedSelector
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.theme.AmountStyle
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import java.time.LocalDate

/** How lent and borrowed money is talked about. */
object LoanWords {
    /** Lent: an arrow going out. Borrowed: an arrow coming in. */
    fun icon(kind: LoanKind): ImageVector = if (kind == LoanKind.LENT) Icons.Rounded.NorthEast else Icons.Rounded.SouthWest

    /** "Lent to Rahul" / "Borrowed from Priya". */
    fun title(l: LoanUi) = (if (l.kind == LoanKind.LENT) "Lent to " else "Borrowed from ") + l.person

    /** "Rahul owes you" / "You owe Priya". */
    fun owes(l: LoanUi) = if (l.kind == LoanKind.LENT) "${l.person} owes you" else "You owe ${l.person}"

    /** "Due 3 Dec", "Overdue since 3 Dec", "Settled", "Partly repaid", "No due date". */
    fun statusLine(l: LoanUi, today: LocalDate): String = when (l.status(today)) {
        LoanStatus.SETTLED -> "Settled"
        LoanStatus.OVERDUE -> "Overdue since ${date(l.dueDate!!, today)}"
        else -> l.dueDate?.let { "Due ${date(it, today)}" } ?: if (l.balance.repaidPaise > 0) "Partly repaid" else "No due date"
    }

    fun date(d: LocalDate, today: LocalDate): String = d.format(if (d.year == today.year) Formats.dayHeader else Formats.dayHeaderYear)
}

@Composable
fun loanStatusColor(status: LoanStatus): Color = when (status) {
    LoanStatus.OVERDUE -> Mnyboxd.colors.negative
    else -> Mnyboxd.colors.muted
}

/** Money lent and borrowed, under Budgets. */
@Composable
fun LoansScreen(viewModel: LoansViewModel, onBack: () -> Unit, onOpen: (Long) -> Unit, onAdd: (LoanKind) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SubScreen(
        "Lent & borrowed",
        onBack,
        actions = { IconButton(onClick = { onAdd(state.kind) }) { Icon(Icons.Rounded.Add, contentDescription = "New record") } },
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.xxxl)) {
            if (state.all.isEmpty() && !state.loading) {
                item(key = "empty") {
                    EmptyState(
                        Icons.Rounded.Handshake,
                        "Nothing lent or borrowed",
                        "Keep track of money you lend to friends and family, and money you borrow. Add repayments as they come in " +
                            "and see what's still owed. It never counts as income or spending.",
                    ) { Button(onClick = { onAdd(LoanKind.LENT) }) { Text("Add a record") } }
                }
                return@LazyColumn
            }
            item(key = "totals") { Totals(state, Modifier.padding(horizontal = Space.gutter, vertical = Space.sm)) }
            item(key = "kind") {
                SegmentedSelector(
                    options = LoanKind.entries,
                    selected = state.kind,
                    label = { if (it == LoanKind.LENT) "Money lent" else "Money borrowed" },
                    onSelect = viewModel::setKind,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = Space.sm),
                )
            }
            item(key = "search") {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = viewModel::setQuery,
                    placeholder = { Text("Search by name") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = if (state.query.isNotEmpty()) {
                        { IconButton(onClick = { viewModel.setQuery("") }) { Icon(Icons.Rounded.Close, contentDescription = "Clear search") } }
                    } else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = Space.xs),
                )
            }
            item(key = "filters") {
                LazyRow(contentPadding = PaddingValues(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.sm), modifier = Modifier.padding(vertical = Space.sm)) {
                    items(LoanFilter.entries) { f -> SelectChip(state.filter == f, f.label, { viewModel.setFilter(f) }) }
                }
            }
            val outstanding = state.outstanding
            val settled = state.settled
            if (outstanding.isNotEmpty()) {
                item(key = "out-h") {
                    SectionHeader(
                        if (state.kind == LoanKind.LENT) "To receive" else "To pay",
                        Modifier.padding(horizontal = Space.gutter).padding(top = Space.sm),
                    )
                }
                items(outstanding, key = { it.id }) { l -> LoanListRow(l, state.today, Modifier.animateItem()) { onOpen(l.id) } }
            }
            if (settled.isNotEmpty()) {
                item(key = "settled-h") { SectionHeader("Settled", Modifier.padding(horizontal = Space.gutter).padding(top = Space.md)) }
                items(settled, key = { it.id }) { l -> LoanListRow(l, state.today, Modifier.animateItem()) { onOpen(l.id) } }
            }
            if (outstanding.isEmpty() && settled.isEmpty()) {
                item(key = "none") {
                    Text(
                        when {
                            !state.hasAny -> if (state.kind == LoanKind.LENT) "You haven't recorded any money lent." else "You haven't recorded any money borrowed."
                            else -> "Nothing matches."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Mnyboxd.colors.muted,
                        modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.lg),
                    )
                }
            }
        }
    }
}

@Composable
private fun Totals(state: LoansUiState, modifier: Modifier) {
    SectionCard(
        modifier.semantics(mergeDescendants = true) {
            contentDescription = "To receive ${Money.format(state.receivablePaise)}, to pay ${Money.format(state.payablePaise)}"
        },
        padding = Space.lg,
    ) {
        Row {
            LabeledValue("To receive", Money.format(state.receivablePaise), Modifier.weight(1f))
            LabeledValue("To pay", Money.format(state.payablePaise), Modifier.weight(1f))
        }
    }
}

/** One record: who, the original and repaid amounts, and what's left with its status. */
@Composable
fun LoanListRow(l: LoanUi, today: LocalDate, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = Mnyboxd.colors
    val status = l.status(today)
    val b = l.balance
    Row(
        modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = Space.gutter, vertical = Space.sm)
            .semantics(mergeDescendants = true) {
                contentDescription = "${LoanWords.title(l)}, ${Money.format(b.amountPaise)}, ${Money.format(b.repaidPaise)} repaid, " +
                    "${Money.format(b.remainingPaise)} left, ${LoanWords.statusLine(l, today)}"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(LoanWords.icon(l.kind), if (b.settled) c.muted else MaterialTheme.colorScheme.secondary, size = 36.dp)
        Spacer(Modifier.width(Space.md))
        Column(Modifier.weight(1f)) {
            Text(l.person, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${Money.format(b.amountPaise)}" + if (b.repaidPaise > 0 && !b.settled) " · ${Money.format(b.repaidPaise)} repaid" else "",
                style = AmountStyle.compact,
                color = c.muted,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(Space.sm))
        Column(horizontalAlignment = Alignment.End) {
            if (!b.settled) Text(Money.format(b.remainingPaise), style = AmountStyle.row, maxLines = 1)
            Text(LoanWords.statusLine(l, today), style = MaterialTheme.typography.labelSmall, color = loanStatusColor(status), maxLines = 1)
        }
    }
}

/** The way in from the Budgets tab: one quiet row with what's owed each way. */
@Composable
fun LoansEntryRow(summary: LoansSummary, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val subtitle = when {
        summary.receivablePaise > 0 || summary.payablePaise > 0 ->
            "${Money.format(summary.receivablePaise)} to receive · ${Money.format(summary.payablePaise)} to pay"
        summary.total > 0 -> "All settled"
        else -> "Money you lend or borrow, and what's still owed"
    }
    SectionCard(
        modifier.semantics(mergeDescendants = true) { contentDescription = "Lent and borrowed, $subtitle" },
        padding = Space.lg,
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.Handshake, MaterialTheme.colorScheme.secondary, size = 36.dp)
            Spacer(Modifier.width(Space.md))
            Column(Modifier.weight(1f)) {
                Text("Lent & borrowed", style = MaterialTheme.typography.bodyLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Mnyboxd.colors.muted)
        }
    }
}
