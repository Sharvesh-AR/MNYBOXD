// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.cards

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Web
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.domain.cards.CardAlertSettings
import io.github.sharveshar.mnyboxd.domain.cards.CardRules
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.settings.SwitchRow
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space

/** "9 AM", "12 PM", "6 PM". */
fun hourLabel(hour: Int): String = when {
    hour == 0 -> "12 AM"
    hour < 12 -> "$hour AM"
    hour == 12 -> "12 PM"
    else -> "${hour - 12} PM"
}

private fun dayLabel(d: Int): String = when (d) {
    0 -> "On the day"
    1 -> "1 day before"
    else -> "$d days before"
}

/**
 * Settings → Credit cards. Everything about cards can be switched: the tools as a whole, each kind
 * of reminder, when they come, the limit warning, the Home pop-up and Home's card summary.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CardSettingsScreen(viewModel: CardSettingsViewModel, onBack: () -> Unit) {
    val p by viewModel.prefs.collectAsStateWithLifecycle()
    SubScreen("Credit cards", onBack) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            SwitchRow(
                Icons.Rounded.CreditCard,
                "Credit card tools",
                "Bills, due dates, reminders, limit warnings and the Credit cards page",
                checked = p.cardsEnabled,
            ) { viewModel.setEnabled(it) }
            AnimatedVisibility(p.cardsEnabled) {
                Column {
                    Heading("Bill reminders")
                    SwitchRow(
                        Icons.Rounded.ReceiptLong,
                        "When a new bill is ready",
                        "The day after the statement date",
                        checked = p.cardAlerts.onStatement,
                    ) { viewModel.setStatementAlert(it) }
                    Note("Before the due date")
                    FlowRow(
                        Modifier.padding(horizontal = Space.gutter),
                        horizontalArrangement = Arrangement.spacedBy(Space.sm),
                        verticalArrangement = Arrangement.spacedBy(Space.sm),
                    ) {
                        CardAlertSettings.DAY_CHOICES.forEach { d ->
                            SelectChip(selected = d in p.cardAlerts.daysBefore, label = dayLabel(d), onClick = { viewModel.toggleDay(d) })
                        }
                    }
                    Spacer(Modifier.height(Space.sm))
                    SwitchRow(
                        Icons.Rounded.EventBusy,
                        "If a bill is overdue",
                        "The day after the due date, while it isn't paid",
                        checked = p.cardAlerts.overdue,
                    ) { viewModel.setOverdueAlert(it) }
                    Note("Reminder time")
                    FlowRow(
                        Modifier.padding(horizontal = Space.gutter),
                        horizontalArrangement = Arrangement.spacedBy(Space.sm),
                        verticalArrangement = Arrangement.spacedBy(Space.sm),
                    ) {
                        CardAlertSettings.HOUR_CHOICES.forEach { h ->
                            SelectChip(selected = p.cardAlerts.hour == h, label = hourLabel(h), onClick = { viewModel.setHour(h) })
                        }
                    }
                    Text(
                        "Reminders stop once a bill is paid or marked as paid. Each card can turn its own reminders off on its page. Notifications must be allowed for MNYBOXD.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Mnyboxd.colors.muted,
                        modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.md),
                    )

                    Heading("Credit limit")
                    SwitchRow(
                        Icons.Rounded.Speed,
                        "Limit warning",
                        if (p.cardLimitAlert != null) "A notification when a card has used ${p.cardLimitAlert}% of its limit" else "Off",
                        checked = p.cardLimitAlert != null,
                    ) { viewModel.setLimitAlert(if (it) CardRules.DEFAULT_LIMIT_ALERT else null) }
                    AnimatedVisibility(p.cardLimitAlert != null) {
                        FlowRow(
                            Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.md),
                            horizontalArrangement = Arrangement.spacedBy(Space.sm),
                            verticalArrangement = Arrangement.spacedBy(Space.sm),
                        ) {
                            CardRules.LIMIT_ALERT_CHOICES.forEach { pct ->
                                SelectChip(selected = p.cardLimitAlert == pct, label = "$pct%", onClick = { viewModel.setLimitAlert(pct) })
                            }
                        }
                    }

                    Heading("In the app")
                    SwitchRow(
                        Icons.Rounded.Web,
                        "Bill pop-up on Home",
                        "Once a day, when a bill is overdue or due within ${p.cardPopupDays} day${if (p.cardPopupDays == 1) "" else "s"}",
                        checked = p.cardPopup,
                    ) { viewModel.setPopup(it) }
                    AnimatedVisibility(p.cardPopup) {
                        FlowRow(
                            Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.md),
                            horizontalArrangement = Arrangement.spacedBy(Space.sm),
                            verticalArrangement = Arrangement.spacedBy(Space.sm),
                        ) {
                            CardRules.POPUP_DAY_CHOICES.forEach { d ->
                                SelectChip(selected = p.cardPopupDays == d, label = if (d == 1) "1 day" else "$d days", onClick = { viewModel.setPopupDays(d) })
                            }
                        }
                    }
                    SwitchRow(
                        Icons.Rounded.Home,
                        "Credit cards on Home",
                        "What you owe, the limit left and the next bill",
                        checked = p.cardsOnHome,
                    ) { viewModel.setOnHome(it) }
                }
            }
            if (!p.cardsEnabled) {
                Text(
                    "Off: credit cards are still accounts you can add and spend from, with their limit and what's owed. Turn this on to track bills and get reminders.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Mnyboxd.colors.muted,
                    modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.md),
                )
            }
            Spacer(Modifier.height(Space.xxxl))
        }
    }
}

@Composable
internal fun Heading(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().padding(start = Space.gutter, end = Space.gutter, top = Space.xl, bottom = Space.xs).semantics { heading() },
    )
}

@Composable
internal fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.sm))
}
