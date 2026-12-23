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

    /** What to keep of what was typed, or null when there's nothing to keep. */
    fun clean(typed: String): String? = join(Regex("[0-9]+").findAll(typed).map { shorten(it.value) }.filter { it.length >= LEAST }.toList())

    /** Exactly what [clean] makes: for data that comes from a file. */
    fun isStored(text: String): Boolean = STORED.matches(text)

    /** The last few of a number that's longer than a message would show. */
    fun shorten(number: String): String = if (number.length > MOST) number.takeLast(KEPT) else number

    /** [groups] as stored, without repeats; past [MAX_GROUPS] the oldest go. */
    fun join(groups: List<String>): String? = groups.distinct().takeLast(MAX_GROUPS).joinToString(" ").ifEmpty { null }

    /** The same account: one ends the way the other does. Banks show three to six digits. */
    fun match(a: String, b: String): Boolean = minOf(a.length, b.length) >= LEAST && (a.endsWith(b) || b.endsWith(a))
}
