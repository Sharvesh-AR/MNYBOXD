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
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.MainActivity
import io.github.sharveshar.mnyboxd.R
import io.github.sharveshar.mnyboxd.StableNames
import io.github.sharveshar.mnyboxd.appContainer
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.data.db.DatabaseState
import io.github.sharveshar.mnyboxd.data.prefs.Feature
import io.github.sharveshar.mnyboxd.data.repo.RecurringRepository
import io.github.sharveshar.mnyboxd.data.repo.RecurringRun
import io.github.sharveshar.mnyboxd.domain.insights.Insights
import io.github.sharveshar.mnyboxd.domain.insights.Recap
import io.github.sharveshar.mnyboxd.domain.insights.range
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.common.Formats
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * MNYBOXD's morning jobs, from one inexact, non-waking alarm around [HOUR]:00 (and each time
 * MNYBOXD starts): add the repeating transactions that are due, ask about those that wait for a
 * yes, and on the first days of a month, send last month's recap. Each only if its feature is on.
 */
object DailyWork {
    const val CHANNEL_REPEATING = "repeating"
    const val CHANNEL_RECAP = "monthly_recap"
    const val CHANNEL_BACKUP = "auto_backup"
    const val TAG_ADDED = "repeating_added"
    const val TAG_WAITING = "repeating_waiting"
    const val TAG_RECAP = "monthly_recap"
    const val HOUR = 7
    private const val REQUEST_ALARM = 7_401
    const val ACTION_ALARM = "${StableNames.PACKAGE_ID}.action.DAILY_WORK"

    fun schedule(context: Context, now: ZonedDateTime = ZonedDateTime.now()) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        var first = now.toLocalDate().atTime(LocalTime.of(HOUR, 0)).atZone(now.zone)
        if (!first.isAfter(now)) first = first.plusDays(1)
        alarms.setInexactRepeating(AlarmManager.RTC, first.toInstant().toEpochMilli(), AlarmManager.INTERVAL_DAY, alarmIntent(context))
    }

    /** The morning run (or start-up, with [notify] false: the user is looking at MNYBOXD anyway). */
    suspend fun run(context: Context, container: AppContainer, notify: Boolean) {
        val db = (container.databaseManager.state.value as? DatabaseState.Ready)?.database ?: return
        val prefs = container.preferences.preferences.first()
        val repos = container.repositories
        if (prefs.has(Feature.REPEATING)) {
            val run = repos.recurring.addDue()
            if (notify) {
                postAdded(context, run)
                val waiting = repos.recurring.observeWaiting(repos.recurring.today()).first()
                postWaiting(context, waiting.map { RecurringRepository.name(it) + " · " + Money.format(it.amountPaise) })
            }
        }
        if (notify && prefs.has(Feature.RECAP)) {
            val today = LocalDate.now(ZoneId.systemDefault())
            val start = prefs.monthStart
            val month = recapMonth(today, start)
            if (month != null && prefs.recapNotifiedMonth != month.toString()) {
                val zone = ZoneId.systemDefault()
                val from = start.range(month.minusMonths(1), zone).startMillis
                val to = start.range(month, zone).endMillis
                val recap = Insights.monthRecap(db.transactionDao().getSpendRecords(from, to), month, today, zone, start)
                val top = recap.topCategoryId?.let { id -> db.categoryDao().getAll().firstOrNull { it.id == id }?.name }
                if (recap.hasSpending || recap.incomePaise > 0) postRecap(context, recapText(recap, month, top))
                container.preferences.setRecapNotified(month.toString())
            }
        }
        // MNYBOXD may be closed again as soon as this ends, before it has noticed what was just added.
        if (notify) BudgetAlerts.sync(context, repos, container.preferences)
    }

    /** The month to look back on: the one that has just ended, for the first three days of the next. Null on other days. */
    fun recapMonth(today: LocalDate, start: MonthStart): YearMonth? {
        val current = start.monthOf(today)
        return if (today.isBefore(start.first(current).plusDays(3))) current.minusMonths(1) else null
    }

    /** "November: ₹42,300 spent" and a line on how it went, with its days if they aren't the calendar's. */
    fun recapText(r: Recap, month: YearMonth, topCategory: String?): Pair<String, String> {
        val name = month.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)
        val title = "$name: ${Money.format(r.spentPaise)} spent"
        val parts = buildList {
            Formats.monthDates(r)?.let(::add)
            r.change?.let { c -> add(if (c > 0) "$c% more than the month before" else if (c < 0) "${-c}% less than the month before" else "Same as the month before") }
            if (topCategory != null && r.topCategoryPaise > 0) add("Most on $topCategory (${Money.format(r.topCategoryPaise)})")
            if (r.incomePaise > 0) add("${Money.format(r.incomePaise)} came in")
            if (r.noSpendDays > 0) add("${r.noSpendDays} no-spend ${if (r.noSpendDays == 1) "day" else "days"}")
        }
        return title to (parts.joinToString(" · ").ifEmpty { "See your month in Insights" } + "\nTap to see it and share it.")
    }

    /** "Added: Salary ₹50,000 and 2 more". */
    fun addedText(run: RecurringRun): Pair<String, String>? {
        if (run.added.isEmpty()) return null
        val first = run.added.first()
        val title = if (run.added.size == 1 && first.count == 1) "Added: ${first.name}" else "Added ${run.added.sumOf { it.count }} repeating transactions"
        val text = run.added.joinToString(" · ") { a ->
            val sign = if (a.type == TransactionType.INCOME) "+" else ""
            a.name + " " + sign + Money.format(a.amountPaise) + if (a.count > 1) " ×${a.count}" else ""
        }
        return title to text
    }

    @SuppressLint("MissingPermission")
    private fun postAdded(context: Context, run: RecurringRun) {
        val (title, text) = addedText(run) ?: return
        if (!ExpenseCheckIn.canNotify(context)) return
        ensureChannels(context)
        notify(context, TAG_ADDED, CHANNEL_REPEATING, title, text + (if (run.failed.isNotEmpty()) "\nCouldn't add: " + run.failed.joinToString() else ""), MainActivity.ACTION_OPEN_REPEATING)
    }

    @SuppressLint("MissingPermission")
    private fun postWaiting(context: Context, items: List<String>) {
        if (items.isEmpty()) { cancel(context, TAG_WAITING); return }
        if (!ExpenseCheckIn.canNotify(context)) return
        ensureChannels(context)
        val title = if (items.size == 1) "Due today: ${items.first().substringBefore(" · ")}" else "${items.size} repeating transactions are due"
        notify(context, TAG_WAITING, CHANNEL_REPEATING, title, items.joinToString("\n") + "\nOpen MNYBOXD to add or skip them.", MainActivity.ACTION_OPEN_HOME)
    }

    internal fun postBackupProblem(context: Context, tag: String, text: String, action: String) {
        if (!ExpenseCheckIn.canNotify(context)) return
        ensureChannels(context)
        notify(context, tag, CHANNEL_BACKUP, "Automatic backup isn't working", "$text\nSee Settings → Automatic backup.", action)
    }

    @SuppressLint("MissingPermission")
    private fun postRecap(context: Context, words: Pair<String, String>) {
        if (!ExpenseCheckIn.canNotify(context)) return
        ensureChannels(context)
        val (title, text) = words
        notify(context, TAG_RECAP, CHANNEL_RECAP, title, text, MainActivity.ACTION_OPEN_RECAP)
    }

    @SuppressLint("MissingPermission")
    private fun notify(context: Context, tag: String, channel: String, title: String, text: String, action: String) {
        val open = PendingIntent.getActivity(
            context, tag.hashCode(),
            Intent(context, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_w_logo)
            .setContentTitle(title)
            .setContentText(text.substringBefore('\n'))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(tag, 1, n) }
    }

    fun cancel(context: Context, tag: String) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(tag, 1) }
    }

    private fun ensureChannels(context: Context) {
        val m = context.getSystemService(NotificationManager::class.java) ?: return
        if (m.getNotificationChannel(CHANNEL_REPEATING) == null) {
            m.createNotificationChannel(
                NotificationChannel(CHANNEL_REPEATING, "Repeating transactions", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "What MNYBOXD added for you, and repeating transactions waiting for a yes."
                },
            )
        }
        if (m.getNotificationChannel(CHANNEL_BACKUP) == null) {
            m.createNotificationChannel(
                NotificationChannel(CHANNEL_BACKUP, "Automatic backup", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Only when an automatic backup can't be saved."
                },
            )
        }
        if (m.getNotificationChannel(CHANNEL_RECAP) == null) {
            m.createNotificationChannel(
                NotificationChannel(CHANNEL_RECAP, "Monthly recap", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Last month's spending, as a new month starts."
                },
            )
        }
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, REQUEST_ALARM, Intent(context, DailyWorkReceiver::class.java).setAction(ACTION_ALARM),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** The morning alarm, and the broadcasts after which it's set again. Not exported. */
class DailyWorkReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != DailyWork.ACTION_ALARM && action !in SYSTEM) return
        val pending = goAsync()
        val container = context.appContainer
        container.appScope.launch {
            try {
                DailyWork.schedule(context)
                if (action == DailyWork.ACTION_ALARM) {
                    if (container.preferences.preferences.first().autoBackup.on) AutoBackupJob.start(context)
                    // The database opens with the app; give it a moment when the process was cold.
                    withTimeoutOrNull(20_000) { container.databaseManager.state.first { it is DatabaseState.Ready || it is DatabaseState.Failed } }
                    withTimeoutOrNull(25_000) { DailyWork.run(context, container, notify = true) }
                }
            } catch (e: Exception) {
                // Never worth a crash; it runs again when MNYBOXD opens.
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val SYSTEM = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED)
    }
}
