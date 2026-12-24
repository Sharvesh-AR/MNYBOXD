// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.security

import android.app.Activity
import android.app.Application
import android.os.Bundle
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The app lock's PIN. It is never stored: only "v1:<salt>:<hash>", a PBKDF2-HMAC-SHA256 hash
 * with a random 16-byte salt and [ITERATIONS] rounds, in MNYBOXD's private preferences.
 */
object AppLock {
    const val MIN_DIGITS = 4
    const val MAX_DIGITS = 8
    private const val ITERATIONS = 120_000
    private const val BITS = 256
    /** Choices for "Lock after": straight away, 30 seconds, 1 minute, 5 minutes. */
    val AFTER_CHOICES = listOf(0, 30, 60, 300)

    fun isValidPin(pin: String): Boolean = pin.length in MIN_DIGITS..MAX_DIGITS && pin.all { it in '0'..'9' }

    fun hash(pin: String, salt: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }): String {
        require(isValidPin(pin))
        val b64 = Base64.getEncoder().withoutPadding()
        return "v1:" + b64.encodeToString(salt) + ":" + b64.encodeToString(derive(pin, salt))
    }

    /** Whether [pin] matches [stored]; a damaged [stored] matches nothing. Constant-time compare. */
    fun verify(pin: String, stored: String): Boolean {
        val parts = stored.split(':')
        if (parts.size != 3 || parts[0] != "v1" || !isValidPin(pin)) return false
        val dec = Base64.getDecoder()
        val salt = runCatching { dec.decode(parts[1]) }.getOrNull() ?: return false
        val expected = runCatching { dec.decode(parts[2]) }.getOrNull() ?: return false
        return MessageDigest.isEqual(derive(pin, salt), expected)
    }

    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun afterLabel(seconds: Int): String = when (seconds) {
        0 -> "Straight away"
        in 1..59 -> "After $seconds seconds"
        60 -> "After 1 minute"
        else -> "After ${seconds / 60} minutes"
    }

    /**
     * Wrong PINs in a row before a wait, and the wait: 30 seconds after 5, doubling with every 5
     * more, up to 15 minutes.
     */
    fun waitAfter(failures: Int): Long {
        if (failures < 5) return 0
        val steps = (failures / 5 - 1).coerceAtMost(5)
        return (30_000L shl steps).coerceAtMost(15 * 60_000L)
    }
}

/**
 * Whether MNYBOXD is locked right now. It locks when the process starts (if a PIN is set) and
 * when MNYBOXD comes back after being in the background for the user's "Lock after" time.
 * MNYBOXD's own trips to other apps (a file picker, the share sheet, Android settings) don't count
 * as leaving, unless they last over [OUTSIDE_LIMIT_MS].
 */
class AppLockController(
    private val prefs: PreferencesRepository,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) : Application.ActivityLifecycleCallbacks {
    enum class State { CHECKING, LOCKED, OPEN }

    private val _state = MutableStateFlow(State.CHECKING)
    val state: StateFlow<State> = _state.asStateFlow()

    private var started = 0
    private var backgroundAt: Long? = null
    private var outsideSince: Long? = null

    /** Wrong PINs in a row, and until when entry is paused. */
    private val _failures = MutableStateFlow(0)
    val failures: StateFlow<Int> = _failures.asStateFlow()
    private val _waitUntil = MutableStateFlow(0L)
    val waitUntil: StateFlow<Long> = _waitUntil.asStateFlow()

    init {
        scope.launch {
            val p = prefs.preferences.first()
            _failures.value = p.appLockFailures
            // A clock turned back can't make the wait longer than the longest one.
            _waitUntil.value = p.appLockWaitUntil.coerceAtMost(clock() + AppLock.waitAfter(Int.MAX_VALUE))
            if (_state.value == State.CHECKING) _state.value = if (p.appLockOn) State.LOCKED else State.OPEN
            // A PIN switched off elsewhere (Settings, Reset) opens the app.
            prefs.preferences.collect { if (!it.appLockOn) _state.value = State.OPEN }
        }
    }

    /** MNYBOXD is about to show another app's screen and expects to come back. */
    fun goingOutside() { outsideSince = clock() }

    /** Unlocks if [pin] is right. Wrong PINs count towards a wait. Returns whether it unlocked. */
    suspend fun unlock(pin: String): Boolean {
        if (clock() < _waitUntil.value) return false
        val stored = prefs.preferences.first().appLockPin ?: run { _state.value = State.OPEN; return true }
        val ok = withContext(Dispatchers.Default) { AppLock.verify(pin, stored) }
        if (ok) {
            open()
        } else {
            val n = _failures.value + 1
            _failures.value = n
            val wait = AppLock.waitAfter(n)
            if (wait > 0 && n % 5 == 0) _waitUntil.value = clock() + wait
            runCatching { prefs.setAppLockAttempts(n, _waitUntil.value) }
        }
        return ok
    }

    /** Fingerprint, face, or the phone's own screen lock confirmed it's the owner. */
    fun open() {
        val hadFailures = _failures.value != 0 || _waitUntil.value != 0L
        _failures.value = 0
        _waitUntil.value = 0
        _state.value = State.OPEN
        if (hadFailures) scope.launch { runCatching { prefs.setAppLockAttempts(0, 0) } }
    }

    /** Locks now (Settings → App lock → Lock now, or right after the PIN is set, to show it works). */
    fun lockNow() { _state.value = State.LOCKED }

    private fun onForeground() {
        val away = backgroundAt ?: return
        backgroundAt = null
        val outside = outsideSince
        outsideSince = null
        scope.launch {
            val p = prefs.preferences.first()
            if (!p.appLockOn || _state.value != State.OPEN) return@launch
            val now = clock()
            val awayFor = now - away
            val expected = outside != null && now - outside < OUTSIDE_LIMIT_MS
            if (!expected && awayFor >= p.appLockAfterSeconds * 1000L) _state.value = State.LOCKED
        }
    }

    override fun onActivityStarted(activity: Activity) {
        if (started++ == 0) onForeground()
    }

    override fun onActivityStopped(activity: Activity) {
        if (activity.isChangingConfigurations) { started = (started - 1).coerceAtLeast(0); return }
        started = (started - 1).coerceAtLeast(0)
        if (started == 0) backgroundAt = clock()
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    companion object {
        const val OUTSIDE_LIMIT_MS = 10 * 60_000L
    }
}
