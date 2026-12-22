// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.update

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.HangWatchdog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.minutes

/** The "Update MNYBOXD" notification: what it says, once per version, and gone when asked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdateNotifierTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val notifications get() = app.getSystemService(NotificationManager::class.java)

    private fun release(version: String, highlights: List<String> = listOf("Credit card bills.", "Faster updates.")) = Release(
        version, "https://github.com/${Releases.REPO}/releases/tag/v$version",
        "https://github.com/${Releases.REPO}/releases/download/v$version/MNYBOXD.apk", 1, null, null, highlights,
    )

    @Before fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notifications.cancelAll()
    }

    @Test fun `once per newer version`() {
        assertTrue(UpdateNotifier.shouldNotify(release("2.14.1"), "2.14.0", null))
        assertFalse(UpdateNotifier.shouldNotify(release("2.14.1"), "2.14.0", "2.14.1"))
        assertTrue("a later one", UpdateNotifier.shouldNotify(release("2.15.0"), "2.14.0", "2.14.1"))
        assertFalse("installed", UpdateNotifier.shouldNotify(release("2.14.0"), "2.14.0", null))
        assertFalse("older", UpdateNotifier.shouldNotify(release("2.13.0"), "2.14.0", null))
    }

    @Test fun `it names the version, the highlights, and that records stay`() {
        val (title, short, long) = UpdateNotifier.text(release("2.14.1"), "2.14.0-debug")
        assertEquals("Update MNYBOXD to 2.14.1", title)
        assertEquals("Credit card bills.", short)
        assertEquals("• Credit card bills.\n• Faster updates.\nYou have 2.14.0. Your records stay when you update.", long)
        assertEquals("A new version of MNYBOXD is ready.", UpdateNotifier.text(release("2.14.1", emptyList()), "2.14.0").second)
    }

    @Test fun `posted with an Update button that opens MNYBOXD, and cancelled`() {
        assertTrue(UpdateNotifier.post(app, release("2.14.1"), installed = "2.14.0"))
        val shown = notifications.activeNotifications.single { it.tag == UpdateNotifier.TAG }
        assertEquals("Update MNYBOXD to 2.14.1", shown.notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Update", shown.notification.actions.single().title.toString())
        assertEquals(UpdateNotifier.CHANNEL_ID, shown.notification.channelId)
        UpdateNotifier.cancel(app)
        assertTrue(notifications.activeNotifications.none { it.tag == UpdateNotifier.TAG })
    }

    @Test fun `nothing is posted without notification permission`() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(UpdateNotifier.post(app, release("2.14.1"), installed = "2.14.0"))
    }
}
