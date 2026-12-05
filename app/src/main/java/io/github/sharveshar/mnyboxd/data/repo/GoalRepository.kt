// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import androidx.room.withTransaction
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.GoalContributionEntity
import io.github.sharveshar.mnyboxd.data.db.GoalWithSaved
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.db.SavingsGoalEntity
import io.github.sharveshar.mnyboxd.domain.goals.GoalRules
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionRules
import io.github.sharveshar.mnyboxd.domain.model.ContributionKind
import io.github.sharveshar.mnyboxd.domain.model.GoalStatus
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

data class GoalInput(
    val name: String,
    val targetPaise: Long,
    val description: String = "",
    val iconKey: String = "savings",
    val targetDate: LocalDate? = null,
)

/**
 * Savings goals and the money put into them. Goals are set aside on paper: nothing here creates,
 * edits or deletes a transaction or changes an account balance, so net worth is never counted
 * twice. Every write runs in one database transaction and is checked first; the database's
 * triggers check amounts again.
 */
class GoalRepository(private val db: MnyboxdDatabase, private val clock: () -> Long = System::currentTimeMillis) {
    private val dao = db.goalDao()

    fun observeAll(): Flow<List<GoalWithSaved>> = dao.observeAll()

    fun observe(id: Long): Flow<GoalWithSaved?> = dao.observe(id)

    fun observeContributions(goalId: Long): Flow<List<GoalContributionEntity>> = dao.observeContributions(goalId)

    /** Creates a goal. [startingPaise] (what's already saved) is recorded as its first contribution. */
    suspend fun create(input: GoalInput, startingPaise: Long = 0): WriteResult = db.withTransaction {
        GoalRules.problem(input.name, input.targetPaise, input.description, input.targetDate)?.let { return@withTransaction WriteResult.Rejected(it) }
        if (startingPaise < 0 || startingPaise > Money.MAX_PAISE) return@withTransaction WriteResult.Rejected("Enter a valid amount saved so far")
        val now = clock()
        val id = dao.insert(
            SavingsGoalEntity(
                name = GoalRules.clean(input.name),
                targetPaise = input.targetPaise,
                description = GoalRules.clean(input.description),
                iconKey = input.iconKey.take(30).ifBlank { "savings" },
                targetDate = input.targetDate?.toString(),
                sortOrder = dao.maxSortOrder() + 1,
                createdAt = now,
                updatedAt = now,
            ),
        )
        if (startingPaise > 0) {
            dao.insertContribution(GoalContributionEntity(goalId = id, kind = ContributionKind.DEPOSIT, amountPaise = startingPaise, note = STARTING_NOTE, occurredAt = now, createdAt = now))
        }
        WriteResult.Ok(id)
    }

    /** Changes a goal's details. What's saved comes from its contributions and isn't touched. */
    suspend fun update(id: Long, input: GoalInput): WriteResult = db.withTransaction {
        val existing = dao.getById(id) ?: return@withTransaction WriteResult.Rejected(NOT_FOUND)
        GoalRules.problem(input.name, input.targetPaise, input.description, input.targetDate)?.let { return@withTransaction WriteResult.Rejected(it) }
        dao.update(
            existing.copy(
                name = GoalRules.clean(input.name),
                targetPaise = input.targetPaise,
                description = GoalRules.clean(input.description),
                iconKey = input.iconKey.take(30).ifBlank { "savings" },
                targetDate = input.targetDate?.toString(),
                updatedAt = clock(),
            ),
        )
        WriteResult.Ok(id)
    }

    /** Active, paused or completed. Only active goals take new money. */
    suspend fun setStatus(id: Long, status: GoalStatus): WriteResult = db.withTransaction {
        val existing = dao.getById(id) ?: return@withTransaction WriteResult.Rejected(NOT_FOUND)
        dao.update(existing.copy(status = status, updatedAt = clock()))
        WriteResult.Ok(id)
    }

    /** Archived goals keep their history but leave the list and take no money in or out. */
    suspend fun setArchived(id: Long, archived: Boolean): WriteResult = db.withTransaction {
        val existing = dao.getById(id) ?: return@withTransaction WriteResult.Rejected(NOT_FOUND)
        dao.update(existing.copy(archived = archived, updatedAt = clock()))
        WriteResult.Ok(id)
    }

    /** Deletes the goal and its contribution history. Transactions and balances are unaffected. */
    suspend fun delete(id: Long): WriteResult = db.withTransaction {
        if (dao.deleteById(id) == 0) WriteResult.Rejected(NOT_FOUND) else WriteResult.Ok(id)
    }

    /** Adds money to a goal ([ContributionKind.DEPOSIT]) or takes some back out ([ContributionKind.WITHDRAWAL]). */
    suspend fun addContribution(goalId: Long, kind: ContributionKind, amountPaise: Long, note: String = "", occurredAt: Long = clock()): WriteResult = db.withTransaction {
        val goal = dao.getById(goalId) ?: return@withTransaction WriteResult.Rejected(NOT_FOUND)
        if (!Money.isValidAmount(amountPaise)) return@withTransaction WriteResult.Rejected("Enter an amount")
        val cleanNote = GoalRules.clean(note)
        if (cleanNote.length > GoalRules.MAX_NOTE) return@withTransaction WriteResult.Rejected("Note must be ${GoalRules.MAX_NOTE} characters or fewer")
        if (occurredAt < TransactionRules.MIN_OCCURRED_AT || occurredAt > clock() + TransactionRules.FUTURE_SLACK_MS) {
            return@withTransaction WriteResult.Rejected("Choose a date that isn't in the future")
        }
        if (goal.archived) return@withTransaction WriteResult.Rejected("Restore this goal from the archive first")
        val saved = dao.savedPaise(goalId)
        when (kind) {
            ContributionKind.DEPOSIT -> {
                if (goal.status == GoalStatus.PAUSED) return@withTransaction WriteResult.Rejected("Resume this goal to add money")
                if (goal.status == GoalStatus.COMPLETED) return@withTransaction WriteResult.Rejected("Reopen this goal to add money")
                if (saved + amountPaise > Money.MAX_PAISE) return@withTransaction WriteResult.Rejected("That's more than a goal can hold")
            }
            ContributionKind.WITHDRAWAL -> {
                if (saved <= 0) return@withTransaction WriteResult.Rejected("Nothing is saved in this goal yet")
                if (amountPaise > saved) return@withTransaction WriteResult.Rejected("Only ${Money.format(saved)} is saved in this goal")
            }
        }
        val id = dao.insertContribution(
            GoalContributionEntity(goalId = goalId, kind = kind, amountPaise = amountPaise, note = cleanNote, occurredAt = occurredAt, createdAt = clock()),
        )
        dao.update(goal.copy(updatedAt = clock()))
        WriteResult.Ok(id)
    }

    /** Removes one entry from a goal's history, unless that would leave less than nothing saved. */
    suspend fun deleteContribution(id: Long): WriteResult = db.withTransaction {
        val c = dao.getContribution(id) ?: return@withTransaction WriteResult.Rejected("Entry not found")
        val goal = dao.getById(c.goalId) ?: return@withTransaction WriteResult.Rejected(NOT_FOUND)
        if (goal.archived) return@withTransaction WriteResult.Rejected("Restore this goal from the archive first")
        val after = dao.savedPaise(c.goalId) - if (c.kind == ContributionKind.DEPOSIT) c.amountPaise else -c.amountPaise
        if (after < 0) return@withTransaction WriteResult.Rejected("Money was withdrawn after this was added. Delete the withdrawal first.")
        dao.deleteContribution(id)
        dao.update(goal.copy(updatedAt = clock()))
        WriteResult.Ok(id)
    }

    companion object {
        const val STARTING_NOTE = "Starting amount"
        private const val NOT_FOUND = "Goal not found"
    }
}
