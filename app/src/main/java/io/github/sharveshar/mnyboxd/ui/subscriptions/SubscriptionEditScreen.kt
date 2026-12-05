// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.subscriptions

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.core.time.SelectableRange
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.subscriptions.SubscriptionRules
import io.github.sharveshar.mnyboxd.reminders.ExpenseCheckIn
import io.github.sharveshar.mnyboxd.ui.common.Today
import io.github.sharveshar.mnyboxd.ui.components.AmountField
import io.github.sharveshar.mnyboxd.ui.components.CalendarPicker
import io.github.sharveshar.mnyboxd.ui.components.CategoryIcons
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubscriptionEditScreen(viewModel: SubscriptionEditViewModel, onClose: () -> Unit, onSaved: (Long) -> Unit) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val today by Today.date.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var picking by remember { mutableStateOf(false) }
    val dateAnchor = rememberOriginAnchor()
    LaunchedEffect(Unit) { viewModel.done.collect { onSaved(it) } }

    // Reminders need notifications. Android 13+ asks once, when a reminder is first chosen.
    var canNotify by remember { mutableStateOf(ExpenseCheckIn.canNotify(context)) }
    LifecycleResumeEffect(Unit) { canNotify = ExpenseCheckIn.canNotify(context); onPauseOrDispose { } }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = ExpenseCheckIn.canNotify(context) }
    fun chooseReminder(days: Int?) {
        viewModel.setReminder(days)
        if (days != null && !canNotify && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Close without saving") }
            Text(if (s.editing) "Edit subscription" else "New subscription", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            OutlinedTextField(
                value = s.name,
                onValueChange = viewModel::setName,
                label = { Text("Name") },
                placeholder = { Text("e.g. Netflix") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
            )
            AmountField(s.amountText, viewModel::setAmount, "Amount")

            Field("Billed") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    BillingFrequency.entries.forEach { f -> SelectChip(s.frequency == f, f.label, { viewModel.setFrequency(f) }) }
                }
            }

            Field("Next payment") {
                OutlinedButton(onClick = { picking = true }, modifier = Modifier.originAnchor(dateAnchor)) {
                    Text(s.nextDue?.let { SubscriptionWords.date(it, today) } ?: "Choose a date")
                }
            }

            Field("Category") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    categories.forEach { c ->
                        SelectChip(
                            s.categoryId == c.id,
                            c.name,
                            { viewModel.setCategory(c.id) },
                            icon = CategoryIcons.forKey(c.iconKey),
                            accent = Mnyboxd.colors.categoryPalette[c.colorIndex.coerceIn(0, 9)],
                        )
                    }
                }
            }

            Field("Paid from (optional)") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    SelectChip(s.accountId == null, "Not set", { viewModel.setAccount(null) })
                    accounts.forEach { a -> SelectChip(s.accountId == a.id, a.name, { viewModel.setAccount(a.id) }) }
                }
            }

            Field("Reminder") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    (listOf<Int?>(null) + SubscriptionRules.REMINDER_DAYS).forEach { d ->
                        SelectChip(s.remindDaysBefore == d, SubscriptionWords.reminderChoice(d), { chooseReminder(d) })
                    }
                }
                Spacer(Modifier.height(Space.xs))
                Text(
                    when {
                        s.remindDaysBefore == null -> "No notification for this subscription."
                        !canNotify -> "Notifications are off for MNYBOXD, so this reminder can't appear. You can allow them in your phone's settings."
                        else -> "A notification at 9 AM, once for each payment. It works offline."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (s.remindDaysBefore != null && !canNotify) Mnyboxd.colors.negative else Mnyboxd.colors.muted,
                )
            }

            OutlinedTextField(
                value = s.description,
                onValueChange = viewModel::setDescription,
                label = { Text("Description (optional)") },
                minLines = 2,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                supportingText = { Text("${s.description.length}/${SubscriptionRules.MAX_DESCRIPTION}") },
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
        ) { Text(if (s.editing) "Save changes" else "Add subscription", style = MaterialTheme.typography.titleMedium) }
    }

    OriginPopup(visible = picking, anchor = dateAnchor, onDismissRequest = { picking = false }) {
        // A payment can be set up to a year back (it then shows as overdue) and far ahead.
        val min = listOfNotNull(today.minusYears(1), s.nextDue).min()
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = Space.lg)) {
            Text("Next payment", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Space.xl))
            Spacer(Modifier.height(Space.sm))
            CalendarPicker(
                selected = s.nextDue ?: today,
                today = today,
                range = SelectableRange(min, SubscriptionRules.MAX_DATE),
                onSelect = { viewModel.setNextDue(it); picking = false },
            )
            TextButton(onClick = { picking = false }, modifier = Modifier.align(Alignment.End).padding(end = Space.lg)) { Text("Cancel") }
        }
    }
}

@Composable
private fun Field(label: String, content: @Composable () -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
        Spacer(Modifier.height(Space.sm))
        content()
    }
}
