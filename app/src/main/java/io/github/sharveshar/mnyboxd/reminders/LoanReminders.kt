// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.reminders

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.sharveshar.mnyboxd.MainActivity
import io.github.sharveshar.mnyboxd.R
import io.github.sharveshar.mnyboxd.StableNames
import io.github.sharveshar.mnyboxd.appContainer
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.DatabaseState
import io.github.sharveshar.mnyboxd.data.db.LoanRow
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.data.repo.LoanRepository
import io.github.sharveshar.mnyboxd.domain.loans.LoanBalance
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.domain.subscriptions.ReminderTiming
import io.github.sharveshar.mnyboxd.ui.common.Formats
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** The latest reminder sent for a loan: the one [daysBefore] days ahead of [due]. */
data class LoanReminded(val loanId: Long, val due: LocalDate, val daysBefore: Int) {
    companion object {
        fun encode(all: List<LoanReminded>): String = all.joinToString("\n") { "${it.loanId}|${it.due}|${it.daysBefore}" }

        /** Lines that can't be read are left out. */
        fun parse(text: String?): List<LoanReminded> = text.orEmpty().lines().mapNotNull { line ->
            val p = line.split('|')
            if (p.size != 3) return@mapNotNull null
            runCatching { LoanReminded(p[0].toLong(), LocalDate.parse(p[1]), p[2].toInt()) }.getOrNull()
        }
    }
}

/**
 * Reminders for money lent and borrowed (since 2.19): at 9 AM the day before a loan is due, and at
 * 9 AM on the day, for every loan with a due date that isn't settled. Everything stays on the phone.
 *
 * Works like [SubscriptionReminders]: a single inexact alarm waits for the earliest reminder still
 * to come and is set again whenever loans change, after a restart, an app update, or a change of
 * time or time zone. A reminder is saved as sent before it's posted, so it never comes twice. A new
 * due date starts over, and a reminder on screen goes once its loan is settled, deleted or moved.
 */
object LoanReminders {
    const val CHANNEL_ID = "loan_reminders"
    const val TAG = "loan"
    private const val REQUEST_ALARM = 7_501
    const val ACTION_ALARM = "${StableNames.PACKAGE_ID}.action.LOAN_REMINDER"

    /** The day before, then the day itself. */
    private val DAYS_BEFORE = listOf(1, 0)
    private val lock = Mutex()

    private fun balance(row: LoanRow) = LoanBalance(row.loan.amountPaise, row.repaidPaise)

    /** The due date, for a loan that has one and isn't settled. */
    private fun due(row: LoanRow): LocalDate? =
        row.loan.dueDate?.takeIf { !balance(row).settled }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    private fun isSent(sent: List<LoanReminded>, loanId: Long, due: LocalDate, daysBefore: Int) =
        sent.any { it.loanId == loanId && it.due == due && it.daysBefore <= daysBefore }

    /**
     * Reminders to post now, one for each loan at most: the latest whose time has come, if it
     * hasn't been sent. None once the due date has passed, and none for a time that was already
     * over when the loan was written down or changed: whoever did that knows.
     */
    fun dueNow(loans: List<LoanRow>, sent: List<LoanReminded>, now: ZonedDateTime): List<LoanReminded> = loans.mapNotNull { row ->
        val due = due(row)?.takeIf { !it.isBefore(now.toLocalDate()) } ?: return@mapNotNull null
        val days = DAYS_BEFORE.lastOrNull { !ReminderTiming.at(due, it, now.zone).isAfter(now) } ?: return@mapNotNull null
        if (ReminderTiming.at(due, days, now.zone).toInstant().toEpochMilli() < row.loan.updatedAt) return@mapNotNull null
        if (isSent(sent, row.loan.id, due, days)) null else LoanReminded(row.loan.id, due, days)
    }

    /** The earliest reminder still ahead, or null when there's nothing to wait for. */
    fun nextAlarm(loans: List<LoanRow>, sent: List<LoanReminded>, now: ZonedDateTime): ZonedDateTime? = loans.flatMap { row ->
        val due = due(row) ?: return@flatMap emptyList()
        DAYS_BEFORE.filter { !isSent(sent, row.loan.id, due, it) }.map { ReminderTiming.at(due, it, now.zone) }
    }.filter { it.isAfter(now) }.minOrNull()

    /**
     * Brings reminders in line with the loans: with [deliver] those whose time has come are sent
     * (the alarm, or a restart that slept through it), any that no longer apply go, and the alarm
     * is set for the next. A change made in the app never sends one straight away.
     */
    suspend fun sync(
        context: Context,
        repo: LoanRepository,
        prefs: PreferencesRepository,
        deliver: Boolean,
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault()),
        loans: List<LoanRow>? = null,
    ): Unit = lock.withLock {
        val app = context.applicationContext
        val alarms = app.getSystemService(AlarmManager::class.java)
        val alarm = alarmIntent(app)
        val settings = prefs.preferences.first()
        if (!settings.loanReminders) {
            clear(app, emptySet())
            alarms?.cancel(alarm)
            return@withLock
        }
        val rows = loans ?: repo.getAll()
        val byId = rows.associateBy { it.loan.id }
        // Only what still stands: the same due date, on a loan that isn't settled.
        var sent = LoanReminded.parse(settings.loansReminded).filter { r -> byId[r.loanId]?.let(::due) == r.due }
        val fresh = if (deliver && ExpenseCheckIn.canNotify(app)) dueNow(rows, sent, now) else emptyList()
        if (fresh.isNotEmpty()) {
            sent = sent.filter { s -> fresh.none { it.loanId == s.loanId } } + fresh
            // Saved first: whatever happens next, none of these comes a second time.
            prefs.setLoansReminded(LoanReminded.encode(sent))
            fresh.forEach { post(app, byId.getValue(it.loanId), it.due, now.toLocalDate()) }
        }
        clear(app, sent.filter { !it.due.isBefore(now.toLocalDate()) }.map { it.loanId.toInt() }.toSet())
        if (alarms == null) return@withLock
        val next = nextAlarm(rows, sent, now)
        if (next == null) alarms.cancel(alarm) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toInstant().toEpochMilli(), alarm)
    }

    /** The alarm, a restart, an update, or a time change: read the loans and [sync], sending what's due. */
    suspend fun onSystemEvent(context: Context) {
        val app = context.applicationContext
        val container = app.appContainer
        val state = withTimeoutOrNull(10_000) { container.databaseManager.state.first { it !is DatabaseState.Opening } }
        if (state !is DatabaseState.Ready) return
        sync(app, container.repositories.loans, container.preferences, deliver = true)
    }

    private fun clear(context: Context, keep: Set<Int>) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.activeNotifications.filter { it.tag == TAG && it.id !in keep }.forEach { manager.cancel(TAG, it.id) } }
    }

    /** "Rahul owes you ₹2,000" or "You owe Priya ₹2,000", and when it's due. */
    fun words(row: LoanRow, due: LocalDate, today: LocalDate): Pair<String, String> {
        val left = Money.format(balance(row).remainingPaise)
        val lent = row.loan.kind == LoanKind.LENT
        val title = if (lent) "${row.loan.person} owes you $left" else "You owe ${row.loan.person} $left"
        val then = if (lent) "Record it in MNYBOXD once it's paid back." else "Record it in MNYBOXD once you've paid it back."
        return title to "${SubscriptionReminders.dueText(due, today)} (${due.format(Formats.dayHeader)}). $then"
    }

    @SuppressLint("MissingPermission") // canNotify() is checked just before.
    private fun post(context: Context, row: LoanRow, due: LocalDate, today: LocalDate) {
        ensureChannel(context)
        val id = row.loan.id
        val open = PendingIntent.getActivity(
            context,
            id.toInt(),
            Intent(context, MainActivity::class.java)
                .setAction(MainActivity.ACTION_OPEN_LOAN)
                .putExtra(MainActivity.EXTRA_LOAN_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val (title, text) = words(row, due, today)
        // Not "alert once": the reminder on the day takes the place of the one before, and is news again.
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_w_logo)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(TAG, id.toInt(), notification) }
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Lent & borrowed", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "The day before money you lent or borrowed is due, and on the day."
            },
        )
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, REQUEST_ALARM, Intent(context, LoanReminderReceiver::class.java).setAction(ACTION_ALARM),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/**
 * The reminder alarm (MNYBOXD's own PendingIntent), plus the system broadcasts after which it must
 * be set again: restart, app update, a new time zone or clock change. Not exported; system
 * broadcasts still arrive.
 */
class LoanReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        val pending = goAsync()
        context.appContainer.appScope.launch {
            try {
                LoanReminders.onSystemEvent(context)
            } catch (e: Exception) {
                // A reminder is never worth a crash; the next app start sets the alarm again.
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val ACTIONS = setOf(
            LoanReminders.ACTION_ALARM,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
        )
    }
}
