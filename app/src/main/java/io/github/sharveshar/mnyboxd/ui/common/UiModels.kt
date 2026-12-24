// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.common

import androidx.compose.runtime.Immutable
import io.github.sharveshar.mnyboxd.core.time.DateSpan
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.data.db.AccountWithBalance
import io.github.sharveshar.mnyboxd.data.db.CategoryEntity
import io.github.sharveshar.mnyboxd.domain.insights.Recap
import io.github.sharveshar.mnyboxd.domain.ledger.BalanceCalculator
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.time.YearMonth

@Immutable
data class AccountUi(
    val id: Long,
    val name: String,
    val institution: String,
    val type: AccountType,
    /** Signed net-worth balance; for debit cards this is the linked bank's balance. */
    val balancePaise: Long,
    val linkedAccountId: Long?,
    val linkedAccountName: String?,
    val creditLimitPaise: Long?,
    val colorIndex: Int,
    val archived: Boolean,
) {
    val outstandingPaise: Long get() = BalanceCalculator.outstanding(balancePaise)
    val subtitle: String
        get() = when (type) {
            AccountType.DEBIT_CARD -> "Debit card · ${linkedAccountName ?: "unlinked"}"
            else -> listOf(institution, type.label).filter { it.isNotBlank() }.joinToString(" · ")
        }

    companion object {
        fun from(rows: List<AccountWithBalance>): List<AccountUi> {
            val byId = rows.associateBy { it.account.id }
            return rows.map { r ->
                val a = r.account
                val linked = a.linkedAccountId?.let { byId[it] }
                AccountUi(
                    id = a.id,
                    name = a.name,
                    institution = a.institution,
                    type = a.type,
                    balancePaise = if (a.type == AccountType.DEBIT_CARD) linked?.balancePaise ?: 0L else r.balancePaise,
                    linkedAccountId = a.linkedAccountId,
                    linkedAccountName = linked?.account?.name,
                    creditLimitPaise = a.creditLimitPaise,
                    colorIndex = a.colorIndex,
                    archived = a.archived,
                )
            }
        }
    }
}

@Immutable
data class CategoryUi(val id: Long, val name: String, val iconKey: String, val colorIndex: Int, val archived: Boolean) {
    companion object {
        fun from(e: CategoryEntity) = CategoryUi(e.id, e.name, e.iconKey, e.colorIndex, e.archived)
    }
}

/** Observable "today" so screens refresh correctly when the app is resumed on a new day. */
object Today {
    private val _date = MutableStateFlow(LocalDate.now())
    val date: StateFlow<LocalDate> = _date.asStateFlow()
    fun refresh() { _date.value = LocalDate.now(ZoneId.systemDefault()) }
}

object Formats {
    val monthYear: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
    val month: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)
    val shortMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
    val dayShort: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)
    val dayHeader: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
    val dayHeaderYear: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH)
    val dateTime: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d MMM yyyy · h:mm a", Locale.ENGLISH)
    val date: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    val time: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    private val dayMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    /** "24 Dec", or "24 Dec 2025" in another year. */
    fun day(date: LocalDate, today: LocalDate): String = date.format(if (date.year == today.year) dayMonth else this.date)

    /** The days of [month], to go with its name when they aren't the calendar's: "25 Nov – 24 Dec". Null when they are. */
    fun monthDates(month: YearMonth, start: MonthStart): String? = if (start.isCalendar) null else ends(start.span(month))

    /** The same for a month's recap. Only months that start on the 1st ever begin on one. */
    fun monthDates(r: Recap): String? = if (r.start.dayOfMonth == 1) null else ends(DateSpan(r.start, r.start.plusDays(r.totalDays - 1L)))

    private fun ends(span: DateSpan) = "${span.from.format(dayMonth)} – ${span.to.format(dayMonth)}"

    /**
     * "24 Dec", "1–24 Dec", "28 Nov – 3 Dec", "28 Dec 2025 – 3 Jan 2026", or "December 2026" for all of a
     * calendar month, unless "December" means other days to the user.
     */
    fun span(span: DateSpan, today: LocalDate, start: MonthStart): String {
        val (from, to) = span
        if (start.isCalendar) span.wholeMonth?.let { return it.format(monthYear) }
        return when {
            from == to -> day(to, today)
            from.year != to.year -> "${from.format(date)} – ${to.format(date)}"
            from.month == to.month -> "${from.dayOfMonth}–${day(to, today)}"
            else -> "${from.format(dayMonth)} – ${day(to, today)}"
        }
    }

    fun relativeDay(date: LocalDate, today: LocalDate): String = when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> if (date.year == today.year) date.format(dayHeader) else date.format(dayHeaderYear)
    }
}

/**
 * Net worth across [this] accounts: what's in them minus what's owed on cards. Debit cards share
 * their bank's balance, so they're left out to avoid counting it twice. Home's balance and the
 * Accounts tab both use this, so they always agree.
 */
fun List<AccountUi>.netWorth(): io.github.sharveshar.mnyboxd.domain.ledger.NetWorth =
    BalanceCalculator.netWorth(filter { it.type.holdsBalance }.map { it.balancePaise })
