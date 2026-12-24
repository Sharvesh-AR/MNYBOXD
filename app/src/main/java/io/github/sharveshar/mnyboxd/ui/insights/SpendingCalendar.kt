// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.insights

import io.github.sharveshar.mnyboxd.core.time.DateSpan
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.components.MonthSwitcher
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.AccountEntity
import io.github.sharveshar.mnyboxd.data.db.RecurringEntity
import io.github.sharveshar.mnyboxd.data.db.SubscriptionEntity
import io.github.sharveshar.mnyboxd.data.repo.RecurringRepository
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.RecurringStatus
import io.github.sharveshar.mnyboxd.domain.model.SubscriptionStatus
import io.github.sharveshar.mnyboxd.domain.recurring.RepeatMath
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdPalette
import io.github.sharveshar.mnyboxd.ui.theme.Space
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DayNameStyle
import java.util.Locale

/** Something coming up on a day: a repeating transaction, a subscription, a card bill. */
@Immutable
data class CalendarEvent(val text: String, val paise: Long?)

object CalendarMath {
    /** The [days] of a month as weeks Monday to Sunday; days outside it are null. */
    fun weeks(days: DateSpan): List<List<LocalDate?>> {
        val lead = days.from.dayOfWeek.value - 1
        val cells = List(lead) { null } + (0L until days.days).map(days.from::plusDays)
        return cells.chunked(7).map { w -> w + List(7 - w.size) { null } }
    }

    /** 0 (nothing) to 4 (the month's biggest days); quartiles of the days that had spending. */
    fun levels(daily: List<Long>): List<Int> {
        val spent = daily.filter { it > 0 }.sorted()
        if (spent.isEmpty()) return daily.map { 0 }
        fun q(p: Double) = spent[((spent.size - 1) * p).toInt()]
        val (a, b, c) = Triple(q(0.25), q(0.5), q(0.75))
        return daily.map { v -> when { v <= 0 -> 0; v <= a -> 1; v <= b -> 2; v <= c -> 3; else -> 4 } }
    }

    /** What's due in the [days] of a month: repeating rules (every date), subscriptions and credit card bills. */
    fun events(days: DateSpan, rules: List<RecurringEntity>, subscriptions: List<SubscriptionEntity>, accounts: List<AccountEntity>): Map<LocalDate, List<CalendarEvent>> {
        val out = mutableMapOf<LocalDate, MutableList<CalendarEvent>>()
        fun add(d: LocalDate, e: CalendarEvent) { out.getOrPut(d) { mutableListOf() } += e }
        rules.filter { it.status == RecurringStatus.ACTIVE }.forEach { r ->
            var d = LocalDate.parse(r.nextDate)
            val last = r.endDate?.let(LocalDate::parse)
            var guard = 0
            while (d <= days.to && (last == null || d <= last) && guard++ < 40) {
                if (d >= days.from) add(d, CalendarEvent(RecurringRepository.name(r), r.amountPaise))
                d = RepeatMath.next(d, r.every, r.interval, r.anchorDay)
            }
        }
        subscriptions.filter { it.status == SubscriptionStatus.ACTIVE }.forEach { s ->
            val d = runCatching { LocalDate.parse(s.nextDue) }.getOrNull() ?: return@forEach
            if (d in days) add(d, CalendarEvent("${s.name} renews", s.amountPaise))
        }
        accounts.filter { it.type == AccountType.CREDIT_CARD && !it.archived && it.dueDay != null }.forEach { a ->
            // A month that starts on another day reaches into two of the calendar's.
            generateSequence(YearMonth.from(days.from)) { it.plusMonths(1) }.takeWhile { it <= YearMonth.from(days.to) }
                .map { m -> m.atDay(minOf(a.dueDay!!, m.lengthOfMonth())) }.filter { it in days }
                .forEach { add(it, CalendarEvent("${a.name} bill due", null)) }
        }
        return out
    }
}

/**
 * A day's colours. Each step's fill stays clear of the middle greys, and the date takes whichever
 * of the theme's two text colours stands out more on it, so it reads in every theme.
 */
object CalendarColors {
    private val STRENGTH = listOf(0f, 0.12f, 0.26f, 0.64f, 0.96f)

    fun fill(level: Int, p: MnyboxdPalette): Color = p.accent.copy(alpha = STRENGTH[level]).compositeOver(p.surface)
    fun date(level: Int, p: MnyboxdPalette): Color = fill(level, p).let { f -> if (contrast(p.text, f) >= contrast(p.onAccent, f)) p.text else p.onAccent }

    fun contrast(a: Color, b: Color): Float {
        val (x, y) = a.luminance() to b.luminance()
        return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
    }
}

private val DayShape = RoundedCornerShape(12.dp)

/**
 * The month as a calendar: each day coloured by how much was spent, a dot where something is due.
 * Tap a day to see it.
 */
@Composable
fun SpendingCalendarCard(month: YearMonth, start: MonthStart, daily: List<Long>, today: LocalDate, events: Map<LocalDate, List<CalendarEvent>>, modifier: Modifier = Modifier, onPrevious: (() -> Unit)? = null, onNext: () -> Unit = {}) {
    val c = Mnyboxd.colors
    val levels = CalendarMath.levels(daily)
    val days = start.span(month)
    // Which of the month's days: 0 for the first, -1 for none.
    var picked by rememberSaveable(month, start.day) { mutableIntStateOf(if (today in days) DateSpan(days.from, today).days - 1 else -1) }
    SectionCard(modifier) {
        // With large text on a narrow phone the switcher takes a line of its own.
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Text("Calendar", style = MaterialTheme.typography.titleMedium)
            if (onPrevious != null) MonthSwitcher(month.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)), onPrevious, onNext, canGoNext = month < start.monthOf(today), detail = Formats.monthDates(month, start))
        }
        Spacer(Modifier.height(Space.md))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            DayOfWeek.entries.forEach { d ->
                Text(
                    d.getDisplayName(DayNameStyle.SHORT, Locale.ENGLISH),
                    style = MaterialTheme.typography.labelSmall, color = c.muted, maxLines = 1, softWrap = false,
                    modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(Space.sm))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CalendarMath.weeks(days).forEach { week ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    week.forEach { day ->
                        if (day == null) {
                            Spacer(Modifier.weight(1f))
                        } else {
                            val i = DateSpan(days.from, day).days - 1
                            Day(
                                day, levels.getOrElse(i) { 0 }, daily.getOrElse(i) { 0 }, today,
                                due = events[day].orEmpty().size, selected = picked == i, modifier = Modifier.weight(1f),
                                // Says where the calendar's next month begins, when that's in the middle.
                                month = if (!start.isCalendar && day.dayOfMonth == 1) day.format(Formats.shortMonth) else null,
                            ) { picked = i }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(Space.md))
        Legend()
        if (picked in 0 until days.days) {
            val day = days.from.plusDays(picked.toLong())
            val spent = daily.getOrElse(picked) { 0 }
            Spacer(Modifier.height(Space.lg))
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.palette.hairline))
            Spacer(Modifier.height(Space.lg))
            Text(
                day.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")) + if (day <= today) " · " + (if (spent > 0) "spent ${Money.format(spent)}" else "nothing spent") else "",
                style = MaterialTheme.typography.titleSmall,
            )
            events[day].orEmpty().forEach { e ->
                Text(
                    "• ${e.text}" + (e.paise?.let { " · ${Money.format(it)}" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium, color = c.muted,
                )
            }
        }
    }
}

/** One day. The ring of the picked day sits outside the fill, so it shows on every shade. */
@Composable
private fun Day(day: LocalDate, level: Int, spent: Long, today: LocalDate, due: Int, selected: Boolean, modifier: Modifier, month: String?, onClick: () -> Unit) {
    val p = Mnyboxd.colors.palette
    val fill by animateColorAsState(CalendarColors.fill(level, p), label = "day")
    val date = if (level == 0 && day > today) p.textMuted else CalendarColors.date(level, p)
    Box(
        modifier
            .aspectRatio(1f)
            .clip(DayShape)
            .then(if (selected) Modifier.border(2.dp, p.text, DayShape) else Modifier)
            .clickable(onClick = onClick)
            .semantics {
                this.selected = selected
                contentDescription = (if (day == today) "Today, " else "") + day.format(DateTimeFormatter.ofPattern("d MMMM")) + ", " +
                    (if (spent > 0) "spent ${Money.format(spent)}" else "no spending") +
                    (if (due > 0) ", $due due" else "")
            }
            .padding(if (selected) 4.dp else 0.dp)
            .clip(if (selected) RoundedCornerShape(8.dp) else DayShape)
            .background(fill),
        contentAlignment = Alignment.Center,
    ) {
        @Composable fun Number(style: TextStyle) = Text(
            day.dayOfMonth.toString(),
            style = style,
            fontWeight = if (day == today) FontWeight.Bold else FontWeight.Medium,
            textDecoration = if (day == today) TextDecoration.Underline else null,
            color = date, maxLines = 1, softWrap = false,
        )
        if (month == null) Number(MaterialTheme.typography.bodyMedium)
        else with(LocalDensity.current) {
            // Two lines in one square, which doesn't grow with large text, so neither do they.
            fun TextStyle.fixed(size: Dp, line: Dp) = copy(fontSize = size.toSp(), lineHeight = line.toSp(), letterSpacing = 0.sp)
            Column(Modifier.padding(bottom = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(month, style = MaterialTheme.typography.labelSmall.fixed(9.dp, 10.dp), color = date, maxLines = 1, softWrap = false)
                Number(MaterialTheme.typography.bodyMedium.fixed(13.dp, 14.dp))
            }
        }
        if (due > 0) {
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = if (selected || month != null) 1.dp else 4.dp).size(5.dp).clip(CircleShape).background(if (level >= 3) date else p.warning))
        }
    }
}

@Composable
private fun Legend() {
    val p = Mnyboxd.colors.palette
    @Composable fun Word(text: String) = Text(text, style = MaterialTheme.typography.labelSmall, color = p.textMuted)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
        Word("Spent less")
        (1..4).forEach { Box(Modifier.size(12.dp).clip(RoundedCornerShape(4.dp)).background(CalendarColors.fill(it, p))) }
        Word("more")
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(5.dp).clip(CircleShape).background(p.warning))
        Word("Something due")
    }
}
