// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.security

import android.app.Activity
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
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.minutes

/** The app lock: how the PIN is kept, the wait after wrong guesses, and when it locks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppLockTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var prefs: PreferencesRepository
    private var now = 1_000_000L

    @Before fun setUp() {
        prefs = PreferencesRepository(context)
        runBlocking { prefs.clearAll() }
    }

    @After fun tearDown() {
        runBlocking { prefs.clearAll() }
        scope.cancel()
    }

    private fun waitFor(state: AppLockController.State, lock: AppLockController) = runBlocking {
        withTimeout(5_000) { while (lock.state.value != state) kotlinx.coroutines.delay(10) }
    }

    @Test fun `the PIN is stored only as a salted hash`() {
        val a = AppLock.hash("2580")
        val b = AppLock.hash("2580")
        assertFalse(a.contains("2580"))
        assertNotEquals("a new salt each time", a, b)
        assertTrue(AppLock.verify("2580", a))
        assertFalse(AppLock.verify("2581", a))
        assertFalse(AppLock.verify("2580", "damaged"))
        assertFalse(AppLock.verify("2580", "v1:@@:@@"))
    }

    @Test fun `PIN rules and waits`() {
        assertFalse(AppLock.isValidPin("123"))
        assertTrue(AppLock.isValidPin("1234"))
        assertTrue(AppLock.isValidPin("12345678"))
        assertFalse(AppLock.isValidPin("123456789"))
        assertFalse(AppLock.isValidPin("12a4"))
        assertEquals(0L, AppLock.waitAfter(4))
        assertEquals(30_000L, AppLock.waitAfter(5))
        assertEquals(60_000L, AppLock.waitAfter(10))
        assertEquals(15 * 60_000L, AppLock.waitAfter(500))
    }

    @Test fun `locked from the start with a PIN, and only the right PIN opens it`() = runBlocking {
        prefs.setAppLockPin(AppLock.hash("2580"))
        val lock = AppLockController(prefs, scope) { now }
        waitFor(AppLockController.State.LOCKED, lock)
        assertFalse(lock.unlock("1111"))
        assertEquals(AppLockController.State.LOCKED, lock.state.value)
        assertTrue(lock.unlock("2580"))
        assertEquals(AppLockController.State.OPEN, lock.state.value)
    }

    @Test fun `five wrong PINs mean a wait, even for the right one`() = runBlocking {
        prefs.setAppLockPin(AppLock.hash("2580"))
        val lock = AppLockController(prefs, scope) { now }
        waitFor(AppLockController.State.LOCKED, lock)
        repeat(5) { assertFalse(lock.unlock("0000")) }
        assertEquals(now + 30_000, lock.waitUntil.value)
        assertFalse(lock.unlock("2580"))
        // Closing MNYBOXD and opening it again doesn't start over.
        val reopened = AppLockController(prefs, scope) { now }
        waitFor(AppLockController.State.LOCKED, reopened)
        assertEquals(5, reopened.failures.value)
        assertEquals(now + 30_000, reopened.waitUntil.value)
        assertFalse(reopened.unlock("2580"))
        now += 30_000
        assertTrue(lock.unlock("2580"))
        assertEquals(0, lock.failures.value)
    }

    @Test fun `no PIN, no lock`() {
        val lock = AppLockController(prefs, scope) { now }
        waitFor(AppLockController.State.OPEN, lock)
    }

    @Test fun `it locks again after the chosen time in the background, not for a trip to a file picker`() = runBlocking {
        prefs.setAppLockPin(AppLock.hash("2580"))
        prefs.setAppLockAfter(30)
        val lock = AppLockController(prefs, scope) { now }
        waitFor(AppLockController.State.LOCKED, lock)
        lock.open()
        val activity = Robolectric.buildActivity(Activity::class.java).get()
        lock.onActivityStarted(activity)

        // 10 seconds away: still open.
        lock.onActivityStopped(activity); now += 10_000; lock.onActivityStarted(activity)
        kotlinx.coroutines.delay(200)
        assertEquals(AppLockController.State.OPEN, lock.state.value)

        // A file picker for 2 minutes: still open.
        lock.goingOutside(); lock.onActivityStopped(activity); now += 120_000; lock.onActivityStarted(activity)
        kotlinx.coroutines.delay(200)
        assertEquals(AppLockController.State.OPEN, lock.state.value)

        // Away for a minute: locked.
        lock.onActivityStopped(activity); now += 60_000; lock.onActivityStarted(activity)
        waitFor(AppLockController.State.LOCKED, lock)
    }

    @Test fun `switching the lock off opens the app`() = runBlocking {
        prefs.setAppLockPin(AppLock.hash("2580"))
        val lock = AppLockController(prefs, scope) { now }
        waitFor(AppLockController.State.LOCKED, lock)
        prefs.setAppLockPin(null)
        waitFor(AppLockController.State.OPEN, lock)
        assertFalse(prefs.preferences.first().appLockOn)
    }
}
