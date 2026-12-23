// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.data.repo.LoanInput
import io.github.sharveshar.mnyboxd.data.repo.LoanRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.minutes

/** Lent & borrowed reminders: the day before and on the day, once each, and gone when they no longer apply. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LoanRemindersTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val zone = ZoneId.of("Asia/Kolkata")
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val notifications get() = app.getSystemService(NotificationManager::class.java)
    private lateinit var db: MnyboxdDatabase
    private lateinit var repo: LoanRepository
    private lateinit var prefs: PreferencesRepository
    private var now: ZonedDateTime = at("2026-12-20", 8)

    private fun at(day: String, hour: Int) = LocalDate.parse(day).atTime(hour, 0).atZone(zone)

    private fun <T> io(block: suspend () -> T): T = runBlocking(Dispatchers.IO) { withTimeout(10_000) { block() } }

    @Before fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = testDatabase()
        repo = LoanRepository(db, { now.toInstant().toEpochMilli() }, { zone })
        prefs = PreferencesRepository(app)
        // One DataStore per process: settings from an earlier test would linger.
        io { prefs.clearAll() }
    }

    @After fun tearDown() = db.close()

    private fun loan(person: String = "Rahul", due: String? = "2026-12-25", kind: LoanKind = LoanKind.LENT) =
        LoanInput(kind, person, 2_000_00, LocalDate.parse("2026-12-20"), due?.let(LocalDate::parse))

    private fun add(input: LoanInput = loan()): Long = (io { repo.create(input) } as WriteResult.Ok).id

    private fun sync(at: ZonedDateTime, deliver: Boolean = true) {
        now = at
        io { LoanReminders.sync(app, repo, prefs, deliver, at) }
    }

    private fun showing() = notifications.activeNotifications.filter { it.tag == LoanReminders.TAG }
        .map { it.notification.extras.getCharSequence("android.title").toString() to it.notification.extras.getCharSequence("android.text").toString() }

    /** When the loan alarm goes off (the app sets others of its own). */
    private fun alarm(): ZonedDateTime? = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
        .filter { a -> a.operation?.let { shadowOf(it).savedIntent.component?.className } == LoanReminderReceiver::class.java.name }
        .minByOrNull { it.triggerAtTime }?.let { Instant.ofEpochMilli(it.triggerAtTime).atZone(zone) }

    @Test fun `it comes at 9 AM the day before and again on the day, once each`() {
        add()
        sync(at("2026-12-20", 8), deliver = false)
        assertTrue(showing().isEmpty())
        assertEquals(at("2026-12-24", 9), alarm())

        sync(at("2026-12-24", 9))
        assertEquals(listOf("Rahul owes you ₹2,000" to "Due tomorrow (Fri, 25 Dec). Record it in MNYBOXD once it's paid back."), showing())
        assertEquals(at("2026-12-25", 9), alarm())
        // Dismissed, then a restart: not again.
        notifications.cancelAll()
        sync(at("2026-12-24", 20))
        assertTrue(showing().isEmpty())

        sync(at("2026-12-25", 9))
        assertEquals(listOf("Rahul owes you ₹2,000" to "Due today (Fri, 25 Dec). Record it in MNYBOXD once it's paid back."), showing())
        assertNull(alarm())
        notifications.cancelAll()
        sync(at("2026-12-25", 21))
        assertTrue(showing().isEmpty())
    }

    @Test fun `money borrowed is worded the other way round`() {
        add(loan("Priya", kind = LoanKind.BORROWED))
        sync(at("2026-12-24", 9))
        assertEquals(listOf("You owe Priya ₹2,000" to "Due tomorrow (Fri, 25 Dec). Record it in MNYBOXD once you've paid it back."), showing())
    }

    @Test fun `a phone that was off gets only the latest one, and none once it's overdue`() {
        add()
        sync(at("2026-12-25", 11))
        assertEquals(1, showing().size)
        assertTrue(showing().single().second.startsWith("Due today"))
        // The next day "due today" would be wrong, so it goes.
        sync(at("2026-12-26", 9))
        assertTrue(showing().isEmpty())

        add(loan("Asha", due = "2026-12-27"))
        sync(at("2026-12-28", 9))
        assertTrue(showing().isEmpty())
        assertNull(alarm())
    }

    @Test fun `none without a due date`() {
        add(loan(due = null))
        sync(at("2026-12-24", 9))
        assertTrue(showing().isEmpty())
        assertNull(alarm())
    }

    @Test fun `settling or deleting a loan takes its reminder away and stops the next`() {
        val settled = add()
        val deleted = add(loan("Asha"))
        sync(at("2026-12-24", 9))
        assertEquals(2, showing().size)
        assertTrue(io { repo.settle(settled, LocalDate.parse("2026-12-24"), null) } is WriteResult.Ok)
        assertTrue(io { repo.delete(deleted) } is WriteResult.Ok)
        sync(at("2026-12-24", 10), deliver = false)
        assertTrue(showing().isEmpty())
        assertNull(alarm())
    }

    @Test fun `a new due date starts over`() {
        val id = add()
        sync(at("2026-12-24", 9))
        assertEquals(1, showing().size)
        now = at("2026-12-24", 10)
        assertTrue(io { repo.update(id, loan(due = "2026-12-30")) } is WriteResult.Ok)
        sync(now, deliver = false)
        assertTrue(showing().isEmpty())
        assertEquals(at("2026-12-29", 9), alarm())
        sync(at("2026-12-29", 9))
        assertTrue(showing().single().second.startsWith("Due tomorrow (Wed, 30 Dec)"))
    }

    @Test fun `the one on the day shows what's left after part of it is paid back`() {
        val id = add()
        sync(at("2026-12-24", 9))
        now = at("2026-12-24", 12)
        assertTrue(io { repo.addRepayment(id, 500_00, LocalDate.parse("2026-12-24"), null) } is WriteResult.Ok)
        sync(at("2026-12-25", 9))
        assertEquals("Rahul owes you ₹1,500", showing().single().first)
    }

    @Test fun `written down in the evening and due tomorrow, it waits for the morning`() {
        now = at("2026-12-24", 18)
        add()
        sync(now, deliver = false)
        assertEquals(at("2026-12-25", 9), alarm())
        // Not even after a restart that evening.
        sync(at("2026-12-24", 21))
        assertTrue(showing().isEmpty())
        sync(at("2026-12-25", 9))
        assertEquals(1, showing().size)
    }

    @Test fun `while Android blocks notifications nothing is posted or marked as sent`() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        add()
        sync(at("2026-12-24", 9))
        assertTrue(showing().isEmpty())
        // Allowed later that day: it comes then.
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        sync(at("2026-12-24", 12))
        assertEquals(1, showing().size)
    }

    @Test fun `switched off, what's showing goes and nothing is waited for`() {
        add()
        sync(at("2026-12-24", 9))
        io { prefs.setLoanReminders(false) }
        sync(at("2026-12-24", 10), deliver = false)
        assertTrue(showing().isEmpty())
        assertNull(alarm())
        sync(at("2026-12-25", 9))
        assertTrue(showing().isEmpty())
    }

    @Test fun `what was sent is kept as text and survives nonsense`() {
        val sent = listOf(LoanReminded(3, LocalDate.parse("2026-12-25"), 1), LoanReminded(12, LocalDate.parse("2027-01-01"), 0))
        assertEquals(sent, LoanReminded.parse(LoanReminded.encode(sent)))
        assertTrue(LoanReminded.parse(null).isEmpty())
        assertTrue(LoanReminded.parse("x|2026-12-25|1\n3|soon|1\n3|2026-12-25\n\n").isEmpty())
    }
}
