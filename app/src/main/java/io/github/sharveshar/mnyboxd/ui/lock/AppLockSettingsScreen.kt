// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.lock

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockReset
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.security.AppLock
import io.github.sharveshar.mnyboxd.ui.cards.Heading
import io.github.sharveshar.mnyboxd.ui.cards.Note
import io.github.sharveshar.mnyboxd.ui.components.PrimaryButton
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.settings.SwitchRow
import io.github.sharveshar.mnyboxd.ui.settings.SettingsLink
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PinStep { NONE, CHECK_TO_TURN_OFF, CHECK_TO_CHANGE, NEW, CONFIRM }

/** Settings → App lock: set, change or remove the PIN, fingerprint or face, and when it locks. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppLockSettingsScreen(container: AppContainer, onBack: () -> Unit) {
    val p by container.preferences.preferences.collectAsStateWithLifecycle(initialValue = null)
    val prefs = p ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by rememberSaveable { mutableStateOf(PinStep.NONE) }
    var first by rememberSaveable { mutableStateOf("") }
    val canBiometric = remember(context) { Biometrics.available(context) }
    BackHandler(step != PinStep.NONE) { step = PinStep.NONE; first = "" }

    SubScreen("App lock", onBack = { if (step != PinStep.NONE) { step = PinStep.NONE; first = "" } else onBack() }) {
        AnimatedContent(step, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) }, label = "pin step") { s ->
            when (s) {
                PinStep.NONE -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    if (!prefs.appLockOn) {
                        Column(Modifier.fillMaxWidth().padding(Space.gutter), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.height(Space.md))
                            Text("Keep MNYBOXD to yourself", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                            Spacer(Modifier.height(Space.sm))
                            Text(
                                "Ask for a PIN" + (if (canBiometric) ", or your fingerprint or face," else "") +
                                    " each time MNYBOXD opens, so someone holding your unlocked phone can't see your money. Widgets and Quick Add are locked too.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Mnyboxd.colors.muted,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(Space.xl))
                            PrimaryButton(text = "Set a PIN", onClick = { step = PinStep.NEW }, modifier = Modifier.fillMaxWidth())
                        }
                    } else {
                        SwitchRow(Icons.Rounded.Lock, "App lock", "On. MNYBOXD asks for your PIN when it opens", checked = true) { step = PinStep.CHECK_TO_TURN_OFF }
                        SettingsLink(Icons.Rounded.LockReset, "Change PIN", "You'll need the current one") { step = PinStep.CHECK_TO_CHANGE }
                        if (canBiometric) {
                            SwitchRow(Icons.Rounded.Fingerprint, "Fingerprint or face", "Unlock without typing the PIN", checked = prefs.appLockBiometric) {
                                scope.launch { container.preferences.setAppLockBiometric(it) }
                            }
                        }
                        Heading("Lock again")
                        Note("After MNYBOXD has been in the background for")
                        FlowRow(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                            AppLock.AFTER_CHOICES.forEach { sec ->
                                SelectChip(selected = prefs.appLockAfterSeconds == sec, label = AppLock.afterLabel(sec), onClick = { scope.launch { container.preferences.setAppLockAfter(sec) } })
                            }
                        }
                        Spacer(Modifier.height(Space.lg))
                        if (!prefs.secureScreen) {
                            SettingsLink(Icons.Rounded.VisibilityOff, "Also hide MNYBOXD in recent apps", "Turns on Settings → Hide app contents, which also blocks screenshots") {
                                scope.launch { container.preferences.setSecureScreen(true) }
                            }
                        }
                        SettingsLink(Icons.Rounded.Lock, "Lock now", "See it working") { container.lock.lockNow() }
                        Note("If you forget the PIN, you can unlock with your phone's own screen lock and set a new one. A backup doesn't include the PIN.")
                    }
                }
                else -> PinEntry(
                    title = when (s) {
                        PinStep.CHECK_TO_TURN_OFF, PinStep.CHECK_TO_CHANGE -> "Enter your current PIN"
                        PinStep.NEW -> "Choose a PIN"
                        else -> "Enter it again"
                    },
                    hint = when (s) {
                        PinStep.NEW -> "${AppLock.MIN_DIGITS} to ${AppLock.MAX_DIGITS} digits"
                        PinStep.CONFIRM -> "To be sure"
                        else -> ""
                    },
                    check = { pin ->
                        when (s) {
                            PinStep.CHECK_TO_TURN_OFF, PinStep.CHECK_TO_CHANGE -> {
                                val stored = prefs.appLockPin
                                val ok = stored != null && withContext(Dispatchers.Default) { AppLock.verify(pin, stored) }
                                if (!ok) "Wrong PIN" else {
                                    if (s == PinStep.CHECK_TO_TURN_OFF) { container.preferences.setAppLockPin(null); step = PinStep.NONE } else step = PinStep.NEW
                                    null
                                }
                            }
                            PinStep.NEW -> {
                                if (pin.toSet().size == 1 || "0123456789".contains(pin) || "9876543210".contains(pin)) "Too easy to guess. Try another"
                                else { first = pin; step = PinStep.CONFIRM; null }
                            }
                            else -> {
                                if (pin != first) { first = ""; step = PinStep.NEW; "They didn't match. Choose a PIN again" } else {
                                    val hash = withContext(Dispatchers.Default) { AppLock.hash(pin) }
                                    container.preferences.setAppLockPin(hash)
                                    container.lock.open()
                                    first = ""
                                    step = PinStep.NONE
                                    null
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

/** A PIN typed on MNYBOXD's own pad; [check] returns an error to show, or null when it's done. */
@Composable
private fun PinEntry(title: String, hint: String, check: suspend (String) -> String?) {
    val scope = rememberCoroutineScope()
    var pin by remember(title) { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.gutter).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(Space.xl))
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        if (hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
        Spacer(Modifier.height(Space.lg))
        PinDots(pin.length)
        Spacer(Modifier.height(Space.sm))
        AnimatedVisibility(error != null) {
            Text(error.orEmpty(), color = Mnyboxd.colors.negative, style = MaterialTheme.typography.bodySmall, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        Spacer(Modifier.height(Space.lg))
        Column(Modifier.widthIn(max = 380.dp)) {
            PinPad(
                enabled = !busy,
                canSubmit = AppLock.isValidPin(pin),
                onDigit = { d -> if (pin.length < AppLock.MAX_DIGITS) { pin += d; error = null } },
                onBackspace = { pin = pin.dropLast(1) },
                onSubmit = {
                    busy = true
                    val typed = pin
                    scope.launch {
                        error = check(typed)
                        pin = ""
                        busy = false
                    }
                },
            )
        }
    }
}
