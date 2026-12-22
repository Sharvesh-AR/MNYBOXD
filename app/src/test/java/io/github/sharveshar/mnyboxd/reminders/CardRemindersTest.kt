// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.reminders

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.db.TransactionEntity
import io.github.sharveshar.mnyboxd.data.prefs.UserPreferences
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.CardRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.domain.cards.BillStatus
import io.github.sharveshar.mnyboxd.domain.cards.CardAlertSettings
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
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

/** Credit card bills from real records, and their reminders and limit warnings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CardRemindersTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val zone = ZoneId.of("Asia/Kolkata")
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val notifications get() = app.getSystemService(NotificationManager::class.java)
    private lateinit var db: MnyboxdDatabase
    private lateinit var cards: CardRepository
    private val on = UserPreferences(cardsEnabled = true, cardAlerts = CardAlertSettings(daysBefore = setOf(3, 0)))
    private var ref = 0

    @Before fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = testDatabase()
        cards = CardRepository(db) { zone }
    }

    @After fun tearDown() = db.close()

    private fun at(day: String, hour: Int) = LocalDate.parse(day).atTime(hour, 0).atZone(zone)

    private suspend fun card(limit: Long? = 50_000_00, statement: Int? = 20, due: Int? = 8): Long =
        (AccountRepository(db).create(AccountInput("HDFC Regalia", "HDFC", AccountType.CREDIT_CARD, 0, null, limit, 2, statement, due)) as WriteResult.Ok).id

    private suspend fun spend(cardId: Long, day: String, paise: Long) {
        val t = at(day, 12).toInstant().toEpochMilli()
        db.transactionDao().insert(TransactionEntity(type = TransactionType.EXPENSE, amountPaise = paise, accountId = cardId, occurredAt = t, createdAt = t, updatedAt = t, clientRef = "r${ref++}"))
    }

    private suspend fun payFromCash(cardId: Long, day: String, paise: Long) {
        val cash = db.accountDao().getAll().first { it.type == AccountType.CASH }.id
        val t = at(day, 12).toInstant().toEpochMilli()
        db.transactionDao().insert(TransactionEntity(type = TransactionType.TRANSFER, amountPaise = paise, accountId = cash, toAccountId = cardId, occurredAt = t, createdAt = t, updatedAt = t, clientRef = "r${ref++}"))
    }

    private fun showing(tag: String) = notifications.activeNotifications.filter { it.tag == tag }

    @Test fun `a card's bill comes from its transactions, and can be edited or marked paid`() = runTest {
        val id = card()
        spend(id, "2026-12-05", 3_000_00)
        spend(id, "2026-12-21", 500_00)
        payFromCash(id, "2026-12-22", 1_000_00)
        val c = cards.getAll(LocalDate.parse("2026-12-23")).single()
        assertEquals(2_500_00, c.outstandingPaise)
        assertEquals(3_000_00, c.bill!!.amountPaise)
        assertEquals(2_000_00, c.bill.leftPaise)
        assertEquals(500_00, c.cycle.spentPaise)
        assertEquals(47_500_00L, c.availablePaise)

        cards.setBillAmount(id, c.bill.statement, 3_200_00, 200_00)
        assertEquals(2_200_00, cards.getAll(LocalDate.parse("2026-12-23")).single().bill!!.leftPaise)
        cards.setPaid(id, c.bill.statement, true)
        val paid = cards.getAll(LocalDate.parse("2026-12-23")).single().bill!!
        assertEquals(BillStatus.PAID, paid.status)
        assertEquals(3_200_00, paid.amountPaise)
        // Bill days need both or neither, within 1 to 31.
        assertTrue(cards.setBillDays(id, 20, null, true) is WriteResult.Rejected)
        assertTrue(cards.setBillDays(id, 32, 8, true) is WriteResult.Rejected)
    }

    @Test fun `a due reminder is sent once, and goes when the bill is paid`() = runTest {
        val id = card()
        spend(id, "2026-12-05", 3_000_00)
        val now = at("2027-01-05", 9)
        CardReminders.sync(app, cards, on, deliver = true, now = now)
        assertEquals(1, showing(CardReminders.BILL_TAG).size)
        notifications.cancelAll()
        CardReminders.sync(app, cards, on, deliver = true, now = now.plusHours(1))
        assertTrue(showing(CardReminders.BILL_TAG).isEmpty())

        CardReminders.sync(app, cards, on, deliver = true, now = at("2027-01-08", 9))
        assertEquals(1, showing(CardReminders.BILL_TAG).size)
        payFromCash(id, "2027-01-08", 3_000_00)
        CardReminders.sync(app, cards, on, deliver = false, now = at("2027-01-08", 10))
        assertTrue(showing(CardReminders.BILL_TAG).isEmpty())
    }

    @Test fun `nothing is sent while card tools are off or the card's reminders are off`() = runTest {
        val id = card()
        spend(id, "2026-12-05", 3_000_00)
        CardReminders.sync(app, cards, on.copy(cardsEnabled = false), deliver = true, now = at("2027-01-05", 9))
        assertTrue(showing(CardReminders.BILL_TAG).isEmpty())
        cards.setReminders(id, false)
        CardReminders.sync(app, cards, on, deliver = true, now = at("2027-01-05", 9))
        assertTrue(showing(CardReminders.BILL_TAG).isEmpty())
    }

    @Test fun `the limit warning comes once, and again only after going back under`() = runTest {
        val id = card(limit = 10_000_00)
        spend(id, "2026-12-05", 8_500_00)
        val now: ZonedDateTime = at("2026-12-06", 10)
        CardReminders.sync(app, cards, on, deliver = false, now = now)
        assertEquals(1, showing(CardReminders.LIMIT_TAG).size)
        notifications.cancelAll()
        CardReminders.sync(app, cards, on, deliver = false, now = now)
        assertTrue(showing(CardReminders.LIMIT_TAG).isEmpty())
        payFromCash(id, "2026-12-06", 5_000_00)
        CardReminders.sync(app, cards, on, deliver = false, now = now)
        spend(id, "2026-12-06", 5_000_00)
        CardReminders.sync(app, cards, on, deliver = false, now = now)
        assertEquals(1, showing(CardReminders.LIMIT_TAG).size)
        // Off: no warning.
        notifications.cancelAll()
        CardReminders.sync(app, cards, on.copy(cardLimitAlert = null), deliver = false, now = now)
        assertTrue(showing(CardReminders.LIMIT_TAG).isEmpty())
    }
}
