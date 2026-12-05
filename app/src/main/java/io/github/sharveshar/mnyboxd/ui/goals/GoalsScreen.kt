// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.goals

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.goals.GoalMath
import io.github.sharveshar.mnyboxd.domain.goals.GoalPace
import io.github.sharveshar.mnyboxd.domain.model.GoalStatus
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.components.CategoryIcon
import io.github.sharveshar.mnyboxd.ui.components.CategoryIcons
import io.github.sharveshar.mnyboxd.ui.components.EmptyState
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.LocalReducedMotion
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SectionHeader
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.theme.AmountStyle
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Icons a goal can wear, all from the category icon set (so their keys are stable). */
object GoalIcons {
    private val keys = listOf(
        "savings", "phone", "laptop", "gadgets", "headphones", "watch", "camera", "games",
        "bike", "commute", "cycle", "home", "furniture", "travel", "beach", "luggage", "trek",
        "school", "study", "health", "protection", "gift", "jewellery", "party", "kids", "baby",
        "pets", "music", "books", "invest", "rupee", "emi",
    )
    val all: List<CategoryIcon> = keys.mapNotNull { k -> CategoryIcons.all.firstOrNull { it.key == k } }

    fun forKey(key: String?): ImageVector = all.firstOrNull { it.key == key }?.vector ?: Icons.Rounded.Savings
}

/** Thin progress bar for a goal: the theme's accent on a faint track. Silent for screen readers. */
@Composable
fun GoalBar(fraction: Float, modifier: Modifier = Modifier, height: Dp = 6.dp) {
    val animated by animateFloatAsState(fraction.coerceIn(0f, 1f), spring(stiffness = Spring.StiffnessLow), label = "goal")
    Box(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(height)).background(Mnyboxd.colors.chartMuted).clearAndSetSemantics { }) {
        Box(Modifier.fillMaxWidth(animated).height(height).clip(RoundedCornerShape(height)).background(MaterialTheme.colorScheme.primary))
    }
}

/** "About ₹4,000 a month for 6 months", "12 days left", or null without a date. */
fun paceText(goal: GoalUi, today: LocalDate): String? = when (val p = GoalMath.pace(goal.progress, goal.targetDate, today)) {
    GoalPace.NoDate, GoalPace.Reached -> null
    is GoalPace.Overdue -> "Target date passed " + if (p.days == 1L) "yesterday" else "${p.days} days ago"
    is GoalPace.DaysLeft -> when (p.days) {
        0L -> "Due today"
        1L -> "1 day left"
        else -> "${p.days} days left"
    }
    is GoalPace.Monthly -> "About ${Money.format(p.perMonthPaise)} a month for ${p.months} months"
}

/** "Paused", "Completed" or "Archived" as a small pill; nothing for an active goal. */
@Composable
fun GoalStatusTag(goal: GoalUi, modifier: Modifier = Modifier) {
    val text = when {
        goal.archived -> "Archived"
        goal.status == GoalStatus.ACTIVE -> return
        else -> goal.status.label
    }
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = Mnyboxd.colors.muted,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Mnyboxd.colors.cardElevated)
            .padding(horizontal = Space.sm, vertical = 3.dp),
    )
}

/** What a screen reader says for a goal. */
fun describe(goal: GoalUi): String = buildString {
    append(goal.name).append(", ")
    append("${Money.format(goal.progress.savedPaise)} of ${Money.format(goal.progress.targetPaise)} saved, ${goal.progress.percent} percent")
    if (goal.progress.reached) append(", target reached")
    if (goal.archived) append(", archived") else if (goal.status != GoalStatus.ACTIVE) append(", ${goal.status.label.lowercase()}")
}

/**
 * A check that springs in, with one ring that widens and fades, the moment a goal reaches its
 * target. A goal that was already there when the screen opened just shows the check.
 */
@Composable
fun ReachedMark(reached: Boolean, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val scale = remember { Animatable(if (reached) 1f else 0f) }
    val ring = remember { Animatable(1f) }
    LaunchedEffect(reached) {
        if (!reached) { scale.snapTo(0f); return@LaunchedEffect }
        if (scale.value == 1f) return@LaunchedEffect
        if (reduced) { scale.snapTo(1f); return@LaunchedEffect }
        launch { ring.snapTo(0f); ring.animateTo(1f, tween(800, easing = FastOutSlowInEasing)) }
        scale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow))
    }
    if (!reached && scale.value == 0f) return
    val accent = MaterialTheme.colorScheme.primary
    Row(modifier.semantics(mergeDescendants = true) { }, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(24.dp)
                .drawBehind {
                    val r = ring.value
                    if (r < 1f) drawCircle(accent.copy(alpha = 0.45f * (1f - r)), radius = size.minDimension / 2f * (1f + r), style = Stroke(1.5.dp.toPx()))
                }
                .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
                .clip(CircleShape)
                .background(accent),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp)) }
        Spacer(Modifier.width(Space.sm))
        Text("Target reached", style = MaterialTheme.typography.labelLarge, modifier = Modifier.graphicsLayer { alpha = scale.value.coerceIn(0f, 1f) })
    }
}

/** Savings goals: what's being saved up for, under Budgets. */
@Composable
fun GoalsScreen(viewModel: GoalsViewModel, onBack: () -> Unit, onOpen: (Long) -> Unit, onAdd: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showArchived by rememberSaveable { mutableStateOf(false) }
    SubScreen(
        "Savings goals",
        onBack,
        actions = { IconButton(onClick = onAdd) { Icon(Icons.Rounded.Add, contentDescription = "New goal") } },
    ) {
        val empty = state.current.isEmpty() && state.completed.isEmpty() && state.archived.isEmpty()
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.xxxl)) {
            if (empty && !state.loading) {
                item(key = "empty") {
                    EmptyState(
                        Icons.Rounded.Savings,
                        "No savings goals yet",
                        "Save up for something: a new phone, a bike, an emergency fund. Add money as you put it aside and watch it grow.",
                    ) { Button(onClick = onAdd) { Text("New goal") } }
                }
            }
            if (state.current.isNotEmpty() || state.completed.isNotEmpty()) {
                item(key = "total") {
                    Text(
                        "${Money.format(state.savedPaise)} saved across ${state.summary.count} " + if (state.summary.count == 1) "goal" else "goals",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Mnyboxd.colors.muted,
                        modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.sm),
                    )
                }
            }
            items(state.current, key = { it.id }) { g -> GoalRow(g, state.today, Modifier.animateItem()) { onOpen(g.id) } }
            if (state.completed.isNotEmpty()) {
                item(key = "done-h") { SectionHeader("Completed", Modifier.padding(horizontal = Space.gutter, vertical = Space.xs)) }
                items(state.completed, key = { it.id }) { g -> GoalRow(g, state.today, Modifier.animateItem()) { onOpen(g.id) } }
            }
            if (state.archived.isNotEmpty()) {
                item(key = "arch-h") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(onClickLabel = if (showArchived) "Hide archived goals" else "Show archived goals") { showArchived = !showArchived }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = Space.gutter, vertical = Space.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Archived (${state.archived.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Icon(if (showArchived) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Mnyboxd.colors.muted)
                    }
                }
                if (showArchived) items(state.archived, key = { it.id }) { g -> GoalRow(g, state.today, Modifier.animateItem()) { onOpen(g.id) } }
            }
        }
    }
}

@Composable
private fun GoalRow(goal: GoalUi, today: LocalDate, modifier: Modifier, onClick: () -> Unit) {
    val p = goal.progress
    val dim = goal.archived || goal.status == GoalStatus.PAUSED
    SectionCard(
        modifier
            .padding(horizontal = Space.gutter, vertical = Space.xs)
            .semantics(mergeDescendants = true) { contentDescription = describe(goal) },
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(GoalIcons.forKey(goal.iconKey), if (dim) Mnyboxd.colors.muted else MaterialTheme.colorScheme.secondary, size = 36.dp)
            Spacer(Modifier.width(Space.md))
            Column(Modifier.weight(1f)) {
                Text(goal.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${Money.format(p.savedPaise)} of ${Money.format(p.targetPaise)}",
                    style = AmountStyle.compact,
                    color = Mnyboxd.colors.muted,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(Space.sm))
            Column(horizontalAlignment = Alignment.End) {
                if (p.reached) {
                    Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                } else {
                    Text("${p.percent}%", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
                }
                GoalStatusTag(goal, Modifier.padding(top = Space.xxs))
            }
        }
        Spacer(Modifier.height(Space.md))
        GoalBar(p.fraction)
        val pace = if (dim || goal.status == GoalStatus.COMPLETED) null else paceText(goal, today)
        val line = listOfNotNull(
            goal.targetDate?.let { "By " + it.format(Formats.date) },
            pace,
        ).joinToString(" · ")
        if (line.isNotEmpty()) {
            Spacer(Modifier.height(Space.sm))
            Text(line, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, maxLines = 2)
        }
    }
}

/** The way into Savings goals from the Budgets tab: one quiet row with a count and a total. */
@Composable
fun GoalsEntryRow(summary: GoalsSummary, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val subtitle = if (summary.count == 0) "Save up for a phone, a trip or a rainy day"
    else "${summary.count} " + (if (summary.count == 1) "goal" else "goals") + " · ${Money.format(summary.savedPaise)} saved"
    SectionCard(
        modifier.semantics(mergeDescendants = true) { contentDescription = "Savings goals, $subtitle" },
        padding = Space.lg,
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Start) {
            IconBadge(Icons.Rounded.Savings, MaterialTheme.colorScheme.secondary, size = 36.dp)
            Spacer(Modifier.width(Space.md))
            Column(Modifier.weight(1f)) {
                Text("Savings goals", style = MaterialTheme.typography.bodyLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Mnyboxd.colors.muted)
        }
    }
}
