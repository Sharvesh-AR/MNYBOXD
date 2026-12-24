// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.domain.recurring.RepeatMath
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.components.OriginAnchor
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import java.time.LocalDate

object MonthStartWords {
    /** What Settings says under "Month starts on". */
    fun row(start: MonthStart, today: LocalDate): String =
        if (start.isCalendar) "The 1st. Pick your salary day if your month starts then" else "The ${RepeatMath.ordinal(start.day)}. ${now(start, today)}"

    /** "Now it's December: 25 Nov – 24 Dec". */
    fun now(start: MonthStart, today: LocalDate): String {
        val month = start.monthOf(today)
        return "Now it's ${month.format(Formats.month)}: ${Formats.monthDates(month, start) ?: "the 1st to the ${RepeatMath.ordinal(start.days(month))}"}"
    }
}

/** Settings → Month starts on: any day, with what this month becomes. */
@Composable
fun MonthStartPopup(visible: Boolean, anchor: OriginAnchor?, current: MonthStart, today: LocalDate, onDismiss: () -> Unit, onPick: (MonthStart) -> Unit) {
    OriginPopup(visible = visible, anchor = anchor, onDismissRequest = onDismiss) { MonthStartPicker(current, today, onDismiss, onPick) }
}

@Composable
internal fun MonthStartPicker(current: MonthStart, today: LocalDate, onCancel: () -> Unit, onPick: (MonthStart) -> Unit) {
    var day by rememberSaveable { mutableIntStateOf(current.day) }
    val start = MonthStart(day)
    val muted = Mnyboxd.colors.muted
    Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.xl)) {
        Text("Month starts on", style = MaterialTheme.typography.titleLarge)
        Text("The 1st, or the day your salary comes in.", style = MaterialTheme.typography.bodyMedium, color = muted)
        Spacer(Modifier.height(Space.md))
        Column(Modifier.selectableGroup()) {
            (1..31).chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    week.forEach { d -> Day(d, d == day, Modifier.weight(1f)) { day = d } }
                    repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        Spacer(Modifier.height(Space.md))
        Text(MonthStartWords.now(start, today), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Text(
            (if (day > 28) "Shorter months start on their last day. " else "") +
                "Budgets, Home, Insights, widgets and alerts follow it. Nothing you've added changes, and you can switch back any time.",
            style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(top = Space.xs),
        )
        Spacer(Modifier.height(Space.lg))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel) { Text("Cancel") }
            Spacer(Modifier.width(Space.sm))
            Button(onClick = { onPick(start) }) { Text("Save") }
        }
    }
}

@Composable
private fun Day(day: Int, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier
            .aspectRatio(1f)
            .clip(CircleShape)
            .background(if (selected) scheme.primary else scheme.primary.copy(alpha = 0f))
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = "The ${RepeatMath.ordinal(day)}" },
        contentAlignment = Alignment.Center,
    ) {
        Text("$day", style = MaterialTheme.typography.bodyMedium, color = if (selected) scheme.onPrimary else scheme.onSurface, maxLines = 1, softWrap = false)
    }
}
