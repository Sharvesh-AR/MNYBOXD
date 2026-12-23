// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.csv

import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class CsvImportTest {
    @Test fun `amounts as banks write them`() {
        assertEquals(123_456_50L, CsvImport.amount("₹1,23,456.50"))
        assertEquals(500_00L, CsvImport.amount("Rs. 500"))
        assertEquals(-250_00L, CsvImport.amount("-250"))
        assertEquals(-250_00L, CsvImport.amount("(250.00)"))
        assertEquals(-250_00L, CsvImport.amount("250.00 Dr"))
        assertEquals(250_00L, CsvImport.amount("250 CR"))
        assertEquals(10L, CsvImport.amount("0.1"))
        assertNull(CsvImport.amount(""))
        assertNull(CsvImport.amount("abc"))
        assertNull(CsvImport.amount("1.2.3"))
    }

    @Test fun `a bank statement with lines above the table, debit and credit columns`() {
        val text = """
            Account Statement for XXXX1234
            Period: 01/12/2026 to 22/12/2026

            Date,Narration,Chq./Ref.No.,Value Dt,Withdrawal Amt.,Deposit Amt.,Closing Balance
            01/12/2026,"UPI-SWIGGY, BANGALORE",123,01/12/2026,"1,250.00",,"48,750.00"
            05/12/2026,SALARY DEC,456,05/12/2026,,"75,000.00","1,23,750.00"
            07/12/2026,BAD ROW,789,07/12/2026,,,
        """.trimIndent()
        val table = CsvImport.parse(text)
        val m = CsvImport.guess(table.header)
        assertEquals(0, m.date)
        assertEquals(4, m.debit)
        assertEquals(5, m.credit)
        assertEquals(1, m.description)
        val plan = CsvImport.plan(table, m)
        assertEquals("dd/MM/yyyy", plan.dateFormat)
        assertEquals(2, plan.rows.size)
        assertEquals(CsvRow(2, LocalDate.of(2026, 12, 1), null, TransactionType.EXPENSE, 1_250_00, "UPI-SWIGGY, BANGALORE", null), plan.rows[0])
        assertEquals(TransactionType.INCOME, plan.rows[1].type)
        assertEquals(listOf(4), plan.unreadable)
    }

    @Test fun `MNYBOXD's own export comes back the same`() {
        val text = "\uFEFF\"Date\",\"Time\",\"Type\",\"Amount (INR)\",\"Category\",\"Account\",\"To account\",\"Card\",\"Payment method\",\"Payment app\",\"Description\"\r\n" +
            "\"2026-12-20\",\"21:15\",\"Expense\",450.00,\"Food & dining\",\"HDFC\",\"\",\"\",\"UPI\",\"GPay\",\"Dinner \"\"Truffles\"\"\"\r\n" +
            "\"2026-12-01\",\"09:00\",\"Income\",75000.00,\"Salary\",\"HDFC\",\"\",\"\",\"\",\"\",\"\"\r\n" +
            "\"2026-12-02\",\"09:00\",\"Transfer\",5000.00,\"\",\"HDFC\",\"Cash\",\"\",\"\",\"\",\"\"\r\n"
        val table = CsvImport.parse(text)
        val m = CsvImport.guess(table.header)
        val plan = CsvImport.plan(table, m)
        assertEquals(1, plan.skipped)
        assertEquals(2, plan.rows.size)
        val dinner = plan.rows[0]
        assertEquals(TransactionType.EXPENSE, dinner.type)
        assertEquals(450_00L, dinner.amountPaise)
        assertEquals(LocalTime.of(21, 15), dinner.time)
        assertEquals("Dinner \"Truffles\"", dinner.description)
        assertEquals("Food & dining", dinner.category)
        assertEquals(TransactionType.INCOME, plan.rows[1].type)
    }

    @Test fun `one signed amount column, semicolons, short dates`() {
        val table = CsvImport.parse("Date;Description;Amount\n22-12-26;Coffee;-180,00\n")
        // A comma decimal isn't read as rupees and paise: it's refused, not guessed.
        val plan = CsvImport.plan(table, CsvImport.guess(table.header))
        assertEquals("dd-MM-yy", plan.dateFormat)
        assertEquals(1, plan.rows.size + plan.unreadable.size)
    }

    @Test fun `refs are stable and tell rows apart`() {
        val r = CsvRow(2, LocalDate.of(2026, 12, 1), null, TransactionType.EXPENSE, 100_00, "Tea", null)
        assertEquals(r.ref(1, 0), r.copy(line = 9).ref(1, 0))
        assertNotEquals(r.ref(1, 0), r.ref(1, 1))
        assertNotEquals(r.ref(1, 0), r.ref(2, 0))
    }
}
