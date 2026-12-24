// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.CsvImportRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.csv.CsvImport
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CsvImportRepositoryTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val zone = ZoneId.of("Asia/Kolkata")
    private val clock = { java.time.LocalDate.of(2026, 12, 22).atTime(10, 0).atZone(zone).toInstant().toEpochMilli() }
    private lateinit var db: MnyboxdDatabase
    private lateinit var repo: CsvImportRepository
    private var bank = 0L

    @Before fun setUp() = runTest {
        db = testDatabase()
        repo = CsvImportRepository(db, { zone }, clock)
        bank = (AccountRepository(db, clock).create(AccountInput("HDFC", "", AccountType.SAVINGS, 10_000_00, null, null, 1)) as WriteResult.Ok).id
    }

    @After fun tearDown() = db.close()

    private val csv = "Date,Description,Category,Amount\n" +
        "2026-12-01,Tea,Food & dining,-20\n" +
        "2026-12-01,Tea,Food & dining,-20\n" +
        "2026-12-02,Something odd,Not a category,-100\n" +
        "2026-12-05,Salary,Salary,50000\n" +
        "2027-03-01,From the future,,-5\n"

    @Test fun `rows are added once, even from the same file twice`() = runTest {
        val plan = CsvImport.plan(CsvImport.parse(csv), CsvImport.guess(CsvImport.parse(csv).header))
        val first = repo.import(plan.rows, bank)
        assertEquals(4, first.added)
        assertEquals("a row dated in the future is left out", 1, first.refused)
        assertEquals(4, repo.alreadyHere(plan.rows, bank))
        val again = repo.import(plan.rows, bank)
        assertEquals(0, again.added)
        assertEquals(4, again.alreadyHere)
        val balance = db.accountDao().observeWithBalances().first().single { it.account.id == bank }.balancePaise
        assertEquals(10_000_00L - 140_00L + 50_000_00L, balance)
        val cats = db.categoryDao().getAll().associateBy { it.id }
        val byDesc = db.transactionDao().getAll().associate { it.description to cats[it.categoryId]?.key }
        assertEquals("food", byDesc["Tea"])
        assertEquals("other", byDesc["Something odd"])
        assertEquals("salary", byDesc["Salary"])
    }
}
