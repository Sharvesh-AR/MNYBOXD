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
import io.github.sharveshar.mnyboxd.data.db.SubscriptionEntity
import io.github.sharveshar.mnyboxd.data.repo.SubscriptionInput
import io.github.sharveshar.mnyboxd.data.repo.SubscriptionRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.model.BillingFrequency
import io.github.sharveshar.mnyboxd.domain.model.SubscriptionStatus
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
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
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Subscription payment reminders: when they come, never twice, and gone when they no longer apply. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SubscriptionRemindersTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val zone = ZoneId.of("Asia/Kolkata")
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val notifications get() = app.getSystemService(NotificationManager::class.java)
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    private lateinit var db: MnyboxdDatabase
    private var now: ZonedDateTime = LocalDate.of(2026, 12, 1).atTime(8, 0).atZone(zone)
    private lateinit var repo: SubscriptionRepository
    private var bills = 0L

    @Before fun setUp() = runTest {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = testDatabase()
        repo = SubscriptionRepository(db, { now.toInstant().toEpochMilli() }, { zone })
        bills = db.categoryDao().getAll().first { it.key == "bills" }.id
    }

    @After fun tearDown() = db.close()

    private fun sub(due: String, remind: Int?, status: SubscriptionStatus = SubscriptionStatus.ACTIVE, remindedFor: String? = null, id: Long = 1) =
        SubscriptionEntity(id, "Netflix", 649_00, BillingFrequency.MONTHLY, due, 3, null, null, "", remind, remindedFor, status, 0, 0)

    private fun at(day: String, hour: Int) = LocalDate.parse(day).atTime(hour, 0).atZone(zone)

    private suspend fun add(name: String, due: String, remind: Int?): Long =
        (repo.create(SubscriptionInput(name, 649_00, BillingFrequency.MONTHLY, LocalDate.parse(due), bills, null, "", remind)) as WriteResult.Ok).id

    private fun showing() = notifications.activeNotifications.filter { it.tag == SubscriptionReminders.TAG }

    @Test fun `a reminder is due from 9 AM on its day until the payment date has passed`() {
        val s = listOf(sub("2026-12-03", 1))
        assertTrue(SubscriptionReminders.dueNow(s, at("2026-12-02", 8)).isEmpty())
        assertEquals(1, SubscriptionReminders.dueNow(s, at("2026-12-02", 9)).size)
        // The phone was off: still sent on the payment day itself…
        assertEquals(1, SubscriptionReminders.dueNow(s, at("2026-12-03", 22)).size)
        // …but not once the payment is overdue.
        assertTrue(SubscriptionReminders.dueNow(s, at("2026-12-04", 9)).isEmpty())
        // Never for paused, cancelled, reminder-off or already-reminded subscriptions.
        assertTrue(SubscriptionReminders.dueNow(listOf(sub("2026-12-03", 1, SubscriptionStatus.PAUSED)), at("2026-12-02", 10)).isEmpty())
        assertTrue(SubscriptionReminders.dueNow(listOf(sub("2026-12-03", 1, SubscriptionStatus.CANCELLED)), at("2026-12-02", 10)).isEmpty())
        assertTrue(SubscriptionReminders.dueNow(listOf(sub("2026-12-03", null)), at("2026-12-02", 10)).isEmpty())
        assertTrue(SubscriptionReminders.dueNow(listOf(sub("2026-12-03", 1, remindedFor = "2026-12-03")), at("2026-12-02", 10)).isEmpty())
    }

    @Test fun `the alarm is set for the earliest reminder still ahead`() {
        val s = listOf(sub("2026-12-10", 7, id = 1), sub("2026-12-05", 0, id = 2), sub("2026-12-02", 3, id = 3), sub("2026-12-04", 1, SubscriptionStatus.PAUSED, id = 4))
        // #3's time (29 Nov) has passed; #1 is 3 Dec 9 AM, #2 is 5 Dec 9 AM; #4 is paused.
        assertEquals(at("2026-12-03", 9), SubscriptionReminders.nextAlarm(s, at("2026-12-01", 8)))
        assertNull(SubscriptionReminders.nextAlarm(listOf(sub("2026-12-10", null)), at("2026-12-01", 8)))
    }

    @Test fun `time zones are the phone's own`() {
        val s = listOf(sub("2026-12-03", 0))
        val newYork = ZoneId.of("America/New_York")
        // 9 AM in New York, not 9 AM in India.
        assertEquals(LocalDate.of(2026, 12, 3).atTime(9, 0).atZone(newYork), SubscriptionReminders.nextAlarm(s, LocalDate.of(2026, 12, 1).atTime(8, 0).atZone(newYork)))
    }

    @Test fun `sync posts each due reminder once, sets the next alarm and never sends straight after an edit`() = runTest {
        val tv = add("Netflix", "2026-12-03", 1)
        val net = add("Airtel Fiber", "2026-12-10", 3)
        // In-app change before the time: nothing posted, the alarm waits for 2 Dec 9 AM.
        SubscriptionReminders.sync(app, repo, deliver = false, now = now)
        assertTrue(showing().isEmpty())
        assertEquals(at("2026-12-02", 9).toInstant().toEpochMilli(), alarms.nextScheduledAlarm!!.triggerAtTime)

        // The alarm fires: Netflix is reminded, saved as sent, and the alarm moves to Airtel's (7 Dec).
        now = at("2026-12-02", 9)
        SubscriptionReminders.sync(app, repo, deliver = true, now = now)
        assertEquals(listOf(tv.toInt()), showing().map { it.id })
        assertEquals("2026-12-03", repo.getAll().first { it.id == tv }.remindedFor)
        assertEquals(at("2026-12-07", 9).toInstant().toEpochMilli(), alarms.nextScheduledAlarm!!.triggerAtTime)

        // A second alarm, a restart or a time change: no second Netflix reminder.
        notifications.cancelAll()
        SubscriptionReminders.sync(app, repo, deliver = true, now = at("2026-12-02", 18))
        assertTrue(showing().isEmpty())

        // Editing the reminder setting doesn't bring it back for the same date either.
        repo.update(tv, SubscriptionInput("Netflix", 649_00, BillingFrequency.MONTHLY, LocalDate.parse("2026-12-03"), bills, null, "", 0))
        SubscriptionReminders.sync(app, repo, deliver = true, now = at("2026-12-03", 9))
        assertTrue(showing().isEmpty())
        assertTrue(net > 0)
    }

    @Test fun `paying, pausing, cancelling and deleting take a showing reminder away and stop future ones`() = runTest {
        val ids = listOf("Netflix", "Spotify", "Jio", "Hotstar").map { add(it, "2026-12-03", 1) }
        now = at("2026-12-02", 9)
        SubscriptionReminders.sync(app, repo, deliver = true, now = now)
        assertEquals(4, showing().size)

        repo.markPaid(ids[0], LocalDate.of(2026, 12, 2), 649_00)
        repo.setStatus(ids[1], SubscriptionStatus.PAUSED)
        repo.setStatus(ids[2], SubscriptionStatus.CANCELLED)
        repo.delete(ids[3])
        SubscriptionReminders.sync(app, repo, deliver = false, now = now)
        assertTrue(showing().isEmpty())
        // Netflix's next date (3 Jan) still has a reminder coming; the others have none.
        assertEquals(at("2027-01-02", 9).toInstant().toEpochMilli(), alarms.nextScheduledAlarm!!.triggerAtTime)

        repo.setStatus(ids[0], SubscriptionStatus.PAUSED)
        SubscriptionReminders.sync(app, repo, deliver = false, now = now)
        assertNull(alarms.nextScheduledAlarm)
    }

    @Test fun `without notification permission nothing is posted or marked as sent`() = runTest {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val id = add("Netflix", "2026-12-03", 1)
        now = at("2026-12-02", 10)
        SubscriptionReminders.sync(app, repo, deliver = true, now = now)
        assertTrue(showing().isEmpty())
        assertNull(repo.getAll().first { it.id == id }.remindedFor)
        // Allowed later, before the payment date: it comes then.
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        SubscriptionReminders.sync(app, repo, deliver = true, now = at("2026-12-02", 12))
        assertEquals(1, showing().size)
    }
}
