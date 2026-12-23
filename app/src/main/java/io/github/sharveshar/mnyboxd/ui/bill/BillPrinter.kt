// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.bill

import io.github.sharveshar.mnyboxd.data.prefs.BillStay
import io.github.sharveshar.mnyboxd.data.prefs.BillSpeed
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import io.github.sharveshar.mnyboxd.data.repo.BudgetAlert
import io.github.sharveshar.mnyboxd.ui.components.LocalReducedMotion
import io.github.sharveshar.mnyboxd.ui.components.phase
import io.github.sharveshar.mnyboxd.ui.entry.BudgetAlertText
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/** How fast a bill prints and how long it stays: the user's choice in Settings. */
data class BillPace(val speed: BillSpeed = BillSpeed.NORMAL, val stay: BillStay = BillStay.NORMAL) {
    /** A budget warning needs longer to read, whatever the setting. */
    fun staysMs(withAlert: Boolean): Long = if (withAlert) stay.ms + ALERT_EXTRA_MS else stay.ms
}

/** One bill going through the printer. */
@Stable
class BillJob internal constructor(val bill: Bill, val spoken: String, val alert: BudgetAlert?, val pace: BillPace) {
    internal val file = CompletableDeferred<Unit>()
}

/**
 * Prints a bill for something just saved. It's a layer over the app, not a screen: everything
 * underneath keeps working, and nothing ever waits for it.
 */
@Stable
class BillPrinter {
    var job by mutableStateOf<BillJob?>(null)
        private set

    /** Counts bills that reached the Activity tab, so its icon can react to each one. */
    var landed by mutableIntStateOf(0)
        private set

    /** The Activity tab in the dock, while there is one. Bills fly into it. */
    internal var activityTab: LayoutCoordinates? = null

    fun print(bill: Bill, spoken: String, alert: BudgetAlert?, pace: BillPace = BillPace()) {
        job = BillJob(bill, spoken, alert, pace)
    }

    /** Sends the bill off now instead of when its time is up. */
    fun file() {
        job?.file?.complete(Unit)
    }

    internal fun finished(done: BillJob, inTab: Boolean) {
        if (inTab) landed++
        if (job === done) job = null
    }
}

/** Null where bills can't be shown; Quick Add then confirms the save itself. */
val LocalBillPrinter = staticCompositionLocalOf<BillPrinter?> { null }

/** Lets the sheet get out of the way of the printer. */
private const val SHEET_MS = 130
/** The slot is in place before any paper shows. */
private const val SLOT_LEAD_MS = 90
private const val FLY_MS = 430

private const val ALERT_EXTRA_MS = 1_300L
private const val TILT = -1.3f

private val Away = CubicBezierEasing(0.5f, 0f, 0.75f, 0.75f)
/** Still readable as a bill halfway there. */
private val Shrink = CubicBezierEasing(0.45f, 0.05f, 0.8f, 0.85f)
private val TearGap = 16.dp

/**
 * How much of the bill is out at time [p]. It moves line by line like a real printer, but never
 * stops dead: each of the [rows] eases into the next, so the paper glides.
 */
internal fun feedAt(p: Float, rows: Int): Float {
    val turns = 2f * PI.toFloat() * rows
    return (p - 0.8f / turns * sin(turns * p)).coerceIn(0f, 1f)
}

/**
 * Shows [printer]'s bill: it feeds out of a slot at the top, is torn off, waits a moment with
 * [onAddMore] under it, then flies into the Activity tab (or drops away where there's no dock).
 *
 * Tap or flick the bill to send it off at once; keep a finger on it to keep it there. With
 * [coversScreen], a tap anywhere else sends it off too. Every animated value is read while
 * drawing, so a frame never recomposes or lays anything out.
 */
@Composable
fun BillPrinterHost(printer: BillPrinter, onAddMore: (Bill) -> Unit, modifier: Modifier = Modifier, bottomInset: Dp = 0.dp, coversScreen: Boolean = false) {
    val job = printer.job ?: return
    key(job) { PrintingBill(printer, job, onAddMore, bottomInset, coversScreen, modifier) }
}

@Composable
private fun PrintingBill(printer: BillPrinter, job: BillJob, onAddMore: (Bill) -> Unit, bottomInset: Dp, coversScreen: Boolean, modifier: Modifier) {
    val c = Mnyboxd.colors
    val reduced = LocalReducedMotion.current
    val haptics = LocalHapticFeedback.current
    val accessibility = LocalAccessibilityManager.current
    val scope = rememberCoroutineScope()
    val rows = job.bill.lines.size + 4 + (if (job.bill.balance != null) 1 else 0)

    val slot = remember { Animatable(if (reduced) 1f else 0f) }
    val feed = remember { Animatable(if (reduced) 1f else 0f) }
    val torn = remember { Animatable(if (reduced) 1f else 0f) }
    val actions = remember { Animatable(if (reduced) 1f else 0f) }
    val fly = remember { Animatable(0f) }
    val drag = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var held by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(reduced) }
    var leaving by remember { mutableStateOf(false) }
    var fit by remember { mutableFloatStateOf(1f) }
    var flyTo by remember { mutableStateOf(Offset.Zero) }
    var host by remember { mutableStateOf<LayoutCoordinates?>(null) }

    LaunchedEffect(job) {
        if (!reduced) {
            delay(SHEET_MS.toLong())
            launch { slot.animateTo(1f, tween(150, easing = FastOutSlowInEasing)) }
            delay(SLOT_LEAD_MS.toLong())
            // Feed the paper, with a light tick for every line. Asked to leave already? Finish fast.
            var line = 0
            val printing = launch {
                feed.animateTo(1f, tween(job.pace.speed.printMs, easing = LinearEasing)) {
                    val now = (value * rows).toInt()
                    if (now > line && now < rows) {
                        line = now
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                    }
                }
            }
            select {
                printing.onJoin { }
                job.file.onAwait { printing.cancel() }
            }
            if (feed.value < 1f) feed.animateTo(1f, tween(110, easing = LinearEasing))
            // Torn off.
            launch { torn.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 420f)) }
            launch { slot.animateTo(0f, tween(220, delayMillis = 60, easing = FastOutSlowInEasing)) }
        }
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        ready = true
        if (!reduced) launch { actions.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 520f)) }

        val base = job.pace.staysMs(withAlert = job.alert != null)
        val stays = accessibility?.calculateRecommendedTimeoutMillis(base, containsIcons = true, containsText = true, containsControls = true) ?: base
        do {
            select {
                job.file.onAwait { }
                @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
                onTimeout(stays) { }
            }
            // A finger on the bill keeps it here; its time starts again once that's lifted.
            val wasHeld = held && !job.file.isCompleted
            if (wasHeld) snapshotFlow { held }.first { !it }
        } while (wasHeld && !job.file.isCompleted)

        leaving = true
        val box = host?.takeIf { it.isAttached }
        val tab = printer.activityTab?.takeIf { it.isAttached }
        if (!reduced && box != null) {
            flyTo = if (tab != null) box.localPositionOf(tab, Offset(tab.size.width / 2f, tab.size.height / 2f))
            else Offset(box.size.width / 2f, box.size.height.toFloat())
            fly.animateTo(1f, tween(FLY_MS, easing = LinearEasing))
        }
        if (tab != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        printer.finished(job, inTab = tab != null)
    }

    val slitY = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 12.dp
    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { host = it }
            .then(if (coversScreen) Modifier.pointerInput(job) { detectTapGestures { printer.file() } } else Modifier),
    ) {
        // Quietens what's behind the bill. Touches go straight through it.
        Box(
            Modifier
                .fillMaxWidth()
                .height(560.dp)
                .graphicsLayer { alpha = phase(feed.value, 0f, 0.35f) * (1f - phase(fly.value, 0f, 0.7f)) }
                .background(Brush.verticalGradient(0f to c.scrim, 0.65f to c.scrim.copy(alpha = c.scrim.alpha * 0.75f), 1f to Color.Transparent)),
        )
        // The printer's slot.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = slitY - 7.dp)
                .size(width = BillWidth + 28.dp, height = 14.dp)
                .graphicsLayer {
                    alpha = slot.value
                    scaleX = 0.86f + 0.14f * slot.value
                    translationY = (1f - slot.value) * -14.dp.toPx()
                }
                .drawWithContent {
                    val r = CornerRadius(size.height / 2f)
                    drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF4A4A4F), Color(0xFF242427))), cornerRadius = r)
                    drawRoundRect(Color.White.copy(alpha = 0.14f), cornerRadius = r, style = Stroke(1.dp.toPx()))
                    val inset = 10.dp.toPx()
                    val slit = 4.dp.toPx()
                    drawRoundRect(Color.Black, Offset(inset, (size.height - slit) / 2f), Size(size.width - 2 * inset, slit), CornerRadius(slit / 2f))
                },
        )

        Layout(
            content = {
                BillPaper(
                    job.bill,
                    maxNoteLines = 2,
                    modifier = Modifier
                        .graphicsLayer {
                            val w = size.width
                            val h = size.height
                            val shownHeight = h * fit
                            // Scaling is about the centre, so a shrunken bill is lifted back to the slit.
                            val rest = Offset(
                                drag.value.x,
                                (shownHeight - h) / 2f - (1f - feedAt(feed.value, rows)) * shownHeight + torn.value * TearGap.toPx() + drag.value.y,
                            )
                            val p = fly.value
                            if (p <= 0f) {
                                translationX = rest.x
                                translationY = rest.y
                                scaleX = fit
                                scaleY = fit
                                rotationZ = torn.value * TILT + drag.value.x * 0.012f
                            } else {
                                // A short lift, then an arc down into the tab, shrinking all the way.
                                val box = host
                                val homeX = (box?.size?.width ?: 0) / 2f
                                val end = flyTo - Offset(homeX, slitY.toPx() + h / 2f)
                                val t = Away.transform(p)
                                val bend = Offset(lerp(rest.x, end.x, 0.1f), rest.y - 70.dp.toPx())
                                val at = lerp(lerp(rest, bend, t), lerp(bend, end, t), t)
                                translationX = at.x
                                translationY = at.y
                                val small = 24.dp.toPx() / w
                                val s = lerp(fit, small, Shrink.transform(p))
                                scaleX = s
                                scaleY = s
                                rotationZ = lerp(TILT, if (end.x < 0f) 14f else -14f, t)
                                alpha = 1f - 0.6f * phase(p, 0.94f, 1f)
                            }
                        }
                        .pointerInput(job) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                held = true
                                var moved = Offset.Zero
                                var upAt = down.uptimeMillis
                                var cancelled = false
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                        if (change == null) { cancelled = true; break }
                                        upAt = change.uptimeMillis
                                        if (!change.pressed) { change.consume(); break }
                                        moved += change.positionChange() * fit
                                        change.consume()
                                        val to = moved
                                        if (!leaving) scope.launch { drag.snapTo(to) }
                                    }
                                } finally {
                                    held = false
                                }
                                val far = moved.getDistance()
                                val tapped = far < viewConfiguration.touchSlop && upAt - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis
                                if (!cancelled && (tapped || far > 56.dp.toPx())) printer.file()
                                else if (!leaving) scope.launch { drag.animateTo(Offset.Zero, spring(dampingRatio = 0.6f, stiffness = 500f)) }
                            }
                        }
                        .clearAndSetSemantics {
                            liveRegion = LiveRegionMode.Assertive
                            contentDescription = job.spoken
                            onClick(label = "Send the bill to Activity") { printer.file(); true }
                        },
                )
                BillActions(
                    job = job,
                    enabled = ready && !leaving,
                    onAddMore = {
                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onAddMore(job.bill)
                        printer.file()
                    },
                    modifier = Modifier.graphicsLayer {
                        val a = actions.value
                        alpha = a.coerceIn(0f, 1f) * (1f - phase(fly.value, 0f, 0.3f))
                        val s = 0.9f + 0.1f * a
                        scaleX = s
                        scaleY = s
                        translationY = (1f - a) * -12.dp.toPx()
                    },
                )
            },
            modifier = Modifier
                .fillMaxSize()
                // The part still inside the printer is hidden. Once torn off, nothing is cut.
                .drawWithContent {
                    if (feed.value >= 1f) {
                        drawContent()
                    } else if (feed.value > 0f) {
                        val top = slitY.toPx()
                        clipRect(top = top) { this@drawWithContent.drawContent() }
                        // The slot's lip shades the paper just below it.
                        val half = BillWidth.toPx() / 2f
                        drawRect(
                            Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.3f), Color.Transparent), startY = top, endY = top + 12.dp.toPx()),
                            topLeft = Offset(size.width / 2f - half, top),
                            size = Size(half * 2f, minOf(12.dp.toPx(), feed.value * 300.dp.toPx())),
                        )
                    }
                },
        ) { (paperItem, actionsItem), constraints ->
            val paper = paperItem.measure(Constraints(maxWidth = constraints.maxWidth))
            val under = actionsItem.measure(Constraints(maxWidth = constraints.maxWidth))
            val top = slitY.roundToPx()
            val gap = TearGap.roundToPx()
            // On a short screen (landscape, large text) the whole bill shrinks to leave room for the button.
            val room = constraints.maxHeight - top - 3 * gap - under.height - bottomInset.roundToPx()
            fit = (room.toFloat() / paper.height).coerceIn(0.35f, 1f)
            layout(constraints.maxWidth, constraints.maxHeight) {
                paper.place((constraints.maxWidth - paper.width) / 2, top)
                under.place((constraints.maxWidth - under.width) / 2, top + 2 * gap + (paper.height * fit).roundToInt())
            }
        }
    }
}

/** Under the bill: a budget warning if this one crossed a line, and the way straight to the next one. */
@Composable
private fun BillActions(job: BillJob, enabled: Boolean, onAddMore: () -> Unit, modifier: Modifier = Modifier) {
    val c = Mnyboxd.colors
    Column(modifier.padding(horizontal = Space.gutter), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        job.alert?.let {
            Box(
                Modifier
                    .background(c.cardElevated, CircleShape)
                    .border(1.dp, c.hairline, CircleShape)
                    .padding(horizontal = Space.lg, vertical = Space.sm),
            ) { BudgetAlertText(it) }
        }
        Button(
            onClick = onAddMore,
            enabled = enabled,
            // It fades with the bill; a grey disabled state would only flash.
            colors = ButtonDefaults.buttonColors(
                containerColor = c.accent,
                contentColor = c.onAccent,
                disabledContainerColor = c.accent,
                disabledContentColor = c.onAccent,
            ),
            elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp, disabledElevation = 6.dp),
            modifier = Modifier.heightIn(min = 52.dp),
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Space.sm))
            Text("Add more")
        }
    }
}
