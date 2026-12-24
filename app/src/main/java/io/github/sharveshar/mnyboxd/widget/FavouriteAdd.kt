// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.widget

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.Toast
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.StableNames
import io.github.sharveshar.mnyboxd.appContainer
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.DatabaseState
import io.github.sharveshar.mnyboxd.data.prefs.Feature
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.reminders.ExpenseCheckIn
import io.github.sharveshar.mnyboxd.reminders.BudgetAlerts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/** Adds a favourite from the Favourites widget, and says so in a toast. */
object FavouriteAdd {
    /** A second tap on the same favourite this soon is taken for a double tap. */
    const val DOUBLE_TAP_MS = 2_000L
    private var last: Pair<Long, Long>? = null

    /** False for the second tap of a double tap. */
    @Synchronized
    fun claim(id: Long, now: Long): Boolean {
        val before = last
        if (before != null && before.first == id && now - before.second in 0 until DOUBLE_TAP_MS) return false
        last = id to now
        return true
    }

    /** Adds it and returns what to tell the user. Never adds while App lock is on. */
    suspend fun add(container: AppContainer, id: Long): String {
        val ready = withTimeoutOrNull(8_000) { container.databaseManager.state.first { it !is DatabaseState.Opening } } is DatabaseState.Ready
        if (!ready) return "Open MNYBOXD to add this"
        val prefs = container.preferences.preferences.first()
        if (prefs.appLockOn || !prefs.has(Feature.FAVOURITES)) return "Open MNYBOXD to add this"
        val (favourite, result) = container.repositories.favourites.add(id, UUID.randomUUID().toString()) ?: return "That favourite is no longer there"
        return when (result) {
            is SaveResult.Saved, is SaveResult.Duplicate -> "Added ${favourite.name}, ${Money.format(favourite.amountPaise)}"
            is SaveResult.Invalid -> "Couldn't add ${favourite.name}: ${result.errors.firstOrNull()?.message ?: "check it in Settings → Favourites"}"
        }
    }
}

/** A tap on the Favourites widget. Not exported: only MNYBOXD's own widget can add anything. */
class FavouriteAddReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ID, 0)
        if (intent.action != ACTION || id <= 0 || !FavouriteAdd.claim(id, SystemClock.elapsedRealtime())) return
        val app = context.applicationContext
        val pending = goAsync()
        app.appContainer.appScope.launch {
            try {
                val words = runCatching { FavouriteAdd.add(app.appContainer, id) }.getOrDefault("Couldn't add that. Try it in MNYBOXD.")
                withContext(Dispatchers.Main) { Toast.makeText(app, words, Toast.LENGTH_SHORT).show() }
                // An expense today answers Expense Check-in's question.
                runCatching { ExpenseCheckIn.clearNotification(app) }
                runCatching { BudgetAlerts.sync(app, app.appContainer.repositories, app.appContainer.preferences) }
                WidgetUpdater.updateAll(app)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val ACTION = "${StableNames.PACKAGE_ID}.action.ADD_FAVOURITE"
        private const val EXTRA_ID = "id"

        fun intent(context: Context, id: Long, requestCode: Int): PendingIntent = PendingIntent.getBroadcast(
            context, requestCode, Intent(context, FavouriteAddReceiver::class.java).setAction(ACTION).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
