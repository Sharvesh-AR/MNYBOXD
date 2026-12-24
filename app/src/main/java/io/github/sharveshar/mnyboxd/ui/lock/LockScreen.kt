// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.lock

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.security.AppLock
import io.github.sharveshar.mnyboxd.security.AppLockController
import io.github.sharveshar.mnyboxd.ui.components.Wordmark
import io.github.sharveshar.mnyboxd.ui.components.pressScale
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Everything MNYBOXD shows goes inside this. While the app is locked, [content] stays where it
 * was (so the user comes back to the same screen) but is invisible, can't be touched and is hidden
 * from screen readers, and the lock screen covers it.
 */
@Composable
fun AppLockGate(container: AppContainer, content: @Composable () -> Unit) {
    val state by container.lock.state.collectAsStateWithLifecycle()
    val prefs by container.preferences.preferences.collectAsStateWithLifecycle(initialValue = null)
    val hidden = state != AppLockController.State.OPEN
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = if (hidden) 0f else 1f }
                .let { if (hidden) it.clearAndSetSemantics { } else it },
        ) { content() }
        AnimatedVisibility(state == AppLockController.State.LOCKED, enter = fadeIn(tween(120)), exit = fadeOut(tween(220))) {
            LockScreen(container.lock, biometric = prefs?.appLockBiometric != false)
        }
        if (state == AppLockController.State.CHECKING) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        }
    }
}

/** Fingerprint or face through Android's own prompt (Android 10+). Nothing biometric reaches MNYBOXD. */
object Biometrics {
    fun available(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val manager = context.getSystemService(BiometricManager::class.java) ?: return false
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        } else {
            @Suppress("DEPRECATION") manager.canAuthenticate()
        }
        return result == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun prompt(activity: Activity, title: String, onSuccess: () -> Unit, onCancel: () -> Unit = {}) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val executor = activity.mainExecutor
        val builder = BiometricPrompt.Builder(activity)
            .setTitle(title)
            .setSubtitle("Use your fingerprint or face")
            .setNegativeButton("Use PIN", executor) { _, _ -> onCancel() }
            .setConfirmationRequired(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        runCatching {
            builder.build().authenticate(
                CancellationSignal(),
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = onSuccess()
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = onCancel()
                },
            )
        }
    }
}

internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

@Composable
private fun LockScreen(lock: AppLockController, biometric: Boolean) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var pin by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }
    val waitUntil by lock.waitUntil.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(waitUntil) {
        while (System.currentTimeMillis() < waitUntil) { now = System.currentTimeMillis(); delay(250) }
        now = System.currentTimeMillis()
    }
    val waiting = now < waitUntil
    val canBiometric = biometric && remember(context) { Biometrics.available(context) }
    var asked by rememberSaveable { mutableIntStateOf(0) }
    fun askBiometric() {
        val a = activity ?: return
        Biometrics.prompt(a, "Unlock MNYBOXD", onSuccess = { lock.open() })
    }
    // Ask for the fingerprint once each time the lock appears.
    LaunchedEffect(Unit) { if (canBiometric && asked == 0) { asked = 1; delay(250); askBiometric() } }
    val keyguard = remember(context) { context.getSystemService(KeyguardManager::class.java) }
    val confirmScreenLock = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) lock.open()
    }
    // Back leaves MNYBOXD rather than reaching what's behind the lock.
    BackHandler { activity?.moveTaskToBack(true) }

    fun submit() {
        if (checking || waiting || !AppLock.isValidPin(pin)) return
        checking = true
        val tried = pin
        scope.launch {
            val ok = lock.unlock(tried)
            checking = false
            if (!ok) {
                haptics.performHapticFeedback(HapticFeedbackType.Reject)
                pin = ""
                val failures = lock.failures.value
                error = if (System.currentTimeMillis() < lock.waitUntil.value) "Too many tries" else "Wrong PIN" + if (failures >= 3) " · ${5 - failures % 5} more before a wait" else ""
                shake.snapTo(0f)
                for (x in listOf(14f, -12f, 9f, -6f, 3f, 0f)) shake.animateTo(x, tween(45))
            } else {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                pin = ""
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            // Nothing behind it can be reached.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .systemBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 380.dp).fillMaxWidth().padding(horizontal = Space.gutter),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Wordmark()
            Spacer(Modifier.height(Space.xl))
            Icon(Icons.Rounded.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(Space.sm))
            Text("Enter your PIN", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(Space.lg))
            PinDots(pin.length, Modifier.offset { IntOffset(shake.value.dp.roundToPx(), 0) })
            Spacer(Modifier.height(Space.sm))
            Text(
                when {
                    waiting -> "Too many tries. Try again in ${((waitUntil - now + 999) / 1000)} s"
                    else -> error ?: " "
                },
                style = MaterialTheme.typography.bodySmall,
                color = Mnyboxd.colors.negative,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Spacer(Modifier.height(Space.md))
            PinPad(
                enabled = !waiting && !checking,
                canSubmit = AppLock.isValidPin(pin),
                onDigit = { d -> if (pin.length < AppLock.MAX_DIGITS) { pin += d; error = null } },
                onBackspace = { pin = pin.dropLast(1) },
                onSubmit = ::submit,
            )
            Spacer(Modifier.height(Space.md))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
                if (canBiometric) {
                    TextButton(onClick = ::askBiometric) {
                        Icon(Icons.Rounded.Fingerprint, contentDescription = null)
                        Spacer(Modifier.size(Space.xs))
                        Text("Fingerprint or face")
                    }
                }
                if (keyguard?.isDeviceSecure == true) {
                    TextButton(onClick = {
                        @Suppress("DEPRECATION")
                        keyguard.createConfirmDeviceCredentialIntent("Unlock MNYBOXD", "Use your phone's screen lock. Then you can set a new PIN in Settings → App lock.")
                            ?.let { runCatching { confirmScreenLock.launch(it) } }
                    }) { Text("Forgot PIN?") }
                }
            }
        }
    }
}

@Composable
internal fun PinDots(filled: Int, modifier: Modifier = Modifier, total: Int = maxOf(AppLock.MIN_DIGITS, filled)) {
    Row(
        modifier.semantics(mergeDescendants = true) { contentDescription = if (filled == 0) "No digits entered" else "$filled digits entered" },
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        repeat(total) { i ->
            val on = i < filled
            val scale = remember { Animatable(1f) }
            LaunchedEffect(on) { if (on) { scale.snapTo(1.35f); scale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 600f)) } }
            Box(
                Modifier
                    .size(14.dp)
                    .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
                    .clip(CircleShape)
                    .background(if (on) MaterialTheme.colorScheme.primary else Mnyboxd.colors.card),
            )
        }
    }
}

/** 1–9, then ⌫ 0 ✓. */
@Composable
internal fun PinPad(enabled: Boolean, canSubmit: Boolean, onDigit: (Char) -> Unit, onBackspace: () -> Unit, onSubmit: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        listOf("123", "456", "789", "<0>").forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                row.forEach { k ->
                    val interaction = remember { MutableInteractionSource() }
                    val isSubmit = k == '>'
                    val active = enabled && (!isSubmit || canSubmit)
                    Box(
                        Modifier
                            .weight(1f)
                            .height(60.dp)
                            .pressScale(interaction, 0.92f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(
                                when {
                                    isSubmit && canSubmit -> MaterialTheme.colorScheme.primary
                                    else -> Mnyboxd.colors.card
                                },
                            )
                            .clickable(interactionSource = interaction, indication = null, enabled = active) {
                                haptics.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                                when (k) {
                                    '<' -> onBackspace()
                                    '>' -> onSubmit()
                                    else -> onDigit(k)
                                }
                            }
                            .semantics {
                                role = Role.Button
                                contentDescription = when (k) { '<' -> "Delete"; '>' -> "Unlock"; else -> k.toString() }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        when (k) {
                            '<' -> Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = null, tint = Mnyboxd.colors.muted)
                            '>' -> Icon(Icons.Rounded.Check, contentDescription = null, tint = if (canSubmit) MaterialTheme.colorScheme.onPrimary else Mnyboxd.colors.muted)
                            else -> Text(k.toString(), style = MaterialTheme.typography.headlineSmall, color = if (enabled) MaterialTheme.colorScheme.onSurface else Mnyboxd.colors.muted)
                        }
                    }
                }
            }
        }
    }
}
