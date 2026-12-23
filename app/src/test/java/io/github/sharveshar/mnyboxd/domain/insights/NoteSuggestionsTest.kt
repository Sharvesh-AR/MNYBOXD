// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.insights

import io.github.sharveshar.mnyboxd.data.db.NotedCategory
import io.github.sharveshar.mnyboxd.domain.model.TransactionType.EXPENSE
import io.github.sharveshar.mnyboxd.domain.model.TransactionType.INCOME
import org.junit.Assert.assertEquals
import org.junit.Test

class NoteSuggestionsTest {
    private val known = NoteSuggestions.known(
        listOf("Swiggy" to 1L, "Sweets" to 1L, "swiggy" to 1L, "Bus ticket" to 2L, "Office swing" to 3L, "Bus ticket" to 2L, "Bus ticket" to 2L)
            .map { (n, c) -> NotedCategory(n, c, EXPENSE) } + NotedCategory("Salary", 9, INCOME),
    )
    private fun offer(typed: String, category: Long? = null) = NoteSuggestions.suggest(typed, EXPENSE, category, known)

    @Test fun `a few letters find the note, spelt as it was last`() {
        assertEquals(listOf("Swiggy", "Sweets", "Office swing"), offer("sw"))
        assertEquals(listOf("Bus ticket"), offer("tick"))
        assertEquals("not from the middle of a word", emptyList<String>(), offer("iggy"))
    }

    @Test fun `what's already typed isn't offered`() = assertEquals(emptyList<String>(), offer("SWIGGY"))

    @Test fun `with nothing typed, the most used come first, in the chosen category`() {
        assertEquals(listOf("Bus ticket", "Swiggy"), offer("").take(2))
        assertEquals(listOf("Swiggy", "Sweets"), offer("", category = 1))
    }

    @Test fun `income and expenses don't mix`() = assertEquals(listOf("Salary"), NoteSuggestions.suggest("", INCOME, null, known))
}
