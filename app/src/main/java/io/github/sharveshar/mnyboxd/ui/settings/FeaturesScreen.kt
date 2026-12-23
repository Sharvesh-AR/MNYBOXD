// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.settings

import androidx.compose.material.icons.automirrored.rounded.ShortText
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.data.prefs.Feature
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.ui.cards.Note
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.launch

internal fun Feature.icon(): ImageVector = when (this) {
    Feature.CALCULATOR -> Icons.Rounded.Calculate
    Feature.SPLIT -> Icons.Rounded.CallSplit
    Feature.REPEATING -> Icons.Rounded.Repeat
    Feature.RECEIPTS -> Icons.Rounded.PhotoCamera
    Feature.CURRENCY -> Icons.Rounded.CurrencyExchange
    Feature.CALENDAR -> Icons.Rounded.CalendarMonth
    Feature.RECAP -> Icons.Rounded.Event
    Feature.PLACES -> Icons.Rounded.Storefront
    Feature.FAVOURITES -> Icons.Rounded.Star
    Feature.SMART_CATEGORY -> Icons.Rounded.AutoFixHigh
    Feature.BANK_MESSAGES -> Icons.Rounded.Sms
    Feature.NOTE_SUGGESTIONS -> Icons.AutoMirrored.Rounded.ShortText
    Feature.AFFORD -> Icons.Rounded.ShoppingBag
    Feature.FORECAST -> Icons.AutoMirrored.Rounded.TrendingUp
    Feature.YEAR -> Icons.Rounded.AutoAwesome
}

/** Settings → Features: every optional feature, each with its own switch. */
@Composable
fun FeaturesScreen(prefs: PreferencesRepository, onBack: () -> Unit) {
    val p by prefs.preferences.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    SubScreen("Features", onBack) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Note("Switch on what you use. Switching something off only hides it: nothing you recorded is deleted.")
            Feature.entries.forEach { f ->
                SwitchRow(f.icon(), f.title, f.summary, checked = p?.has(f) ?: f.default) { on -> scope.launch { prefs.setFeature(f, on) } }
            }
            Spacer(Modifier.height(Space.xxxl))
        }
    }
}
