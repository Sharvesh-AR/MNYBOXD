// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.message

/**
 * The last digits of an account and its cards, which is how a bank's message names them
 * ("A/c XX1234"). Kept as text, "1234 5678", the newest last. Never a whole number.
 */
object AccountDigits {
    const val MAX_GROUPS = 4
    private const val LEAST = 3
    private const val MOST = 6
    /** How much is kept of a number typed in full. */
    private const val KEPT = 4
    private val STORED = Regex("""[0-9]{$LEAST,$MOST}(?: [0-9]{$LEAST,$MOST}){0,${MAX_GROUPS - 1}}""")

    fun parse(stored: String?): List<String> = stored?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()

    /** As the account editor shows them: "1234, 5678". */
    fun shown(stored: String?): String = parse(stored).joinToString(", ")

    /**
     * What to keep of what was typed, or null when there's nothing to keep. Only commas (and a few
     * like them) separate numbers: "4000 1234 5678 9010" is one card's whole number, so "9010".
     */
    fun clean(typed: String): String? = join(numbers(typed).map(::shorten).filter { it.length >= LEAST })

    /** Why [typed] can't be saved, or null when it can (blank included). */
    fun problem(typed: String): String? {
        val numbers = numbers(typed)
        return when {
            numbers.any { it.length < LEAST } -> "Type at least $LEAST of the last digits"
            numbers.size > MAX_GROUPS -> "Up to $MAX_GROUPS numbers, with commas between them"
            else -> null
        }
    }

    private fun numbers(typed: String): List<String> = typed.split(',', '/', ';', '&', '\n').map { part -> part.filter { it in '0'..'9' } }.filter { it.isNotEmpty() }

    /** Exactly what [clean] makes: for data that comes from a file. */
    fun isStored(text: String): Boolean = STORED.matches(text)

    /** The last few of a number that's longer than a message would show. */
    fun shorten(number: String): String = if (number.length > MOST) number.takeLast(KEPT) else number

    /** [groups] as stored, without repeats; past [MAX_GROUPS] the oldest go. */
    fun join(groups: List<String>): String? = groups.distinct().takeLast(MAX_GROUPS).joinToString(" ").ifEmpty { null }

    /** The same account: one ends the way the other does. Banks show three to six digits. */
    fun match(a: String, b: String): Boolean = minOf(a.length, b.length) >= LEAST && (a.endsWith(b) || b.endsWith(a))
}
