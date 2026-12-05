// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.subscriptions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.model.SubscriptionStatus
import io.github.sharveshar.mnyboxd.domain.subscriptions.DueState
import io.github.sharveshar.mnyboxd.domain.subscriptions.SubscriptionMath
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.components.CategoryIcons
import io.github.sharveshar.mnyboxd.ui.components.EmptyState
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.LabeledValue
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SectionHeader
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.theme.AmountStyle
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import java.time.LocalDate

/** How subscriptions are talked about across their screens. */
object SubscriptionWords {
    /** "a week", "a month", "every 3 months", "every 6 months", "a year". */
    fun per(f: BillingFrequency): String = when (f) {
        BillingFrequency.WEEKLY -> "a week"
        BillingFrequency.MONTHLY -> "a month"
        BillingFrequency.QUARTERLY -> "every 3 months"
        BillingFrequency.HALF_YEARLY -> "every 6 months"
        BillingFrequency.YEARLY -> "a year"
    }

    /** "₹649 a month". */
    fun price(s: SubscriptionUi) = "${Money.format(s.amountPaise)} ${per(s.frequency)}"

    /** "Due today", "Due tomorrow", "In 5 days", "Overdue by 2 days". */
    fun due(date: LocalDate, today: LocalDate): String = when (val d = SubscriptionMath.dueState(date, today)) {
        DueState.Today -> "Due today"
        DueState.Tomorrow -> "Due tomorrow"
        is DueState.InDays -> "In ${d.days} days"
        is DueState.Overdue -> "Overdue by " + if (d.days == 1L) "1 day" else "${d.days} days"
    }

    /** "Thu, 3 Dec", with the year when it isn't this year's. */
    fun date(date: LocalDate, today: LocalDate): String = date.format(if (date.year == today.year) Formats.dayHeader else Formats.dayHeaderYear)

    /** "Off", "On the day, 9 AM", "1 day before, 9 AM", "3 days before, 9 AM". */
    fun reminder(days: Int?): String = when (days) {
        null -> "Off"
        0 -> "On the day, 9 AM"
        1 -> "1 day before, 9 AM"
        else -> "$days days before, 9 AM"
    }

    fun reminderChoice(days: Int?): String = when (days) {
        null -> "Off"
        0 -> "On the day"
        1 -> "1 day before"
        else -> "$days days before"
    }

    fun count(n: Int) = if (n == 1) "1 subscription" else "$n subscriptions"
}

/** Overdue in the theme's negative colour, today and tomorrow at full strength, later ones muted. */
@Composable
fun dueColor(date: LocalDate, today: LocalDate): Color = when (SubscriptionMath.dueState(date, today)) {
    is DueState.Overdue -> Mnyboxd.colors.negative
    DueState.Today, DueState.Tomorrow -> MaterialTheme.colorScheme.onSurface
    is DueState.InDays -> Mnyboxd.colors.muted
}

/** "Paused" or "Cancelled" as a small pill; nothing for an active subscription. */
@Composable
fun SubscriptionStatusTag(status: SubscriptionStatus, modifier: Modifier = Modifier) {
    if (status == SubscriptionStatus.ACTIVE) return
    Text(
        status.label,
        style = MaterialTheme.typography.labelSmall,
        color = Mnyboxd.colors.muted,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Mnyboxd.colors.cardElevated)
            .padding(horizontal = Space.sm, vertical = 3.dp),
    )
}

/** The subscription's category icon in its colour, or a plain subscriptions icon without one. */
@Composable
fun SubscriptionBadge(s: SubscriptionUi, dim: Boolean = false, size: androidx.compose.ui.unit.Dp = 36.dp) {
    val color = if (dim) Mnyboxd.colors.muted else Mnyboxd.colors.categoryPalette[s.categoryColor.coerceIn(0, 9)]
    IconBadge(if (s.categoryIcon != null) CategoryIcons.forKey(s.categoryIcon) else Icons.Rounded.Subscriptions, color, size = size)
}

/** Subscriptions under Budgets: what's coming up and what it all costs. */
@Composable
fun SubscriptionsScreen(viewModel: SubscriptionsViewModel, onBack: () -> Unit, onOpen: (Long) -> Unit, onAdd: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showInactive by rememberSaveable { mutableStateOf(false) }
    SubScreen(
        "Subscriptions",
        onBack,
        actions = { IconButton(onClick = onAdd) { Icon(Icons.Rounded.Add, contentDescription = "New subscription") } },
    ) {
        val inactive = state.paused + state.cancelled
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.xxxl)) {
            if (state.active.isEmpty() && inactive.isEmpty() && !state.loading) {
                item(key = "empty") {
                    EmptyState(
                        Icons.Rounded.Subscriptions,
                        "No subscriptions yet",
                        "Keep track of what you pay for again and again: streaming, music, your phone plan, the internet bill. " +
                            "See what's due next and what it all adds up to.",
                    ) { Button(onClick = onAdd) { Text("Add subscription") } }
                }
            }
            if (state.active.isNotEmpty()) {
                item(key = "totals") { Totals(state, Modifier.padding(horizontal = Space.gutter, vertical = Space.sm)) }
            }
            if (state.upcoming.isNotEmpty()) {
                item(key = "up-h") { SectionHeader("Next 30 days", Modifier.padding(horizontal = Space.gutter).padding(top = Space.md)) }
                items(state.upcoming, key = { it.id }) { s -> SubscriptionListRow(s, state.today, Modifier.animateItem()) { onOpen(s.id) } }
            }
            if (state.later.isNotEmpty()) {
                item(key = "later-h") { SectionHeader("Later", Modifier.padding(horizontal = Space.gutter).padding(top = Space.md)) }
                items(state.later, key = { it.id }) { s -> SubscriptionListRow(s, state.today, Modifier.animateItem()) { onOpen(s.id) } }
            }
            if (inactive.isNotEmpty()) {
                item(key = "inactive-h") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = Space.md)
                            .clickable(onClickLabel = if (showInactive) "Hide paused and cancelled" else "Show paused and cancelled") { showInactive = !showInactive }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = Space.gutter, vertical = Space.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Paused and cancelled (${inactive.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Icon(if (showInactive) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Mnyboxd.colors.muted)
                    }
                }
                if (showInactive) items(inactive, key = { it.id }) { s -> SubscriptionListRow(s, state.today, Modifier.animateItem()) { onOpen(s.id) } }
            }
        }
    }
}

@Composable
private fun Totals(state: SubscriptionsUiState, modifier: Modifier) {
    val t = state.totals
    SectionCard(
        modifier.semantics(mergeDescendants = true) {
            contentDescription = "${SubscriptionWords.count(state.active.size)} active: ${Money.format(t.monthlyPaise)} a month, ${Money.format(t.yearlyPaise)} a year"
        },
        padding = Space.lg,
    ) {
        Row {
            LabeledValue("Per month", Money.format(t.monthlyPaise), Modifier.weight(1f))
            LabeledValue("Per year", Money.format(t.yearlyPaise), Modifier.weight(1f))
        }
        Text(
            "${SubscriptionWords.count(state.active.size)} active. Each is counted by how often it's billed: a yearly plan adds a twelfth of its price to each month.",
            style = MaterialTheme.typography.bodySmall,
            color = Mnyboxd.colors.muted,
            modifier = Modifier.padding(top = Space.sm),
        )
    }
}

/** One subscription: name and price on the left, its next payment date on the right. */
@Composable
fun SubscriptionListRow(s: SubscriptionUi, today: LocalDate, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = Mnyboxd.colors
    val dueText = if (s.active) SubscriptionWords.due(s.nextDue, today) else s.status.label
    Row(
        modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = Space.gutter, vertical = Space.sm)
            .semantics(mergeDescendants = true) {
                contentDescription = "${s.name}, ${SubscriptionWords.price(s)}, " +
                    if (s.active) "next payment ${SubscriptionWords.date(s.nextDue, today)}, $dueText" else dueText
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SubscriptionBadge(s, dim = !s.active)
        Spacer(Modifier.width(Space.md))
        Column(Modifier.weight(1f)) {
            Text(s.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (s.active) MaterialTheme.colorScheme.onSurface else c.muted)
            Text(SubscriptionWords.price(s), style = AmountStyle.compact, color = c.muted, maxLines = 1)
        }
        Spacer(Modifier.width(Space.sm))
        Column(horizontalAlignment = Alignment.End) {
            if (s.active) {
                Text(SubscriptionWords.date(s.nextDue, today), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                Text(dueText, style = MaterialTheme.typography.labelSmall, color = dueColor(s.nextDue, today), maxLines = 1)
            } else {
                SubscriptionStatusTag(s.status)
            }
        }
    }
}

/** The way into Subscriptions from the Budgets tab: one quiet row with a count and the monthly cost. */
@Composable
fun SubscriptionsEntryRow(summary: SubscriptionsSummary, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val subtitle = when {
        summary.active > 0 -> "${summary.active} active · ${Money.format(summary.monthlyPaise)} a month"
        summary.total > 0 -> "None active"
        else -> "Streaming, phone plans, internet and other bills"
    }
    SectionCard(
        modifier.semantics(mergeDescendants = true) { contentDescription = "Subscriptions, $subtitle" },
        padding = Space.lg,
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.Subscriptions, MaterialTheme.colorScheme.secondary, size = 36.dp)
            Spacer(Modifier.width(Space.md))
            Column(Modifier.weight(1f)) {
                Text("Subscriptions", style = MaterialTheme.typography.bodyLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Mnyboxd.colors.muted)
        }
    }
}
