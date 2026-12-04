// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.bill

import androidx.compose.runtime.Immutable
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.TransactionRow
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.common.Formats
import java.time.Instant
import java.time.ZoneId

@Immutable
data class BillLine(val label: String, val value: String)

/**
 * A transaction written out as a bill. It's always made from the stored record, never kept
 * separately, so it shows exactly what was saved and follows every later edit.
 */
@Immutable
data class Bill(
    val transactionId: Long,
    val type: TransactionType,
    /** The account the user picked: the card, for a card payment. */
    val accountId: Long,
    val heading: String,
    val date: String,
    val time: String,
    val lines: List<BillLine>,
    val totalLabel: String,
    val total: String,
) {
    companion object {
        fun from(row: TransactionRow, zone: ZoneId = ZoneId.systemDefault()): Bill {
            val at = Instant.ofEpochMilli(row.occurredAt).atZone(zone)
            val account = row.instrumentName ?: row.accountName
            val transfer = row.type == TransactionType.TRANSFER
            return Bill(
                transactionId = row.id,
                type = row.type,
                accountId = row.instrumentAccountId ?: row.accountId,
                heading = "${row.type.label} bill",
                date = at.format(Formats.date),
                time = at.format(Formats.time),
                lines = buildList {
                    if (!transfer) row.categoryName?.let { add(BillLine("Category", it)) }
                    add(
                        BillLine(
                            when (row.type) {
                                TransactionType.EXPENSE -> "Paid with"
                                TransactionType.INCOME -> "Received in"
                                TransactionType.REFUND -> "Refunded to"
                                TransactionType.TRANSFER -> "From"
                            },
                            account,
                        ),
                    )
                    if (transfer) row.toAccountName?.let { add(BillLine("To", it)) }
                    // "Paid with Cash, Method Cash" says the same thing twice.
                    row.channel?.takeIf { !it.label.equals(account, ignoreCase = true) }?.let { add(BillLine("Method", it.label)) }
                    row.provider?.let { add(BillLine("App", it.label)) }
                    if (row.description.isNotBlank()) add(BillLine("Note", row.description))
                },
                totalLabel = when (row.type) {
                    TransactionType.EXPENSE -> "Total"
                    TransactionType.INCOME -> "Received"
                    TransactionType.REFUND -> "Refunded"
                    TransactionType.TRANSFER -> "Moved"
                },
                total = Money.format(row.amountPaise, alwaysShowPaise = true),
            )
        }
    }
}
