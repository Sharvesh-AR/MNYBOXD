// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.shortcut

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import io.github.sharveshar.mnyboxd.QuickAddActivity
import io.github.sharveshar.mnyboxd.domain.message.BankMessages

/** Text another app shares to MNYBOXD, and whether MNYBOXD is in the share sheet at all (since 2.20). */
object SharedMessage {
    /** The text shared with [intent], cut to what's read, or null when it isn't plain text. Any app can send anything here. */
    fun from(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return null
        // Reading extras unpacks whatever the other app put in; a broken one is no message.
        val text = runCatching { intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.take(BankMessages.MAX_LENGTH)?.toString() }.getOrNull()
        return text?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun isOffered(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(target(context)) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED

    /** Puts MNYBOXD in the share sheet for text, or takes it out. On is the manifest default. */
    fun setOffered(context: Context, on: Boolean) {
        // Every change makes launchers and share sheets look again, so only when there is one.
        if (isOffered(context) == on) return
        context.packageManager.setComponentEnabledSetting(
            target(context),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    private fun target(context: Context) = ComponentName(context, QuickAddActivity::class.java.`package`!!.name + ".ShareMessage")
}
