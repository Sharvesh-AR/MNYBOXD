// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.goals

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.core.time.SelectableRange
import io.github.sharveshar.mnyboxd.domain.goals.GoalRules
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.common.Today
import io.github.sharveshar.mnyboxd.ui.components.AmountField
import io.github.sharveshar.mnyboxd.ui.components.CalendarPicker
import io.github.sharveshar.mnyboxd.ui.components.DetailRow
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoalEditScreen(viewModel: GoalEditViewModel, onClose: () -> Unit, onSaved: (Long) -> Unit) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val today by Today.date.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    val dateAnchor = rememberOriginAnchor()
    LaunchedEffect(Unit) { viewModel.done.collect { onSaved(it) } }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Close without saving") }
            Text(if (s.editing) "Edit goal" else "New goal", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            OutlinedTextField(
                value = s.name,
                onValueChange = viewModel::setName,
                label = { Text("Goal name") },
                placeholder = { Text("e.g. New iPhone") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            AmountField(s.targetText, viewModel::setTarget, "Target amount")
            if (s.editing) {
                Column {
                    DetailRow("Saved so far", Money.format(s.savedPaise))
                    Text(
                        "Comes from the goal's history. Use Add money or Withdraw to change it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Mnyboxd.colors.muted,
                    )
                }
            } else {
                AmountField(
                    s.savedText,
                    viewModel::setSaved,
                    "Already saved (optional)",
                    supporting = "Recorded as the first entry in the goal's history.",
                )
            }
            Column {
                Text("Target date (optional)", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
                Spacer(Modifier.height(Space.sm))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { picking = true }, modifier = Modifier.originAnchor(dateAnchor)) {
                        Text(s.targetDate?.format(Formats.date) ?: "Choose a date")
                    }
                    if (s.targetDate != null) {
                        Spacer(Modifier.width(Space.sm))
                        TextButton(onClick = { viewModel.setDate(null) }) { Text("Clear") }
                    }
                }
            }
            OutlinedTextField(
                value = s.description,
                onValueChange = viewModel::setDescription,
                label = { Text("Description (optional)") },
                minLines = 2,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                supportingText = { Text("${s.description.length}/${GoalRules.MAX_DESCRIPTION}") },
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Icon", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                GoalIcons.all.forEach { icon ->
                    val selected = s.iconKey == icon.key
                    val ring by animateColorAsState(if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent, label = "iconRing")
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .border(2.dp, ring, CircleShape)
                            .background(if (selected) Mnyboxd.colors.cardElevated else Color.Transparent)
                            .selectable(selected = selected, role = Role.RadioButton) { viewModel.setIcon(icon.key) }
                            .semantics { contentDescription = icon.label },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(icon.vector, contentDescription = null, tint = if (selected) MaterialTheme.colorScheme.onSurface else Mnyboxd.colors.muted, modifier = Modifier.size(22.dp))
                    }
                }
            }
            s.error?.let { Text(it, color = Mnyboxd.colors.negative, style = MaterialTheme.typography.bodyMedium) }
            Spacer(Modifier.height(Space.lg))
        }
        Button(
            onClick = viewModel::save,
            enabled = !s.busy,
            modifier = Modifier.fillMaxWidth().padding(Space.gutter).height(56.dp),
            shape = RoundedCornerShape(18.dp),
        ) { Text(if (s.editing) "Save changes" else "Create goal", style = MaterialTheme.typography.titleMedium) }
    }

    OriginPopup(visible = picking, anchor = dateAnchor, onDismissRequest = { picking = false }) {
        // Target dates look ahead; an older date already on the goal stays pickable.
        val min = listOfNotNull(today, s.targetDate).min()
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = Space.lg)) {
            Text("Target date", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Space.xl))
            Spacer(Modifier.height(Space.sm))
            CalendarPicker(
                selected = s.targetDate ?: today.plusMonths(6),
                today = today,
                range = SelectableRange(min, GoalRules.MAX_DATE),
                onSelect = { viewModel.setDate(it); picking = false },
            )
            TextButton(onClick = { picking = false }, modifier = Modifier.align(Alignment.End).padding(end = Space.lg)) { Text("Cancel") }
        }
    }
}
