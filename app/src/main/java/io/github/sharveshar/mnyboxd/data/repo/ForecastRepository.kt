// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import io.github.sharveshar.mnyboxd.data.db.AccountEntity
import io.github.sharveshar.mnyboxd.data.db.AccountWithBalance
import io.github.sharveshar.mnyboxd.data.db.RecurringEntity
import io.github.sharveshar.mnyboxd.data.db.SubscriptionEntity
import io.github.sharveshar.mnyboxd.domain.cards.CardMath
import io.github.sharveshar.mnyboxd.domain.insights.Forecast
import io.github.sharveshar.mnyboxd.domain.insights.ForecastMath
import io.github.sharveshar.mnyboxd.domain.insights.Insights
import io.github.sharveshar.mnyboxd.domain.insights.PlannedMove
import io.github.sharveshar.mnyboxd.domain.insights.TimeRange
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.RecurringStatus
import io.github.sharveshar.mnyboxd.domain.model.SubscriptionStatus
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.domain.recurring.RepeatMath
import io.github.sharveshar.mnyboxd.domain.subscriptions.SubscriptionMath
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The 30-day forecast, from balances, repeating transactions, subscriptions and card bills. Read only. */
class ForecastRepository(
    private val accounts: AccountRepository,
    private val transactions: TransactionRepository,
    private val recurring: RecurringRepository,
    private val subscriptions: SubscriptionRepository,
    private val cards: CardRepository,
    private val loans: LoanRepository,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    /** [repeating] is whether repeating transactions are switched on; [everyday] counts usual daily spending too. */
    fun observe(today: LocalDate, repeating: Boolean, everyday: Boolean): Flow<Forecast> {
        val from = today.minusDays(HISTORY_DAYS.toLong())
        return combine(
            accounts.observeWithBalances(),
            recurring.observeAll(),
            subscriptions.observeAll(),
            cards.observe(flowOf(today)),
            transactions.observeSpendRecords(TimeRange.days(from, HISTORY_DAYS, zone())),
        ) { balances, rules, subs, cardStates, records ->
            val money = spendable(balances, loans.ledgerAccountId())
            val first = records.minOfOrNull { it.occurredAt }?.let { Instant.ofEpochMilli(it).atZone(zone()).toLocalDate() }
            val recorded = first?.let { (today.toEpochDay() - it.toEpochDay()).toInt() } ?: 0
            val usual = if (everyday) ForecastMath.everyday(Insights.dailyNetSpend(records, from, HISTORY_DAYS, zone()), recorded) else null
            ForecastMath.build(
                today,
                money.sumOf { it.balancePaise },
                moves(today, money.map { it.account.id }.toSet(), balances.map { it.account }, if (repeating) rules else emptyList(), subs.map { it.subscription }, cardStates),
                usual ?: 0,
            )
        }
    }

    companion object {
        private const val HISTORY_DAYS = 30

        /** Bank accounts, cash and wallets in use: not cards, and not the account that tracks loans. */
        fun spendable(balances: List<AccountWithBalance>, loanLedger: Long?): List<AccountWithBalance> =
            balances.filter { it.account.type.holdsBalance && !it.account.type.isLiability && !it.account.archived && it.account.id != loanLedger }

        /**
         * What's expected to move money into or out of the [spendable] accounts in the next
         * [ForecastMath.DAYS] days. Anything charged to a credit card moves none until its bill.
         */
        fun moves(
            today: LocalDate,
            spendable: Set<Long>,
            accounts: List<AccountEntity>,
            rules: List<RecurringEntity>,
            subscriptions: List<SubscriptionEntity>,
            cards: List<CardState>,
        ): List<PlannedMove> {
            val last = today.plusDays(ForecastMath.DAYS.toLong())
            val byId = accounts.associateBy { it.id }
            // A debit card pays from its bank account.
            fun pays(id: Long?) = id?.let { i -> byId[i]?.let { if (it.type == AccountType.DEBIT_CARD) it.linkedAccountId else i } }
            val out = ArrayList<PlannedMove>()

            val billed = HashSet<Long>()
            cards.filter { !it.account.archived }.forEach { c ->
                val bill = c.bill ?: return@forEach
                fun add(date: LocalDate, paise: Long) {
                    if (paise > 0 && !date.isAfter(last)) out += PlannedMove(maxOf(date, today), "${c.name} bill", -paise, PlannedMove.Kind.CARD_BILL)
                }
                billed += c.id
                add(bill.due, bill.leftPaise)
                // The next bill, as far as it has built up. A bill marked paid elsewhere is still in what's owed.
                val old = if (bill.markedPaid) (bill.amountPaise - bill.paidPaise).coerceAtLeast(0) else bill.leftPaise
                c.account.dueDay?.let { day -> add(CardMath.dueDate(c.cycle.nextStatement, day), c.outstandingPaise - old) }
            }

            rules.filter { it.status == RecurringStatus.ACTIVE }.forEach { r ->
                val from = if (pays(r.accountId) in spendable) 1 else 0
                val to = if (r.toAccountId in spendable) 1 else 0
                val sign = when (r.type) {
                    TransactionType.INCOME, TransactionType.REFUND -> from
                    TransactionType.EXPENSE -> -from
                    // Paying a card whose bill is already counted would take the money twice.
                    TransactionType.TRANSFER -> if (r.toAccountId in billed) 0 else to - from
                }
                if (sign == 0) return@forEach
                val end = r.endDate?.let(LocalDate::parse)?.let { minOf(it, last) } ?: last
                ForecastMath.dates(LocalDate.parse(r.nextDate), today, last) { RepeatMath.next(it, r.every, r.interval, r.anchorDay) }
                    .filter { !it.isAfter(end) || it == today && !LocalDate.parse(r.nextDate).isAfter(end) }
                    .forEach { out += PlannedMove(it, RecurringRepository.name(r), sign * r.amountPaise, PlannedMove.Kind.REPEATING) }
            }

            subscriptions.filter { it.status == SubscriptionStatus.ACTIVE }.forEach { s ->
                // Without an account it's taken as paid from the bank.
                if (byId[s.accountId]?.type == AccountType.CREDIT_CARD) return@forEach
                ForecastMath.dates(LocalDate.parse(s.nextDue), today, last) { SubscriptionMath.next(it, s.frequency, s.billingDay) }
                    .forEach { out += PlannedMove(it, s.name, -s.amountPaise, PlannedMove.Kind.SUBSCRIPTION) }
            }
            return out
        }
    }
}
