// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.reminders

import io.github.sharveshar.mnyboxd.core.time.MonthStart
import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.db.TransactionEntity
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.insights.BudgetLevel
import io.github.sharveshar.mnyboxd.domain.insights.BudgetMath
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.BudgetPeriod
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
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
import kotlin.time.Duration.Companion.minutes

/** Budget alerts: at 80%, when it's used up, once each, and only when spending took it there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BudgetAlertsTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val zone = ZoneId.of("Asia/Kolkata")
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val notifications get() = app.getSystemService(NotificationManager::class.java)
    private val evening: ZonedDateTime = LocalDate.parse("2026-12-24").atTime(18, 0).atZone(zone)
    private lateinit var db: MnyboxdDatabase
    private lateinit var repos: Repositories
    private lateinit var prefs: PreferencesRepository
    private var cash = 0L
    private var food = 0L
    private var fuel = 0L
    private var ref = 0

    private fun <T> io(block: suspend () -> T): T = runBlocking(Dispatchers.IO) { withTimeout(10_000) { block() } }

    @Before fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = testDatabase()
        repos = Repositories(db)
        prefs = PreferencesRepository(app)
        io {
            // One DataStore per process: settings from an earlier test would linger.
            prefs.clearAll()
            cash = db.accountDao().getAll().first { it.type == AccountType.CASH }.id
            food = db.categoryDao().getAll().first { it.key == "food" }.id
            fuel = db.categoryDao().getAll().first { it.key == "fuel" }.id
        }
    }

    @After fun tearDown() = db.close()

    // --- The rules -----------------------------------------------------------------------------

    private val monday = LocalDate.parse("2026-12-21")

    private fun week(spent: Long, limit: Long = 1_000, start: LocalDate = monday, period: BudgetPeriod = BudgetPeriod.WEEKLY) =
        BudgetNow(null, period, start, BudgetMath.status(limit * 100, spent * 100))

    /** What's announced at each step, for a ₹1,000 week that MNYBOXD first saw with nothing spent. */
    private fun announced(vararg steps: BudgetNow): List<BudgetLevel?> {
        var seen = BudgetAlerts.plan(listOf(week(0)), emptyList()).seen
        return steps.map { s -> BudgetAlerts.plan(listOf(s), seen).also { seen = it.seen }.send.singleOrNull()?.level }
    }

    @Test fun `one alert at 80 percent, one when it's used up, and none in between`() {
        assertEquals(
            listOf(null, BudgetLevel.WARNING, null, BudgetLevel.EXCEEDED, null),
            announced(week(799), week(800), week(950), week(1_000), week(1_300)),
        )
    }

    @Test fun `an expense that jumps past both levels is announced once`() {
        assertEquals(listOf(null, BudgetLevel.EXCEEDED, null), announced(week(500), week(1_200), week(1_250)))
    }

    @Test fun `back under and over again in the same week says nothing more`() {
        assertEquals(
            listOf(BudgetLevel.WARNING, null, null, BudgetLevel.EXCEEDED, null, null),
            announced(week(850), week(700), week(850), week(1_000), week(850), week(1_100)),
        )
    }

    @Test fun `a new week can warn again, even with its first expense`() {
        assertEquals(listOf(BudgetLevel.WARNING, BudgetLevel.WARNING), announced(week(850), week(900, start = monday.plusWeeks(1))))
    }

    @Test fun `making or changing a budget isn't news, but spending afterwards is`() {
        val made = BudgetAlerts.plan(listOf(week(900)), emptyList())
        assertTrue(made.send.isEmpty())
        assertEquals(BudgetLevel.EXCEEDED, BudgetAlerts.plan(listOf(week(1_000)), made.seen).send.single().level)
        // A lower limit that's already 90% used, then a different kind of budget.
        assertEquals(listOf(null, null, BudgetLevel.EXCEEDED), announced(week(450), week(450, limit = 500), week(500, limit = 500)))
        assertEquals(listOf(null), announced(week(900, start = LocalDate.parse("2026-12-01"), period = BudgetPeriod.MONTHLY)))
        // Used up, then given more room: the new limit gets its own alerts.
        assertEquals(listOf(BudgetLevel.EXCEEDED, null, BudgetLevel.WARNING), announced(week(1_000), week(1_000, limit = 2_000), week(1_600, limit = 2_000)))
    }

    @Test fun `the phone's date going back isn't a new week`() {
        assertEquals(listOf(BudgetLevel.WARNING, null), announced(week(850), week(900, start = monday.minusWeeks(1))))
    }

    @Test fun `what was seen is kept as text, forgets removed budgets and survives nonsense`() {
        val seen = listOf(
            BudgetSeen(null, BudgetPeriod.DAILY, monday, 500_00, BudgetLevel.OK),
            BudgetSeen(7, BudgetPeriod.MONTHLY, LocalDate.parse("2026-12-01"), 12_345_67, BudgetLevel.EXCEEDED),
        )
        assertEquals(seen, BudgetSeen.parse(BudgetSeen.encode(seen)))
        assertTrue(BudgetAlerts.plan(emptyList(), seen).seen.isEmpty())
        assertTrue(BudgetSeen.parse(null).isEmpty())
        assertTrue(BudgetSeen.parse("x|WEEKLY|2026-12-21|100|OK\n|YEARLY|2026-12-21|100|OK\n||||\nhello").isEmpty())
    }

    // --- The notifications ---------------------------------------------------------------------

    private fun showing() = notifications.activeNotifications.filter { it.tag == BudgetAlerts.TAG }
        .map { it.notification.extras.getCharSequence("android.title").toString() to it.notification.extras.getCharSequence("android.text").toString() }

    private fun sync(now: ZonedDateTime = evening) = io { BudgetAlerts.sync(app, repos, prefs, now) }

    private fun limit(rupees: Long, category: Long? = null, period: BudgetPeriod = BudgetPeriod.MONTHLY) {
        assertTrue(io { repos.budgets.setLimit(category, rupees * 100, period) } is WriteResult.Ok)
        sync()
    }

    private fun record(rupees: Long, category: Long = food, at: ZonedDateTime = evening, refundOf: Long? = null): Long = io {
        val t = at.toInstant().toEpochMilli()
        db.transactionDao().insert(
            TransactionEntity(
                type = if (refundOf == null) TransactionType.EXPENSE else TransactionType.REFUND, amountPaise = rupees * 100, accountId = cash,
                categoryId = category, refundOfId = refundOf, occurredAt = t, createdAt = t, updatedAt = t, clientRef = "b${ref++}",
            ),
        )
    }

    @Test fun `used up takes the place of the first alert, and a refund takes the alert away`() {
        limit(1_000, food)
        record(850)
        sync()
        assertEquals(listOf("Food & Dining budget is 85% used" to "₹150 left this month"), showing())
        val dinner = record(300)
        sync()
        assertEquals(listOf("Food & Dining budget is used up (115%)" to "Over by ₹150 this month"), showing())
        record(300, refundOf = dinner)
        record(100, refundOf = dinner.let { io { db.transactionDao().getAll().first { t -> t.amountPaise == 850_00L }.id } })
        sync()
        assertTrue(showing().isEmpty())
    }

    @Test fun `the overall budget counts every category, today only for a daily one`() {
        limit(500, period = BudgetPeriod.DAILY)
        record(400, at = evening.minusDays(1))
        sync()
        assertTrue(showing().isEmpty())
        record(250)
        record(200, fuel)
        sync()
        assertEquals(listOf("Daily budget is 90% used" to "₹50 left today"), showing())
        // Tomorrow starts afresh.
        sync(evening.plusDays(1))
        assertTrue(showing().isEmpty())
    }

    @Test fun `switched off it stays quiet, and switched on again it doesn't bring up old news`() {
        limit(1_000, food)
        io { prefs.setBudgetAlerts(false) }
        record(850)
        sync()
        assertTrue(showing().isEmpty())
        io { prefs.setBudgetAlerts(true) }
        sync()
        assertTrue(showing().isEmpty())
        record(150)
        sync()
        assertEquals(listOf("Food & Dining budget is used up (100%)" to "Nothing left this month"), showing())
        // Switching off takes away what's showing.
        io { prefs.setBudgetAlerts(false) }
        sync()
        assertTrue(showing().isEmpty())
    }

    @Test fun `nothing is posted while Android blocks notifications`() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        limit(1_000, food)
        record(850)
        sync()
        assertTrue(showing().isEmpty())
    }

    @Test fun `changing the day months start on isn't news, but spending afterwards is`() {
        limit(1_000)
        record(850, at = evening.withMonth(11).withDayOfMonth(26))
        record(50)
        sync()
        assertTrue("November's, so far", showing().isEmpty())
        io { prefs.setMonthStart(MonthStart(25)) }
        sync()
        assertTrue("90% of 25 Nov to 24 Dec, but it was spent before", showing().isEmpty())
        // A check that was already running with the old months doesn't bring its own back.
        val seen = io { prefs.preferences.first() }.budgetSeen
        io { prefs.setBudgetSeen("old", MonthStart.FIRST) }
        assertEquals(seen, io { prefs.preferences.first() }.budgetSeen)
        record(100)
        sync()
        assertEquals(listOf("Monthly budget is used up (100%)" to "Nothing left this month"), showing())
        // Payday: a new month, with nothing spent in it.
        sync(evening.plusDays(1))
        assertTrue(showing().isEmpty())
    }
}
