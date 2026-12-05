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
import io.github.sharveshar.mnyboxd.data.db.SubscriptionEntity
import io.github.sharveshar.mnyboxd.data.repo.SubscriptionRepository
import io.github.sharveshar.mnyboxd.domain.model.SubscriptionStatus
import io.github.sharveshar.mnyboxd.domain.subscriptions.DueState
import io.github.sharveshar.mnyboxd.domain.subscriptions.ReminderTiming
import io.github.sharveshar.mnyboxd.domain.subscriptions.SubscriptionMath
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Payment reminders for subscriptions: one local notification per payment date, at 9 AM on the
 * day or 1, 3 or 7 days before, as the user chose. Everything stays on the phone.
 *
 * Like Expense Check-in, a single inexact alarm (no exact-alarm permission) is kept for the
 * earliest reminder still to come, and set again whenever subscriptions change, after a restart,
 * an app update, or a change of time or time zone. When it fires, each reminder that's due is
 * saved as sent (subscriptions.reminded_for) before it's posted, so no payment date is ever
 * reminded twice. Paused, cancelled and deleted subscriptions get none, and a reminder still
 * showing for one is taken away, as is one whose payment has been marked as paid.
 */
object SubscriptionReminders {
    const val CHANNEL_ID = "subscription_reminders"
    const val TAG = "subscription"
    private const val REQUEST_ALARM = 7_101
    const val ACTION_ALARM = "${StableNames.PACKAGE_ID}.action.SUBSCRIPTION_REMINDER"

    private fun wanted(s: SubscriptionEntity): Boolean =
        s.status == SubscriptionStatus.ACTIVE && s.remindDaysBefore != null && s.remindedFor != s.nextDue

    private fun due(s: SubscriptionEntity): LocalDate? = runCatching { LocalDate.parse(s.nextDue) }.getOrNull()

    /**
     * Reminders to post now: active, asked for, not yet sent for this payment date, the time has
     * come, and the payment date itself hasn't passed (a phone that was off for days doesn't then
     * remind about payments already overdue).
     */
    fun dueNow(subscriptions: List<SubscriptionEntity>, now: ZonedDateTime): List<SubscriptionEntity> = subscriptions.filter { s ->
        val due = due(s) ?: return@filter false
        wanted(s) && !ReminderTiming.at(due, s.remindDaysBefore!!, now.zone).isAfter(now) && !due.isBefore(now.toLocalDate())
    }

    /** The earliest reminder time still ahead, or null when there's nothing to wait for. */
    fun nextAlarm(subscriptions: List<SubscriptionEntity>, now: ZonedDateTime): ZonedDateTime? = subscriptions
        .filter(::wanted)
        .mapNotNull { s -> due(s)?.let { ReminderTiming.at(it, s.remindDaysBefore!!, now.zone) } }
        .filter { it.isAfter(now) }
        .minOrNull()

    /** Reminders that may stay on screen: for an active subscription whose payment is still the one reminded about. */
    fun stillValid(subscriptions: List<SubscriptionEntity>): Set<Long> =
        subscriptions.filter { it.status == SubscriptionStatus.ACTIVE && it.remindDaysBefore != null && it.remindedFor == it.nextDue }.map { it.id }.toSet()

    /**
     * Brings reminders in line with [subscriptions]: takes away any that no longer apply and sets
     * the alarm for the next one. With [deliver], reminders whose time has come are sent first
     * (the alarm, or a restart that slept through one). Changes made in the app never send one
     * straight away. Safe to call any time.
     */
    suspend fun sync(
        context: Context,
        repo: SubscriptionRepository,
        deliver: Boolean,
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault()),
        subscriptions: List<SubscriptionEntity>? = null,
    ) {
        val app = context.applicationContext
        var current = subscriptions ?: repo.getAll()
        if (deliver && ExpenseCheckIn.canNotify(app)) {
            val sent = dueNow(current, now).filter { s ->
                // Saved first: whatever happens next, this payment date never gets a second reminder.
                repo.markReminded(s.id, s.nextDue).also { ok -> if (ok) post(app, s, now.toLocalDate()) }
            }
            if (sent.isNotEmpty()) current = repo.getAll()
        }
        clearStale(app, stillValid(current))
        val alarms = app.getSystemService(AlarmManager::class.java) ?: return
        val alarm = alarmIntent(app)
        val next = nextAlarm(current, now)
        // Inexact, but allowed while the phone dozes. The same PendingIntent replaces any earlier
        // alarm, so there is never more than one.
        if (next == null) alarms.cancel(alarm) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toInstant().toEpochMilli(), alarm)
    }

    /** The alarm, a restart, an update, or a time change: read the subscriptions and [sync], sending what's due. */
    suspend fun onSystemEvent(context: Context) {
        val app = context.applicationContext
        val container = app.appContainer
        val state = withTimeoutOrNull(10_000) { container.databaseManager.state.first { it !is DatabaseState.Opening } }
        if (state !is DatabaseState.Ready) return
        sync(app, container.repositories.subscriptions, deliver = true)
    }

    private fun clearStale(context: Context, keep: Set<Long>) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.activeNotifications.filter { it.tag == TAG && it.id.toLong() !in keep }.forEach { manager.cancel(TAG, it.id) }
        }
    }

    /** "Due today", "Due tomorrow", "Due in 3 days". */
    fun dueText(due: LocalDate, today: LocalDate): String = when (val d = SubscriptionMath.dueState(due, today)) {
        DueState.Today -> "Due today"
        DueState.Tomorrow -> "Due tomorrow"
        is DueState.InDays -> "Due in ${d.days} days"
        is DueState.Overdue -> "Was due ${if (d.days == 1L) "yesterday" else "${d.days} days ago"}"
    }

    @SuppressLint("MissingPermission") // canNotify() is checked just before.
    private fun post(context: Context, s: SubscriptionEntity, today: LocalDate) {
        if (!ExpenseCheckIn.canNotify(context)) return
        ensureChannel(context)
        val due = LocalDate.parse(s.nextDue)
        val open = PendingIntent.getActivity(
            context,
            s.id.toInt(),
            Intent(context, MainActivity::class.java)
                .setAction(MainActivity.ACTION_OPEN_SUBSCRIPTION)
                .putExtra(MainActivity.EXTRA_SUBSCRIPTION_ID, s.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = "${dueText(due, today)} (${due.format(DAY)}). Mark it as paid in MNYBOXD once it's done."
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_w_logo)
            .setContentTitle("${s.name} · ${Money.format(s.amountPaise)}")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(TAG, s.id.toInt(), notification) }
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Subscription reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "A reminder before a subscription payment is due, for the subscriptions you turn it on for."
            },
        )
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, REQUEST_ALARM, Intent(context, SubscriptionReminderReceiver::class.java).setAction(ACTION_ALARM),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
}

/**
 * The reminder alarm (MNYBOXD's own PendingIntent), plus the system broadcasts after which the
 * alarm must be set again: restart, app update, a new time zone or clock change. Not exported;
 * system broadcasts still arrive.
 */
class SubscriptionReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        val pending = goAsync()
        context.appContainer.appScope.launch {
            try {
                SubscriptionReminders.onSystemEvent(context)
            } catch (e: Exception) {
                // A reminder is never worth a crash; the next app start sets the alarm again.
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val ACTIONS = setOf(
            SubscriptionReminders.ACTION_ALARM,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
        )
    }
}
