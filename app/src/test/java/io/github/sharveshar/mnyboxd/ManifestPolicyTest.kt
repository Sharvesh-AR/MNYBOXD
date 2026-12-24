// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import kotlin.time.Duration.Companion.minutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Google Play Protect's "enhanced fraud protection" blocks installing, from a browser, messaging
 * app or file manager, any app that declares one of four things: RECEIVE_SMS, READ_SMS, a
 * notification listener or an accessibility service. The user sees "App blocked to protect your
 * device". MNYBOXD.apk is installed exactly that way, so it must declare none of them.
 * https://developers.google.com/android/play-protect/warning-dev-guidance
 *
 * Runs against the merged manifest, so permissions and services added by libraries count too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManifestPolicyTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Suppress("DEPRECATION") // The int-flags overload is the only one available below API 33.
    private fun packageInfo(): PackageInfo = context.packageManager.getPackageInfo(
        context.packageName,
        PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES or PackageManager.MATCH_DISABLED_COMPONENTS,
    )

    private fun servicesGuardedBy(permission: String): List<String> =
        packageInfo().services.orEmpty().filter { it.permission == permission }.map { it.name }

    @Test fun `requests neither SMS permission`() {
        val requested = packageInfo().requestedPermissions.orEmpty().toSet()
        assertEquals(emptySet<String>(), requested intersect setOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS))
    }

    @Test fun `declares no notification listener`() {
        assertEquals(emptyList<String>(), servicesGuardedBy(Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE))
    }

    @Test fun `declares no accessibility service`() {
        assertEquals(emptyList<String>(), servicesGuardedBy(Manifest.permission.BIND_ACCESSIBILITY_SERVICE))
    }

    @Test fun `requests only the microphone, what its updates need and Expense Check-in's notifications`() {
        // Voice entry needs the microphone; looking for and fetching updates needs internet and
        // the right to hand the downloaded APK to Android's installer; Expense Check-in posts one
        // notification a day and resets its alarm after a restart. Anything new here needs a
        // reason in SECURITY.md (library-added ones included, as this reads the merged manifest).
        val requested = packageInfo().requestedPermissions.orEmpty()
            .filterNot { it == "${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" }
        assertEquals(
            listOf(
                Manifest.permission.RECORD_AUDIO, Manifest.permission.INTERNET, Manifest.permission.REQUEST_INSTALL_PACKAGES,
                Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.RECEIVE_BOOT_COMPLETED, Manifest.permission.USE_BIOMETRIC,
            ).sorted(),
            requested.sorted(),
        )
    }

    @Test fun `the only thing other apps can send it is text, to Quick Add`() {
        fun takes(action: String, type: String) = context.packageManager.queryIntentActivities(Intent(action).setType(type).setPackage(context.packageName), 0)
            .map { it.activityInfo.targetActivity ?: it.activityInfo.name }
        assertEquals(listOf(QuickAddActivity::class.java.name), takes(Intent.ACTION_SEND, "text/plain"))
        for ((action, type) in listOf(
            Intent.ACTION_SEND to "image/jpeg", Intent.ACTION_SEND to "application/pdf", Intent.ACTION_SEND to "text/html",
            Intent.ACTION_SEND_MULTIPLE to "text/plain", Intent.ACTION_VIEW to "text/plain", Intent.ACTION_PROCESS_TEXT to "text/plain",
        )) assertEquals("$action $type", emptyList<String>(), takes(action, type))
    }

    @Test fun `the uninstall dialog offers to keep MNYBOXD's data`() {
        // No account means uninstalling deletes everything; hasFragileUserData (Android 10+) makes
        // the system's uninstall dialog offer to keep it, so a reinstall picks up where it left off.
        // ApplicationInfo.hasFragileUserData() is hidden from the SDK; Robolectric runs the real framework.
        val fragile = context.applicationInfo.javaClass.getMethod("hasFragileUserData").invoke(context.applicationInfo) as Boolean
        assertTrue(fragile)
    }
}
