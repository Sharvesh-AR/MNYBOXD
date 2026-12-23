// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.insights

import io.github.sharveshar.mnyboxd.data.db.NotedCategory
import io.github.sharveshar.mnyboxd.domain.model.TransactionType.EXPENSE
import io.github.sharveshar.mnyboxd.domain.model.TransactionType.INCOME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CategoryGuessTest {
    private val food = 1L
    private val travel = 2L
    private val gifts = 3L
    private fun e(note: String, category: Long) = NotedCategory(note, category, EXPENSE)
    private fun guess(note: String, vararg newestFirst: NotedCategory) = CategoryGuess.guess(note, EXPENSE, newestFirst.toList())

    @Test fun `the same note goes where it went last time, not where it went most`() {
        assertEquals(gifts, guess("swiggy", e("Swiggy", gifts), e("Swiggy", food), e("Swiggy", food)))
        assertEquals(food, guess("  SWIGGY! ", e("swiggy", food)))
    }

    @Test fun `a word it knows is enough`() {
        assertEquals(food, guess("Swiggy with Asha", e("Dinner, Swiggy", food), e("Uber home", travel)))
        assertEquals(travel, guess("uber to office", e("Dinner", food), e("Uber home", travel)))
    }

    @Test fun `a word used everywhere says nothing`() {
        assertNull(guess("office", e("office lunch", food), e("office cab", travel)))
        assertEquals(travel, guess("office cab", e("office lunch", food), e("office taxi", travel), e("late cab", travel)))
    }

    @Test fun `nothing to go on gives no guess`() {
        assertNull(guess("Dentist", e("Swiggy", food)))
        assertNull(guess("", e("Swiggy", food)))
        assertNull(guess("paid 500 for the", e("paid 500 for the bus", travel)))
        assertNull("half a word isn't a word", guess("swig", e("Swiggy", food)))
    }

    @Test fun `expenses and income are kept apart, and other scripts work`() {
        assertNull(CategoryGuess.guess("Asha", EXPENSE, listOf(NotedCategory("Asha", 9, INCOME))))
        assertEquals(food, guess("चाय", e("चाय", food)))
        assertEquals(food, guess("தேநீர் கடை", e("தேநீர்", food)))
    }
}
