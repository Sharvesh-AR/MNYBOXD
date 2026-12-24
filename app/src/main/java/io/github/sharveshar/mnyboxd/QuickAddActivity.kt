// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.github.sharveshar.mnyboxd.data.db.DatabaseState
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.shortcut.SharedMessage
import io.github.sharveshar.mnyboxd.ui.bill.BillPrinter
import io.github.sharveshar.mnyboxd.ui.bill.BillPrinterHost
import io.github.sharveshar.mnyboxd.ui.bill.LocalBillPrinter
import io.github.sharveshar.mnyboxd.ui.nextEntry
import io.github.sharveshar.mnyboxd.ui.components.LocalReducedMotion
import io.github.sharveshar.mnyboxd.ui.components.LocalSecureWindows
import io.github.sharveshar.mnyboxd.ui.components.rememberReducedMotion
import io.github.sharveshar.mnyboxd.ui.components.setSecure
import io.github.sharveshar.mnyboxd.ui.navigation.EntryRoute
import io.github.sharveshar.mnyboxd.ui.navigation.PopupBaseRoute
import io.github.sharveshar.mnyboxd.ui.quickAddDestinations
import io.github.sharveshar.mnyboxd.ui.theme.Palettes
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import io.github.sharveshar.mnyboxd.ui.theme.ThemeCache

/**
 * Quick Add as a pop-up over whatever is on screen, for entry points outside the app: the Quick
 * Settings tile, home-screen widgets, launcher shortcuts and the "Add expense" icon. Transparent window in its own task, excluded from recents: when Quick Add
 * closes the activity finishes and the user is back exactly where they were.
 *
 * It honours only fixed actions (add, speak, add income) and text shared to it, which fills the form in and saves
 * nothing ([SharedMessage]); other extras and data are ignored. A second launch while Quick Add is already showing is
 * ignored, so a shortcut can never stack two pop-ups; a newly shared message replaces what's in it.
 */
class QuickAddActivity : ComponentActivity() {
    /** A message shared while the pop-up was already open, until it's shown. */
    private var newMessage by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        newMessage = SharedMessage.from(intent) ?: return
        // Recreated from here on (rotation, theme), it's this message that counts.
        setIntent(intent)
    }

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

    override fun onCreate(savedInstanceState: Bundle?) {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val startPalette = Palettes.of(ThemeCache.read(this).resolve(night))
        val bars = if (startPalette.isDark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        super.onCreate(savedInstanceState)
        // Opened from Expense Check-in's Add Expense (or anywhere): its question is answered.
        io.github.sharveshar.mnyboxd.reminders.ExpenseCheckIn.clearNotification(this)
        val voice = intent?.action == MainActivity.ACTION_VOICE_ADD
        val income = intent?.action == MainActivity.ACTION_ADD_INCOME
        val message = SharedMessage.from(intent)
        if (savedInstanceState == null) {
            // Income and shared messages have no launcher shortcut of their own to rank.
            if (!income && message == null) runCatching { ShortcutManagerCompat.reportShortcutUsed(this, if (voice) MainActivity.SHORTCUT_VOICE else MainActivity.SHORTCUT_ADD) }
            // MNYBOXD never shows over the lock screen: ask to unlock first.
            val keyguard = getSystemService(KeyguardManager::class.java)
            if (keyguard?.isKeyguardLocked == true) keyguard.requestDismissKeyguard(this, null)
        }
        val container = appContainer

        setContent {
            val db by container.databaseManager.state.collectAsStateWithLifecycle()
            val prefs by container.preferences.preferences.collectAsStateWithLifecycle(initialValue = null)
            val palette = Palettes.of((prefs?.theme ?: ThemeCache.read(this)).resolve(isSystemInDarkTheme()))
            val secure = prefs?.secureScreen == true
            LaunchedEffect(secure) { window.setSecure(secure) }
            CompositionLocalProvider(LocalReducedMotion provides rememberReducedMotion(), LocalSecureWindows provides secure, io.github.sharveshar.mnyboxd.ui.components.LocalHideBalances provides (prefs?.hideBalances == true)) {
                MnyboxdTheme(palette) {
                    val p = prefs
                    when {
                        // Still opening the encrypted database: stay transparent for the moment it takes.
                        db is DatabaseState.Opening || p == null -> Unit
                        // First run, or the database needs attention: the full app handles those.
                        db !is DatabaseState.Ready || !p.onboardingDone -> LaunchedEffect(Unit) { openAppInstead() }
                        else -> io.github.sharveshar.mnyboxd.ui.lock.AppLockGate(container) {
                            QuickAddPopup(voice, income, message, newMessage, onShown = { newMessage = null }, onFinished = ::finishQuietly)
                        }
                    }
                }
            }
        }
    }

    private fun openAppInstead() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finishQuietly()
    }

    private fun finishQuietly() {
        if (isFinishing) return
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        /**
         * Opens Quick Add as a pop-up: on Expense, by voice ([MainActivity.ACTION_VOICE_ADD]) or on
         * Income ([MainActivity.ACTION_ADD_INCOME]).
         */
        fun launchIntent(context: Context, action: String = MainActivity.ACTION_QUICK_ADD): Intent =
            Intent(action).setClass(context, QuickAddActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

@Composable
private fun QuickAddPopup(startVoice: Boolean, income: Boolean, message: String?, newMessage: String?, onShown: () -> Unit, onFinished: () -> Unit) {
    val nav = rememberNavController()
    val finished by rememberUpdatedState(onFinished)
    var opened by rememberSaveable { mutableStateOf(false) }
    val printer = remember { BillPrinter() }
    CompositionLocalProvider(LocalBillPrinter provides printer) {
        NavHost(nav, startDestination = PopupBaseRoute) {
            // Nothing of its own: whatever app was on screen shows through behind the sheet.
            composable<PopupBaseRoute> { Box(Modifier.fillMaxSize()) }
            quickAddDestinations(nav)
        }
    }
    // Back, or a tap beside the bill, sends it off at once.
    BackHandler(enabled = printer.job != null) { printer.file() }
    BillPrinterHost(printer, onAddMore = { nav.navigate(it.nextEntry()) { launchSingleTop = true } }, coversScreen = true)
    LaunchedEffect(Unit) {
        if (!opened) {
            opened = true
            // Unlocking can take a while: by then a newer message may have been shared.
            val first = newMessage ?: message
            if (newMessage != null) onShown()
            nav.navigate(EntryRoute(startVoice = startVoice, type = if (income) TransactionType.INCOME.name else TransactionType.EXPENSE.name, message = first.orEmpty()))
        }
    }
    LaunchedEffect(newMessage) {
        if (newMessage == null || !opened) return@LaunchedEffect
        onShown()
        printer.file()
        nav.navigate(EntryRoute(message = newMessage)) { popUpTo<PopupBaseRoute>() }
    }
    // When Quick Add (and any account editor it opened) is gone and its bill has been shown, so is
    // the pop-up: the empty base screen is on top again.
    val top by nav.currentBackStackEntryAsState()
    val printing = printer.job != null
    LaunchedEffect(top, opened, printing) {
        // The back stack itself is asked too: just after Add more, [top] can still be a frame behind.
        if (opened && !printing && top?.destination?.hasRoute(PopupBaseRoute::class) == true &&
            nav.currentBackStackEntry?.destination?.hasRoute(PopupBaseRoute::class) == true
        ) finished()
    }
}
