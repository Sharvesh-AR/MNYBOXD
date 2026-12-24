// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.entry

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.sharveshar.mnyboxd.domain.message.MessageKind
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space

/** What the message turned out to be. */
internal val MessageKind.title: String
    get() = when (this) {
        MessageKind.PAYMENT -> "From your message"
        MessageKind.CODE -> "One-time password: nothing is paid yet"
        MessageKind.DECLINED -> "This payment didn't go through"
        MessageKind.NOT_YET -> "This isn't paid yet"
        MessageKind.UNKNOWN -> "No payment found in this text"
    }

/** What the message left open, until it's chosen. */
internal fun EntryForm.messageHints(): List<String> {
    if (message == null) return emptyList()
    val transfer = type == TransactionType.TRANSFER
    val named = messageDigits?.let { "Choose the account ending $it. MNYBOXD will remember it." } ?: "Choose the account."
    return listOfNotNull(
        if (accountId != null) null else if (transfer && messageIncoming) "Choose the account the money came from." else named,
        if (!transfer || toAccountId != null) null else if (messageIncoming) named else "Choose the account the money went to.",
    )
}

/** The bank's message Quick Add was filled in from, and what to look at before saving. */
@Composable
internal fun MessageStrip(f: EntryForm, onDismiss: () -> Unit) {
    val kind = f.messageKind ?: MessageKind.UNKNOWN
    var whole by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier
            .padding(horizontal = Space.gutter)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Mnyboxd.colors.card)
            .clickable(onClickLabel = if (whole) "Show less" else "Show the whole message") { whole = !whole }
            .animateContentSize()
            .padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val tint = if (kind == MessageKind.PAYMENT) MaterialTheme.colorScheme.primary else Mnyboxd.colors.warning
            Icon(Icons.Rounded.Sms, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(Space.sm))
            Text(
                kind.title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (kind == MessageKind.PAYMENT) MaterialTheme.colorScheme.onSurface else Mnyboxd.colors.warning,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "Close the message", modifier = Modifier.size(16.dp), tint = Mnyboxd.colors.muted)
            }
        }
        // Before the message itself, so they show without scrolling on a small phone.
        val notes = f.messageHints() + f.messageNotes
        notes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.warning) }
        if (notes.isEmpty() && kind == MessageKind.PAYMENT) Text("Check the details, then save.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        Text(
            // On one line each, a bank's short lines would fill the strip.
            f.message.orEmpty().let { if (whole) it else it.replace('\n', ' ') },
            style = MaterialTheme.typography.bodySmall,
            color = Mnyboxd.colors.muted,
            maxLines = if (whole) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
