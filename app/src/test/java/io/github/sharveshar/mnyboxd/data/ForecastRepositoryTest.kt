// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import io.github.sharveshar.mnyboxd.data.db.AccountEntity
import io.github.sharveshar.mnyboxd.data.db.AccountWithBalance
import io.github.sharveshar.mnyboxd.data.db.RecurringEntity
import io.github.sharveshar.mnyboxd.data.db.SubscriptionEntity
import io.github.sharveshar.mnyboxd.data.repo.CardRepository
import io.github.sharveshar.mnyboxd.data.repo.CardState
import io.github.sharveshar.mnyboxd.data.repo.ForecastRepository
import io.github.sharveshar.mnyboxd.domain.cards.CardMath
import io.github.sharveshar.mnyboxd.domain.cards.CardMovement
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.model.RecurringStatus
import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Which recorded plans move money in the forecast, when, and that nothing counts twice. */
class ForecastRepositoryTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 23)
    private val bank = AccountEntity(id = 1, name = "SBI", type = AccountType.SAVINGS, createdAt = 0)
    private val debit = AccountEntity(id = 2, name = "SBI Debit", type = AccountType.DEBIT_CARD, linkedAccountId = 1, createdAt = 0)
    private val card = AccountEntity(id = 3, name = "Coral", type = AccountType.CREDIT_CARD, statementDay = 15, dueDay = 5, createdAt = 0)
    private val cash = AccountEntity(id = 4, name = "Cash", type = AccountType.CASH, createdAt = 0)
    private val loans = AccountEntity(id = 5, name = "Lent & borrowed", type = AccountType.WALLET, createdAt = 0)
    private val all = listOf(bank, debit, card, cash, loans)

    private fun rule(type: TransactionType, paise: Long, next: LocalDate, account: Long = 1, to: Long? = null, every: RepeatEvery = RepeatEvery.MONTHLY, end: LocalDate? = null, status: RecurringStatus = RecurringStatus.ACTIVE) =
        RecurringEntity(id = 1, type = type, amountPaise = paise, accountId = account, toAccountId = to, description = "Rule", every = every, anchorDay = next.dayOfMonth, nextDate = next.toString(), endDate = end?.toString(), status = status, createdAt = 0, updatedAt = 0)

    private fun sub(paise: Long, next: LocalDate, account: Long? = null, f: BillingFrequency = BillingFrequency.MONTHLY) =
        SubscriptionEntity(id = 1, name = "Netflix", amountPaise = paise, frequency = f, nextDue = next.toString(), billingDay = next.dayOfMonth, accountId = account, createdAt = 0, updatedAt = 0)

    private fun state(a: AccountEntity, vararg moves: Pair<LocalDate, Long>): CardState {
        val m = moves.map { (d, delta) -> CardMovement(d.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), delta, delta < 0, null) }
        return CardState(a, m.sumOf { it.delta }, CardMath.bill(CardRepository.setupOf(a), 0, m, today, zone), CardMath.cycle(a.statementDay, m, today, zone))
    }

    private fun moves(rules: List<RecurringEntity> = emptyList(), subs: List<SubscriptionEntity> = emptyList(), cards: List<CardState> = emptyList()) =
        ForecastRepository.moves(today, setOf(1, 4), all, rules, subs, cards).map { it.date to it.paise }

    @Test fun `spendable money leaves out cards, archived accounts and the loans account`() {
        val rows = (all + bank.copy(id = 9, archived = true)).map { AccountWithBalance(it, 100) }
        assertEquals(listOf(1L, 4L), ForecastRepository.spendable(rows, loanLedger = 5).map { it.account.id })
    }

    @Test fun `salary comes in, rent goes out, and moves between own accounts change nothing`() {
        assertEquals(listOf(today.plusDays(8) to 5_000L), moves(listOf(rule(TransactionType.INCOME, 5_000, today.plusDays(8)))))
        assertEquals(listOf(today.plusDays(8) to -700L), moves(listOf(rule(TransactionType.EXPENSE, 700, today.plusDays(8), account = 2))))
        assertEquals(emptyList<Any>(), moves(listOf(rule(TransactionType.TRANSFER, 900, today.plusDays(3), to = 4))))
        assertEquals(emptyList<Any>(), moves(listOf(rule(TransactionType.EXPENSE, 700, today.plusDays(8), status = RecurringStatus.PAUSED))))
    }

    @Test fun `a rule stops at its end date`() {
        val r = rule(TransactionType.EXPENSE, 100, today.plusDays(1), every = RepeatEvery.WEEKLY, end = today.plusDays(9))
        assertEquals(listOf(today.plusDays(1), today.plusDays(8)), moves(listOf(r)).map { it.first })
    }

    @Test fun `subscriptions repeat, an overdue one is due today, and card ones wait for the bill`() {
        assertEquals(listOf(today, today.plusDays(28)), moves(subs = listOf(sub(649, LocalDate.of(2026, 12, 20)))).map { it.first })
        assertEquals(5, moves(subs = listOf(sub(50, today.plusDays(1), f = BillingFrequency.WEEKLY))).size)
        assertEquals(emptyList<Any>(), moves(subs = listOf(sub(649, today.plusDays(2), account = 3))))
    }

    @Test fun `a card bill is paid once, on its due date, without this cycle's spending`() {
        val c = state(card, LocalDate.of(2026, 12, 10) to -4_000L, LocalDate.of(2026, 12, 20) to -900L)
        // Statement 15 Dec, due 5 Jan. The next one (15 Jan) isn't due until February.
        val bill = LocalDate.of(2027, 1, 5) to -4_000L
        assertEquals(listOf(bill), moves(cards = listOf(c)))
        // A repeating transfer that pays the card is that same bill.
        assertEquals(listOf(bill), moves(listOf(rule(TransactionType.TRANSFER, 4_000, LocalDate.of(2027, 1, 4), to = 3)), cards = listOf(c)))
    }

    @Test fun `the next bill is counted as it has built up, and a bill marked paid isn't owed again`() {
        val soon = card.copy(statementDay = 28, dueDay = 10)
        val spent = arrayOf(LocalDate.of(2026, 11, 20) to -4_000L, LocalDate.of(2026, 12, 20) to -900L)
        // Statement 28 Nov, due 10 Dec (overdue: today); next statement 28 Dec, due 10 Jan.
        assertEquals(listOf(today to -4_000L, LocalDate.of(2027, 1, 10) to -900L), moves(cards = listOf(state(soon, *spent))))
        val paid = soon.copy(billFor = "2026-11-28", billPaid = true)
        assertEquals(listOf(LocalDate.of(2027, 1, 10) to -900L), moves(cards = listOf(state(paid, *spent))))
    }
}
