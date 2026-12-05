// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes

/** The daily look for a new version: when it goes online, and when Home may show what it found. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AutoUpdateTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)

    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private fun at(day: LocalDate, hour: Int) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var prefs: PreferencesRepository
    private var requests = 0

    @Before fun setUp() {
        prefs = PreferencesRepository(context)
        runBlocking { prefs.clearAll() }
    }

    @After fun tearDown() {
        runBlocking { prefs.clearAll() }
        scope.cancel()
    }

    private fun release(version: String) = Release(
        version, "https://github.com/${Releases.REPO}/releases/tag/v$version",
        "https://github.com/${Releases.REPO}/releases/download/v$version/MNYBOXD.apk", 1, null, null, listOf("Something new."),
    )

    /** A fresh launch of MNYBOXD 2.13.0 while GitHub's latest release is [latest]. */
    private fun launch(automatic: Boolean = true, latest: () -> Release?) =
        AppUpdater(context, scope, prefs, "2.13.0", 20, automatic = automatic, latest = { requests++; latest() })

    @Test fun `one check a day, by the calendar`() {
        assertTrue(AutoUpdate.isCheckDue(today, zone, null))
        assertFalse(AutoUpdate.isCheckDue(today, zone, at(today, 0)))
        assertTrue(AutoUpdate.isCheckDue(today, zone, at(today.minusDays(1), 23)))
        assertTrue("a clock set back", AutoUpdate.isCheckDue(today, zone, at(today.plusDays(9), 12)))
    }

    @Test fun `a version comes up once, then again three days later, and a newer one straight away`() {
        fun due(version: String, offered: String?, daysAgo: Long?) =
            AutoUpdate.isOfferDue(version, "2.13.0", today, zone, offered, daysAgo?.let { at(today.minusDays(it), 12) })
        assertTrue(due("2.14.0", null, null))
        assertFalse(due("2.14.0", "2.14.0", 0))
        assertFalse(due("2.14.0", "2.14.0", 2))
        assertTrue(due("2.14.0", "2.14.0", 3))
        assertTrue(due("2.14.1", "2.14.0", 0))
        assertTrue("a clock set back", due("2.14.0", "2.14.0", -5))
        assertFalse("installed already", due("2.13.0", null, null))
        assertFalse("older", due("2.12.0", null, null))
    }

    @Test fun `a new release is found once a day and waits after being shown`() = runBlocking {
        val first = launch { release("2.14.0") }
        assertEquals("2.14.0", first.findOffer()?.version)
        assertEquals(UpdateState.Step.Available, first.state.value.step)
        assertEquals("Home's arrow", "2.14.0", prefs.preferences.first().updateAvailable)
        assertEquals(1, requests)

        // Shown. Neither this session nor another launch today asks GitHub or shows it again.
        prefs.setUpdateOffered("2.14.0")
        assertNull(first.findOffer())
        assertNull(launch { release("2.14.0") }.findOffer())
        assertEquals(1, requests)

        // Three days on, a fresh launch fetches its notes and shows it again.
        assertEquals("2.14.0", launch { release("2.14.0") }.findOffer(today.plusDays(3))?.version)
        assertEquals(2, requests)
    }

    @Test fun `nothing newer is silent`() = runBlocking {
        val updater = launch { release("2.13.0") }
        assertNull(updater.findOffer())
        assertEquals(UpdateState.Step.Idle, updater.state.value.step)
        assertNull(updater.findOffer())
        assertEquals(1, requests)
    }

    @Test fun `being offline is silent, not retried at once, and doesn't use up the day`() = runBlocking {
        val updater = launch { throw IOException("offline") }
        assertNull(updater.findOffer())
        assertNull(updater.findOffer())
        assertEquals(1, requests)
        assertEquals(UpdateState.Step.Idle, updater.state.value.step)
        assertNull(prefs.preferences.first().updateCheckedAt)
        assertEquals("2.14.0", launch { release("2.14.0") }.findOffer()?.version)
    }

    @Test fun `switched off, or in a debug build, it never goes online`() = runBlocking {
        assertNull(launch(automatic = false) { release("2.14.0") }.findOffer())
        prefs.setAutoUpdateCheck(false)
        assertNull(launch { release("2.14.0") }.findOffer())
        assertEquals(0, requests)
    }

    @Test fun `it stays out of the way of a pop-up the user opened`() = runBlocking {
        val updater = launch { release("2.14.0") }
        updater.popupOpen = true
        assertNull(updater.findOffer())
        assertEquals(0, requests)
    }
}
