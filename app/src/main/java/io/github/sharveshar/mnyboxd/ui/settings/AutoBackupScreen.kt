// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.data.backup.AutoBackup
import io.github.sharveshar.mnyboxd.data.backup.BackupCodec
import io.github.sharveshar.mnyboxd.data.backup.PickedFolder
import io.github.sharveshar.mnyboxd.data.prefs.AutoBackupSettings
import io.github.sharveshar.mnyboxd.data.prefs.BackupEvery
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.components.PrimaryButton
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

class AutoBackupViewModel(private val container: AppContainer) : ViewModel() {
    private val prefs = container.preferences
    val settings: StateFlow<AutoBackupSettings?> = prefs.preferences.map { it.autoBackup }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    fun setPassword(password: CharArray, then: () -> Unit) {
        viewModelScope.launch {
            val stored = withContext(Dispatchers.IO) { runCatching { container.backupVault.lock(password) }.getOrNull() }
            password.fill('\u0000')
            if (stored == null) { _message.value = "This phone couldn't store the password safely, so automatic backup can't be switched on."; return@launch }
            prefs.setBackupPassword(stored)
            if (prefs.preferences.first().autoBackup.on) backUp() else then()
        }
    }

    fun setFolder(uri: Uri) {
        viewModelScope.launch {
            val old = prefs.preferences.first().autoBackup.folder
            val name = withContext(Dispatchers.IO) { runCatching { PickedFolder.keep(container.context, uri) }.getOrNull() }
            if (name == null) { _message.value = "MNYBOXD couldn't get lasting access to that folder. Choose another one."; return@launch }
            prefs.setBackupFolder(uri.toString(), name)
            if (old != uri.toString()) PickedFolder.release(container.context, old)
            backUp()
        }
    }

    fun setEvery(e: BackupEvery) = viewModelScope.launch { prefs.setBackupEvery(e) }
    fun setKeep(n: Int) = viewModelScope.launch { prefs.setBackupKeep(n) }
    fun backUpNow() = viewModelScope.launch { backUp() }
    fun turnOff() = viewModelScope.launch { container.stopAutoBackup(); _message.value = "Automatic backup is off. The files it saved are still in the folder." }

    private suspend fun backUp() {
        if (_busy.value) return
        _busy.value = true
        _message.value = null
        try {
            _message.value = when (container.autoBackup.run(container.repositories.backup, now = true)) {
                AutoBackup.Outcome.SAVED -> "Backup saved."
                AutoBackup.Outcome.NOTHING_TO_SAVE -> "There's nothing to back up yet. The first backup is saved once you've added a transaction."
                else -> null
            }
        } finally {
            _busy.value = false
        }
    }
}

object AutoBackupWords {
    /** The line under Settings → Automatic backup. */
    fun status(s: AutoBackupSettings): String = when {
        !s.on -> "Off. Save an encrypted backup by itself, every day or week"
        s.problem != null -> "Needs a look: the last backup couldn't be saved"
        s.lastAt == null -> "On, to ${s.folderName}"
        else -> "On, to ${s.folderName}. Last backup ${at(s.lastAt)}"
    }

    fun at(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(Formats.dateTime)
}

/** Settings → Automatic backup. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoBackupScreen(viewModel: AutoBackupViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    var asking by remember { mutableStateOf(false) }
    val anchor = rememberOriginAnchor()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) viewModel.setFolder(uri) }
    fun pick() { runCatching { picker.launch(null) } }

    SubScreen("Automatic backup", onBack) {
        val s = settings ?: return@SubScreen
        val colors = Mnyboxd.colors
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            SectionCard(Modifier.padding(horizontal = Space.gutter, vertical = Space.sm), padding = Space.xl) {
                Text(
                    when { busy -> "Backing up…"; !s.on -> "Off"; s.problem != null -> "Not working"; else -> "On" },
                    style = MaterialTheme.typography.titleLarge,
                    color = if (s.on && s.problem != null) colors.negative else MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(Space.xs))
                Text(
                    when {
                        s.on && s.problem != null -> s.problem
                        s.on && s.lastAt != null -> "Last backup ${AutoBackupWords.at(s.lastAt)}, in ${s.folderName}."
                        s.on -> "The first backup is saved once you've added a transaction."
                        else -> "MNYBOXD keeps everything only on this phone. Pick a password and a folder once, and it saves an encrypted backup there by itself."
                    },
                    style = MaterialTheme.typography.bodyMedium, color = colors.muted,
                )
                message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = Space.sm).semantics { liveRegion = LiveRegionMode.Polite }) }
                if (!s.on) {
                    Spacer(Modifier.height(Space.lg))
                    PrimaryButton(if (s.password == null) "Set it up" else "Choose a folder", onClick = { if (s.password == null) asking = true else pick() }, modifier = Modifier.originAnchor(anchor))
                }
            }
            if (s.on) {
                SettingsLink(Icons.Rounded.Backup, "Back up now", if (busy) "Working on it" else "Save a fresh copy straight away") { viewModel.backUpNow() }
                Group("How often")
                FlowRow(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    BackupEvery.entries.forEach { e -> SelectChip(s.every == e, e.label, { viewModel.setEvery(e) }) }
                }
                Group("Backups to keep")
                FlowRow(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    AutoBackupSettings.KEEP_CHOICES.forEach { n -> SelectChip(s.keep == n, "Last $n", { viewModel.setKeep(n) }) }
                }
                Group("Where and how")
                SettingsLink(Icons.Rounded.Folder, "Folder", s.folderName) { pick() }
                Column(Modifier.originAnchor(anchor)) { SettingsLink(Icons.Rounded.Password, "Change password", "For new backups. Older files keep the password they were made with") { asking = true } }
                SettingsLink(Icons.Rounded.CloudOff, "Turn off", "The files already saved stay in the folder") { viewModel.turnOff() }
            }
            Text(
                "Keep the password somewhere safe: without it no one can open a backup, and MNYBOXD can't show it to you. It's stored on this phone, encrypted with a key that never leaves it.\n\n" +
                    "A folder on this phone is lost with the phone. Pick one that a cloud or sync app copies elsewhere, or a memory card.\n\n" +
                    "To restore, use Settings → Import backup. A day when nothing changed saves no new file.",
                style = MaterialTheme.typography.bodySmall, color = colors.muted,
                modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.lg),
            )
        }
    }
    PasswordPopup(
        visible = asking, anchor = anchor, title = "Backup password",
        body = "At least ${BackupCodec.MIN_PASSWORD_LENGTH} characters. You'll need it to restore, so write it down somewhere safe.",
        confirm = true, action = "Continue", onDismiss = { asking = false },
    ) { pwd -> asking = false; viewModel.setPassword(pwd) { pick() } }
}
