// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.reminders

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.sharveshar.mnyboxd.MainActivity
import io.github.sharveshar.mnyboxd.R
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.data.repo.BudgetBook
import io.github.sharveshar.mnyboxd.domain.insights.BudgetLevel
import io.github.sharveshar.mnyboxd.domain.insights.BudgetMath
import io.github.sharveshar.mnyboxd.domain.insights.BudgetStatus
import io.github.sharveshar.mnyboxd.domain.insights.BudgetWindows
import io.github.sharveshar.mnyboxd.domain.insights.Insights
import io.github.sharveshar.mnyboxd.domain.insights.SpendRecord
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import io.github.sharveshar.mnyboxd.ui.budgets.BudgetWords
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** A budget as it stands: the day, week or month we're in began on [start]. [categoryId] null is the overall one. */
data class BudgetNow(val categoryId: Long?, val period: BudgetPeriod, val start: LocalDate, val status: BudgetStatus) {
    val level: BudgetLevel get() = status.level
}

/** The highest [level] a budget had been seen at in the stretch from [start], so it's announced only once. */
data class BudgetSeen(val categoryId: Long?, val period: BudgetPeriod, val start: LocalDate, val limitPaise: Long, val level: BudgetLevel) {
    companion object {
        fun encode(all: List<BudgetSeen>): String =
            all.joinToString("\n") { "${it.categoryId ?: ""}|${it.period.name}|${it.start}|${it.limitPaise}|${it.level.name}" }

        /** Lines that can't be read are left out. */
        fun parse(text: String?): List<BudgetSeen> = text.orEmpty().lines().mapNotNull { line ->
            val p = line.split('|')
            if (p.size != 5) return@mapNotNull null
            runCatching {
                BudgetSeen(p[0].takeIf { it.isNotEmpty() }?.toLong(), BudgetPeriod.valueOf(p[1]), LocalDate.parse(p[2]), p[3].toLong(), BudgetLevel.valueOf(p[4]))
            }.getOrNull()
        }
    }
}

/** What to announce, and what to remember afterwards. */
data class BudgetPlan(val send: List<BudgetNow>, val seen: List<BudgetSeen>)

/**
 * Budget alerts (since 2.19): one notification when spending takes a budget to 80%, and one when
 * it's used up, for the overall and category budgets of today, this week or this month. Everything
 * stays on the phone.
 *
 * Checked whenever spending, budgets or the day change. The level reached is saved before anything
 * is posted, so no level is announced twice in the same day, week or month, even if a refund takes
 * the budget back under it for a while. A budget that's new or was given another limit starts from
 * where it stands: only spending is news, not setting it up. An alert goes when it no longer applies.
 */
object BudgetAlerts {
    const val CHANNEL_ID = "budget_alerts"
    const val TAG = "budget"
    private const val REQUEST_OPEN = 7_502
    private val lock = Mutex()

    /** Every budget over the day, week or month that [today] is in. [records] must cover them (see [BudgetWindows.around]). */
    fun current(book: BudgetBook, records: List<SpendRecord>, today: LocalDate, zone: ZoneId, start: MonthStart): List<BudgetNow> =
        book.forMonth(start.monthOf(today)).map { b ->
            val window = BudgetWindows.of(b.period, today, start)
            val range = window.range(zone)
            val inWindow = records.filter { it.occurredAt in range && (b.categoryId == null || it.categoryId == b.categoryId) }
            BudgetNow(b.categoryId, b.period, window.start, BudgetMath.status(b.amountPaise, Insights.netSpend(inWindow)))
        }

    fun plan(now: List<BudgetNow>, seen: List<BudgetSeen>): BudgetPlan {
        val before = seen.associateBy { it.categoryId }
        val send = mutableListOf<BudgetNow>()
        val after = now.map { b ->
            val s = before[b.categoryId]
            val from = when {
                // New, or a different kind of budget now.
                s == null || s.period != b.period -> b.level
                // A new day, week or month starts with nothing spent.
                b.start.isAfter(s.start) -> BudgetLevel.OK
                // The phone's date went back, or the limit was changed.
                b.start.isBefore(s.start) || s.limitPaise != b.status.limitPaise -> b.level
                else -> s.level
            }
            if (b.level > from) send += b
            BudgetSeen(b.categoryId, b.period, b.start, b.status.limitPaise, maxOf(from, b.level))
        }
        return BudgetPlan(send, after)
    }

    /** Announces what's new, remembers it, and takes away alerts that no longer apply. Safe to call any time. */
    suspend fun sync(
        context: Context,
        repos: Repositories,
        prefs: PreferencesRepository,
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault()),
    ) = lock.withLock {
        val app = context.applicationContext
        val settings = prefs.preferences.first()
        val today = now.toLocalDate()
        val start = settings.monthStart
        val records = repos.transactions.spendRecords(BudgetWindows.around(start.monthOf(today), start).range(now.zone))
        val budgets = current(repos.budgets.book(), records, today, now.zone, start)
        val plan = plan(budgets, BudgetSeen.parse(settings.budgetSeen))
        // Saved first, and also while alerts are off: switching them on later doesn't bring up old news.
        val seen = BudgetSeen.encode(plan.seen)
        if (seen != settings.budgetSeen.orEmpty()) prefs.setBudgetSeen(seen, start)
        val on = settings.budgetAlerts
        clear(app, if (on) budgets.filter { it.level != BudgetLevel.OK }.map(::idOf).toSet() else emptySet())
        if (on && plan.send.isNotEmpty() && ExpenseCheckIn.canNotify(app)) {
            val names = repos.categories.observeAll().first().associate { it.id to it.name }
            plan.send.forEach { post(app, it, it.categoryId?.let { id -> names[id] ?: "Category" }) }
        }
    }

    /** One notification per budget: "used up" takes the place of "80% used". */
    private fun idOf(b: BudgetNow): Int = (b.categoryId ?: 0L).toInt()

    private fun clear(context: Context, keep: Set<Int>) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.activeNotifications.filter { it.tag == TAG && it.id !in keep }.forEach { manager.cancel(TAG, it.id) } }
    }

    @SuppressLint("MissingPermission") // canNotify() is checked just before.
    private fun post(context: Context, b: BudgetNow, categoryName: String?) {
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context, REQUEST_OPEN,
            Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_BUDGETS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Not "alert once": the second one replaces the first, and is news of its own.
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_w_logo)
            .setContentTitle(BudgetWords.reached(categoryName, b.period, b.level, b.status.percentUsed))
            .setContentText(BudgetWords.left(b.period, b.status.remainingPaise))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(TAG, idOf(b), notification) }
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Budget alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "When a budget reaches 80%, and when it's used up."
            },
        )
    }
}
