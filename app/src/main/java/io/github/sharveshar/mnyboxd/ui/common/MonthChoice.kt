// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.common

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import java.time.LocalDate
import java.time.YearMonth

/** The month a screen shows, with what it takes to say which days that is and whether it's over. */
@Immutable
data class ShownMonth(val month: YearMonth, val today: LocalDate, val start: MonthStart) {
    /** The month [today] is in. */
    val current: YearMonth get() = start.monthOf(today)
}

/**
 * The month picked on a screen with a month switcher, kept while the app is in the background.
 * Nothing is kept for the current month, so the screen moves on by itself when a new one starts,
 * or when the day months start on is changed.
 */
class MonthChoice(private val handle: SavedStateHandle, start: Flow<MonthStart>) {
    private val saved = handle.getStateFlow<String?>(KEY, null)
    @Volatile private var latest: ShownMonth? = null

    val shown: Flow<ShownMonth> = combine(saved, Today.date, start) { m, today, s ->
        ShownMonth(m?.let(YearMonth::parse) ?: s.monthOf(today), today, s)
    }.distinctUntilChanged().onEach { latest = it }

    val month: YearMonth get() = saved.value?.let(YearMonth::parse) ?: latest?.current ?: YearMonth.now()

    fun show(month: YearMonth) { handle[KEY] = if (month == latest?.current) null else month.toString() }
    fun step(months: Long) = show(month.plusMonths(months))

    private companion object { const val KEY = "month" }
}
