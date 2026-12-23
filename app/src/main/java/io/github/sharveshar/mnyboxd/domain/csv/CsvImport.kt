// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.csv

import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

/** A CSV file as rows of cells: the first row is the header. */
data class CsvTable(val header: List<String>, val rows: List<List<String>>)

/** Which column holds what (indexes into the header); -1 is "not in this file". */
data class CsvMapping(
    val date: Int = -1,
    val time: Int = -1,
    /** One signed amount column: negative (or "Dr") is money out. */
    val amount: Int = -1,
    /** Or two columns: money out and money in. */
    val debit: Int = -1,
    val credit: Int = -1,
    /** A column that says Expense / Income (MNYBOXD's own export), used with a plain [amount]. */
    val type: Int = -1,
    val description: Int = -1,
    val category: Int = -1,
) {
    val complete: Boolean get() = date >= 0 && (amount >= 0 || debit >= 0 || credit >= 0)
}

/** A row ready to add. */
data class CsvRow(
    val line: Int,
    val date: LocalDate,
    val time: LocalTime?,
    val type: TransactionType,
    val amountPaise: Long,
    val description: String,
    val category: String?,
) {
    /** Same row, same account: same ref, so importing a file twice adds it once. */
    fun ref(accountId: Long, nth: Int): String {
        val raw = "$accountId|$date|${time ?: ""}|$type|$amountPaise|${description.trim().lowercase()}|$nth"
        val hash = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
        return "csv:$hash"
    }
}

/** [skipped]: transfers and refunds, which need two accounts or an original expense to be right. */
data class CsvPlan(val rows: List<CsvRow>, val unreadable: List<Int>, val skipped: Int, val dateFormat: String?)

object CsvImport {
    const val MAX_BYTES = 5L * 1024 * 1024
    const val MAX_ROWS = 20_000
    private const val MAX_PAISE = 99_99_99_999_99L

    /** RFC 4180 with the separator guessed (comma, semicolon or tab); blank lines skipped. */
    fun parse(text: String): CsvTable {
        val body = text.removePrefix("\uFEFF")
        val firstLine = body.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        val sep = listOf(',', ';', '\t').maxBy { c -> firstLine.count { it == c } }
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        fun endCell() { row += cell.toString().trim(); cell.clear() }
        fun endRow() { endCell(); if (row.any { it.isNotEmpty() }) rows += row; row = mutableListOf() }
        while (i < body.length) {
            val ch = body[i]
            when {
                quoted && ch == '"' && i + 1 < body.length && body[i + 1] == '"' -> { cell.append('"'); i++ }
                ch == '"' && (quoted || cell.isBlank()) -> quoted = !quoted
                !quoted && ch == sep -> endCell()
                !quoted && (ch == '\n' || ch == '\r') -> { if (ch == '\r' && i + 1 < body.length && body[i + 1] == '\n') i++; endRow() }
                else -> cell.append(ch)
            }
            i++
            if (rows.size > MAX_ROWS + 1) break
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
        // Bank statements put a few lines of account details above the table: start at the first
        // row that looks like a header (has a date-ish and an amount-ish name).
        val headerAt = rows.indexOfFirst { r -> guess(r).complete }.takeIf { it >= 0 } ?: 0
        val header = rows.getOrNull(headerAt).orEmpty()
        return CsvTable(header, rows.drop(headerAt + 1).take(MAX_ROWS))
    }

    /** Columns guessed from header names. */
    fun guess(header: List<String>): CsvMapping {
        val h = header.map { it.lowercase(Locale.ROOT).replace(Regex("[^a-z ]"), " ").trim() }
        fun find(vararg names: String, not: Int = -1): Int =
            names.firstNotNullOfOrNull { n -> h.indices.firstOrNull { i -> i != not && (h[i] == n || h[i].split(Regex(" +")).containsAll(n.split(" "))) } } ?: -1
        val date = find("date", "txn date", "transaction date", "value date", "posting date")
        val debit = find("debit", "withdrawal", "withdrawal amt", "withdrawals", "dr", "paid out", "money out")
        val credit = find("credit", "deposit", "deposit amt", "deposits", "cr", "paid in", "money in")
        val amount = if (debit >= 0 || credit >= 0) -1 else find("amount", "amount inr", "amt", "value")
        return CsvMapping(
            date = date,
            time = find("time"),
            amount = amount,
            debit = debit,
            credit = credit,
            type = if (amount >= 0) find("type", "transaction type", "dr cr") else -1,
            description = find("description", "narration", "particulars", "details", "remarks", "note", "notes", "payee", "merchant"),
            category = find("category"),
        )
    }

    private val datePatterns = listOf(
        "yyyy-MM-dd", "dd/MM/yyyy", "dd-MM-yyyy", "dd.MM.yyyy", "dd/MM/yy", "dd-MM-yy",
        "d MMM yyyy", "dd MMM yyyy", "dd-MMM-yyyy", "dd-MMM-yy", "dd MMM yy", "MMM d, yyyy",
        "yyyy/MM/dd", "MM/dd/yyyy",
    )

    private fun formatter(p: String): DateTimeFormatter =
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(p).toFormatter(Locale.ENGLISH)

    /** The first pattern (day before month, as in India) that reads every date in [samples]. */
    fun dateFormat(samples: List<String>): String? {
        val dates = samples.map { it.trim() }.filter { it.isNotBlank() }.take(200)
        if (dates.isEmpty()) return null
        return datePatterns.firstOrNull { p ->
            val f = formatter(p)
            dates.all { d -> readDate(d, f) != null }
        }
    }

    private fun readDate(raw: String, f: DateTimeFormatter): LocalDate? {
        val t = raw.trim()
        // "2026-12-22 14:05" or "22/12/2026 14:05:10": the date is before the space (unless the month is a word).
        val candidates = listOf(t, t.substringBefore(' '), t.substringBefore('T'))
        return candidates.firstNotNullOfOrNull { c -> runCatching { LocalDate.parse(c, f) }.getOrNull() }
            ?.takeIf { it.year in 1990..2100 }
    }

    private fun readTime(raw: String): LocalTime? {
        val m = Regex("""(\d{1,2}):(\d{2})(?::\d{2})?\s*([AaPp][Mm])?""").find(raw) ?: return null
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        val ampm = m.groupValues[3].lowercase()
        if (ampm == "pm" && h < 12) h += 12
        if (ampm == "am" && h == 12) h = 0
        return if (h in 0..23 && min in 0..59) LocalTime.of(h, min) else null
    }

    /**
     * An amount as banks write it: "₹1,23,456.50", "Rs. 500", "-250", "(250.00)", "250 Dr".
     * Returns signed paise (negative is money out), or null.
     */
    fun amount(raw: String): Long? {
        var t = raw.trim().uppercase(Locale.ROOT)
        if (t.isEmpty() || t == "-") return null
        var negative = false
        if (t.startsWith("(") && t.endsWith(")")) { negative = true; t = t.substring(1, t.length - 1) }
        if (t.endsWith("DR")) { negative = true; t = t.dropLast(2) } else if (t.endsWith("CR")) t = t.dropLast(2)
        t = t.replace("INR", "").replace("RS.", "").replace("RS", "").replace("₹", "").replace(",", "").replace(" ", "").replace(" ", "")
        if (t.startsWith("-")) { negative = !negative; t = t.drop(1) } else if (t.startsWith("+")) t = t.drop(1)
        if (t.endsWith("-")) { negative = !negative; t = t.dropLast(1) }
        if (!Regex("""\d+(\.\d+)?|\.\d+""").matches(t)) return null
        val paise = runCatching { BigDecimal(t).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact() }.getOrNull() ?: return null
        return if (negative) -paise else paise
    }

    /** Rows ready to add with [m], and the lines that couldn't be read. */
    fun plan(table: CsvTable, m: CsvMapping): CsvPlan {
        if (!m.complete) return CsvPlan(emptyList(), table.rows.indices.map { it + 2 }, 0, null)
        val format = dateFormat(table.rows.mapNotNull { it.getOrNull(m.date) })
        val f = format?.let(::formatter)
        val out = mutableListOf<CsvRow>()
        val bad = mutableListOf<Int>()
        var skipped = 0
        table.rows.forEachIndexed { i, r ->
            val line = i + 2
            fun at(c: Int) = if (c >= 0) r.getOrNull(c).orEmpty() else ""
            val date = f?.let { readDate(at(m.date), it) }
            val typeText = at(m.type).lowercase(Locale.ROOT)
            if (typeText.startsWith("transfer") || typeText.startsWith("refund")) { skipped++; return@forEachIndexed }
            val signed: Long? = when {
                m.amount >= 0 -> amount(at(m.amount))?.let { a ->
                    when {
                        // One signed column: its sign says which way.
                        m.type < 0 -> a
                        typeText.startsWith("income") || typeText == "cr" || typeText.startsWith("credit") -> kotlin.math.abs(a)
                        else -> -kotlin.math.abs(a)
                    }
                }
                else -> {
                    val d = amount(at(m.debit))?.let { kotlin.math.abs(it) } ?: 0
                    val c = amount(at(m.credit))?.let { kotlin.math.abs(it) } ?: 0
                    (c - d).takeIf { it != 0L }
                }
            }
            if (date == null || signed == null || signed == 0L || kotlin.math.abs(signed) > MAX_PAISE) { bad += line; return@forEachIndexed }
            out += CsvRow(
                line, date, if (m.time >= 0) readTime(at(m.time)) else readTime(at(m.date)),
                if (signed < 0) TransactionType.EXPENSE else TransactionType.INCOME, kotlin.math.abs(signed),
                at(m.description).replace(Regex("\\s+"), " ").trim().take(120), at(m.category).takeIf { it.isNotBlank() },
            )
        }
        return CsvPlan(out, bad, skipped, format)
    }
}
