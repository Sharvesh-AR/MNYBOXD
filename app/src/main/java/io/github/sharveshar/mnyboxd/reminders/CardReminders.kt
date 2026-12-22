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
import io.github.sharveshar.mnyboxd.data.prefs.UserPreferences
import io.github.sharveshar.mnyboxd.data.repo.CardRepository
import io.github.sharveshar.mnyboxd.data.repo.CardState
import io.github.sharveshar.mnyboxd.domain.cards.CardAlertKind
import io.github.sharveshar.mnyboxd.domain.cards.CardAlertSlot
import io.github.sharveshar.mnyboxd.domain.cards.CardAlerts
import io.github.sharveshar.mnyboxd.domain.cards.CardBill
import io.github.sharveshar.mnyboxd.domain.cards.CardMath
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Credit card bill reminders and limit warnings, all on the phone.
 *
 * Bills: when the statement is ready, the days before the due date the user picked, and the day
 * after it if the bill is still unpaid, at the hour they picked. Like subscription reminders, one
 * inexact alarm is kept for the earliest reminder ahead, and each card saves the time of the last
 * reminder it got (accounts.reminded_at) before posting, so none comes twice. A reminder whose
 * bill has since been paid is taken away.
 *
 * Limits: once a card's balance reaches the chosen share of its limit, one warning, straight away;
 * it can come again only after the card has gone back under.
 *
 * Nothing happens while credit card tools are off, or for archived cards.
 */
object CardReminders {
    const val BILL_CHANNEL = "card_bill_reminders"
    const val LIMIT_CHANNEL = "card_limit_alerts"
    const val BILL_TAG = "card_bill"
    const val LIMIT_TAG = "card_limit"
    private const val REQUEST_ALARM = 7_201
    const val ACTION_ALARM = "${StableNames.PACKAGE_ID}.action.CARD_REMINDER"
    const val ACTION_MARK_PAID = "${StableNames.PACKAGE_ID}.action.CARD_MARK_PAID"
    const val EXTRA_CARD = "card_id"
    const val EXTRA_STATEMENT = "statement"

    private fun remindable(c: CardState, prefs: UserPreferences): Boolean = prefs.cardsEnabled && !c.account.archived && c.account.billReminders

    /** Every reminder time for [c], or none. */
    fun slots(c: CardState, prefs: UserPreferences, zone: ZoneId): List<CardAlertSlot> {
        val bill = c.bill ?: return emptyList()
        if (!remindable(c, prefs)) return emptyList()
        return CardAlerts.slots(bill, prefs.cardAlerts, zone)
    }

    /** The earliest reminder ahead of [now] over every card, or null. */
    fun nextAlarm(cards: List<CardState>, prefs: UserPreferences, now: ZonedDateTime): ZonedDateTime? =
        cards.mapNotNull { CardAlerts.next(slots(it, prefs, now.zone), now) }.minOrNull()

    /** Cards whose bill reminder may stay on screen: still remindable and still unpaid. */
    fun stillValid(cards: List<CardState>, prefs: UserPreferences): Set<Long> =
        cards.filter { remindable(it, prefs) && it.bill?.unpaid == true }.map { it.id }.toSet()

    /** Whether [c] is at or over the warning share of its limit. */
    fun overLimit(c: CardState, prefs: UserPreferences): Boolean {
        val threshold = prefs.cardLimitAlert ?: return false
        val used = c.utilisation ?: return false
        return used >= threshold
    }

    /**
     * Brings reminders in line with the cards and settings: limit warnings first (sent straight
     * away), then, with [deliver], the bill reminders whose time has come, then the next alarm.
     */
    suspend fun sync(
        context: Context,
        repo: CardRepository,
        prefs: UserPreferences,
        deliver: Boolean,
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault()),
        cards: List<CardState>? = null,
    ) {
        val app = context.applicationContext
        val alarms = app.getSystemService(AlarmManager::class.java)
        if (!prefs.cardsEnabled) {
            clear(app, BILL_TAG, emptySet())
            clear(app, LIMIT_TAG, emptySet())
            alarms?.cancel(alarmIntent(app))
            return
        }
        var current = cards ?: repo.getAll(now.toLocalDate())
        val canNotify = ExpenseCheckIn.canNotify(app)

        // Limit warnings.
        val over = mutableSetOf<Long>()
        for (c in current) {
            val isOver = !c.account.archived && overLimit(c, prefs)
            if (isOver) over += c.id
            if (isOver && !c.account.limitAlerted) {
                if (repo.setLimitAlerted(c.id, true) && canNotify) postLimit(app, c, prefs.cardLimitAlert!!)
            } else if (!isOver && c.account.limitAlerted) {
                repo.setLimitAlerted(c.id, false)
            }
        }
        clear(app, LIMIT_TAG, over)

        if (deliver) {
            var sent = false
            for (c in current) {
                val slots = slots(c, prefs, now.zone)
                val slot = CardAlerts.dueNow(slots, c.account.remindedAt, now)
                if (slot != null) {
                    if (repo.markReminded(c.id, slot.at.toInstant().toEpochMilli()) && canNotify) postBill(app, c, c.bill!!, slot.kind, now.toLocalDate())
                    sent = true
                } else {
                    // A reminder missed while the phone was off is skipped for good.
                    CardAlerts.passed(slots, now)?.let { if ((c.account.remindedAt ?: Long.MIN_VALUE) < it && repo.markReminded(c.id, it)) sent = true }
                }
            }
            if (sent) current = repo.getAll(now.toLocalDate())
        }
        clear(app, BILL_TAG, stillValid(current, prefs))
        val alarm = alarmIntent(app)
        val next = nextAlarm(current, prefs, now)
        if (alarms == null) return
        if (next == null) alarms.cancel(alarm) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toInstant().toEpochMilli(), alarm)
    }

    /** The alarm, a restart, an update or a time change: read everything and [sync], sending what's due. */
    suspend fun onSystemEvent(context: Context) {
        val app = context.applicationContext
        val container = app.appContainer
        val state = withTimeoutOrNull(10_000) { container.databaseManager.state.first { it !is DatabaseState.Opening } }
        if (state !is DatabaseState.Ready) return
        sync(app, container.repositories.cards, container.preferences.preferences.first(), deliver = true)
    }

    /** "Mark as paid" on a reminder. */
    suspend fun markPaid(context: Context, cardId: Long, statement: LocalDate) {
        val app = context.applicationContext
        val container = app.appContainer
        val state = withTimeoutOrNull(10_000) { container.databaseManager.state.first { it !is DatabaseState.Opening } }
        if (state !is DatabaseState.Ready) return
        container.repositories.cards.setPaid(cardId, statement, true)
        runCatching { app.getSystemService(NotificationManager::class.java)?.cancel(BILL_TAG, cardId.toInt()) }
        sync(app, container.repositories.cards, container.preferences.preferences.first(), deliver = false)
    }

    private fun clear(context: Context, tag: String, keep: Set<Long>) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.activeNotifications.filter { it.tag == tag && it.id.toLong() !in keep }.forEach { manager.cancel(tag, it.id) }
        }
    }

    /** The words of a bill reminder: a title and a line. */
    fun billText(name: String, bill: CardBill, kind: CardAlertKind, today: LocalDate): Pair<String, String> {
        val left = Money.format(bill.leftPaise)
        val due = bill.due.format(DAY)
        val minimum = bill.minimumPaise?.takeIf { it in 1 until bill.leftPaise }?.let { " Minimum due ${Money.format(it)}." }.orEmpty()
        return when (kind) {
            CardAlertKind.STATEMENT -> "$name · new bill $left" to "Your statement is ready. Pay $left by $due.$minimum"
            CardAlertKind.BEFORE_DUE -> "$name · $left ${CardMath.dueText(bill.due, today).lowercase(Locale.ENGLISH)}" to
                "Pay by $due to avoid late fees and interest.$minimum"
            CardAlertKind.OVERDUE -> "$name · bill overdue" to "$left was due on $due and isn't marked as paid. Pay it soon to keep late fees down.$minimum"
        }
    }

    private fun openCard(context: Context, cardId: Long): PendingIntent = PendingIntent.getActivity(
        context,
        10_000 + cardId.toInt(),
        Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_OPEN_ACCOUNT)
            .putExtra(MainActivity.EXTRA_ACCOUNT_ID, cardId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    @SuppressLint("MissingPermission") // canNotify() is checked just before.
    private fun postBill(context: Context, c: CardState, bill: CardBill, kind: CardAlertKind, today: LocalDate) {
        if (!ExpenseCheckIn.canNotify(context)) return
        ensureChannels(context)
        val (title, text) = billText(c.name, bill, kind, today)
        val markPaid = PendingIntent.getBroadcast(
            context,
            20_000 + c.id.toInt(),
            Intent(context, CardReminderReceiver::class.java)
                .setAction(ACTION_MARK_PAID)
                .putExtra(EXTRA_CARD, c.id)
                .putExtra(EXTRA_STATEMENT, bill.statement.toString()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, BILL_CHANNEL)
            .setSmallIcon(R.drawable.ic_w_logo)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(if (kind == CardAlertKind.STATEMENT) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openCard(context, c.id))
            .addAction(0, "Mark as paid", markPaid)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(BILL_TAG, c.id.toInt(), notification) }
    }

    @SuppressLint("MissingPermission") // canNotify() is checked just before.
    private fun postLimit(context: Context, c: CardState, threshold: Int) {
        if (!ExpenseCheckIn.canNotify(context)) return
        ensureChannels(context)
        val used = c.utilisation ?: return
        val title = if (used >= 100) "${c.name} · limit reached" else "${c.name} · $used% of limit used"
        val text = "${Money.format(c.outstandingPaise)} owed of ${Money.format(c.limitPaise ?: 0)}. " +
            "${Money.format(c.availablePaise ?: 0)} left to spend. You asked to hear at $threshold%."
        val notification = NotificationCompat.Builder(context, LIMIT_CHANNEL)
            .setSmallIcon(R.drawable.ic_w_logo)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openCard(context, c.id))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(LIMIT_TAG, c.id.toInt(), notification) }
    }

    private fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(BILL_CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(BILL_CHANNEL, "Credit card bills", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "When a credit card bill is ready, before it's due, and if it's overdue."
                },
            )
        }
        if (manager.getNotificationChannel(LIMIT_CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(LIMIT_CHANNEL, "Credit card limits", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "When a credit card nears its credit limit."
                },
            )
        }
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, REQUEST_ALARM, Intent(context, CardReminderReceiver::class.java).setAction(ACTION_ALARM),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
}

/**
 * The bill reminder alarm and "Mark as paid" (both MNYBOXD's own PendingIntents), plus the system
 * broadcasts after which the alarm must be set again. Not exported; system broadcasts still arrive.
 */
class CardReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action !in ACTIONS) return
        val pending = goAsync()
        context.appContainer.appScope.launch {
            try {
                if (action == CardReminders.ACTION_MARK_PAID) {
                    val id = runCatching { intent.getLongExtra(CardReminders.EXTRA_CARD, 0L) }.getOrDefault(0L)
                    val statement = runCatching { LocalDate.parse(intent.getStringExtra(CardReminders.EXTRA_STATEMENT)) }.getOrNull()
                    if (id > 0 && statement != null) CardReminders.markPaid(context, id, statement)
                } else {
                    CardReminders.onSystemEvent(context)
                }
            } catch (e: Exception) {
                // A reminder is never worth a crash; the next app start sets the alarm again.
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val ACTIONS = setOf(
            CardReminders.ACTION_ALARM,
            CardReminders.ACTION_MARK_PAID,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
        )
    }
}
