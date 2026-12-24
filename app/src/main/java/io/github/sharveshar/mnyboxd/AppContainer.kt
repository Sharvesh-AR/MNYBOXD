// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.domain.insights.BudgetWindows
import io.github.sharveshar.mnyboxd.reminders.BudgetAlerts
import io.github.sharveshar.mnyboxd.reminders.LoanReminders
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import android.app.Application
import android.content.Context
import io.github.sharveshar.mnyboxd.data.backup.BackupRepository
import io.github.sharveshar.mnyboxd.data.db.DatabaseManager
import io.github.sharveshar.mnyboxd.data.db.DatabaseState
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.BudgetRepository
import io.github.sharveshar.mnyboxd.data.repo.CardRepository
import io.github.sharveshar.mnyboxd.data.repo.CategoryRepository
import io.github.sharveshar.mnyboxd.data.repo.GoalRepository
import io.github.sharveshar.mnyboxd.data.repo.LoanRepository
import io.github.sharveshar.mnyboxd.data.repo.SubscriptionRepository
import io.github.sharveshar.mnyboxd.data.repo.TransactionRepository
import io.github.sharveshar.mnyboxd.shortcut.SharedMessage
import io.github.sharveshar.mnyboxd.shortcut.ShortcutSettings
import io.github.sharveshar.mnyboxd.update.AppUpdater
import io.github.sharveshar.mnyboxd.update.UpdateNotifier
import io.github.sharveshar.mnyboxd.reminders.ExpenseCheckIn
import io.github.sharveshar.mnyboxd.reminders.CardReminders
import io.github.sharveshar.mnyboxd.reminders.SubscriptionReminders
import io.github.sharveshar.mnyboxd.ui.common.Today
import io.github.sharveshar.mnyboxd.widget.WidgetPrefs
import io.github.sharveshar.mnyboxd.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Repositories bound to one open database instance. */
class Repositories(
    db: MnyboxdDatabase,
    receiptsDir: java.io.File? = null,
    /** Settings → Month starts on. Every screen's months follow it, so it travels with the data. */
    val monthStart: Flow<MonthStart> = flowOf(MonthStart.FIRST),
) {
    val accounts = AccountRepository(db)
    val balances = io.github.sharveshar.mnyboxd.data.repo.BalanceFixer(db)
    val categories = CategoryRepository(db)
    val transactions = TransactionRepository(db, monthStart = monthStart)
    val bulk = io.github.sharveshar.mnyboxd.data.repo.BulkRepository(db)
    val budgets = BudgetRepository(db)
    val goals = GoalRepository(db)
    val subscriptions = SubscriptionRepository(db)
    val loans = LoanRepository(db)
    val cards = CardRepository(db)
    val recurring = io.github.sharveshar.mnyboxd.data.repo.RecurringRepository(db)
    val trips = io.github.sharveshar.mnyboxd.data.repo.TripRepository(db)
    val attachments = io.github.sharveshar.mnyboxd.data.repo.AttachmentRepository(db)
    val splits = io.github.sharveshar.mnyboxd.data.repo.SplitRepository(db)
    val csvImport = io.github.sharveshar.mnyboxd.data.repo.CsvImportRepository(db)
    val forecast = io.github.sharveshar.mnyboxd.data.repo.ForecastRepository(accounts, transactions, recurring, subscriptions, cards, loans)
    val favourites = io.github.sharveshar.mnyboxd.data.repo.FavouriteRepository(db)
    val backup = BackupRepository(db, receiptsDir)
}

/** Minimal manual dependency container; avoids a DI framework dependency. */
class AppContainer(context: Context, private val testUpdater: AppUpdater? = null) {
    private val appContext = context.applicationContext
    /** For work that needs MNYBOXD's own files (receipt photos). */
    val context: Context get() = appContext
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val databaseManager = DatabaseManager(context.applicationContext)
    val preferences = PreferencesRepository(context.applicationContext)

    /** Settings → Automatic backup. */
    val autoBackup by lazy {
        io.github.sharveshar.mnyboxd.data.backup.AutoBackup(preferences, io.github.sharveshar.mnyboxd.data.backup.PickedFolder(appContext), backupVault)
    }
    val backupVault: io.github.sharveshar.mnyboxd.data.backup.BackupVault = io.github.sharveshar.mnyboxd.data.backup.KeystoreVault()

    /** Automatic backup off: its folder grant and password go, its files stay. */
    suspend fun stopAutoBackup() {
        io.github.sharveshar.mnyboxd.data.backup.PickedFolder.release(appContext, preferences.preferences.first().autoBackup.folder)
        preferences.clearAutoBackup()
        backupVault.forget()
    }

    /** Settings → App lock: whether MNYBOXD is locked right now. */
    val lock = io.github.sharveshar.mnyboxd.security.AppLockController(preferences, appScope)

    /** Looks for new versions of MNYBOXD: when Home opens and every few hours for the notification (can be switched off), and when the user asks. */
    val updater by lazy { testUpdater ?: AppUpdater(appContext, appScope, preferences) }

    @Volatile private var cached: Pair<MnyboxdDatabase, Repositories>? = null

    /** Repositories for the currently open database. Only call when state is Ready. */
    val repositories: Repositories
        get() {
            val db = (databaseManager.state.value as? DatabaseState.Ready)?.database
                ?: error("Database is not open")
            cached?.let { if (it.first === db) return it.second }
            return Repositories(
                db, io.github.sharveshar.mnyboxd.data.repo.AttachmentRepository.dir(appContext),
                preferences.preferences.map { it.monthStart }.distinctUntilChanged(),
            ).also { cached = db to it }
        }

    /**
     * Settings → Data management → Reset MNYBOXD. Deletes all financial data (one atomic database
     * transaction that also restores the default categories and Cash wallet), then the extras
     * MNYBOXD created on the phone, and finally every preference, which returns the app to its
     * first-run screen. Only called after the two-step confirmation.
     */
    suspend fun resetEverything(now: Long = System.currentTimeMillis()) {
        repositories.backup.resetToDefaults(now)
        runCatching { repositories.attachments.deleteAll(appContext) }
        runCatching { ShortcutSettings.setAppIconOn(appContext, false) }
        runCatching { stopAutoBackup() }
        onDataReset?.invoke(appContext)
        preferences.clearAll()
    }

    /** Hook for components that keep copies of what's shown (home-screen widgets). */
    var onDataReset: ((Context) -> Unit)? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        appScope.launch { databaseManager.open() }
        // An update downloaded in an earlier run has been installed or abandoned by now.
        appScope.launch(Dispatchers.IO) { runCatching { updater.clearDownloads() } }
        // The "Update MNYBOXD" notification: the background check follows the setting, and a
        // notification for a version now installed goes.
        appScope.launch {
            runCatching {
                preferences.preferences.map { it.autoUpdateCheck to it.updateNotifiedVersion }.distinctUntilChanged().collect { (on, notified) ->
                    UpdateNotifier.schedule(appContext, on)
                    UpdateNotifier.clearIfInstalled(appContext, notified)
                    if (!on) UpdateNotifier.cancel(appContext)
                }
            }
        }
        // MNYBOXD's place in the share sheet follows its switch (Settings → Features).
        appScope.launch {
            preferences.preferences.map { it.has(io.github.sharveshar.mnyboxd.data.prefs.Feature.BANK_MESSAGES) }.distinctUntilChanged()
                .collect { on -> runCatching { SharedMessage.setOffered(appContext, on) } }
        }
        // Morning jobs: the daily alarm, and a run now (and each new day while MNYBOXD stays open)
        // so repeating transactions are added as soon as the database is open.
        appScope.launch { runCatching { io.github.sharveshar.mnyboxd.reminders.DailyWork.schedule(appContext) } }
        appScope.launch {
            combine(databaseManager.state, Today.date, preferences.preferences.map { it.has(io.github.sharveshar.mnyboxd.data.prefs.Feature.REPEATING) }.distinctUntilChanged()) { s, d, on -> Triple(s, d, on) }
                .collectLatest { (state, _, on) ->
                    if (state !is DatabaseState.Ready || !on) return@collectLatest
                    runCatching { io.github.sharveshar.mnyboxd.reminders.DailyWork.run(appContext, this@AppContainer, notify = false) }
                }
        }
        // The automatic backup, if it's due: a little after MNYBOXD opens, and each new day it stays open.
        appScope.launch {
            combine(databaseManager.state, Today.date) { s, d -> s to d }.collectLatest { (state, _) ->
                if (state !is DatabaseState.Ready) return@collectLatest
                kotlinx.coroutines.delay(5_000)
                try {
                    io.github.sharveshar.mnyboxd.reminders.AutoBackupJob.run(appContext, this@AppContainer, notify = false)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Tried again next time.
                }
            }
        }
        // Receipt photos whose transaction was deleted go, once the database is open.
        appScope.launch {
            databaseManager.state.collectLatest { state ->
                if (state is DatabaseState.Ready) runCatching { repositories.attachments.tidy(appContext) }
            }
        }
        // Expense Check-in: (re)sets the one 7 PM alarm; does nothing if it's switched off.
        appScope.launch { runCatching { ExpenseCheckIn.schedule(appContext) } }
        // Subscription reminders follow every change to subscriptions (added, edited, paid, paused,
        // deleted, restored from a backup or reset): stale ones go and the next alarm is set.
        appScope.launch {
            databaseManager.state.collectLatest { state ->
                if (state !is DatabaseState.Ready) return@collectLatest
                val repo = SubscriptionRepository(state.database)
                try {
                    repo.observeAll().collect { rows ->
                        runCatching { SubscriptionReminders.sync(appContext, repo, deliver = false, subscriptions = rows.map { it.subscription }) }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The database was closed under us (reset, restore). The next Ready state starts again.
                }
            }
        }
        // Lent & borrowed reminders follow every change to loans and repayments, and their own switch.
        appScope.launch {
            databaseManager.state.collectLatest { state ->
                if (state !is DatabaseState.Ready) return@collectLatest
                try {
                    val loans = repositories.loans
                    combine(loans.observeAll(), preferences.preferences.map { it.loanReminders }.distinctUntilChanged()) { rows, _ -> rows }
                        .conflate()
                        .collect { rows -> runCatching { LoanReminders.sync(appContext, loans, preferences, deliver = false, loans = rows) } }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // As above: the next Ready state starts again.
                }
            }
        }
        // Budget alerts follow spending, budgets, the day, the day months start on and their own switch.
        appScope.launch {
            databaseManager.state.collectLatest { state ->
                if (state !is DatabaseState.Ready) return@collectLatest
                try {
                    val repos = repositories
                    combine(
                        combine(Today.date, repos.monthStart, ::Pair).flatMapLatest { (day, start) ->
                            repos.transactions.observeSpendRecords(BudgetWindows.around(start.monthOf(day), start).range(ZoneId.systemDefault()))
                        },
                        repos.budgets.observeBook(),
                        preferences.preferences.map { it.budgetAlerts }.distinctUntilChanged(),
                    ) { _, _, _ -> }
                        .conflate()
                        .collect { runCatching { BudgetAlerts.sync(appContext, repos, preferences) } }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // As above: the next Ready state starts again.
                }
            }
        }
        // Card reminders and limit warnings follow the cards (balances, bills, days) and the settings.
        appScope.launch {
            databaseManager.state.collectLatest { state ->
                if (state !is DatabaseState.Ready) return@collectLatest
                val repo = CardRepository(state.database)
                try {
                    combine(repo.observe(Today.date), preferences.preferences) { cards, prefs -> cards to prefs }
                        .conflate()
                        .collect { (cards, prefs) ->
                            runCatching { CardReminders.sync(appContext, repo, prefs, deliver = false, cards = cards) }
                        }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // As above: the next Ready state starts again.
                }
            }
        }
    }
}

class MnyboxdApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.onDataReset = { context -> WidgetPrefs.clear(context) }
        container.start()
        registerActivityLifecycleCallbacks(container.lock)
        // Keep home-screen widgets in step with the data while the app runs (no polling).
        WidgetUpdater.observe(this, container)
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as MnyboxdApplication).container
