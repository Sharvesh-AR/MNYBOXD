// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import androidx.room.withTransaction
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.db.RecurringEntity
import io.github.sharveshar.mnyboxd.data.db.TransactionRow
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.PaymentProvider
import io.github.sharveshar.mnyboxd.domain.model.RecurringStatus
import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.domain.recurring.RepeatMath
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class RecurringInput(
    val type: TransactionType,
    val amountPaise: Long,
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val channel: PaymentChannel? = null,
    val provider: PaymentProvider? = null,
    val description: String = "",
    val every: RepeatEvery,
    val interval: Int = 1,
    /** The first (or next) date it's due. */
    val start: LocalDate,
    val end: LocalDate? = null,
    val autoAdd: Boolean = true,
)

/** What one run of [RecurringRepository.addDue] did. */
data class RecurringRun(val added: List<Added>, val failed: List<String>) {
    data class Added(val ruleId: Long, val name: String, val amountPaise: Long, val type: TransactionType, val count: Int)
}

/**
 * Repeating transactions. A rule is only a plan: MNYBOXD adds a real transaction for each date it
 * comes round (by itself, or when the user says yes), through [TransactionRepository.save], so
 * every check, budget and balance treats it like one the user typed. Its client_ref is
 * [RepeatMath.ref], so a date can never be added twice, however many times this runs.
 */
class RecurringRepository(
    private val db: MnyboxdDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private val dao = db.recurringDao()
    private val transactions = TransactionRepository(db, zone, clock)

    private class Refused(val reason: String) : Exception(reason)

    private suspend fun write(block: suspend () -> Long): WriteResult = try {
        WriteResult.Ok(db.withTransaction { block() })
    } catch (e: Refused) {
        WriteResult.Rejected(e.reason)
    }

    fun today(): LocalDate = Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate()

    fun observeAll(): Flow<List<RecurringEntity>> = dao.observeAll()
    fun observe(id: Long): Flow<RecurringEntity?> = dao.observe(id)
    fun observeAdded(id: Long): Flow<List<TransactionRow>> = dao.observeAdded(id)
    /** Rules that ask first and are due: Home offers them. */
    fun observeWaiting(today: LocalDate): Flow<List<RecurringEntity>> = dao.observeWaiting(today.toString())
    suspend fun get(id: Long): RecurringEntity? = dao.get(id)

    private suspend fun check(input: RecurringInput) {
        if (!Money.isValidAmount(input.amountPaise)) throw Refused("Enter an amount")
        if (input.interval !in RepeatMath.INTERVALS) throw Refused("Choose how often it repeats")
        if (input.type == TransactionType.REFUND) throw Refused("Refunds can't repeat")
        if (input.end != null && input.end.isBefore(input.start)) throw Refused("The end date is before the first date")
        val accounts = db.accountDao().getAll().associateBy { it.id }
        val from = accounts[input.accountId] ?: throw Refused("Choose an account")
        if (from.archived) throw Refused("${from.name} is archived")
        if (input.type == TransactionType.TRANSFER) {
            val to = input.toAccountId?.let { accounts[it] } ?: throw Refused("Choose where the money goes")
            if (to.id == from.id) throw Refused("Choose two different accounts")
        } else if (input.categoryId == null) {
            throw Refused("Choose a category")
        }
    }

    suspend fun create(input: RecurringInput): WriteResult = write {
        check(input)
        val now = clock()
        dao.insert(entity(input, 0, now, now))
    }

    suspend fun update(id: Long, input: RecurringInput): WriteResult = write {
        val old = dao.get(id) ?: throw Refused(NOT_FOUND)
        check(input)
        dao.update(entity(input, id, old.createdAt, clock()).copy(status = old.status))
        id
    }

    private fun entity(i: RecurringInput, id: Long, created: Long, now: Long) = RecurringEntity(
        id = id,
        type = i.type,
        amountPaise = i.amountPaise,
        accountId = i.accountId,
        toAccountId = i.toAccountId.takeIf { i.type == TransactionType.TRANSFER },
        categoryId = i.categoryId.takeIf { i.type != TransactionType.TRANSFER },
        channel = i.channel.takeIf { i.type != TransactionType.TRANSFER },
        provider = i.provider.takeIf { i.type != TransactionType.TRANSFER },
        description = i.description.trim().take(120),
        every = i.every,
        interval = i.interval,
        anchorDay = i.start.dayOfMonth,
        nextDate = i.start.toString(),
        endDate = i.end?.toString(),
        autoAdd = i.autoAdd,
        createdAt = created,
        updatedAt = now,
    )

    suspend fun setPaused(id: Long, paused: Boolean): WriteResult = write {
        val r = dao.get(id) ?: throw Refused(NOT_FOUND)
        var next = LocalDate.parse(r.nextDate)
        // Resuming doesn't add what was missed while paused: it picks up from today.
        if (!paused) while (next.isBefore(today())) next = RepeatMath.next(next, r.every, r.interval, r.anchorDay)
        dao.update(r.copy(status = if (paused) RecurringStatus.PAUSED else RecurringStatus.ACTIVE, nextDate = next.toString(), updatedAt = clock()))
        id
    }

    /** Deletes the rule. What it already added stays, as ordinary transactions. */
    suspend fun delete(id: Long): WriteResult = write { dao.delete(id); id }

    /** Skips the next date without adding it. */
    suspend fun skip(id: Long): WriteResult = write {
        val r = dao.get(id) ?: throw Refused(NOT_FOUND)
        advance(r, LocalDate.parse(r.nextDate))
        id
    }

    /** Adds the transaction for the rule's next date now (a rule that asks first: the user said yes). */
    suspend fun addNext(id: Long): WriteResult = write {
        val r = dao.get(id) ?: throw Refused(NOT_FOUND)
        val date = LocalDate.parse(r.nextDate)
        book(r, date)?.let { throw Refused(it) }
        advance(r, date)
        id
    }

    private suspend fun advance(r: RecurringEntity, after: LocalDate) {
        val next = RepeatMath.next(after, r.every, r.interval, r.anchorDay)
        val ended = r.endDate?.let { next.isAfter(LocalDate.parse(it)) } == true
        dao.update(r.copy(nextDate = next.toString(), status = if (ended) RecurringStatus.PAUSED else r.status, updatedAt = clock()))
    }

    /** Saves the transaction for [date]; null when it's saved (or already was), else why not. */
    private suspend fun book(r: RecurringEntity, date: LocalDate): String? {
        val at = if (date == today()) clock() else date.atTime(9, 0).atZone(zone()).toInstant().toEpochMilli()
        val draft = TransactionDraft(
            type = r.type,
            amountPaise = r.amountPaise,
            accountId = r.accountId,
            toAccountId = r.toAccountId,
            categoryId = r.categoryId,
            channel = r.channel,
            provider = r.provider,
            description = r.description,
            occurredAt = at,
        )
        return when (val s = transactions.save(draft, RepeatMath.ref(r.id, date))) {
            is SaveResult.Invalid -> s.errors.firstOrNull()?.message ?: "It couldn't be added"
            else -> null
        }
    }

    /**
     * Adds every transaction that rules set to add by themselves are due, up to today (missed
     * dates too, up to [RepeatMath.MAX_CATCH_UP] a rule). A rule that can't be added (its account
     * archived, say) is left as it is and reported; the rest go on.
     */
    suspend fun addDue(): RecurringRun {
        val today = today()
        val added = ArrayList<RecurringRun.Added>()
        val failed = ArrayList<String>()
        for (r in dao.due(today.toString()).filter { it.autoAdd }) {
            try {
                db.withTransaction {
                    val (dates, next) = RepeatMath.dueDates(
                        LocalDate.parse(r.nextDate), today, r.every, r.interval, r.anchorDay, r.endDate?.let(LocalDate::parse),
                    )
                    var n = 0
                    for (d in dates) {
                        book(r, d)?.let { throw Refused(it) }
                        n++
                    }
                    val after = next ?: RepeatMath.next(dates.lastOrNull() ?: LocalDate.parse(r.nextDate), r.every, r.interval, r.anchorDay)
                    dao.update(r.copy(nextDate = after.toString(), status = if (next == null) RecurringStatus.PAUSED else r.status, updatedAt = clock()))
                    if (n > 0) added += RecurringRun.Added(r.id, name(r), r.amountPaise, r.type, n)
                }
            } catch (e: Refused) {
                failed += "${name(r)}: ${e.reason}"
            }
        }
        return RecurringRun(added, failed)
    }

    companion object {
        private const val NOT_FOUND = "Not found"

        fun name(r: RecurringEntity): String = r.description.ifBlank {
            when (r.type) {
                TransactionType.INCOME -> "Repeating income"
                TransactionType.TRANSFER -> "Repeating transfer"
                else -> "Repeating expense"
            }
        }
    }
}
