// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.sharveshar.mnyboxd.AppTab
import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.domain.cards.CardAlertSettings
import io.github.sharveshar.mnyboxd.domain.cards.CardRules
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.PaymentProvider
import io.github.sharveshar.mnyboxd.ui.navigation.DockOrder
import io.github.sharveshar.mnyboxd.ui.theme.ThemeCache
import io.github.sharveshar.mnyboxd.ui.theme.ThemeChoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import io.github.sharveshar.mnyboxd.StableNames

/** Pre-2.0 theme setting, read only to migrate it to [ThemeChoice]. */
private enum class LegacyThemeMode { SYSTEM, DARK, LIGHT }

/** How fast a bill comes out of the printer. Stored by name. */
enum class BillSpeed(val label: String, val printMs: Int) { SLOW("Slow", 1_500), NORMAL("Normal", 620), FAST("Fast", 260) }

/** How long a printed bill waits to be read (longer when it carries a budget warning). Stored by name. */
enum class BillStay(val label: String, val ms: Long) { SHORT("Short", 900), NORMAL("Normal", 1_700), LONG("Long", 4_000) }

/** How often the automatic backup runs. Stored by name. */
enum class BackupEvery(val label: String, val days: Int) { DAILY("Every day", 1), WEEKLY("Every week", 7) }

/** Settings → Automatic backup. On while there's a folder and a password. */
data class AutoBackupSettings(
    /** The folder the user picked (a tree URI MNYBOXD holds a lasting grant for) and its name. */
    val folder: String? = null,
    val folderName: String = "",
    /** The password, encrypted with a key that never leaves the phone's Keystore (BackupVault). */
    val password: String? = null,
    val every: BackupEvery = BackupEvery.DAILY,
    /** How many of its own files to keep. */
    val keep: Int = DEFAULT_KEEP,
    /** When it last ran and found the backup up to date (epoch millis), and what it had saved. */
    val lastAt: Long? = null,
    val fingerprint: String? = null,
    /** The files it made, newest first: the only ones it ever deletes. */
    val files: List<String> = emptyList(),
    /** Why the last run failed; null when it worked. */
    val problem: String? = null,
) {
    val on: Boolean get() = folder != null && password != null

    companion object {
        const val DEFAULT_KEEP = 7
        val KEEP_CHOICES = listOf(3, 7, 15, 30)
    }
}

object ForecastPrefs {
    const val DEFAULT_LOW = 1_000_00L
    val LOW_CHOICES = listOf(0L, 500_00L, 1_000_00L, 5_000_00L, 10_000_00L)
}

/** Non-sensitive UI preferences only. No financial data or keys are stored here. */
data class UserPreferences(
    val theme: ThemeChoice = ThemeChoice.DEFAULT,
    val onboardingDone: Boolean = false,
    val voiceDisclosureAccepted: Boolean = false,
    val secureScreen: Boolean = false,
    val lastAccountId: Long? = null,
    val lastChannel: PaymentChannel? = null,
    val lastProvider: PaymentProvider? = null,
    /** The bottom dock's tabs, in the order the user dragged them into. */
    val dockOrder: List<AppTab> = DockOrder.DEFAULT,
    /**
     * The newest version the last check for updates found, if it was newer than the app then.
     * Home shows the update arrow while it's newer than the installed version; no network needed.
     */
    val updateAvailable: String? = null,
    /** Expense Check-in: the 7 PM "Any expenses to add?" reminder. On unless switched off. */
    val checkInEnabled: Boolean = true,
    /** The last day ("2026-11-28") Expense Check-in notified or was answered "No Spending". */
    val checkInHandledDay: String? = null,
    /** Budget alerts: a notification when a budget reaches 80%, and when it's used up. */
    val budgetAlerts: Boolean = true,
    /** The highest level each budget was seen at (BudgetSeen), so nothing is announced twice. */
    val budgetSeen: String? = null,
    /** Settings → Month starts on: the 1st, or the day the salary arrives. */
    val monthStart: MonthStart = MonthStart.FIRST,
    /** Lent & borrowed: a reminder the day before a loan is due, and on the day. */
    val loanReminders: Boolean = true,
    /** The latest reminder sent for each loan (LoanReminded). */
    val loansReminded: String? = null,
    /** Android 13+'s notification permission has been asked for once; never asked again unprompted. */
    val notificationPermissionAsked: Boolean = false,
    /** When the last encrypted backup was saved successfully (epoch millis). */
    val lastBackupAt: Long? = null,
    /** When the Data Safety reminder was last shown (epoch millis). */
    val dataSafetyShownAt: Long? = null,
    /** When the Data Safety reminder first looked at this install (epoch millis); starts its clock. */
    val dataSafetySince: Long? = null,
    /** The first-time tour is due: set when setup finishes on this phone, cleared when it's done or skipped. */
    val tourPending: Boolean = false,
    /** Print a bill after adding an expense, income or refund. On unless switched off. */
    val billsEnabled: Boolean = true,
    /**
     * Look for a new version each time MNYBOXD is opened (at most every 15 minutes), and every few
     * hours in the background to send the "Update MNYBOXD" notification. On unless switched off.
     */
    val autoUpdateCheck: Boolean = true,
    /** When a check for updates last got an answer (epoch millis). */
    val updateCheckedAt: Long? = null,
    /** The version the update pop-up last showed, and when (epoch millis). */
    val updateOfferedVersion: String? = null,
    val updateOfferedAt: Long? = null,
    /** The newest version the "Update MNYBOXD" notification has been sent for (once per version). */
    val updateNotifiedVersion: String? = null,
    /**
     * Credit card tools: bills, due dates, reminders and the Credit cards page. Off until the user
     * turns it on; cards stay ordinary accounts either way.
     */
    val cardsEnabled: Boolean = false,
    /** Which reminders cards get, and when. */
    val cardAlerts: CardAlertSettings = CardAlertSettings(),
    /** Warn once a card has used this percent of its limit; null = never. */
    val cardLimitAlert: Int? = CardRules.DEFAULT_LIMIT_ALERT,
    /** Show a pop-up on Home when a bill is due within [cardPopupDays] days or overdue. */
    val cardPopup: Boolean = true,
    val cardPopupDays: Int = CardRules.DEFAULT_POPUP_DAYS,
    /** The day ("2026-12-22") Home last showed the card bill pop-up; at most once a day. */
    val cardPopupShownDay: String? = null,
    /** Show the credit cards summary on Home. */
    val cardsOnHome: Boolean = true,
    /** Which optional features are on (Settings → Features); missing ones use [Feature.default]. */
    val features: Map<Feature, Boolean> = emptyMap(),
    /** App lock: a PIN (stored only as a salted PBKDF2 hash, see AppLock) and, optionally, fingerprint or face. */
    val appLockPin: String? = null,
    val appLockBiometric: Boolean = true,
    /** Lock again once MNYBOXD has been in the background this many seconds (0 = straight away). */
    val appLockAfterSeconds: Int = 0,
    /** Wrong PINs in a row, and until when PIN entry is paused: kept so closing MNYBOXD doesn't reset them. */
    val appLockFailures: Int = 0,
    val appLockWaitUntil: Long = 0,
    /** The month ("2026-11") the last monthly recap notification was about. */
    val recapNotifiedMonth: String? = null,
    /** The rupee rate last typed for each currency ("USD" → "83.25"). */
    val currencyRates: Map<String, String> = emptyMap(),
    /** The balance of the account used, printed at the foot of each new bill. */
    val billBalance: Boolean = true,
    /** How fast a bill prints, and how long it stays before it files itself. */
    val billSpeed: BillSpeed = BillSpeed.NORMAL,
    val billStay: BillStay = BillStay.NORMAL,
    /** Cover balances on Home, in Accounts, in Quick Add and on bills. */
    val hideBalances: Boolean = false,
    /** Money forecast: warn when the balance is heading below this, and count everyday spending. */
    val forecastLowPaise: Long = ForecastPrefs.DEFAULT_LOW,
    val forecastEveryday: Boolean = true,
    val autoBackup: AutoBackupSettings = AutoBackupSettings(),
) {
    fun has(feature: Feature): Boolean = features[feature] ?: feature.default
    val appLockOn: Boolean get() = appLockPin != null
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = StableNames.PREFERENCES_FILE)

/** Dark → the default (Mono), Light → Light, System stays System. Missing → the default. */
internal fun legacyTheme(name: String?): ThemeChoice =
    when (name?.let { n -> LegacyThemeMode.entries.firstOrNull { it.name == n } }) {
        LegacyThemeMode.LIGHT -> ThemeChoice.LIGHT
        LegacyThemeMode.SYSTEM -> ThemeChoice.SYSTEM
        LegacyThemeMode.DARK, null -> ThemeChoice.DEFAULT
    }

class PreferencesRepository(private val context: Context) {
    private object Keys {
        val legacyTheme = stringPreferencesKey("theme_mode")
        // 2.2 replaced MNYBOXD's design: everyone starts on the new look (Mono) once, so themes
        // picked before then are read from the old key no longer. Pick a theme again to keep it.
        val theme = stringPreferencesKey("app_theme_v3")
        val onboarding = booleanPreferencesKey("onboarding_done")
        val voiceDisclosure = booleanPreferencesKey("voice_disclosure_accepted")
        val secureScreen = booleanPreferencesKey("secure_screen")
        val lastAccount = longPreferencesKey("last_account_id")
        val lastChannel = stringPreferencesKey("last_channel")
        val lastProvider = stringPreferencesKey("last_provider")
        val dockOrder = stringPreferencesKey("dock_order")
        val updateAvailable = stringPreferencesKey("update_available")
        val checkInEnabled = booleanPreferencesKey("checkin_enabled")
        val checkInHandledDay = stringPreferencesKey("checkin_handled_day")
        val budgetAlerts = booleanPreferencesKey("budget_alerts")
        val budgetSeen = stringPreferencesKey("budget_alerts_seen")
        val monthStart = intPreferencesKey("month_start")
        val loanReminders = booleanPreferencesKey("loan_reminders")
        val loansReminded = stringPreferencesKey("loans_reminded")
        val notificationPermissionAsked = booleanPreferencesKey("notification_permission_asked")
        val lastBackupAt = longPreferencesKey("last_backup_at")
        val dataSafetyShownAt = longPreferencesKey("data_safety_shown_at")
        val dataSafetySince = longPreferencesKey("data_safety_since")
        val tourPending = booleanPreferencesKey("tour_pending")
        val billsEnabled = booleanPreferencesKey("bills_enabled")
        val autoUpdateCheck = booleanPreferencesKey("auto_update_check")
        val updateCheckedAt = longPreferencesKey("update_checked_at")
        val updateOfferedVersion = stringPreferencesKey("update_offered_version")
        val updateOfferedAt = longPreferencesKey("update_offered_at")
        val updateNotifiedVersion = stringPreferencesKey("update_notified_version")
        val cardsEnabled = booleanPreferencesKey("cards_enabled")
        val cardDays = stringPreferencesKey("card_reminder_days")
        val cardOnStatement = booleanPreferencesKey("card_statement_alert")
        val cardOverdue = booleanPreferencesKey("card_overdue_alert")
        val cardHour = intPreferencesKey("card_reminder_hour")
        /** Percent, or 0 for never. */
        val cardLimitAlert = intPreferencesKey("card_limit_alert")
        val cardPopup = booleanPreferencesKey("card_popup")
        val cardPopupDays = intPreferencesKey("card_popup_days")
        val cardPopupShownDay = stringPreferencesKey("card_popup_shown_day")
        val cardsOnHome = booleanPreferencesKey("cards_on_home")
        val features = Feature.entries.associateWith { booleanPreferencesKey("feature_${it.key}") }
        val appLockPin = stringPreferencesKey("app_lock_pin")
        val appLockBiometric = booleanPreferencesKey("app_lock_biometric")
        val appLockAfter = intPreferencesKey("app_lock_after_seconds")
        val appLockFailures = intPreferencesKey("app_lock_failures")
        val appLockWaitUntil = longPreferencesKey("app_lock_wait_until")
        val recapNotifiedMonth = stringPreferencesKey("recap_notified_month")
        val currencyRates = stringPreferencesKey("currency_rates")
        val billBalance = booleanPreferencesKey("bill_balance")
        val billSpeed = stringPreferencesKey("bill_speed")
        val billStay = stringPreferencesKey("bill_stay")
        val hideBalances = booleanPreferencesKey("hide_balances")
        val forecastLow = longPreferencesKey("forecast_low_paise")
        val forecastEveryday = booleanPreferencesKey("forecast_everyday")
        val backupFolder = stringPreferencesKey("auto_backup_folder")
        val backupFolderName = stringPreferencesKey("auto_backup_folder_name")
        val backupPassword = stringPreferencesKey("auto_backup_password")
        val backupEvery = stringPreferencesKey("auto_backup_every")
        val backupKeep = intPreferencesKey("auto_backup_keep")
        val backupAt = longPreferencesKey("auto_backup_at")
        val backupFingerprint = stringPreferencesKey("auto_backup_fingerprint")
        val backupFiles = stringPreferencesKey("auto_backup_files")
        val backupProblem = stringPreferencesKey("auto_backup_problem")
    }

    /** "0,1,3" → {0, 1, 3}, keeping only the offered choices; "" is no days-before reminders. */
    internal fun parseDays(raw: String?): Set<Int> = raw?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
        ?.filter { it in CardAlertSettings.DAY_CHOICES }?.toSet() ?: CardAlertSettings.DEFAULT_DAYS

    val preferences: Flow<UserPreferences> = context.dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { p ->
            UserPreferences(
                theme = ThemeChoice.parse(p[Keys.theme]) ?: legacyTheme(p[Keys.legacyTheme]),
                onboardingDone = p[Keys.onboarding] ?: false,
                voiceDisclosureAccepted = p[Keys.voiceDisclosure] ?: false,
                secureScreen = p[Keys.secureScreen] ?: false,
                lastAccountId = p[Keys.lastAccount],
                lastChannel = p[Keys.lastChannel]?.let { runCatching { PaymentChannel.valueOf(it) }.getOrNull() },
                lastProvider = p[Keys.lastProvider]?.let { runCatching { PaymentProvider.valueOf(it) }.getOrNull() },
                dockOrder = DockOrder.parse(p[Keys.dockOrder]),
                updateAvailable = p[Keys.updateAvailable],
                checkInEnabled = p[Keys.checkInEnabled] ?: true,
                checkInHandledDay = p[Keys.checkInHandledDay],
                budgetAlerts = p[Keys.budgetAlerts] ?: true,
                budgetSeen = p[Keys.budgetSeen],
                monthStart = MonthStart.of(p[Keys.monthStart]),
                loanReminders = p[Keys.loanReminders] ?: true,
                loansReminded = p[Keys.loansReminded],
                notificationPermissionAsked = p[Keys.notificationPermissionAsked] ?: false,
                lastBackupAt = p[Keys.lastBackupAt],
                dataSafetyShownAt = p[Keys.dataSafetyShownAt],
                dataSafetySince = p[Keys.dataSafetySince],
                tourPending = p[Keys.tourPending] ?: false,
                billsEnabled = p[Keys.billsEnabled] ?: true,
                autoUpdateCheck = p[Keys.autoUpdateCheck] ?: true,
                updateCheckedAt = p[Keys.updateCheckedAt],
                updateOfferedVersion = p[Keys.updateOfferedVersion],
                updateOfferedAt = p[Keys.updateOfferedAt],
                updateNotifiedVersion = p[Keys.updateNotifiedVersion],
                cardsEnabled = p[Keys.cardsEnabled] ?: false,
                cardAlerts = CardAlertSettings(
                    daysBefore = parseDays(p[Keys.cardDays]),
                    onStatement = p[Keys.cardOnStatement] ?: true,
                    overdue = p[Keys.cardOverdue] ?: true,
                    hour = p[Keys.cardHour]?.takeIf { it in 0..23 } ?: CardAlertSettings.DEFAULT_HOUR,
                ),
                cardLimitAlert = when (val v = p[Keys.cardLimitAlert]) {
                    null -> CardRules.DEFAULT_LIMIT_ALERT
                    0 -> null
                    else -> v.takeIf { it in CardRules.LIMIT_ALERT_CHOICES } ?: CardRules.DEFAULT_LIMIT_ALERT
                },
                cardPopup = p[Keys.cardPopup] ?: true,
                cardPopupDays = p[Keys.cardPopupDays]?.takeIf { it in CardRules.POPUP_DAY_CHOICES } ?: CardRules.DEFAULT_POPUP_DAYS,
                cardPopupShownDay = p[Keys.cardPopupShownDay],
                cardsOnHome = p[Keys.cardsOnHome] ?: true,
                features = Keys.features.mapNotNull { (f, key) -> p[key]?.let { f to it } }.toMap(),
                appLockPin = p[Keys.appLockPin],
                appLockBiometric = p[Keys.appLockBiometric] ?: true,
                appLockAfterSeconds = p[Keys.appLockAfter]?.takeIf { it >= 0 } ?: 0,
                appLockFailures = p[Keys.appLockFailures]?.coerceAtLeast(0) ?: 0,
                appLockWaitUntil = p[Keys.appLockWaitUntil] ?: 0,
                recapNotifiedMonth = p[Keys.recapNotifiedMonth],
                currencyRates = io.github.sharveshar.mnyboxd.domain.currency.Currencies.parseRates(p[Keys.currencyRates]),
                billBalance = p[Keys.billBalance] ?: true,
                billSpeed = BillSpeed.entries.firstOrNull { it.name == p[Keys.billSpeed] } ?: BillSpeed.NORMAL,
                billStay = BillStay.entries.firstOrNull { it.name == p[Keys.billStay] } ?: BillStay.NORMAL,
                hideBalances = p[Keys.hideBalances] ?: false,
                forecastLowPaise = p[Keys.forecastLow]?.takeIf { it >= 0 } ?: ForecastPrefs.DEFAULT_LOW,
                forecastEveryday = p[Keys.forecastEveryday] ?: true,
                autoBackup = AutoBackupSettings(
                    folder = p[Keys.backupFolder],
                    folderName = p[Keys.backupFolderName].orEmpty(),
                    password = p[Keys.backupPassword],
                    every = BackupEvery.entries.firstOrNull { it.name == p[Keys.backupEvery] } ?: BackupEvery.DAILY,
                    keep = p[Keys.backupKeep]?.takeIf { it in AutoBackupSettings.KEEP_CHOICES } ?: AutoBackupSettings.DEFAULT_KEEP,
                    lastAt = p[Keys.backupAt],
                    fingerprint = p[Keys.backupFingerprint],
                    files = p[Keys.backupFiles]?.split('\n')?.filter { it.isNotBlank() }.orEmpty(),
                    problem = p[Keys.backupProblem],
                ),
            )
        }

    suspend fun setTheme(choice: ThemeChoice) {
        context.dataStore.edit {
            it[Keys.theme] = choice.name
            it.remove(Keys.legacyTheme)
        }
        ThemeCache.write(context, choice)
    }

    /**
     * Resets every preference to its default (part of Settings → Reset MNYBOXD). The next read
     * shows onboarding again. Theme cache is cleared too so the next launch starts on the default.
     */
    suspend fun clearAll() {
        context.dataStore.edit { it.clear() }
        ThemeCache.clear(context)
    }
    suspend fun setOnboardingDone() = context.dataStore.edit { it[Keys.onboarding] = true }
    suspend fun setVoiceDisclosureAccepted() = context.dataStore.edit { it[Keys.voiceDisclosure] = true }
    suspend fun setSecureScreen(enabled: Boolean) = context.dataStore.edit { it[Keys.secureScreen] = enabled }
    /** A check for updates got an answer: [version] is the newer release it found, or null if there's none. */
    suspend fun setUpdateAvailable(version: String?, checkedAt: Long = System.currentTimeMillis()) = context.dataStore.edit {
        if (version == null) it.remove(Keys.updateAvailable) else it[Keys.updateAvailable] = version
        it[Keys.updateCheckedAt] = checkedAt
    }
    suspend fun setUpdateOffered(version: String, at: Long = System.currentTimeMillis()) = context.dataStore.edit {
        it[Keys.updateOfferedVersion] = version
        it[Keys.updateOfferedAt] = at
    }
    suspend fun setUpdateNotified(version: String) = context.dataStore.edit { it[Keys.updateNotifiedVersion] = version }
    suspend fun setAutoUpdateCheck(enabled: Boolean) = context.dataStore.edit { it[Keys.autoUpdateCheck] = enabled }
    suspend fun setCheckInEnabled(enabled: Boolean) = context.dataStore.edit { it[Keys.checkInEnabled] = enabled }
    suspend fun setCheckInHandledDay(day: String) = context.dataStore.edit { it[Keys.checkInHandledDay] = day }
    suspend fun setBudgetAlerts(on: Boolean) = context.dataStore.edit { it[Keys.budgetAlerts] = on }
    /** Worked out with months starting on [start]; left alone if that has changed since. */
    suspend fun setBudgetSeen(seen: String, start: MonthStart) = context.dataStore.edit { if (MonthStart.of(it[Keys.monthStart]) == start) it[Keys.budgetSeen] = seen }

    /** Budget alerts start from where the new months stand: what was already spent isn't news. */
    suspend fun setMonthStart(start: MonthStart) = context.dataStore.edit {
        if (MonthStart.of(it[Keys.monthStart]) == start) return@edit
        if (start.isCalendar) it.remove(Keys.monthStart) else it[Keys.monthStart] = start.day
        it.remove(Keys.budgetSeen)
    }
    suspend fun setLoanReminders(on: Boolean) = context.dataStore.edit { it[Keys.loanReminders] = on }
    suspend fun setLoansReminded(sent: String) = context.dataStore.edit { it[Keys.loansReminded] = sent }
    suspend fun setNotificationPermissionAsked() = context.dataStore.edit { it[Keys.notificationPermissionAsked] = true }
    suspend fun setLastBackupAt(millis: Long) = context.dataStore.edit { it[Keys.lastBackupAt] = millis }
    suspend fun setDataSafetyShownAt(millis: Long) = context.dataStore.edit { it[Keys.dataSafetyShownAt] = millis }
    /** Starts the Data Safety clock the first time it's checked; later calls change nothing. */
    suspend fun startDataSafetyClock(millis: Long) = context.dataStore.edit { if (it[Keys.dataSafetySince] == null) it[Keys.dataSafetySince] = millis }
    suspend fun setBillsEnabled(enabled: Boolean) = context.dataStore.edit { it[Keys.billsEnabled] = enabled }
    suspend fun setBillBalance(on: Boolean) = context.dataStore.edit { it[Keys.billBalance] = on }
    suspend fun setBillSpeed(speed: BillSpeed) = context.dataStore.edit { it[Keys.billSpeed] = speed.name }
    suspend fun setBillStay(stay: BillStay) = context.dataStore.edit { it[Keys.billStay] = stay.name }
    suspend fun setHideBalances(on: Boolean) = context.dataStore.edit { it[Keys.hideBalances] = on }
    suspend fun setForecastLow(paise: Long) = context.dataStore.edit { it[Keys.forecastLow] = paise.coerceAtLeast(0) }
    suspend fun setForecastEveryday(on: Boolean) = context.dataStore.edit { it[Keys.forecastEveryday] = on }
    /** A new folder starts a new set of files: those in the old one are left alone. */
    suspend fun setBackupFolder(uri: String, name: String) = context.dataStore.edit {
        if (it[Keys.backupFolder] != uri) { it.remove(Keys.backupFiles); it.remove(Keys.backupFingerprint) }
        it[Keys.backupFolder] = uri
        it[Keys.backupFolderName] = name
        it.remove(Keys.backupProblem)
    }
    /** [encrypted] comes from BackupVault. The next run saves a file with the new password. */
    suspend fun setBackupPassword(encrypted: String) = context.dataStore.edit {
        it[Keys.backupPassword] = encrypted
        it.remove(Keys.backupFingerprint)
        it.remove(Keys.backupProblem)
    }
    suspend fun setBackupEvery(every: BackupEvery) = context.dataStore.edit { it[Keys.backupEvery] = every.name }
    suspend fun setBackupKeep(keep: Int) = context.dataStore.edit { it[Keys.backupKeep] = keep }
    /** A run that worked. [saved]: a file was written, so it counts as the latest backup everywhere. */
    suspend fun setBackupDone(at: Long, fingerprint: String, files: List<String>, saved: Boolean) = context.dataStore.edit {
        it[Keys.backupAt] = at
        it[Keys.backupFingerprint] = fingerprint
        it[Keys.backupFiles] = files.joinToString("\n")
        it.remove(Keys.backupProblem)
        if (saved) it[Keys.lastBackupAt] = at
    }
    suspend fun setBackupProblem(problem: String) = context.dataStore.edit { it[Keys.backupProblem] = problem }
    /** Automatic backup off. Its files stay where they are. */
    suspend fun clearAutoBackup() = context.dataStore.edit { p ->
        listOf(Keys.backupFolder, Keys.backupFolderName, Keys.backupPassword, Keys.backupFingerprint, Keys.backupFiles, Keys.backupProblem).forEach { p.remove(it) }
        p.remove(Keys.backupAt)
    }
    suspend fun setCardsEnabled(enabled: Boolean) = context.dataStore.edit { it[Keys.cardsEnabled] = enabled }
    suspend fun setCardReminderDays(days: Set<Int>) = context.dataStore.edit {
        it[Keys.cardDays] = days.filter { d -> d in CardAlertSettings.DAY_CHOICES }.sorted().joinToString(",")
    }
    suspend fun setCardStatementAlert(on: Boolean) = context.dataStore.edit { it[Keys.cardOnStatement] = on }
    suspend fun setCardOverdueAlert(on: Boolean) = context.dataStore.edit { it[Keys.cardOverdue] = on }
    suspend fun setCardReminderHour(hour: Int) = context.dataStore.edit { it[Keys.cardHour] = hour.coerceIn(0, 23) }
    /** [percent] null turns the limit warning off. */
    suspend fun setCardLimitAlert(percent: Int?) = context.dataStore.edit { it[Keys.cardLimitAlert] = percent ?: 0 }
    suspend fun setCardPopup(on: Boolean) = context.dataStore.edit { it[Keys.cardPopup] = on }
    suspend fun setCardPopupDays(days: Int) = context.dataStore.edit { it[Keys.cardPopupDays] = days }
    suspend fun setCardPopupShownDay(day: String) = context.dataStore.edit { it[Keys.cardPopupShownDay] = day }
    suspend fun setCardsOnHome(on: Boolean) = context.dataStore.edit { it[Keys.cardsOnHome] = on }
    suspend fun setFeature(feature: Feature, on: Boolean) = context.dataStore.edit { it[Keys.features.getValue(feature)] = on }
    /** [pinHash] from AppLock.hash; null switches the lock off. */
    /** A new PIN (or none) starts with no wrong attempts. */
    suspend fun setAppLockPin(pinHash: String?) = context.dataStore.edit {
        if (pinHash != null) it[Keys.appLockPin] = pinHash else it.remove(Keys.appLockPin)
        it.remove(Keys.appLockFailures)
        it.remove(Keys.appLockWaitUntil)
    }
    suspend fun setAppLockBiometric(on: Boolean) = context.dataStore.edit { it[Keys.appLockBiometric] = on }
    suspend fun setAppLockAttempts(failures: Int, waitUntil: Long) = context.dataStore.edit {
        it[Keys.appLockFailures] = failures
        it[Keys.appLockWaitUntil] = waitUntil
    }
    suspend fun setAppLockAfter(seconds: Int) = context.dataStore.edit { it[Keys.appLockAfter] = seconds.coerceAtLeast(0) }
    suspend fun rememberRate(code: String, rate: String) = context.dataStore.edit {
        val all = io.github.sharveshar.mnyboxd.domain.currency.Currencies.parseRates(it[Keys.currencyRates]) + (code to rate.trim())
        it[Keys.currencyRates] = io.github.sharveshar.mnyboxd.domain.currency.Currencies.serializeRates(all)
    }
    suspend fun setRecapNotified(month: String) = context.dataStore.edit { it[Keys.recapNotifiedMonth] = month }
    suspend fun setTourPending(pending: Boolean) = context.dataStore.edit { it[Keys.tourPending] = pending }

    /** Saves the dock's tab order, normalised so every tab is stored exactly once. */
    suspend fun setDockOrder(order: List<AppTab>) {
        val normalised = DockOrder.parse(DockOrder.serialize(order))
        context.dataStore.edit { it[Keys.dockOrder] = DockOrder.serialize(normalised) }
    }

    suspend fun rememberPaymentChoice(accountId: Long, channel: PaymentChannel?, provider: PaymentProvider?) =
        context.dataStore.edit {
            it[Keys.lastAccount] = accountId
            if (channel != null) it[Keys.lastChannel] = channel.name else it.remove(Keys.lastChannel)
            if (provider != null) it[Keys.lastProvider] = provider.name else it.remove(Keys.lastProvider)
        }
}
