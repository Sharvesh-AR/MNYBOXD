// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.shortcut

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.QuickAddActivity
import io.github.sharveshar.mnyboxd.domain.message.BankMessages
import kotlin.time.Duration.Companion.minutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SharedMessageTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun share(text: CharSequence?, action: String = Intent.ACTION_SEND, type: String? = "text/plain") =
        Intent(action).setType(type).apply { if (text != null) putExtra(Intent.EXTRA_TEXT, text) }

    @Test fun `only plain text that was shared is taken`() {
        assertEquals("Rs.500 debited", SharedMessage.from(share("  Rs.500 debited\n")))
        assertNull(SharedMessage.from(null))
        assertNull(SharedMessage.from(share(null)))
        assertNull(SharedMessage.from(share("   \n ")))
        assertNull(SharedMessage.from(share("Rs.500", action = Intent.ACTION_VIEW)))
        assertNull(SharedMessage.from(share("Rs.500", type = "image/png")))
        assertNull(SharedMessage.from(share("Rs.500", type = null)))
        // A file instead of text isn't opened.
        assertNull(SharedMessage.from(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, Uri.parse("content://x/y"))))
        assertEquals(BankMessages.MAX_LENGTH, SharedMessage.from(share("a".repeat(500_000)))!!.length)
    }

    private fun offered(): List<String> = context.packageManager.queryIntentActivities(
        Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(context.packageName), PackageManager.MATCH_DEFAULT_ONLY,
    ).map { it.activityInfo.targetActivity ?: it.activityInfo.name }

    @Test fun `MNYBOXD is in the share sheet for text, and leaves it when switched off`() {
        assertEquals(listOf(QuickAddActivity::class.java.name), offered())
        SharedMessage.setOffered(context, false)
        assertFalse(SharedMessage.isOffered(context))
        assertTrue(offered().isEmpty())
        SharedMessage.setOffered(context, true)
        assertEquals(listOf(QuickAddActivity::class.java.name), offered())
        // For pictures and files it never is.
        assertTrue(context.packageManager.queryIntentActivities(Intent(Intent.ACTION_SEND).setType("image/jpeg").setPackage(context.packageName), 0).isEmpty())
    }
}
