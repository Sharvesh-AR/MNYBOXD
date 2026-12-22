// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import androidx.room.withTransaction
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.domain.csv.CsvRow
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import java.time.LocalTime
import java.time.ZoneId

data class CsvImportResult(val added: Int, val alreadyHere: Int, val refused: Int)

/**
 * Adds rows read from a CSV file to one account. Each row gets a ref made from what it is (see
 * [CsvRow.ref]), so a file imported twice, or two statements that overlap, add each row once.
 * Categories are matched by name; anything else goes to Other / Other income. A row the ledger
 * refuses (dated in the future, say) is left out and counted; the rest go in as one transaction.
 */
class CsvImportRepository(private val db: MnyboxdDatabase, private val zone: () -> ZoneId = { ZoneId.systemDefault() }, private val clock: () -> Long = System::currentTimeMillis) {
    private val transactions = TransactionRepository(db, zone, clock)

    /** Rows of [rows] already in [accountId] (from an earlier import). */
    suspend fun alreadyHere(rows: List<CsvRow>, accountId: Long): Int {
        val refs = refs(rows, accountId)
        return refs.chunked(500).sumOf { db.transactionDao().existingRefs(it).size }
    }

    suspend fun import(rows: List<CsvRow>, accountId: Long): CsvImportResult {
        val cats = db.categoryDao().getAll().filter { !it.archived }
        fun category(row: CsvRow): Long? {
            val kind = if (row.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
            val sameKind = cats.filter { it.kind == kind }
            return row.category?.let { n -> sameKind.firstOrNull { it.name.equals(n.trim(), ignoreCase = true) }?.id }
                ?: sameKind.firstOrNull { it.key == (if (kind == CategoryKind.INCOME) "other_income" else "other") }?.id
                ?: sameKind.lastOrNull()?.id
        }
        val refs = refs(rows, accountId)
        val existing = refs.chunked(500).flatMap { db.transactionDao().existingRefs(it) }.toSet()
        var added = 0
        var refused = 0
        db.withTransaction {
            rows.forEachIndexed { i, row ->
                val ref = refs[i]
                if (ref in existing) return@forEachIndexed
                val at = row.date.atTime(row.time ?: LocalTime.NOON).atZone(zone()).toInstant().toEpochMilli()
                val draft = TransactionDraft(row.type, row.amountPaise, accountId, categoryId = category(row), description = row.description, occurredAt = at)
                when (transactions.save(draft, ref)) {
                    is SaveResult.Saved -> added++
                    is SaveResult.Duplicate -> Unit
                    is SaveResult.Invalid -> refused++
                }
            }
        }
        return CsvImportResult(added, existing.size, refused)
    }

    /** Identical rows in one file (two ₹20 teas on a day) are told apart by how many came before. */
    private fun refs(rows: List<CsvRow>, accountId: Long): List<String> {
        val seen = HashMap<String, Int>()
        return rows.map { r ->
            val key = "${r.date}|${r.time}|${r.type}|${r.amountPaise}|${r.description.trim().lowercase()}"
            val n = seen.merge(key, 1, Int::plus)!! - 1
            r.ref(accountId, n)
        }
    }
}
