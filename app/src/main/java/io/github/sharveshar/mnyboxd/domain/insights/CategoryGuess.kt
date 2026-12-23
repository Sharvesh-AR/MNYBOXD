// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.insights

import io.github.sharveshar.mnyboxd.data.db.NotedCategory
import io.github.sharveshar.mnyboxd.domain.model.TransactionType

/**
 * Guesses a category from a note, from what the user chose before: "Swiggy" goes where Swiggy
 * went last time. Worked out on the phone from the user's own records; nothing is stored for it.
 */
object CategoryGuess {
    /** How many past notes are looked at. */
    const val HISTORY = 2_000

    /** A word has to point at one category at least this often to count. */
    private const val CLEAR = 0.6

    private val FILLER = setOf(
        "a", "an", "and", "at", "for", "from", "in", "my", "of", "on", "the", "to", "with", "via", "by",
        "paid", "pay", "payment", "bill", "bought", "buy", "upi", "rs", "inr", "refund",
    )

    /** The words that say something, in lower case; numbers and filler words left out. */
    fun words(note: String): List<String> =
        note.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { w -> w.length > 1 && w !in FILLER && w.any { it.isLetter() } }

    /**
     * The category for [note], or null when the past doesn't say. [history] is newest first.
     * The same note wins with its latest category; otherwise the words it shares with past notes
     * decide, each only if it's been clear about its category.
     */
    fun guess(note: String, type: TransactionType, history: List<NotedCategory>): Long? {
        val wanted = words(note)
        if (wanted.isEmpty()) return null
        val past = history.filter { it.type == type }.map { words(it.note) to it.categoryId }
        past.firstOrNull { it.first == wanted }?.let { return it.second }
        val score = LinkedHashMap<Long, Double>()
        for (w in wanted.toSet()) {
            val used = past.filter { w in it.first }.groupingBy { it.second }.eachCount()
            val top = used.maxByOrNull { it.value } ?: continue
            val share = top.value.toDouble() / used.values.sum()
            if (share >= CLEAR) score[top.key] = (score[top.key] ?: 0.0) + share
        }
        return score.maxByOrNull { it.value }?.key
    }
}
