// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.backup

import kotlinx.coroutines.NonCancellable
import io.github.sharveshar.mnyboxd.data.prefs.AutoBackupSettings
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Saves an encrypted backup to the user's folder every day or week, by itself, and keeps the last
 * few. The file is the same kind Export backup makes, and Import backup restores it.
 *
 * It's careful with what's already there: a new file is written and read back before an old one
 * goes, it deletes only files it made itself, and it never saves a phone with no transactions,
 * so emptying MNYBOXD can't push out good backups.
 */
class AutoBackup(
    private val prefs: PreferencesRepository,
    private val folder: BackupFolder,
    private val vault: BackupVault,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val iterations: Int = BackupCodec.DEFAULT_ITERATIONS,
) {
    enum class Outcome { OFF, NOT_DUE, NOTHING_TO_SAVE, UNCHANGED, SAVED, FAILED }

    private val running = Mutex()

    /** [now]: the user asked, so save whether or not it's due or anything changed. */
    suspend fun run(backup: BackupRepository, now: Boolean = false): Outcome = running.withLock {
        withContext(Dispatchers.IO) {
            val s = prefs.preferences.first().autoBackup
            if (!s.on) return@withContext Outcome.OFF
            if (!now && !isDue(s, today())) return@withContext Outcome.NOT_DUE
            try {
                save(backup, s, now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                fail("Couldn't save to ${s.folderName}. Check the folder is still there and has space, or choose it again.")
            } catch (e: Exception) {
                fail("The backup couldn't be made. MNYBOXD will try again.")
            }
        }
    }

    private suspend fun save(backup: BackupRepository, s: AutoBackupSettings, now: Boolean): Outcome {
        val snapshot = backup.snapshot()
        if (snapshot.transactions.isEmpty()) return Outcome.NOTHING_TO_SAVE
        val print = fingerprint(snapshot)
        val newest = s.files.firstOrNull()
        if (!now && print == s.fingerprint && newest != null && folder.exists(newest)) {
            prefs.setBackupDone(clock(), print, s.files, saved = false)
            return Outcome.UNCHANGED
        }
        val password = vault.unlock(s.password!!) ?: return fail("The backup password can't be read on this phone any more. Set it again.")
        val bytes = try {
            BackupCodec.encrypt(snapshot, password, iterations)
        } finally {
            password.fill('\u0000')
        }
        val file = folder.create(s.folder!!, name())
        try {
            folder.write(file, bytes)
            if (!folder.read(file).contentEquals(bytes)) throw IOException("The file didn't read back the same")
        } catch (e: Throwable) {
            // Never leave half a backup behind.
            folder.delete(file)
            throw e
        }
        // The new file is safe: now the oldest of its own can go.
        // Recorded even if Android stops the job right here, or the file would never be tidied up.
        withContext(NonCancellable) {
            val files = listOf(file) + s.files
            prefs.setBackupDone(clock(), print, files.take(s.keep), saved = true)
            files.drop(s.keep).forEach(folder::delete)
        }
        return Outcome.SAVED
    }

    private suspend fun fail(problem: String): Outcome {
        prefs.setBackupProblem(problem)
        return Outcome.FAILED
    }

    private fun today(): LocalDate = Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate()
    private fun name() = "mnyboxd-auto-" + Instant.ofEpochMilli(clock()).atZone(zone()).format(STAMP) + "." + BackupCodec.EXTENSION

    /** Due after [AutoBackupSettings.every], counted in calendar days; a run that failed is due again at once. */
    fun isDue(s: AutoBackupSettings, today: LocalDate): Boolean {
        if (s.problem != null || s.fingerprint == null || s.lastAt == null) return true
        val last = Instant.ofEpochMilli(s.lastAt).atZone(zone()).toLocalDate()
        return ChronoUnit.DAYS.between(last, today) !in 0 until s.every.days.toLong()
    }

    companion object {
        private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")

        /** The same for the same data, whenever it's made. */
        fun fingerprint(s: BackupSnapshot): String =
            MessageDigest.getInstance("SHA-256").digest(BackupCodec.json.encodeToString(BackupSnapshot.serializer(), s.copy(createdAt = 0)).toByteArray())
                .joinToString("") { "%02x".format(it) }
    }
}
