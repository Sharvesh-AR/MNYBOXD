// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.update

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
import io.github.sharveshar.mnyboxd.BuildConfig
import io.github.sharveshar.mnyboxd.MainActivity
import io.github.sharveshar.mnyboxd.R
import io.github.sharveshar.mnyboxd.StableNames
import io.github.sharveshar.mnyboxd.appContainer
import io.github.sharveshar.mnyboxd.reminders.ExpenseCheckIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * "Update MNYBOXD": a notification when a new version is out, even while MNYBOXD is closed.
 *
 * Unless *Settings → Tell me about updates* is off (or it's a debug build), an inexact,
 * non-waking alarm looks on GitHub about every [CHECK_HOURS] hours, the next time the phone is
 * awake anyway. A newer release posts one notification per version; tapping it, or *Update*,
 * opens MNYBOXD on the update pop-up, where the download and install happen as before. Nothing
 * about the user is sent. The notification goes once that version (or a later one) is installed.
 */
object UpdateNotifier {
    const val CHANNEL_ID = "app_updates"
    const val TAG = "app_update"
    const val ID = 1
    const val CHECK_HOURS = 6L
    private const val REQUEST_ALARM = 7_301
    private const val REQUEST_OPEN = 7_302
    const val ACTION_ALARM = "${StableNames.PACKAGE_ID}.action.UPDATE_CHECK"

    /** The notification's words: a title, a short line, and the longer text when it's expanded. */
    fun text(release: Release, installed: String): Triple<String, String, String> {
        val title = "Update MNYBOXD to ${release.version}"
        val short = release.highlights.firstOrNull() ?: "A new version of MNYBOXD is ready."
        val long = buildString {
            release.highlights.take(3).forEach { append("• ").append(it).append('\n') }
            if (release.highlights.isEmpty()) append(short).append('\n')
            append("You have ${installed.substringBefore('-')}. Your records stay when you update.")
        }
        return Triple(title, short, long)
    }

    /** Whether [release] still needs a notification: newer than what's installed, and not notified yet. */
    fun shouldNotify(release: Release, installed: String, notifiedVersion: String?): Boolean =
        Releases.isNewer(release.version, installed) && release.version != notifiedVersion

    /** Sets or cancels the background check to match [enabled]. */
    fun schedule(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        val alarms = app.getSystemService(AlarmManager::class.java) ?: return
        val alarm = alarmIntent(app)
        if (!enabled || BuildConfig.DEBUG) {
            alarms.cancel(alarm)
            return
        }
        val interval = CHECK_HOURS * 60 * 60_000L
        // RTC, not RTC_WAKEUP: it waits until the phone is awake for something else.
        alarms.setInexactRepeating(AlarmManager.RTC, System.currentTimeMillis() + interval, interval, alarm)
    }

    /** Takes the notification away once its version is installed (called when MNYBOXD starts). */
    fun clearIfInstalled(context: Context, notifiedVersion: String?) {
        if (notifiedVersion != null && Releases.isNewer(notifiedVersion, BuildConfig.VERSION_NAME)) return
        cancel(context)
    }

    fun cancel(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(TAG, ID) }
    }

    /** The alarm: look on GitHub, and tell the user about a new version once. */
    suspend fun onAlarm(context: Context) {
        val app = context.applicationContext
        val container = app.appContainer
        val release = withTimeoutOrNull(40_000) { container.updater.backgroundCheck() } ?: return
        val prefs = container.preferences.preferences.first()
        if (!shouldNotify(release, BuildConfig.VERSION_NAME, prefs.updateNotifiedVersion)) return
        // The pop-up is already on screen: no need to say it twice.
        if (container.updater.popupOpen) return
        if (post(app, release)) container.preferences.setUpdateNotified(release.version)
    }

    @SuppressLint("MissingPermission") // canNotify() is checked just before.
    fun post(context: Context, release: Release, installed: String = BuildConfig.VERSION_NAME): Boolean {
        if (!ExpenseCheckIn.canNotify(context)) return false
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context,
            REQUEST_OPEN,
            Intent(context, MainActivity::class.java)
                .setAction(MainActivity.ACTION_SHOW_UPDATE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val (title, short, long) = text(release, installed)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_w_logo)
            .setContentTitle(title)
            .setContentText(short)
            .setSubText("New version")
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(long))
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(open)
            .addAction(0, "Update", open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        return runCatching { NotificationManagerCompat.from(context).notify(TAG, ID, notification) }.isSuccess
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "When a new version of MNYBOXD is ready to install."
            },
        )
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, REQUEST_ALARM, Intent(context, UpdateCheckReceiver::class.java).setAction(ACTION_ALARM),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/**
 * The background update check (MNYBOXD's own alarm), and the restart and app-update broadcasts
 * after which the alarm is set again. Not exported; system broadcasts still arrive.
 */
class UpdateCheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != UpdateNotifier.ACTION_ALARM && action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val container = context.appContainer
        container.appScope.launch {
            try {
                if (action == UpdateNotifier.ACTION_ALARM) {
                    UpdateNotifier.onAlarm(context)
                } else {
                    UpdateNotifier.schedule(context, container.preferences.preferences.first().autoUpdateCheck)
                }
            } catch (e: Exception) {
                // An update check is never worth a crash; MNYBOXD looks again when it's opened.
            } finally {
                pending.finish()
            }
        }
    }
}
