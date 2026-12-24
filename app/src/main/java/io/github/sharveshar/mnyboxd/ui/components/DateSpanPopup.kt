// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import io.github.sharveshar.mnyboxd.core.time.DateSpan
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.core.time.SelectableRange
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import java.time.LocalDate

/**
 * Picks any run of days up to today, on one calendar: the first tap is the first day, the next the
 * last. Either can be changed again from its chip, and ends picked the wrong way round swap.
 * Starts on [initial], or on the month so far.
 */
@Composable
fun DateSpanPopup(
    visible: Boolean,
    anchor: OriginAnchor?,
    initial: DateSpan?,
    today: LocalDate,
    start: MonthStart,
    onDismiss: () -> Unit,
    onApply: (DateSpan) -> Unit,
) {
    OriginPopup(visible = visible, anchor = anchor, onDismissRequest = onDismiss) { DateSpanPicker(initial, today, start, onDismiss, onApply) }
}

/** What the pop-up holds. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DateSpanPicker(initial: DateSpan?, today: LocalDate, start: MonthStart, onCancel: () -> Unit, onApply: (DateSpan) -> Unit) {
    // A whole month may still be running, but the calendar stops at today.
    var from by rememberSaveable { mutableStateOf(minOf(initial?.from ?: start.first(start.monthOf(today)), today)) }
    var to by rememberSaveable { mutableStateOf(minOf(initial?.to ?: today, today)) }
    var pickingLast by rememberSaveable { mutableStateOf(false) }
    // Counts taps on the two chips: each opens the calendar on that day's month.
    var opened by rememberSaveable { mutableIntStateOf(0) }
    val span = DateSpan.of(from, to)
    fun show(last: Boolean) {
        pickingLast = last
        opened++
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = Space.lg)) {
        Text("Choose dates", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Space.xl, vertical = Space.sm))
        FlowRow(
            Modifier.padding(horizontal = Space.xl).padding(bottom = Space.sm),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            SelectChip(!pickingLast, "From ${Formats.day(from, today)}", { show(last = false) })
            SelectChip(pickingLast, "To ${Formats.day(to, today)}", { show(last = true) })
        }
        key(opened) {
            CalendarPicker(
                selected = if (pickingLast) to else from,
                today = today,
                range = SelectableRange.forTransactions(today),
                onSelect = { day ->
                    if (pickingLast) to = day
                    else {
                        from = day
                        // On to the last day, with the calendar left where it is.
                        pickingLast = true
                    }
                },
                span = span,
            )
        }
        Text(
            "${Formats.span(span, today, start)} · ${if (span.days == 1) "1 day" else "${span.days} days"}",
            style = MaterialTheme.typography.bodyMedium,
            color = Mnyboxd.colors.muted,
            // Its own node, so a screen reader says the new dates and not the whole card again.
            modifier = Modifier.padding(horizontal = Space.xl, vertical = Space.xs).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.lg), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel) { Text("Cancel") }
            TextButton(onClick = { onApply(span) }) { Text("Apply") }
        }
    }
}
