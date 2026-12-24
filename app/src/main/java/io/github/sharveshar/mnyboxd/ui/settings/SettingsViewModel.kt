// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.settings

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import io.github.sharveshar.mnyboxd.data.prefs.BillStay
import io.github.sharveshar.mnyboxd.data.prefs.BillSpeed
import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.DebugTools
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.data.backup.BackupCodec
import io.github.sharveshar.mnyboxd.data.backup.BackupFormatException
import io.github.sharveshar.mnyboxd.data.backup.BackupPasswordException
import io.github.sharveshar.mnyboxd.data.backup.BackupValidation
import io.github.sharveshar.mnyboxd.data.backup.BackupValidator
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.data.prefs.UserPreferences
import io.github.sharveshar.mnyboxd.domain.insights.Insights
import io.github.sharveshar.mnyboxd.domain.insights.range
import io.github.sharveshar.mnyboxd.ui.common.Today
import io.github.sharveshar.mnyboxd.ui.theme.ThemeChoice
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStreamWriter
import kotlinx.coroutines.ExperimentalCoroutinesApi

sealed interface BackupFlow {
    data object Idle : BackupFlow
    data class Working(val label: String) : BackupFlow
    /** A decrypted, fully validated backup awaiting the user's explicit confirmation. */
    data class ConfirmRestore(val validation: BackupValidation.Valid) : BackupFlow
}

class SettingsViewModel(
    private val repos: Repositories,
    private val prefs: PreferencesRepository,
    private val resolver: ContentResolver,
) : ViewModel() {
    val preferences: StateFlow<UserPreferences> = prefs.preferences.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserPreferences())

    private val _flow = MutableStateFlow<BackupFlow>(BackupFlow.Idle)
    val flow: StateFlow<BackupFlow> = _flow.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Password held only between the password prompt and the file picker result. */
    private var pendingPassword: CharArray? = null

    val debugToolsAvailable = DebugTools.available

    fun setTheme(choice: ThemeChoice) = viewModelScope.launch { prefs.setTheme(choice) }

    /** This month's real spending, shown in the theme previews (null until loaded). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val monthSpend: StateFlow<Long?> = combine(Today.date, repos.monthStart) { today, start -> start.range(start.monthOf(today), ZoneId.systemDefault()) }
        .flatMapLatest(repos.transactions::observeSpendRecords)
        .map { Insights.netSpend(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    fun setSecureScreen(enabled: Boolean) = viewModelScope.launch { prefs.setSecureScreen(enabled) }
    fun setMonthStart(start: MonthStart) = viewModelScope.launch { prefs.setMonthStart(start) }
    fun setBudgetAlerts(on: Boolean) = viewModelScope.launch { prefs.setBudgetAlerts(on) }
    fun setLoanReminders(on: Boolean) = viewModelScope.launch { prefs.setLoanReminders(on) }
    fun setBillsEnabled(enabled: Boolean) = viewModelScope.launch { prefs.setBillsEnabled(enabled) }
    fun setBillBalance(on: Boolean) = viewModelScope.launch { prefs.setBillBalance(on) }
    fun setBillSpeed(speed: BillSpeed) = viewModelScope.launch { prefs.setBillSpeed(speed) }
    fun setBillStay(stay: BillStay) = viewModelScope.launch { prefs.setBillStay(stay) }
    fun setHideBalances(on: Boolean) = viewModelScope.launch { prefs.setHideBalances(on) }
    fun setCardsEnabled(enabled: Boolean) = viewModelScope.launch { prefs.setCardsEnabled(enabled) }
    fun setAutoUpdateCheck(enabled: Boolean) = viewModelScope.launch { prefs.setAutoUpdateCheck(enabled) }
    fun consumeMessage() { _message.value = null }

    fun holdPassword(password: CharArray) {
        clearPassword()
        pendingPassword = password
    }

    fun clearPassword() {
        pendingPassword?.fill('\u0000')
        pendingPassword = null
    }

    suspend fun markNotificationPermissionAsked() = prefs.setNotificationPermissionAsked()

    fun exportTo(uri: Uri) {
        val password = pendingPassword ?: run { _message.value = "Export cancelled"; return }
        pendingPassword = null
        _flow.value = BackupFlow.Working("Encrypting backup…")
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.Default) { BackupCodec.encrypt(repos.backup.snapshot(), password) }
                withContext(Dispatchers.IO) {
                    resolver.openOutputStream(uri, "wt")?.use { it.write(bytes); it.flush() } ?: throw IOException("Could not open file")
                }
                // The file is written: this backup counts for the Data Safety reminder.
                runCatching { prefs.setLastBackupAt(System.currentTimeMillis()) }
                val left = repos.backup.receiptsLeftOut
                _message.value = "Encrypted backup saved. Keep the password safe: without it the backup can't be opened." +
                    if (left > 0) " $left older receipt ${if (left == 1) "photo" else "photos"} didn't fit and stay only on this phone." else ""
            } catch (e: IOException) {
                _message.value = "Couldn't write the backup. Check there's enough free space and try again."
            } catch (e: Exception) {
                _message.value = "Backup failed. Nothing was changed."
            } finally {
                password.fill('\u0000')
                _flow.value = BackupFlow.Idle
            }
        }
    }

    fun readBackup(uri: Uri) {
        val password = pendingPassword ?: run { _message.value = "Restore cancelled"; return }
        pendingPassword = null
        _flow.value = BackupFlow.Working("Checking backup…")
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    resolver.openInputStream(uri)?.use { BackupCodec.readBounded(it) } ?: throw IOException("Could not open file")
                }
                val snapshot = withContext(Dispatchers.Default) { BackupCodec.decrypt(bytes, password) }
                when (val v = BackupValidator.validate(snapshot)) {
                    is BackupValidation.Valid -> _flow.value = BackupFlow.ConfirmRestore(v)
                    is BackupValidation.Invalid -> {
                        _flow.value = BackupFlow.Idle
                        _message.value = "This backup failed its integrity checks and wasn't restored: ${v.problems.first()}"
                    }
                }
            } catch (e: BackupPasswordException) {
                _flow.value = BackupFlow.Idle
                _message.value = "Wrong password, or the file has been changed. Nothing was restored."
            } catch (e: BackupFormatException) {
                _flow.value = BackupFlow.Idle
                _message.value = e.message ?: "That file isn't a MNYBOXD backup."
            } catch (e: Exception) {
                _flow.value = BackupFlow.Idle
                _message.value = "Couldn't read that file. Nothing was restored."
            } finally {
                password.fill('\u0000')
            }
        }
    }

    fun confirmRestore() {
        val pending = _flow.value as? BackupFlow.ConfirmRestore ?: return
        _flow.value = BackupFlow.Working("Restoring…")
        viewModelScope.launch {
            try {
                repos.backup.restore(pending.validation)
                _message.value = "Backup restored."
            } catch (e: Exception) {
                _message.value = "Restore failed and was rolled back. Your existing data is unchanged."
            } finally {
                _flow.value = BackupFlow.Idle
            }
        }
    }

    fun cancelRestore() { _flow.value = BackupFlow.Idle }

    fun exportCsv(uri: Uri) {
        _flow.value = BackupFlow.Working("Exporting CSV…")
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val out = resolver.openOutputStream(uri, "wt") ?: throw IOException("Could not open file")
                    OutputStreamWriter(out, Charsets.UTF_8).use { w -> repos.backup.exportCsv(w) }
                }
                _message.value = "CSV exported. This file is not encrypted; store it carefully."
            } catch (e: Exception) {
                _message.value = "CSV export failed. Check free space and try again."
            } finally {
                _flow.value = BackupFlow.Idle
            }
        }
    }

    fun loadSampleData() {
        viewModelScope.launch {
            _message.value = DebugTools.loadSampleData(repos)
        }
    }

    override fun onCleared() {
        clearPassword()
    }
}
