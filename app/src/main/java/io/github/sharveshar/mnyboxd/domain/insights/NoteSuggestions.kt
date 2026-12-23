// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.insights

import io.github.sharveshar.mnyboxd.data.db.NotedCategory
import io.github.sharveshar.mnyboxd.domain.model.TransactionType

/** A note used before: how it was last written and filed, and how often it's been used. */
data class KnownNote(val text: String, val type: TransactionType, val categoryId: Long, val times: Int)

/** Offers notes the user typed before, so "sw" is enough for "Swiggy" and it's always spelt the same. */
object NoteSuggestions {
    const val MAX = 6

    /** Every different note, latest used first. [history] is newest first. */
    fun known(history: List<NotedCategory>): List<KnownNote> =
        history.filter { it.note.isNotBlank() }.groupBy { it.type to it.note.trim().lowercase() }
            .map { (_, uses) -> KnownNote(uses.first().note.trim(), uses.first().type, uses.first().categoryId, uses.size) }

    /**
     * What to offer for [typed]. With nothing typed: the notes used most, in the chosen category if
     * there is one. Otherwise those with a word starting that way, the ones that begin with it first.
     */
    fun suggest(typed: String, type: TransactionType, categoryId: Long?, known: List<KnownNote>): List<String> {
        val t = typed.trim()
        val mine = known.filter { it.type == type }
        val found = if (t.isEmpty()) {
            mine.filter { categoryId == null || it.categoryId == categoryId }.sortedByDescending { it.times }
        } else {
            mine.filter { !it.text.equals(t, true) && matches(it.text, t) }
                .sortedWith(compareByDescending<KnownNote> { it.text.startsWith(t, true) }.thenByDescending { it.times })
        }
        return found.take(MAX).map { it.text }
    }

    private fun matches(note: String, typed: String): Boolean =
        note.startsWith(typed, true) || note.split(' ').any { it.startsWith(typed, true) }
}
