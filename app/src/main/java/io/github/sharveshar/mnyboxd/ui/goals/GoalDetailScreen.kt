// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.goals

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Remove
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
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.core.time.SelectableRange
import io.github.sharveshar.mnyboxd.data.db.GoalContributionEntity
import io.github.sharveshar.mnyboxd.domain.goals.GoalRules
import io.github.sharveshar.mnyboxd.domain.model.ContributionKind
import io.github.sharveshar.mnyboxd.domain.model.GoalStatus
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.components.AmountField
import io.github.sharveshar.mnyboxd.ui.components.CalendarPicker
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun GoalDetailScreen(viewModel: GoalDetailViewModel, onBack: () -> Unit, onEdit: () -> Unit, onDeleted: () -> Unit) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val messages = LocalAppMessages.current
    LaunchedEffect(Unit) {
        viewModel.events.collect { e ->
            when (e) {
                GoalDetailEvent.Deleted -> { messages?.show("Goal deleted"); onDeleted() }
                is GoalDetailEvent.Message -> messages?.show(e.text)
            }
        }
    }
    var entryKind by remember { mutableStateOf<ContributionKind?>(null) }
    var entryShown by remember { mutableStateOf(false) }
    var entryAnchor by remember { mutableStateOf<OriginAnchor?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<GoalContributionEntity?>(null) }
    var removingShown by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val addAnchor = rememberOriginAnchor()
    val withdrawAnchor = rememberOriginAnchor()
    val menuAnchor = rememberOriginAnchor()

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        val g = s.goal
        Row(Modifier.fillMaxWidth().padding(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
            Spacer(Modifier.weight(1f))
            if (g != null) {
                if (!g.archived) IconButton(onClick = onEdit) { Icon(Icons.Rounded.Edit, contentDescription = "Edit goal") }
                Column(Modifier.originAnchor(menuAnchor)) {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "More options") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, shape = RoundedCornerShape(16.dp), containerColor = Mnyboxd.colors.cardElevated) {
                        if (!g.archived) {
                            when (g.status) {
                                GoalStatus.ACTIVE -> {
                                    DropdownMenuItem(text = { Text("Mark as completed") }, onClick = { menuOpen = false; viewModel.setStatus(GoalStatus.COMPLETED) })
                                    DropdownMenuItem(text = { Text("Pause") }, onClick = { menuOpen = false; viewModel.setStatus(GoalStatus.PAUSED) })
                                }
                                GoalStatus.PAUSED -> DropdownMenuItem(text = { Text("Resume") }, onClick = { menuOpen = false; viewModel.setStatus(GoalStatus.ACTIVE) })
                                GoalStatus.COMPLETED -> DropdownMenuItem(text = { Text("Reopen") }, onClick = { menuOpen = false; viewModel.setStatus(GoalStatus.ACTIVE) })
                            }
                        }
                        DropdownMenuItem(text = { Text(if (g.archived) "Restore" else "Archive") }, onClick = { menuOpen = false; viewModel.setArchived(!g.archived) })
                        DropdownMenuItem(text = { Text("Delete", color = Mnyboxd.colors.negative) }, onClick = { menuOpen = false; confirmDelete = true })
                    }
                }
            }
        }
        if (g == null) {
            if (!s.loading) Text("This goal no longer exists.", Modifier.padding(Space.gutter), color = Mnyboxd.colors.muted)
            return@Column
        }
        val p = g.progress
        LazyColumn(Modifier.fillMaxSize()) {
            item(key = "header") {
                SectionCard(
                    Modifier.padding(horizontal = Space.gutter),
                    padding = Space.xl,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(GoalIcons.forKey(g.iconKey), MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(Space.md))
                        Text(g.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        GoalStatusTag(g)
                    }
                    if (g.description.isNotBlank()) {
                        Spacer(Modifier.height(Space.sm))
                        Text(g.description, style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted)
                    }
                    Spacer(Modifier.height(Space.lg))
                    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = describe(g) }) {
                        Text("Saved", style = MaterialTheme.typography.labelLarge, color = Mnyboxd.colors.muted)
                        MoneyText(p.savedPaise, MaterialTheme.typography.displaySmall)
                        Text("of ${Money.format(p.targetPaise)}", style = AmountStyle.compact, color = Mnyboxd.colors.muted)
                        Spacer(Modifier.height(Space.lg))
                        GoalBar(p.fraction, height = 8.dp)
                        Spacer(Modifier.height(Space.sm))
                        Row {
                            Text(
                                if (p.reached) "Nothing left to save" else "${Money.format(p.remainingPaise)} to go",
                                style = AmountStyle.compact,
                                color = Mnyboxd.colors.muted,
                                modifier = Modifier.weight(1f),
                            )
                            Text("${p.percent}%", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
                        }
                    }
                    val dateLine = listOfNotNull(
                        g.targetDate?.let { "Target date " + it.format(Formats.date) },
                        if (g.status == GoalStatus.ACTIVE && !g.archived) paceText(g, s.today) else null,
                    )
                    if (dateLine.isNotEmpty()) {
                        Spacer(Modifier.height(Space.sm))
                        dateLine.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted) }
                    }
                    Spacer(Modifier.height(if (p.reached) Space.lg else 0.dp))
                    ReachedMark(p.reached)
                    AnimatedVisibility(p.reached && g.status == GoalStatus.ACTIVE && !g.archived) {
                        TextButton(onClick = { viewModel.setStatus(GoalStatus.COMPLETED) }, modifier = Modifier.padding(top = Space.xs)) { Text("Mark as completed") }
                    }
                }
            }
            item(key = "actions") {
                Column(Modifier.padding(horizontal = Space.gutter, vertical = Space.lg)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        Button(
                            onClick = { entryKind = ContributionKind.DEPOSIT; entryAnchor = addAnchor; entryShown = true },
                            enabled = g.canAdd,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).originAnchor(addAnchor),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(Space.xs))
                            Text("Add money")
                        }
                        OutlinedButton(
                            onClick = { entryKind = ContributionKind.WITHDRAWAL; entryAnchor = withdrawAnchor; entryShown = true },
                            enabled = g.canWithdraw,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).originAnchor(withdrawAnchor),
                        ) {
                            Icon(Icons.Rounded.Remove, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(Space.xs))
                            Text("Withdraw")
                        }
                    }
                    Spacer(Modifier.height(Space.sm))
                    Text(
                        when {
                            g.archived -> "Archived goals keep their history. Restore it to add or withdraw money."
                            g.status == GoalStatus.PAUSED -> "Paused. Resume it to add money again."
                            g.status == GoalStatus.COMPLETED -> "Completed. Reopen it to add more."
                            else -> "Goal money is set aside on paper: it doesn't move money between your accounts or change their balances."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Mnyboxd.colors.muted,
                    )
                }
            }
            item(key = "history-h") { SectionHeader("History", Modifier.padding(horizontal = Space.gutter)) }
            if (s.history.isEmpty()) {
                item(key = "history-empty") {
                    Text("Nothing added yet.", style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted, modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.sm))
                }
            }
            items(s.history, key = { it.id }) { c ->
                ContributionRow(
                    c,
                    s.today,
                    enabled = !g.archived,
                    modifier = Modifier.animateItem(),
                ) { removing = c; removingShown = true }
            }
            item(key = "end") { Spacer(Modifier.height(Space.xxxl)) }
        }

        entryKind?.let { kind ->
            ContributionPopup(
                visible = entryShown,
                anchor = entryAnchor,
                kind = kind,
                goal = g,
                today = s.today,
                onSave = { amount, note, date -> viewModel.contribute(kind, amount, note, date, s.today) },
                onDismiss = { entryShown = false },
            )
        }

        OriginPopup(visible = removingShown, anchor = null, onDismissRequest = { removingShown = false }) {
            val c = removing
            Column(Modifier.padding(Space.xxl)) {
                Text("Delete this entry?", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(Space.md))
                if (c != null) {
                    Text(
                        "${if (c.kind == ContributionKind.DEPOSIT) "Added" else "Withdrawn"} ${Money.format(c.amountPaise)} on " +
                            localDate(c.occurredAt).format(Formats.date) + ". The goal's saved amount is worked out again without it.",
                        color = Mnyboxd.colors.muted,
                    )
                }
                Spacer(Modifier.height(Space.xl))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { removingShown = false }) { Text("Keep") }
                    Spacer(Modifier.width(Space.sm))
                    Button(
                        onClick = { removingShown = false; c?.let { viewModel.deleteEntry(it.id) } },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    ) { Text("Delete") }
                }
            }
        }

        OriginPopup(visible = confirmDelete, anchor = menuAnchor, onDismissRequest = { confirmDelete = false }) {
            Column(Modifier.padding(Space.xxl)) {
                Text("Delete ${g.name}?", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(Space.md))
                Text(
                    "The goal and its history of ${s.history.size} " + (if (s.history.size == 1) "entry" else "entries") +
                        " will be deleted. Your accounts and transactions aren't affected. This can't be undone; archive it to keep the history.",
                    color = Mnyboxd.colors.muted,
                )
                Spacer(Modifier.height(Space.xl))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { confirmDelete = false }) { Text("Keep") }
                    Spacer(Modifier.width(Space.sm))
                    Button(
                        onClick = { confirmDelete = false; viewModel.delete() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    ) { Text("Delete goal") }
                }
            }
        }
    }
}

private fun localDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()

@Composable
private fun ContributionRow(c: GoalContributionEntity, today: LocalDate, enabled: Boolean, modifier: Modifier, onDelete: () -> Unit) {
    val deposit = c.kind == ContributionKind.DEPOSIT
    val title = c.note.ifBlank { c.kind.label }
    val date = Formats.relativeDay(localDate(c.occurredAt), today)
    val amount = (if (deposit) "+" else "−") + Money.format(c.amountPaise)
    Row(
        modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClickLabel = "Delete entry", onClick = onDelete)
            .heightIn(min = 56.dp)
            .padding(horizontal = Space.gutter, vertical = Space.sm)
            .semantics(mergeDescendants = true) {
                contentDescription = "${c.kind.label} ${spokenAmount(c.amountPaise)}, $date" + if (c.note.isNotBlank()) ", ${c.note}" else ""
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (c.note.isBlank()) date else "${c.kind.label} · $date",
                style = MaterialTheme.typography.bodySmall,
                color = Mnyboxd.colors.muted,
            )
        }
        Spacer(Modifier.width(Space.sm))
        Text(amount, style = AmountStyle.row, color = if (deposit) Mnyboxd.colors.positive else MaterialTheme.colorScheme.onSurface)
    }
}

/** Add money to a goal, or take some out: amount, day and an optional note. */
@Composable
private fun ContributionPopup(
    visible: Boolean,
    anchor: OriginAnchor?,
    kind: ContributionKind,
    goal: GoalUi,
    today: LocalDate,
    onSave: suspend (String, String, LocalDate) -> String?,
    onDismiss: () -> Unit,
) {
    var amount by remember(visible, kind) { mutableStateOf("") }
    var note by remember(visible, kind) { mutableStateOf("") }
    var date by remember(visible, kind) { mutableStateOf(today) }
    var picking by remember(visible, kind) { mutableStateOf(false) }
    var error by remember(visible, kind) { mutableStateOf<String?>(null) }
    var busy by remember(visible, kind) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val deposit = kind == ContributionKind.DEPOSIT
    OriginPopup(visible = visible, anchor = anchor, onDismissRequest = onDismiss) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(Space.xxl)) {
            Text(if (deposit) "Add money" else "Withdraw", style = MaterialTheme.typography.titleLarge)
            Text(goal.name, style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(Space.lg))
            AmountField(
                amount,
                { amount = it; error = null },
                "Amount",
                error = error,
                supporting = if (deposit) {
                    goal.progress.remainingPaise.takeIf { it > 0 }?.let { "${Money.format(it)} to go" }
                } else "${Money.format(goal.progress.savedPaise)} saved",
            )
            Spacer(Modifier.height(Space.sm))
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(GoalRules.MAX_NOTE) },
                label = { Text("Note (optional)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(Space.sm))
            TextButton(onClick = { picking = !picking }) {
                Text("Date · " + Formats.relativeDay(date, today))
            }
            AnimatedVisibility(picking) {
                CalendarPicker(
                    selected = date,
                    today = today,
                    range = SelectableRange.forTransactions(today),
                    onSelect = { date = it; picking = false },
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
                            val e = onSave(amount, note, date)
                            busy = false
                            if (e == null) onDismiss() else error = e
                        }
                    },
                ) { Text(if (deposit) "Add" else "Withdraw") }
            }
        }
    }
}
