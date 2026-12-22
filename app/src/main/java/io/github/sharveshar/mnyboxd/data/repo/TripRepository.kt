// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import androidx.room.withTransaction
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.db.TransactionRow
import io.github.sharveshar.mnyboxd.data.db.TripEntity
import io.github.sharveshar.mnyboxd.domain.currency.Currencies
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.LocalDate

data class TripInput(
    val name: String,
    val currency: String? = null,
    val start: LocalDate,
    val end: LocalDate? = null,
    val budgetPaise: Long? = null,
)

/** A trip with what it cost so far (expenses less refunds, in rupees). */
data class TripSummary(val trip: TripEntity, val spentPaise: Long, val count: Int) {
    fun isOn(date: LocalDate): Boolean = !trip.archived && date >= LocalDate.parse(trip.startDate) && (trip.endDate == null || date <= LocalDate.parse(trip.endDate))
    val days: Long? get() = trip.endDate?.let { LocalDate.parse(it).toEpochDay() - LocalDate.parse(trip.startDate).toEpochDay() + 1 }
}

/** Trips: a name, dates and a currency, and the transactions tagged with them. */
class TripRepository(private val db: MnyboxdDatabase, private val clock: () -> Long = System::currentTimeMillis) {
    private val dao = db.tripDao()

    fun observeAll(): Flow<List<TripSummary>> = combine(dao.observeAll(), dao.observeTotals()) { trips, totals ->
        val byTrip = totals.associateBy { it.tripId }
        trips.map { t -> TripSummary(t, byTrip[t.id]?.spentPaise ?: 0, byTrip[t.id]?.count ?: 0) }
    }

    fun observe(id: Long): Flow<TripEntity?> = dao.observe(id)
    fun observeTransactions(id: Long): Flow<List<TransactionRow>> = db.transactionDao().observeTrip(id)

    private fun check(input: TripInput): String? = when {
        input.name.isBlank() -> "Give the trip a name"
        input.end != null && input.end.isBefore(input.start) -> "It ends before it starts"
        input.currency != null && Currencies.find(input.currency) == null -> "Choose a currency"
        input.budgetPaise != null && !Money.isValidAmount(input.budgetPaise) -> "Enter a budget, or leave it empty"
        else -> null
    }

    suspend fun create(input: TripInput): WriteResult {
        check(input)?.let { return WriteResult.Rejected(it) }
        val now = clock()
        return WriteResult.Ok(dao.insert(TripEntity(name = input.name.trim().take(60), currency = input.currency, startDate = input.start.toString(), endDate = input.end?.toString(), budgetPaise = input.budgetPaise, createdAt = now, updatedAt = now)))
    }

    suspend fun update(id: Long, input: TripInput): WriteResult {
        check(input)?.let { return WriteResult.Rejected(it) }
        val old = dao.get(id) ?: return WriteResult.Rejected("Trip not found")
        dao.update(old.copy(name = input.name.trim().take(60), currency = input.currency, startDate = input.start.toString(), endDate = input.end?.toString(), budgetPaise = input.budgetPaise, updatedAt = clock()))
        return WriteResult.Ok(id)
    }

    suspend fun setArchived(id: Long, archived: Boolean) {
        dao.get(id)?.let { dao.update(it.copy(archived = archived, updatedAt = clock())) }
    }

    /** Deletes the trip; its transactions stay, untagged. */
    suspend fun delete(id: Long) = db.withTransaction { dao.untag(id); dao.delete(id) }

    suspend fun setTrip(transactionId: Long, tripId: Long?) = db.transactionDao().setTrip(transactionId, tripId)
}
