// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.core.money

/**
 * Money is always handled as a [Long] number of paise (1 rupee = 100 paise).
 * Floating point is never used for stored or calculated amounts.
 */
object Money {
    /** Largest single amount accepted: ₹99,99,99,999.99 (just under ₹100 crore). */
    const val MAX_PAISE: Long = 99_999_999_999L
    const val MAX_INTEGER_DIGITS = 9
    private const val MINUS = "−"

    /**
     * Parses a user-typed rupee string such as "120", "120.5", "₹1,20,000.75" into paise.
     * Returns null for empty, negative, malformed, over-precise (> 2 decimals) or out-of-range input.
     */
    fun parseRupees(input: String): Long? {
        val cleaned = input.trim().removePrefix("₹").replace(",", "").replace(" ", "")
        if (cleaned.isEmpty()) return null
        if (!Regex("""^\d+(\.\d{0,2})?$""").matches(cleaned)) return null
        val parts = cleaned.split('.')
        val intPart = parts[0].trimStart('0').ifEmpty { "0" }
        if (intPart.length > MAX_INTEGER_DIGITS) return null
        val fracPart = parts.getOrNull(1).orEmpty().padEnd(2, '0')
        val paise = intPart.toLong() * 100 + fracPart.toLong()
        return paise.takeIf { it <= MAX_PAISE }
    }

    /** True when [paise] is a valid positive transaction amount. */
    fun isValidAmount(paise: Long?): Boolean = paise != null && paise in 1..MAX_PAISE

    /**
     * Formats paise in Indian notation: 1234567 paise → "₹12,345.67", 100000000 → "₹10,00,000".
     * Paise are shown only when non-zero unless [alwaysShowPaise] is set.
     */
    fun format(paise: Long, symbol: Boolean = true, alwaysShowPaise: Boolean = false, signed: Boolean = false): String {
        val negative = paise < 0
        // Long.MIN_VALUE cannot be negated; it is far outside any valid balance, clamp defensively.
        val abs = if (paise == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(paise)
        val rupees = abs / 100
        val fraction = abs % 100
        val sb = StringBuilder()
        if (negative) sb.append(MINUS) else if (signed && paise > 0) sb.append('+')
        if (symbol) sb.append('₹')
        sb.append(groupIndian(rupees.toString()))
        if (fraction != 0L || alwaysShowPaise) sb.append('.').append(fraction.toString().padStart(2, '0'))
        return sb.toString()
    }

    /** Plain machine-readable form for exports: "-1234.50". Always two decimals, ASCII minus. */
    fun toPlainString(paise: Long): String {
        val negative = paise < 0
        val abs = kotlin.math.abs(paise)
        return (if (negative) "-" else "") + (abs / 100) + "." + (abs % 100).toString().padStart(2, '0')
    }

    /** Short label for chart axes: ₹950, ₹1.2K, ₹12K, ₹1.2L, ₹3.4Cr. */
    fun formatCompact(paise: Long): String {
        val negative = paise < 0
        val rupees = kotlin.math.abs(paise) / 100
        val body = when {
            rupees >= 1_00_00_000 -> scaled(rupees, 1_00_00_000) + "Cr"
            rupees >= 1_00_000 -> scaled(rupees, 1_00_000) + "L"
            rupees >= 1_000 -> scaled(rupees, 1_000) + "K"
            else -> rupees.toString()
        }
        return (if (negative) MINUS else "") + "₹" + body
    }

    /** One decimal place using integer arithmetic only (truncated). */
    private fun scaled(value: Long, unit: Long): String {
        val tenths = value * 10 / unit
        val whole = tenths / 10
        val dec = tenths % 10
        return if (whole >= 100 || dec == 0L) whole.toString() else "$whole.$dec"
    }

    internal fun groupIndian(digits: String): String {
        if (digits.length <= 3) return digits
        val last3 = digits.takeLast(3)
        val rest = digits.dropLast(3)
        val groups = ArrayList<String>()
        var i = rest.length
        while (i > 0) {
            val start = maxOf(0, i - 2)
            groups.add(0, rest.substring(start, i))
            i = start
        }
        return groups.joinToString(",") + "," + last3
    }
}

/**
 * Immutable keypad buffer for the Quick Add amount display, and its calculator.
 *
 * [text] is either a plain amount ("120.5") or a sum typed with the calculator keys
 * ("120+45*2-10/4", ASCII operators). Each number in it is limited at entry time to
 * [Money.MAX_INTEGER_DIGITS] integer digits and 2 decimals. [paise] is the result, worked out
 * exactly (no floating point) with × and ÷ before + and −, rounded to the paisa; a sum that ends
 * in an operator is worked out without it. A result of zero or less, a division by zero, or one
 * past [Money.MAX_PAISE] gives null, which the form reports as an invalid amount.
 */
data class AmountInput(val text: String = "") {
    val paise: Long? get() = when {
        text.isEmpty() -> null
        isSum -> Calculator.evaluate(text)
        else -> Money.parseRupees(text)
    }
    val isValid: Boolean get() = Money.isValidAmount(paise)

    /** Whether [text] is a sum (it has an operator), rather than a plain amount. */
    val isSum: Boolean get() = text.any { it in Calculator.OPERATORS }

    /** The number being typed: everything after the last operator. */
    private val current: String get() = text.substring(text.indexOfLast { it in Calculator.OPERATORS } + 1)
    private val head: String get() = text.dropLast(current.length)

    fun appendDigit(d: Char): AmountInput {
        require(d in '0'..'9')
        val n = current
        if (head.count { it in Calculator.OPERATORS } >= Calculator.MAX_TERMS && n.isEmpty()) return this
        val dot = n.indexOf('.')
        if (dot >= 0) {
            if (n.length - dot - 1 >= 2) return this
            return copy(text = text + d)
        }
        if (n == "0") return copy(text = head + d)
        if (n.length >= Money.MAX_INTEGER_DIGITS) return this
        return copy(text = text + d)
    }

    fun appendDecimal(): AmountInput = when {
        current.contains('.') -> this
        current.isEmpty() -> copy(text = text + "0.")
        else -> copy(text = "$text.")
    }

    /**
     * Adds a calculator operator (+ − × ÷ as '+', '-', '*', '/'). Typed after another operator it
     * replaces it; with nothing typed yet it does nothing; a dangling decimal point goes.
     */
    fun appendOperator(op: Char): AmountInput {
        require(op in Calculator.OPERATORS)
        if (text.isEmpty()) return this
        val trimmed = text.removeSuffix(".")
        val last = trimmed.lastOrNull() ?: return copy(text = "")
        if (last in Calculator.OPERATORS) return copy(text = trimmed.dropLast(1) + op)
        if (trimmed.count { it in Calculator.OPERATORS } >= Calculator.MAX_TERMS) return copy(text = trimmed)
        return copy(text = trimmed + op)
    }

    /** "=": the sum becomes its result, ready to save or to keep adding to. Unchanged if it has none. */
    fun equals(): AmountInput {
        if (!isSum) return this
        val result = paise ?: return this
        return fromPaise(result)
    }

    fun backspace(): AmountInput = copy(text = text.dropLast(1))

    fun clear(): AmountInput = AmountInput()

    /**
     * Text for the big amount, with Indian grouping: what was typed, or for a sum its result so
     * far (or "0" while it has none).
     */
    fun display(): String {
        if (text.isEmpty()) return "0"
        if (isSum) return paise?.let { Money.format(it, symbol = false) } ?: "0"
        return group(text)
    }

    /** The sum as typed, for the line above the result: "1,200 + 45 × 2". Empty for a plain amount. */
    fun sumDisplay(): String {
        if (!isSum) return ""
        val sb = StringBuilder()
        var number = StringBuilder()
        fun flush() { if (number.isNotEmpty()) sb.append(group(number.toString())); number = StringBuilder() }
        for (c in text) {
            if (c in Calculator.OPERATORS) {
                flush()
                sb.append(' ').append(Calculator.symbol(c)).append(' ')
            } else {
                number.append(c)
            }
        }
        flush()
        return sb.toString().trimEnd()
    }

    private fun group(n: String): String {
        val dot = n.indexOf('.')
        val intPart = if (dot >= 0) n.substring(0, dot) else n
        val grouped = Money.groupIndian(intPart.ifEmpty { "0" })
        return if (dot >= 0) grouped + n.substring(dot) else grouped
    }

    companion object {
        fun fromPaise(paise: Long?): AmountInput {
            if (paise == null || paise <= 0) return AmountInput()
            val r = paise / 100
            val p = paise % 100
            return AmountInput(
                when {
                    p == 0L -> r.toString()
                    p % 10 == 0L -> "$r.${p / 10}"
                    else -> "$r.${p.toString().padStart(2, '0')}"
                },
            )
        }
    }
}

/** The Quick Add calculator: exact decimal arithmetic on rupee amounts. */
object Calculator {
    const val OPERATORS = "+-*/"
    /** The most operators one sum can have: plenty for a shopping list, and a bound on the work. */
    const val MAX_TERMS = 40

    fun symbol(op: Char): String = when (op) {
        '+' -> "+"
        '-' -> "−"
        '*' -> "×"
        '/' -> "÷"
        else -> op.toString()
    }

    fun spoken(op: Char): String = when (op) {
        '+' -> "plus"
        '-' -> "minus"
        '*' -> "times"
        '/' -> "divided by"
        else -> op.toString()
    }

    /**
     * Works out [expression] ("120+45*2", operators from [OPERATORS], numbers as typed in Quick Add)
     * to paise: × and ÷ first, then + and − from left to right. A trailing operator is ignored.
     * Null when it's malformed, divides by zero, comes to zero or less, or is over [Money.MAX_PAISE].
     */
    fun evaluate(expression: String): Long? {
        val e = expression.trimEnd { it in OPERATORS }
        if (e.isEmpty() || e.first() in OPERATORS) return null
        val numbers = ArrayList<java.math.BigDecimal>()
        val ops = ArrayList<Char>()
        var start = 0
        for (i in e.indices) {
            if (e[i] in OPERATORS) {
                numbers += number(e.substring(start, i)) ?: return null
                ops += e[i]
                start = i + 1
            }
        }
        numbers += number(e.substring(start)) ?: return null
        // × and ÷ bind tighter: fold them into the term they belong to.
        val terms = ArrayList<java.math.BigDecimal>()
        val signs = ArrayList<Char>()
        var term = numbers[0]
        for (i in ops.indices) {
            val next = numbers[i + 1]
            when (ops[i]) {
                '*' -> term = term.multiply(next)
                '/' -> {
                    if (next.signum() == 0) return null
                    term = term.divide(next, 10, java.math.RoundingMode.HALF_UP)
                }
                else -> { terms += term; signs += ops[i]; term = next }
            }
        }
        terms += term
        var total = terms[0]
        for (i in signs.indices) total = if (signs[i] == '+') total.add(terms[i + 1]) else total.subtract(terms[i + 1])
        val paise = total.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP)
        if (paise.signum() <= 0 || paise > java.math.BigDecimal.valueOf(Money.MAX_PAISE)) return null
        return paise.longValueExact()
    }

    private fun number(s: String): java.math.BigDecimal? {
        if (!Regex("""^\d+(\.\d{0,2})?$""").matches(s)) return null
        return java.math.BigDecimal(s.removeSuffix("."))
    }
}
