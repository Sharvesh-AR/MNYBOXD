// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.reminders

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.appContainer
import io.github.sharveshar.mnyboxd.data.db.DatabaseState
import io.github.sharveshar.mnyboxd.data.repo.CardState
import io.github.sharveshar.mnyboxd.domain.cards.BillStatus
import io.github.sharveshar.mnyboxd.ui.cards.CardDuePopup
import io.github.sharveshar.mnyboxd.reminders.DataSafety
import io.github.sharveshar.mnyboxd.reminders.ExpenseCheckIn
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.navigation.LocalAppContainer
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import io.github.sharveshar.mnyboxd.ui.update.UpdatePopup
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/**
 * What Home may ask, at most one thing per app session, a moment after Home settles and never
 * while Quick Add is open ([active] false): first, once ever, Android 13+'s notification
 * permission for Expense Check-in; then a new version of MNYBOXD, looked for each time Home opens (at most
 * every 15 minutes), shown as soon as it's found; then, once a day, credit card bills that are overdue or due
 * soon (credit card tools and the pop-up on); then
 * the Data Safety reminder when it's due. A new version may also come up later in a long session,
 * when the user comes back to Home.
 */
@Composable
fun HomeReminders(active: Boolean, onExportBackup: () -> Unit, onPayCard: (cardId: Long, amountPaise: Long) -> Unit = { _, _ -> }) {
    val context = LocalContext.current
    val container = LocalAppContainer.current ?: context.appContainer
    val scope = rememberCoroutineScope()
    var safety by remember { mutableStateOf(false) }
    var cardBills by remember { mutableStateOf<List<CardState>>(emptyList()) }
    var update by rememberSaveable { mutableStateOf(false) }
    val found by container.updater.state.collectAsStateWithLifecycle()
    var askedOn by remember { mutableStateOf<LocalDate?>(null) }
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        scope.launch { runCatching { ExpenseCheckIn.schedule(context) } }
    }

    LaunchedEffect(active && resumed) {
        if (!active || !resumed || safety || update || cardBills.isNotEmpty()) return@LaunchedEffect
        delay(1_200)
        val prefs = container.preferences.preferences.first()
        val now = System.currentTimeMillis()
        container.preferences.startDataSafetyClock(now)

        val askNotifications = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (prefs.checkInEnabled || prefs.autoUpdateCheck) && !prefs.notificationPermissionAsked &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        if (askNotifications) {
            if (!DataSafety.claimSession()) return@LaunchedEffect
            askedOn = LocalDate.now()
            container.preferences.setNotificationPermissionAsked()
            runCatching { notifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
            return@LaunchedEffect
        }

        // A new version comes first, every time Home is opened (GitHub is asked at most every 15 minutes).
        val release = container.updater.findOffer()
        if (release != null && !update) {
            DataSafety.claimSession()
            // Counted as shown straight away: Remind me later, Back or a tap outside all wait the full interval.
            update = true
            container.preferences.setUpdateOffered(release.version)
            return@LaunchedEffect
        }
        if (update) return@LaunchedEffect

        // Back from Android's permission question: that was today's ask.
        if (askedOn == LocalDate.now()) return@LaunchedEffect

        // Credit card bills that are overdue or due soon: at most once a day, if the user wants it.
        val today = LocalDate.now(ZoneId.systemDefault())
        if (prefs.cardsEnabled && prefs.cardPopup && prefs.cardPopupShownDay != today.toString() &&
            container.databaseManager.state.value is DatabaseState.Ready
        ) {
            val due = runCatching { container.repositories.cards.getAll(today) }.getOrDefault(emptyList())
                .filter { c -> !c.account.archived && c.bill?.unpaid == true && (c.bill.status == BillStatus.OVERDUE || c.bill.daysLeft <= prefs.cardPopupDays) }
                .sortedBy { it.bill!!.due }
            if (due.isNotEmpty() && DataSafety.claimSession()) {
                container.preferences.setCardPopupShownDay(today.toString())
                cardBills = due
                return@LaunchedEffect
            }
        }

        if (container.databaseManager.state.value !is DatabaseState.Ready) return@LaunchedEffect
        val transactions = container.repositories.transactions
        val zone = ZoneId.systemDefault()
        val due = DataSafety.isDue(
            today = LocalDate.now(zone),
            zone = zone,
            since = prefs.dataSafetySince ?: now,
            shownAt = prefs.dataSafetyShownAt,
            lastBackupAt = prefs.lastBackupAt,
            lastChangeAt = runCatching { transactions.lastChangedAt() }.getOrNull(),
            transactionCount = runCatching { transactions.observeCount().first() }.getOrDefault(0),
        )
        if (due && DataSafety.claimSession()) {
            // Counted as shown straight away: Maybe Later, Back or a tap outside all wait the full interval.
            container.preferences.setDataSafetyShownAt(now)
            safety = true
        }
    }

    // A check that finished after Home stopped waiting (a slow connection): the pop-up opens as soon as it's in.
    LaunchedEffect(active && resumed, found.release?.version, found.step) {
        if (!active || !resumed || update || safety || cardBills.isNotEmpty() || found.release == null) return@LaunchedEffect
        val release = container.updater.findOffer() ?: return@LaunchedEffect
        if (update || safety || cardBills.isNotEmpty()) return@LaunchedEffect
        DataSafety.claimSession()
        update = true
        container.preferences.setUpdateOffered(release.version)
    }

    // (The release is gone if Android restarted the app behind the pop-up; Home's arrow is still there.)
    UpdatePopup(visible = update && found.release != null, anchor = null, onClose = { update = false })
    CardDuePopup(
        visible = cardBills.isNotEmpty(),
        bills = cardBills,
        today = LocalDate.now(ZoneId.systemDefault()),
        onPay = { c -> cardBills = emptyList(); onPayCard(c.id, c.bill?.leftPaise ?: 0L) },
        onPaid = { c ->
            cardBills = cardBills.filter { it.id != c.id }
            val statement = c.bill?.statement ?: return@CardDuePopup
            scope.launch { runCatching { container.repositories.cards.setPaid(c.id, statement, true) } }
        },
        onLater = { cardBills = emptyList() },
    )
    DataSafetyPopup(
        visible = safety,
        onExport = { safety = false; onExportBackup() },
        onLater = { safety = false },
    )
}

/** "Keep your money data safe." A calm reminder in the app's own pop-up style. */
@Composable
private fun DataSafetyPopup(visible: Boolean, onExport: () -> Unit, onLater: () -> Unit) {
    val c = Mnyboxd.colors
    OriginPopup(visible = visible, anchor = null, onDismissRequest = onLater) {
        Column(Modifier.padding(Space.xxl)) {
            Text(
                "Keep your money data safe.",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(Space.md))
            Text(
                "Your financial data is stored locally on this device. If you uninstall MNYBOXD, you may lose your records.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(Space.sm))
            Text(
                "Create a backup so you can restore your data whenever you return.",
                style = MaterialTheme.typography.bodyMedium,
                color = c.muted,
            )
            Spacer(Modifier.height(Space.xl))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onLater) { Text("Maybe Later") }
                Spacer(Modifier.width(Space.sm))
                Button(onClick = onExport) { Text("Export Backup") }
            }
        }
    }
}
