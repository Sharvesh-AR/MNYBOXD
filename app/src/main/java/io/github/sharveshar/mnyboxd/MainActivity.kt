// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.core.graphics.drawable.toDrawable
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import io.github.sharveshar.mnyboxd.ui.components.LocalWordmarkIntro
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.ui.MnyboxdApp
import io.github.sharveshar.mnyboxd.ui.components.LocalReducedMotion
import io.github.sharveshar.mnyboxd.ui.components.rememberReducedMotion
import io.github.sharveshar.mnyboxd.ui.components.LocalSecureWindows
import io.github.sharveshar.mnyboxd.ui.components.setSecure
import io.github.sharveshar.mnyboxd.ui.theme.AnimatedMnyboxdTheme
import io.github.sharveshar.mnyboxd.ui.theme.Palettes
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdPalette
import io.github.sharveshar.mnyboxd.ui.theme.ThemeCache
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/** Top-level screens an external entry point (a widget) may open. */
enum class AppTab { HOME, ACTIVITY, ACCOUNTS, BUDGETS, INSIGHTS }

/** External entry points (launcher shortcuts, widgets). Only these fixed requests are honoured. */
sealed interface LaunchRequest {
    data object QuickAdd : LaunchRequest
    data object Voice : LaunchRequest
    data class Open(val tab: AppTab) : LaunchRequest
    data class OpenAccount(val id: Long) : LaunchRequest
    data class OpenSubscription(val id: Long) : LaunchRequest
    /** A Lent & borrowed reminder: that loan's page. */
    data class OpenLoan(val id: Long) : LaunchRequest
    /** The "Update MNYBOXD" notification: Home, with the update pop-up open. */
    data object ShowUpdate : LaunchRequest
    /** "Added: Salary": the repeating transactions page. */
    data object OpenRepeating : LaunchRequest
    /** The monthly recap notification: Insights on last month. */
    data object OpenRecap : LaunchRequest
}

class MainActivity : ComponentActivity() {
    // Another app's screen opened from here (a file picker, the share sheet, Android settings)
    // is a trip MNYBOXD expects to come back from: the app lock doesn't treat it as leaving.
    override fun startActivity(intent: Intent?, options: Bundle?) {
        appContainer.lock.goingOutside()
        super.startActivity(intent, options)
    }

    @Deprecated("Called by the Activity Result APIs")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        appContainer.lock.goingOutside()
        @Suppress("DEPRECATION")
        super.startActivityForResult(intent, requestCode, options)
    }
    private val launchRequests = Channel<LaunchRequest>(Channel.CONFLATED)

    override fun onCreate(savedInstanceState: Bundle?) {
        // The cached theme is read synchronously so the very first frame (window background,
        // splash, system bar icons) already matches the user's theme.
        val cachedTheme = ThemeCache.read(this)
        val startPalette = Palettes.of(cachedTheme.resolve(isNightMode()))
        applyWindowTheme(startPalette)
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)
        publishShortcuts()
        val container = appContainer
        // Home's wordmark intro belongs to a new app session: this activity created afresh (not
        // recreated after rotation or restored after the system reclaimed it) and opened from the
        // launcher, not from a widget or shortcut. Resuming from the background never recreates it.
        val playIntro = savedInstanceState == null && intent?.action == Intent.ACTION_MAIN

        setContent {
            val prefs by container.preferences.preferences.collectAsStateWithLifecycle(initialValue = null)
            val choice = prefs?.theme ?: cachedTheme
            val palette = Palettes.of(choice.resolve(isSystemInDarkTheme()))
            LaunchedEffect(palette) { applyWindowTheme(palette) }
            LaunchedEffect(prefs?.theme) { prefs?.theme?.let { ThemeCache.write(this@MainActivity, it) } }
            val secure = prefs?.secureScreen == true
            LaunchedEffect(secure) { window.setSecure(secure) }
            val reduced = rememberReducedMotion()
            val intro = remember { mutableStateOf(playIntro) }
            CompositionLocalProvider(LocalReducedMotion provides reduced, LocalSecureWindows provides secure, LocalWordmarkIntro provides intro) {
                AnimatedMnyboxdTheme(palette, reduced) {
                    io.github.sharveshar.mnyboxd.ui.lock.AppLockGate(container) {
                        MnyboxdApp(container, launchRequests.receiveAsFlow())
                    }
                }
            }
        }
    }

    private fun isNightMode() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun applyWindowTheme(palette: MnyboxdPalette) {
        window.setBackgroundDrawable(palette.background.toArgb().toDrawable())
        val style = if (palette.isDark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /**
     * Accepts only our own fixed actions. Data is ignored, and the only extras read (an account
     * id for ACTION_OPEN_ACCOUNT, a subscription id for ACTION_OPEN_SUBSCRIPTION, a loan id for
     * ACTION_OPEN_LOAN) must be positive numbers; anything else falls back to the tab it belongs to.
     * At most this opens one of MNYBOXD's own screens.
     */
    private fun handleIntent(intent: Intent?) {
        val request = when (intent?.action) {
            ACTION_QUICK_ADD -> LaunchRequest.QuickAdd
            ACTION_VOICE_ADD -> LaunchRequest.Voice
            ACTION_OPEN_HOME -> LaunchRequest.Open(AppTab.HOME)
            ACTION_SHOW_UPDATE -> LaunchRequest.ShowUpdate
            ACTION_OPEN_REPEATING -> LaunchRequest.OpenRepeating
            ACTION_OPEN_RECAP -> LaunchRequest.OpenRecap
            ACTION_OPEN_BUDGETS -> LaunchRequest.Open(AppTab.BUDGETS)
            ACTION_OPEN_ACCOUNTS -> LaunchRequest.Open(AppTab.ACCOUNTS)
            ACTION_OPEN_INSIGHTS -> LaunchRequest.Open(AppTab.INSIGHTS)
            ACTION_OPEN_ACCOUNT -> runCatching { intent.getLongExtra(EXTRA_ACCOUNT_ID, 0L) }.getOrDefault(0L)
                .let { id -> if (id > 0) LaunchRequest.OpenAccount(id) else LaunchRequest.Open(AppTab.ACCOUNTS) }
            // A subscription reminder: that subscription's page, or Budgets if the id is no good.
            ACTION_OPEN_SUBSCRIPTION -> runCatching { intent.getLongExtra(EXTRA_SUBSCRIPTION_ID, 0L) }.getOrDefault(0L)
                .let { id -> if (id > 0) LaunchRequest.OpenSubscription(id) else LaunchRequest.Open(AppTab.BUDGETS) }
            ACTION_OPEN_LOAN -> runCatching { intent.getLongExtra(EXTRA_LOAN_ID, 0L) }.getOrDefault(0L)
                .let { id -> if (id > 0) LaunchRequest.OpenLoan(id) else LaunchRequest.Open(AppTab.BUDGETS) }
            else -> null
        } ?: return
        launchRequests.trySend(request)
        if (request != LaunchRequest.QuickAdd && request != LaunchRequest.Voice) return
        // Lets the launcher rank shortcuts by actual use.
        runCatching { ShortcutManagerCompat.reportShortcutUsed(this, if (request == LaunchRequest.Voice) SHORTCUT_VOICE else SHORTCUT_ADD) }
        // A shortcut can arrive while the phone is locked. MNYBOXD never shows over the keyguard,
        // so ask the user to unlock; Quick Add is waiting behind it.
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard?.isKeyguardLocked == true) keyguard.requestDismissKeyguard(this, null)
    }

    private fun publishShortcuts() {
        runCatching {
            ShortcutManagerCompat.setDynamicShortcuts(
                this,
                listOf(
                    ShortcutInfoCompat.Builder(this, SHORTCUT_ADD)
                        .setShortLabel("Add expense")
                        .setLongLabel("Add an expense")
                        .setIcon(IconCompat.createWithResource(this, R.drawable.ic_shortcut_add))
                        .setIntent(QuickAddActivity.launchIntent(this, ACTION_QUICK_ADD))
                        .build(),
                    ShortcutInfoCompat.Builder(this, SHORTCUT_VOICE)
                        .setShortLabel("Voice expense")
                        .setLongLabel("Add an expense by voice")
                        .setIcon(IconCompat.createWithResource(this, R.drawable.ic_shortcut_mic))
                        .setIntent(QuickAddActivity.launchIntent(this, ACTION_VOICE_ADD))
                        .build(),
                ),
            )
        }
    }

    companion object {
        const val ACTION_QUICK_ADD = "${StableNames.PACKAGE_ID}.action.QUICK_ADD"
        const val ACTION_VOICE_ADD = "${StableNames.PACKAGE_ID}.action.VOICE_ADD"
        /** Quick Add with Income selected (the Add income widget). */
        const val ACTION_ADD_INCOME = "${StableNames.PACKAGE_ID}.action.ADD_INCOME"
        const val ACTION_OPEN_HOME = "${StableNames.PACKAGE_ID}.action.OPEN_HOME"
        const val ACTION_SHOW_UPDATE = "${StableNames.PACKAGE_ID}.action.SHOW_UPDATE"
        const val ACTION_OPEN_REPEATING = "${StableNames.PACKAGE_ID}.action.OPEN_REPEATING"
        const val ACTION_OPEN_RECAP = "${StableNames.PACKAGE_ID}.action.OPEN_RECAP"
        const val ACTION_OPEN_BUDGETS = "${StableNames.PACKAGE_ID}.action.OPEN_BUDGETS"
        const val ACTION_OPEN_ACCOUNTS = "${StableNames.PACKAGE_ID}.action.OPEN_ACCOUNTS"
        const val ACTION_OPEN_INSIGHTS = "${StableNames.PACKAGE_ID}.action.OPEN_INSIGHTS"
        const val ACTION_OPEN_ACCOUNT = "${StableNames.PACKAGE_ID}.action.OPEN_ACCOUNT"
        const val ACTION_OPEN_SUBSCRIPTION = "${StableNames.PACKAGE_ID}.action.OPEN_SUBSCRIPTION"
        const val ACTION_OPEN_LOAN = "${StableNames.PACKAGE_ID}.action.OPEN_LOAN"
        const val EXTRA_SUBSCRIPTION_ID = "subscription_id"
        const val EXTRA_LOAN_ID = "loan_id"
        const val EXTRA_ACCOUNT_ID = "account_id"
        const val SHORTCUT_ADD = "quick_add"
        const val SHORTCUT_VOICE = "voice_add"

        fun launchIntent(context: Context, action: String): Intent =
            Intent(action).setClass(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
