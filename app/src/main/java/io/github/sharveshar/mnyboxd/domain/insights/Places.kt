// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.insights

import io.github.sharveshar.mnyboxd.core.time.DateSpan
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** An expense or refund with its note. A refund carries the note and category of what it refunds. */
data class PlaceRecord(
    val id: Long,
    val type: TransactionType,
    val amountPaise: Long,
    val note: String,
    val categoryId: Long?,
    val occurredAt: Long,
) {
    /** What it adds to spending: a refund takes away. */
    val signedPaise: Long get() = if (type == TransactionType.REFUND) -amountPaise else amountPaise
}

/** Somewhere the money goes: every payment whose note names it. [records] are newest first. */
data class Place(val key: String, val name: String, val categoryId: Long?, val records: List<PlaceRecord>)

/** A place in one month, or over any days. [beforePaise] is the month before, or the same days of it while the month is running; 0 with nothing to compare. */
data class PlaceMonth(val place: Place, val spentPaise: Long, val times: Int, val beforePaise: Long)

data class PlacesReport(
    val month: YearMonth,
    /** Biggest first. */
    val rows: List<PlaceMonth>,
    /** Spending without a note, which can't be put anywhere. */
    val unnotedPaise: Long,
    val unnotedTimes: Int,
    /** [PlaceMonth.beforePaise] covers only part of the month before. */
    val sameDays: Boolean,
)

data class PlaceBook(val places: List<Place>, val unnoted: List<PlaceRecord>) {
    fun find(key: String): Place? = places.firstOrNull { it.key == key }
}

/**
 * Works out, from the notes alone, where the money goes. Notes that say the same thing in other
 * capitals or punctuation are one place. A longer note joins a shorter one it begins with
 * ("Swiggy dinner" joins "Swiggy") when both are filed under the same category, so "Tea powder"
 * in Groceries stays apart from "Tea" in Food.
 */
object Places {
    fun book(records: List<PlaceRecord>): PlaceBook {
        val newestFirst = records.sortedWith(compareByDescending<PlaceRecord> { it.occurredAt }.thenByDescending { it.id })
        val byWords = LinkedHashMap<List<String>, MutableList<PlaceRecord>>()
        val unnoted = mutableListOf<PlaceRecord>()
        for (r in newestFirst) {
            val words = CategoryGuess.words(r.note)
            if (words.isEmpty()) unnoted += r else byWords.getOrPut(words) { mutableListOf() } += r
        }
        val category = byWords.mapValues { (_, rs) -> mostCommon(rs.map { it.categoryId }) }
        // The shortest beginning that is a note of its own, in the same category.
        fun home(words: List<String>): List<String> =
            (1 until words.size).map { words.take(it) }.firstOrNull { it in byWords && category[it] == category[words] } ?: words
        val places = byWords.keys.groupBy(::home).map { (words, joined) ->
            Place(
                key = words.joinToString(" "),
                name = mostCommon(byWords.getValue(words).map { it.note.trim() }).replaceFirstChar { it.uppercaseChar() },
                categoryId = category[words],
                records = joined.flatMap { byWords.getValue(it) }.sortedWith(compareByDescending<PlaceRecord> { it.occurredAt }.thenByDescending { it.id }),
            )
        }
        return PlaceBook(places, unnoted)
    }

    fun report(book: PlaceBook, month: YearMonth, today: LocalDate, zone: ZoneId, start: MonthStart): PlacesReport {
        val range = start.range(month, zone)
        val previous = month.minusMonths(1)
        // A running month is compared with the same days of the one before, not all of it.
        val soFar = if (month == start.monthOf(today)) DateSpan(start.first(month), today).days else Int.MAX_VALUE
        val sameDays = soFar < start.days(previous)
        val before = if (sameDays) TimeRange.days(start.first(previous), soFar, zone) else start.range(previous, zone)
        val loose = book.unnoted.filter { it.occurredAt in range }
        return PlacesReport(month, rows(book, range, before), net(loose).coerceAtLeast(0), times(loose), sameDays)
    }

    /** Where the money went in [range], biggest first, with nothing to compare it with. */
    fun within(book: PlaceBook, range: TimeRange): List<PlaceMonth> = rows(book, range, before = null)

    private fun rows(book: PlaceBook, range: TimeRange, before: TimeRange?): List<PlaceMonth> = book.places.mapNotNull { p ->
        val now = p.records.filter { it.occurredAt in range }
        val spent = net(now)
        if (spent <= 0) null else PlaceMonth(p, spent, times(now), if (before == null) 0 else net(p.records.filter { it.occurredAt in before }).coerceAtLeast(0))
    }.sortedWith(compareByDescending<PlaceMonth> { it.spentPaise }.thenBy { it.place.key })

    /** The place's spending in each of the [count] months ending with [last], oldest first. */
    fun monthly(place: Place, last: YearMonth, count: Int, zone: ZoneId, start: MonthStart): List<Pair<YearMonth, Long>> =
        (count - 1 downTo 0).map { last.minusMonths(it.toLong()) }.map { m ->
            val range = start.range(m, zone)
            m to net(place.records.filter { it.occurredAt in range }).coerceAtLeast(0)
        }

    fun net(records: List<PlaceRecord>): Long = records.fold(0L) { acc, r -> Math.addExact(acc, r.signedPaise) }

    /** Payments made; a refund isn't another visit. */
    fun times(records: List<PlaceRecord>): Int = records.count { it.type == TransactionType.EXPENSE }

    /** The commonest value; between equals, the one that comes first. */
    private fun <T> mostCommon(values: List<T>): T = values.groupingBy { it }.eachCount().maxBy { it.value }.key
}
