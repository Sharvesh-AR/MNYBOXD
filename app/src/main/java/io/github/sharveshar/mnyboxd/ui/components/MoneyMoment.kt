// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.components

import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.theme.Space
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import kotlinx.coroutines.delay
import kotlin.math.abs

enum class MomentKind { EXPENSE, INCOME, TRANSFER, UPDATED }

/** What the confirmation after a save says and shows. Built by [momentFor]. */
@Immutable
data class MomentSpec(
    val kind: MomentKind,
    val title: String,
    /** "₹420 on Food", "₹2,000 to HDFC Savings", "₹1,000". */
    val headline: String,
    /** Quieter second line, such as the account an expense was paid from. */
    val detail: String? = null,
    val fromLabel: String? = null,
    val toLabel: String? = null,
) {
    /** All of it as one sentence for screen readers. */
    val spoken: String get() = listOfNotNull(title, headline, detail).joinToString(". ")
}

/**
 * The words for the moment after a save, from what was actually saved. Pure, so it can be tested.
 */
fun momentFor(
    type: TransactionType,
    wasEdit: Boolean,
    amountPaise: Long,
    category: String?,
    account: String?,
    toAccount: String?,
): MomentSpec {
    val amount = Money.format(amountPaise)
    return when {
        wasEdit -> MomentSpec(MomentKind.UPDATED, "Changes Saved", amount, listOfNotNull(category, account).joinToString(" · ").ifEmpty { null })
        type == TransactionType.TRANSFER -> MomentSpec(
            MomentKind.TRANSFER, "Transfer Done!", amount,
            detail = if (account != null && toAccount != null) "$account → $toAccount" else null,
            fromLabel = account, toLabel = toAccount,
        )
        type == TransactionType.REFUND -> MomentSpec(MomentKind.INCOME, "Refund Recorded!", account?.let { "$amount back to $it" } ?: amount)
        type == TransactionType.INCOME -> MomentSpec(MomentKind.INCOME, "Income Added!", account?.let { "$amount to $it" } ?: amount, category)
        else -> MomentSpec(MomentKind.EXPENSE, "Expense Added!", category?.let { "$amount from $it" } ?: amount, account?.let { "Paid with $it" })
    }
}

/** Length of the whole moment, start to settled. */
const val MOMENT_MS = 1_000

/**
 * The confirmation after a save that prints no bill (see ui/bill): transfers, edits, and everything
 * while bills are switched off. What was saved, then a check. For a transfer, dots run from one
 * account to the other.
 *
 * It only ever plays after the save has committed and never decides any value. [onCheck] fires
 * as the check appears (for the haptic), [onDone] when the moment has settled. With animations
 * off it shows the settled frame straight away. Everything animates in the draw phase.
 */
@Composable
fun MoneyMoment(spec: MomentSpec, onCheck: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier, alert: (@Composable () -> Unit)? = null) {
    val reduced = LocalReducedMotion.current
    // The settled frame: everything in place, check shown.
    val settled = 0.8f
    val t = remember { Animatable(if (reduced) settled else 0f) }
    val check by rememberUpdatedState(onCheck)
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(Unit) {
        if (reduced) {
            check()
            delay(650)
            done()
            return@LaunchedEffect
        }
        var checked = false
        t.animateTo(1f, tween(MOMENT_MS, easing = LinearEasing)) {
            if (!checked && value >= CHECK_AT) {
                checked = true
                check()
            }
        }
        if (!checked) check()
        done()
    }

    val c = Mnyboxd.colors
    Column(
        modifier
            .fillMaxSize()
            .clearAndSetSemantics {
                liveRegion = LiveRegionMode.Assertive
                contentDescription = spec.spoken
            }
            .padding(horizontal = Space.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (spec.kind == MomentKind.TRANSFER) {
            Box(Modifier.fillMaxWidth().height(184.dp), contentAlignment = Alignment.Center) { TransferStage(t, spec) }
            Spacer(Modifier.height(Space.lg))
        }
        Text(
            spec.title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.graphicsLayer { rise(phase(t.value, 0.3f, 0.55f)) },
        )
        Spacer(Modifier.height(Space.xs))
        Text(
            spec.headline,
            style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
            color = if (spec.kind == MomentKind.INCOME) c.positive else c.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.graphicsLayer { rise(phase(t.value, 0.36f, 0.6f)) },
        )
        spec.detail?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = c.muted,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp).graphicsLayer { rise(phase(t.value, 0.4f, 0.64f)) },
            )
        }
        if (alert != null) {
            Box(Modifier.padding(top = Space.md).graphicsLayer { rise(phase(t.value, 0.45f, 0.7f)) }) { alert() }
        }
        Spacer(Modifier.height(Space.xxl))
        // The check: a quiet charcoal disc that scales in once the money has moved.
        Box(
            Modifier
                .size(56.dp)
                .graphicsLayer {
                    val p = FastOutSlowInEasing.transform(phase(t.value, CHECK_AT, CHECK_AT + 0.22f))
                    alpha = p
                    val s = 0.7f + 0.3f * p
                    scaleX = s
                    scaleY = s
                }
                .background(c.cardElevated, CircleShape)
                .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.Transparent)), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(28.dp))
        }
    }
}

private const val CHECK_AT = 0.5f

/** 0 before [start], 1 after [end], linear in between. */
internal fun phase(t: Float, start: Float, end: Float): Float = ((t - start) / (end - start)).coerceIn(0f, 1f)

/** Fades in and drifts up a few pixels as [p] goes from 0 to 1. */
private fun androidx.compose.ui.graphics.GraphicsLayerScope.rise(p: Float) {
    val e = FastOutSlowInEasing.transform(p)
    alpha = e
    translationY = (1f - e) * 10.dp.toPx()
}

@Composable
private fun TransferStage(t: Animatable<Float, *>, spec: MomentSpec) {
    val c = Mnyboxd.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            spec.headline,
            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.graphicsLayer { alpha = phase(t.value, 0f, 0.2f) },
        )
        Spacer(Modifier.height(Space.md))
        Row(verticalAlignment = Alignment.Top) {
            AccountBubble(spec.fromLabel, Modifier.graphicsLayer { alpha = 1f - 0.35f * phase(t.value, 0.2f, 0.6f) })
            // Five dots; a pulse runs along them from the first account to the second.
            Row(
                Modifier.padding(horizontal = Space.sm).height(56.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                repeat(5) { i ->
                    Box(
                        Modifier
                            .size(6.dp)
                            .graphicsLayer {
                                val head = phase(t.value, 0.05f, 0.65f) * 7f - 1f
                                val glow = (1f - abs(head - i)).coerceIn(0f, 1f)
                                alpha = 0.25f + 0.75f * glow
                                val s = 1f + 0.5f * glow
                                scaleX = s
                                scaleY = s
                            }
                            .background(c.accent, CircleShape),
                    )
                }
            }
            AccountBubble(spec.toLabel, Modifier.graphicsLayer {
                // The receiving account lights up as the money arrives.
                val arrive = phase(t.value, 0.55f, 0.75f)
                val s = 1f + 0.08f * arrive * (1f - phase(t.value, 0.75f, 0.95f))
                scaleX = s
                scaleY = s
            })
        }
    }
}

@Composable
private fun AccountBubble(label: String?, modifier: Modifier = Modifier) {
    val c = Mnyboxd.colors
    Column(modifier.widthIn(max = 104.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(56.dp).background(c.cardElevated, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.AccountBalanceWallet, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp))
        }
        if (label != null) {
            Spacer(Modifier.height(Space.xs))
            Text(label, style = MaterialTheme.typography.labelMedium, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(96.dp), textAlign = TextAlign.Center)
        }
    }
}
