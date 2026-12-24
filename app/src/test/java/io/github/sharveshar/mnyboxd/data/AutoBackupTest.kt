// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.backup.AutoBackup
import io.github.sharveshar.mnyboxd.data.backup.AutoBackup.Outcome
import io.github.sharveshar.mnyboxd.data.backup.BackupCodec
import io.github.sharveshar.mnyboxd.data.backup.BackupFolder
import io.github.sharveshar.mnyboxd.data.backup.BackupRepository
import io.github.sharveshar.mnyboxd.data.backup.BackupVault
import io.github.sharveshar.mnyboxd.data.prefs.AutoBackupSettings
import io.github.sharveshar.mnyboxd.data.prefs.BackupEvery
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.TransactionRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes

/** When the automatic backup runs, what it saves, and above all what it never deletes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AutoBackupTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    @get:Rule val tmp = TemporaryFolder()

    /** A folder in memory that can be made to fail the way a real one does. */
    private class FakeFolder : BackupFolder {
        val files = LinkedHashMap<String, ByteArray>()
        var gone = false
        var damages = false
        override fun create(folder: String, name: String): String {
            if (gone) throw IOException("gone")
            return "$folder/$name".also { files[it] = ByteArray(0) }
        }
        override fun write(file: String, bytes: ByteArray) { files[file] = if (damages) bytes.copyOf(bytes.size / 2) else bytes }
        override fun read(file: String) = files.getValue(file)
        override fun exists(file: String) = file in files
        override fun delete(file: String) { files.remove(file) }
    }

    /** Stands in for the Android Keystore, which unit tests don't have. */
    private class FakeVault : BackupVault {
        var broken = false
        override fun lock(password: CharArray) = password.concatToString().reversed()
        override fun unlock(stored: String) = if (broken) null else stored.reversed().toCharArray()
        override fun forget() { broken = true }
    }

    private val zone = ZoneId.of("Asia/Kolkata")
    private var day = LocalDate.of(2026, 12, 24)
    private val clock = { day.atTime(7, 0).atZone(zone).toInstant().toEpochMilli() }
    private val db = testDatabase()
    private val folder = FakeFolder()
    private val vault = FakeVault()
    private lateinit var prefs: PreferencesRepository
    private lateinit var backup: BackupRepository
    private lateinit var auto: AutoBackup
    private var n = 0

    @Before fun setUp() = runBlocking {
        prefs = PreferencesRepository(ApplicationProvider.getApplicationContext<Context>())
        prefs.clearAutoBackup()
        backup = BackupRepository(db, tmp.newFolder("receipts"), clock)
        auto = AutoBackup(prefs, folder, vault, clock, { zone }, iterations = 100_000)
    }

    @After fun tearDown() = runBlocking {
        prefs.clearAutoBackup()
        prefs.setBackupEvery(BackupEvery.DAILY)
        prefs.setBackupKeep(AutoBackupSettings.DEFAULT_KEEP)
        db.close()
    }

    private suspend fun turnOn() {
        prefs.setBackupPassword(vault.lock("correct horse battery".toCharArray()))
        prefs.setBackupFolder("tree", "Backups")
    }

    private suspend fun spend() {
        val account = db.accountDao().getAll().firstOrNull()?.id
            ?: (AccountRepository(db, clock).create(AccountInput("Cash", "", AccountType.CASH, 1_000_00, null, null, 1)) as WriteResult.Ok).id
        val food = db.categoryDao().getAll().single { it.key == "food" }.id
        TransactionRepository(db, { zone }, clock).save(TransactionDraft(TransactionType.EXPENSE, 10_00, account, categoryId = food, occurredAt = clock()), "t${n++}")
    }

    private suspend fun settings() = prefs.preferences.first().autoBackup

    @Test fun `off until there's a folder and a password`() = runBlocking {
        spend()
        assertEquals(Outcome.OFF, auto.run(backup))
        prefs.setBackupPassword(vault.lock("correct horse battery".toCharArray()))
        assertEquals(Outcome.OFF, auto.run(backup))
        prefs.setBackupFolder("tree", "Backups")
        assertEquals(Outcome.SAVED, auto.run(backup))
    }

    @Test fun `the file opens with the password and holds what's on the phone`() = runBlocking {
        turnOn(); spend()
        assertEquals(Outcome.SAVED, auto.run(backup))
        val (name, bytes) = folder.files.entries.single()
        assertEquals("tree/mnyboxd-auto-2026-12-24-0700.mnyboxd", name)
        assertEquals(1, BackupCodec.decrypt(bytes, "correct horse battery".toCharArray()).transactions.size)
        assertEquals("it counts as the latest backup", clock(), prefs.preferences.first().lastBackupAt)
        assertNull(settings().problem)
    }

    @Test fun `once a day, or once a week, and only when something changed`() = runBlocking {
        turnOn(); spend()
        auto.run(backup)
        spend()
        assertEquals(Outcome.NOT_DUE, auto.run(backup))
        day = day.plusDays(1)
        assertEquals(Outcome.SAVED, auto.run(backup))
        day = day.plusDays(1)
        assertEquals(Outcome.UNCHANGED, auto.run(backup))
        assertEquals(2, folder.files.size)
        // Deleted by the user since: saved again, though nothing changed.
        folder.files.remove(settings().files.first())
        day = day.plusDays(1)
        assertEquals(Outcome.SAVED, auto.run(backup))

        prefs.setBackupEvery(BackupEvery.WEEKLY)
        spend()
        day = day.plusDays(6)
        assertEquals(Outcome.NOT_DUE, auto.run(backup))
        day = day.plusDays(1)
        assertEquals(Outcome.SAVED, auto.run(backup))
    }

    @Test fun `keeps the last few of its own and never touches another file`() = runBlocking {
        turnOn(); spend()
        folder.files["tree/holiday.jpg"] = byteArrayOf(1)
        folder.files["tree/mnyboxd-auto-2026-01-01-0700.mnyboxd"] = byteArrayOf(2) // from another phone
        prefs.setBackupKeep(3)
        repeat(6) { spend(); assertEquals(Outcome.SAVED, auto.run(backup)); day = day.plusDays(1) }
        assertEquals(5, folder.files.size)
        assertTrue("tree/holiday.jpg" in folder.files && "tree/mnyboxd-auto-2026-01-01-0700.mnyboxd" in folder.files)
        assertEquals(listOf("29", "28", "27"), settings().files.map { it.substringAfter("2026-12-").take(2) })
    }

    @Test fun `an emptied phone saves nothing, even when asked, so good backups stay`() = runBlocking {
        turnOn(); spend()
        auto.run(backup)
        backup.resetToDefaults(clock())
        day = day.plusDays(1)
        assertEquals(Outcome.NOTHING_TO_SAVE, auto.run(backup))
        assertEquals(Outcome.NOTHING_TO_SAVE, auto.run(backup, now = true))
        assertEquals(1, folder.files.size)
    }

    @Test fun `a file that doesn't read back is removed, and the older ones stay`() = runBlocking {
        turnOn(); spend()
        prefs.setBackupKeep(3)
        repeat(3) { spend(); auto.run(backup); day = day.plusDays(1) }
        val good = folder.files.keys.toSet()
        folder.damages = true
        spend()
        assertEquals(Outcome.FAILED, auto.run(backup))
        assertEquals(good, folder.files.keys)
        assertNotNull(settings().problem)
        // Fixed: the same day is due again at once.
        folder.damages = false
        assertEquals(Outcome.SAVED, auto.run(backup))
        assertNull(settings().problem)
    }

    @Test fun `a missing folder or an unreadable password is explained, not thrown`() = runBlocking {
        turnOn(); spend()
        folder.gone = true
        assertEquals(Outcome.FAILED, auto.run(backup))
        assertTrue(settings().problem!!.contains("Backups"))
        folder.gone = false
        vault.broken = true
        assertEquals(Outcome.FAILED, auto.run(backup))
        assertTrue(settings().problem!!.contains("password"))
        assertTrue(folder.files.isEmpty())
    }

    @Test fun `a new folder starts a new set and leaves the old one alone`() = runBlocking {
        turnOn(); spend()
        auto.run(backup)
        prefs.setBackupKeep(3)
        prefs.setBackupFolder("card", "Card")
        repeat(4) { spend(); auto.run(backup, now = true); day = day.plusDays(1) }
        assertEquals(1, folder.files.keys.count { it.startsWith("tree/") })
        assertEquals(3, folder.files.keys.count { it.startsWith("card/") })
        prefs.clearAutoBackup()
        assertFalse(settings().on)
    }
}
