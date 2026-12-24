// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.message

import java.time.LocalDate
import java.time.LocalTime

/** When a message says it happened. Indian banks write the day first; a few write the year first. */
internal object MessageDate {
    private const val MONTHS = "jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?"
    private val NAMES = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    /** 2026-12-24 */
    private val YEAR_FIRST = rx("""(?<!\d)(20\d{2})[\-:/](\d{2})[\-:/](\d{2})(?!\d)""")
    /** 24-12-26, 24/12/2026 */
    private val DAY_FIRST = rx("""(?<!\d)(\d{1,2})[\-/.](\d{1,2})[\-/.](20\d{2}|\d{2})(?!\d)""")
    /** 24Dec26, 24-DEC-2026, 24 December 2026, 24 Dec */
    private val DAY_MONTH = rx("""(?<!\w)(\d{1,2})(?:st|nd|rd|th)?[\s\-]?($MONTHS)(?![a-z])(?:[\s,\-]{0,3}(20\d{2}|\d{2})(?![\d:]))?""")
    /** Dec 24, 2026 */
    private val MONTH_DAY = rx("""(?<![a-z])($MONTHS)\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(20\d{2})(?!\d)""")
    /** "On 24-12": only after a word that says it's a date. */
    private val NO_YEAR = rx("""(?<![a-z])(?:on|dt|dated)\s+(\d{1,2})[\-/](\d{1,2})(?![\-/.]?\d)""")
    private val TIME = rx("""^[\s,:]{0,3}(?:at\s+)?(\d{1,2}):(\d{2})(?::\d{2})?(?:\s*(am|pm)(?![a-z]))?""")

    /** The first real date in [text] that isn't after [today], with its time if one follows. */
    fun find(text: String, today: LocalDate): Pair<LocalDate, LocalTime?>? {
        val found = buildList {
            for (m in YEAR_FIRST.findAll(text)) add(m to day(m, 1, 2, 3))
            for (m in DAY_FIRST.findAll(text)) add(m to day(m, 3, 2, 1))
            for (m in DAY_MONTH.findAll(text)) add(m to (if (m.groupValues[3].isEmpty()) latest(m, 2, 1, today) else day(m, 3, 2, 1)))
            for (m in MONTH_DAY.findAll(text)) add(m to day(m, 3, 1, 2))
            for (m in NO_YEAR.findAll(text)) add(m to latest(m, 2, 1, today))
        }
        val (match, date) = found.filter { (_, d) -> d != null && !d.isAfter(today) && d.isAfter(today.minusYears(OLDEST_YEARS)) }.minByOrNull { it.first.range.first } ?: return null
        return date!! to time(text.substring(match.range.last + 1).take(24))
    }

    private fun day(m: MatchResult, year: Int, month: Int, day: Int): LocalDate? = runCatching {
        val y = m.groupValues[year].toInt()
        LocalDate.of(if (y < 100) 2000 + y else y, month(m.groupValues[month]), m.groupValues[day].toInt())
    }.getOrNull()

    /** Without a year: the last time that day came round. */
    private fun latest(m: MatchResult, month: Int, day: Int, today: LocalDate): LocalDate? = (0L..1L).firstNotNullOfOrNull { back ->
        runCatching { LocalDate.of(today.minusYears(back).year, month(m.groupValues[month]), m.groupValues[day].toInt()) }.getOrNull()?.takeIf { !it.isAfter(today) }
    }

    private fun month(text: String): Int = text.toIntOrNull() ?: (NAMES.indexOf(text.lowercase().take(3)) + 1)

    private fun time(after: String): LocalTime? {
        val (h, m, half) = TIME.find(after)?.destructured ?: return null
        val hour = h.toInt().let { if (half.isEmpty()) it else it % 12 + if (half.equals("pm", ignoreCase = true)) 12 else 0 }
        return runCatching { LocalTime.of(hour, m.toInt()) }.getOrNull()
    }

    /** Older than this is more likely something else that looks like a date. */
    private const val OLDEST_YEARS = 3L
}
