// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.data.prefs.UserPreferences
import io.github.sharveshar.mnyboxd.data.testDatabase
import io.github.sharveshar.mnyboxd.ui.navigation.LocalAppContainer
import io.github.sharveshar.mnyboxd.ui.theme.MnyboxdTheme
import io.github.sharveshar.mnyboxd.update.AppUpdater
import io.github.sharveshar.mnyboxd.update.Release
import io.github.sharveshar.mnyboxd.update.Releases
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import kotlin.time.Duration.Companion.minutes

/** The update pop-up Home opens by itself, and the switch for it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class UpdateOfferUiTest {
    @get:Rule(order = 0) val watchdog = HangWatchdog(2.minutes)
    @get:Rule(order = 1) val compose = createComposeRule()

    private lateinit var db: MnyboxdDatabase
    private lateinit var container: AppContainer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var requests = 0
    /** Read off the main thread: waiting there for a setting the app is still saving would deadlock. */
    private lateinit var saved: StateFlow<UserPreferences?>

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = testDatabase()
        val prefs = PreferencesRepository(context)
        val release = Release(
            "99.0.0", "https://github.com/${Releases.REPO}/releases/tag/v99.0.0",
            "https://github.com/${Releases.REPO}/releases/download/v99.0.0/MNYBOXD.apk", 1, null, null, listOf("A brand-new feature."),
        )
        container = AppContainer(context, AppUpdater(context, scope, prefs, automatic = true, latest = { requests++; release }))
        container.databaseManager.useForTesting(db)
        runBlocking {
            prefs.clearAll()
            prefs.setOnboardingDone()
            // Not this session's question: the update is what's being tested.
            prefs.setNotificationPermissionAsked()
        }
        saved = prefs.preferences.stateIn(scope, SharingStarted.Eagerly, null)
    }

    @After fun tearDown() {
        // A setting the app is still saving finishes on the main thread, so keep that running meanwhile.
        val cleared = scope.launch { container.preferences.clearAll() }
        while (!cleared.isCompleted) { ShadowLooper.idleMainLooper(); Thread.sleep(5) }
        scope.cancel()
        db.close()
    }

    private fun launchApp() {
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides container) { MnyboxdTheme { MnyboxdApp(container, emptyFlow()) } }
        }
        compose.waitForIdle()
    }

    private fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test fun `opening MNYBOXD shows a new version without being asked, and later means later`() {
        launchApp()
        compose.waitUntil(15_000) { compose.mainClock.advanceTimeBy(100); shown("Software update") }
        compose.onNodeWithText("MNYBOXD 99.0.0 is available to download.").assertIsDisplayed()
        compose.onNodeWithText("A brand-new feature.").assertIsDisplayed()
        compose.onNodeWithText("Download now").assertIsDisplayed()

        compose.onNodeWithText("Remind me later").performClick()
        compose.waitUntil(5_000) { !shown("Software update") }
        compose.waitUntil(5_000) { ShadowLooper.idleMainLooper(); saved.value?.updateOfferedVersion == "99.0.0" }
        // The arrow stays on Home for whenever they want it.
        compose.onNodeWithContentDescription("Update available").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
        assertTrue(!shown("Software update"))
        assertEquals(1, requests)
    }

    private fun switchRow(title: String) =
        compose.onNode(hasText(title) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))

    @Test fun `the daily look can be switched off, and switches keep clear of their text`() {
        runBlocking { container.preferences.setAutoUpdateCheck(false) }
        launchApp()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitForIdle()
        switchRow("Print a bill").performScrollTo().assertIsOn()
        // The longest row: its text must stop at least 16dp before the 52dp toggle.
        val row = switchRow("Hide app contents").performScrollTo().fetchSemanticsNode()
        val text = compose.onNodeWithText("Blocks screenshots and blurs MNYBOXD in recent apps", useUnmergedTree = true).fetchSemanticsNode()
        val toggleLeft = row.boundsInRoot.right - with(compose.density) { (20 + 52).dp.toPx() }
        assertTrue("text is too close to the toggle", toggleLeft - text.boundsInRoot.right >= with(compose.density) { 16.dp.toPx() })
        switchRow("Tell me about updates").performScrollTo().assertIsOff()
        assertEquals(0, requests)
        switchRow("Tell me about updates").performClick()
        compose.waitUntil(5_000) { ShadowLooper.idleMainLooper(); saved.value?.autoUpdateCheck == true }
        compose.waitForIdle()
        switchRow("Tell me about updates").assertIsOn()
    }
}
