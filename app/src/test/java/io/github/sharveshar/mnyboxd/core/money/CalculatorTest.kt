// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.core.money

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Quick Add calculator: exact sums, typed one key at a time. */
class CalculatorTest {
    private fun type(keys: String): AmountInput = keys.fold(AmountInput()) { a, k ->
        when (k) {
            in '0'..'9' -> a.appendDigit(k)
            '.' -> a.appendDecimal()
            '<' -> a.backspace()
            '=' -> a.equals()
            else -> a.appendOperator(k)
        }
    }

    @Test fun `times and divide come before plus and minus`() {
        assertEquals(210_00L, Calculator.evaluate("120+45*2"))
        assertEquals(117_50L, Calculator.evaluate("120-10/4"))
        assertEquals(50_00L, Calculator.evaluate("100/4*2"))
        assertEquals(15_00L, Calculator.evaluate("10+5-0"))
    }

    @Test fun `exact to the paisa, rounded half up`() {
        assertEquals(33_33L, Calculator.evaluate("100/3"))
        assertEquals(66_67L, Calculator.evaluate("200/3"))
        assertEquals(30L, Calculator.evaluate("0.1+0.2"), )
        assertEquals(1_00L, Calculator.evaluate("100/3*3/100"))
    }

    @Test fun `nothing invalid gets through`() {
        assertNull("divide by zero", Calculator.evaluate("10/0"))
        assertNull("zero", Calculator.evaluate("10-10"))
        assertNull("negative", Calculator.evaluate("10-20"))
        assertNull("too big", Calculator.evaluate("999999999*999"))
        assertNull(Calculator.evaluate("+5"))
        assertEquals("a trailing operator is ignored", 12_00L, Calculator.evaluate("12+"))
    }

    @Test fun `typing a sum`() {
        val a = type("120+45*2")
        assertTrue(a.isSum)
        assertEquals(210_00L, a.paise)
        assertEquals("210", a.display())
        assertEquals("120 + 45 × 2", a.sumDisplay())
        assertEquals("1,200 − 5.5", type("1200-5.5").sumDisplay())
    }

    @Test fun `operators replace each other and need a number first`() {
        assertEquals("", type("+").text)
        assertEquals("5*", type("5+*").text)
        assertEquals("5+", type("5.+").text)
        assertEquals("5+0.", type("5+.").text)
        assertEquals("5+7", type("5+07").text)
    }

    @Test fun `each number keeps its own limits`() {
        assertEquals("1.25+3.5", type("1.256+3.5").text)
        assertEquals("999999999+1", type("9999999999+1").text)
        assertEquals("2.5+3.75", type("2.5+3.75.").text)
    }

    @Test fun `equals keeps the result and the keys carry on from it`() {
        assertEquals("33.33", type("100/3=").text)
        assertEquals("210", type("120+45*2=").text)
        assertEquals("210+10", type("120+45*2=+10").text)
        assertEquals("nothing to work out", "10-", type("10-10=").text.dropLast(2))
        assertFalse(type("10-10").isValid)
    }

    @Test fun `a plain amount works as before`() {
        val a = type("1234.5")
        assertFalse(a.isSum)
        assertEquals(1234_50L, a.paise)
        assertEquals("1,234.5", a.display())
        assertEquals("", a.sumDisplay())
        assertEquals("12+", type("12+3<").text)
    }
}
