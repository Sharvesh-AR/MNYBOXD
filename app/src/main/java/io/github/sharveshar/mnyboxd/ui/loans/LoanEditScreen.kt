// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.loans

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.core.time.SelectableRange
import io.github.sharveshar.mnyboxd.data.repo.LoanRepository
import io.github.sharveshar.mnyboxd.domain.loans.LoanRules
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.ui.common.Today
import io.github.sharveshar.mnyboxd.ui.components.AmountField
import io.github.sharveshar.mnyboxd.ui.components.CalendarPicker
import io.github.sharveshar.mnyboxd.ui.components.OriginAnchor
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.components.SegmentedSelector
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoanEditScreen(viewModel: LoanEditViewModel, onClose: () -> Unit, onSaved: (Long) -> Unit) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val today by Today.date.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf<String?>(null) }
    val dateAnchor = rememberOriginAnchor()
    val dueAnchor = rememberOriginAnchor()
    LaunchedEffect(Unit) { viewModel.done.collect { onSaved(it) } }
    val lent = s.kind == LoanKind.LENT

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Close without saving") }
            Text(
                when {
                    !s.editing -> "New record"
                    lent -> "Edit money lent"
                    else -> "Edit money borrowed"
                },
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            if (!s.editing) {
                SegmentedSelector(
                    options = LoanKind.entries,
                    selected = s.kind,
                    label = { if (it == LoanKind.LENT) "I lent" else "I borrowed" },
                    onSelect = viewModel::setKind,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = s.person,
                onValueChange = viewModel::setPerson,
                label = { Text(if (lent) "Lent to" else "Borrowed from") },
                placeholder = { Text("Name") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
            )
            AmountField(
                s.amountText,
                viewModel::setAmount,
                "Amount",
                supporting = if (s.repaidPaise > 0) "${Money.format(s.repaidPaise)} already repaid; it can't be less than that" else null,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                DateField("Date", s.date?.let { LoanWords.date(it, today) } ?: "Choose", dateAnchor, Modifier.weight(1f)) { picking = "date" }
                DateField("Due (optional)", s.dueDate?.let { LoanWords.date(it, today) } ?: "No due date", dueAnchor, Modifier.weight(1f)) { picking = "due" }
            }
            if (s.dueDate != null) {
                TextButton(onClick = { viewModel.setDueDate(null) }) { Text("Remove due date") }
            }
            Column {
                Text(if (lent) "Paid from (optional)" else "Received in (optional)", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
                Spacer(Modifier.height(Space.sm))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    SelectChip(s.accountId == null, "No account", { viewModel.setAccount(null) })
                    accounts.forEach { a -> SelectChip(s.accountId == a.id, a.name, { viewModel.setAccount(a.id) }) }
                }
                Spacer(Modifier.height(Space.xs))
                val name = accounts.firstOrNull { it.id == s.accountId }?.name
                Text(
                    if (name == null) "No balance changes. Choose this if the money was never in an account here, or is already counted."
                    else "Booked as a transfer between $name and “${LoanRepository.LEDGER_NAME}”, so $name's balance is right " +
                        "and your income and spending aren't affected.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Mnyboxd.colors.muted,
                )
            }
            OutlinedTextField(
                value = s.description,
                onValueChange = viewModel::setDescription,
                label = { Text("Description (optional)") },
                minLines = 2,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                supportingText = { Text("${s.description.length}/${LoanRules.MAX_DESCRIPTION}") },
                modifier = Modifier.fillMaxWidth(),
            )
            s.error?.let { Text(it, color = Mnyboxd.colors.negative, style = MaterialTheme.typography.bodyMedium) }
            Spacer(Modifier.height(Space.lg))
        }
        Button(
            onClick = viewModel::save,
            enabled = !s.busy,
            modifier = Modifier.fillMaxWidth().padding(Space.gutter).height(56.dp),
            shape = RoundedCornerShape(18.dp),
        ) { Text(if (s.editing) "Save changes" else "Save record", style = MaterialTheme.typography.titleMedium) }
    }

    val which = picking
    OriginPopup(visible = which != null, anchor = if (which == "due") dueAnchor else dateAnchor, onDismissRequest = { picking = null }) {
        val start = s.date ?: today
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = Space.lg)) {
            Text(if (which == "due") "Due date" else "Date", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Space.xl))
            Spacer(Modifier.height(Space.sm))
            if (which == "due") {
                CalendarPicker(
                    selected = s.dueDate ?: maxOf(start, today).plusMonths(1),
                    today = today,
                    range = SelectableRange(start, LoanRules.MAX_DATE),
                    onSelect = { viewModel.setDueDate(it); picking = null },
                )
            } else {
                CalendarPicker(
                    selected = start,
                    today = today,
                    range = SelectableRange.forTransactions(today),
                    onSelect = { viewModel.setDate(it); picking = null },
                )
            }
            TextButton(onClick = { picking = null }, modifier = Modifier.align(Alignment.End).padding(end = Space.lg)) { Text("Cancel") }
        }
    }
}

@Composable
private fun DateField(label: String, value: String, anchor: OriginAnchor, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
        Spacer(Modifier.height(Space.sm))
        OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().originAnchor(anchor)) { Text(value, maxLines = 1) }
    }
}
