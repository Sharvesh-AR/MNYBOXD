// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Dragging the rows of a LazyColumn into a new order. The row follows the finger; [onMove] is
 * told the place it has reached (often the one it's already in), and [onDrop] when it's let go.
 * Near an edge the list scrolls along. The rows that can move must be the first in the list.
 */
@Stable
class ReorderState internal constructor(
    private val list: LazyListState,
    private val scope: CoroutineScope,
    private val reduced: () -> Boolean,
    private val canMove: (Any) -> Boolean,
    private val onMove: (key: Any, to: Int) -> Unit,
    private val onDrop: () -> Unit,
) {
    /** The key of the row being dragged. */
    var dragged by mutableStateOf<Any?>(null)
        private set

    /** Where the finger holds the top of the row, from the top of the list. */
    private var top by mutableFloatStateOf(0f)
    private var scrolling: Job? = null
    private var settling: Job? = null

    private fun row(key: Any?): LazyListItemInfo? = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    internal fun start(key: Any) {
        settling?.cancel()
        val row = row(key) ?: return
        dragged = key
        top = row.offset.toFloat()
    }

    internal fun drag(dy: Float) {
        top += dy
        settle()
        if (edgeSpeed() != 0f && scrolling?.isActive != true) scrolling = scope.launch {
            // Until the row is away from the edge, or there's nothing left to scroll to.
            while (true) {
                withFrameNanos { }
                val by = edgeSpeed()
                if (by == 0f || list.scrollBy(by) == 0f) break
                settle()
            }
        }
    }

    /** How far to scroll this frame: faster the further the row is past an edge. */
    private fun edgeSpeed(): Float {
        val row = row(dragged) ?: return 0f
        val info = list.layoutInfo
        val above = info.viewportStartOffset - top
        val below = top + row.size - info.viewportEndOffset
        return when {
            above > 0 -> -(above / 6).coerceIn(2f, 28f)
            below > 0 -> (below / 6).coerceIn(2f, 28f)
            else -> 0f
        }
    }

    /**
     * Puts the row where its middle is. The place is worked out from the list as it was last laid
     * out, and given as a place in that list, so it's right however many moves came since.
     */
    private fun settle() {
        val key = dragged ?: return
        val me = row(key) ?: return
        val rows = list.layoutInfo.visibleItemsInfo.filter { canMove(it.key) }
        val middle = top + me.size / 2f
        val over = rows.firstOrNull { middle < it.offset + it.size } ?: rows.last()
        // Only once it fits past a taller row, or the two would keep changing places.
        val to = when {
            over.index > me.index && middle < over.offset + over.size - me.size -> over.index - 1
            over.index < me.index && middle >= over.offset + me.size -> over.index + 1
            else -> over.index
        }
        // The list keeps its first row in place when rows change; here that would make it jump.
        if (minOf(me.index, to) <= list.firstVisibleItemIndex) {
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
        onMove(key, to)
    }

    internal fun end() {
        scrolling?.cancel()
        val key = dragged ?: return
        onDrop()
        settling = scope.launch {
            val away = top - (row(key)?.offset ?: top.toInt())
            if (!reduced() && away != 0f) {
                animate(away, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { left, _ ->
                    row(key)?.let { top = it.offset + left }
                }
            }
            dragged = null
        }
    }

    /** How far the row is drawn from where the list has it. */
    internal fun shift(key: Any): Float = if (key == dragged) row(key)?.let { top - it.offset } ?: 0f else 0f
}

@Composable
fun rememberReorderState(list: LazyListState, canMove: (Any) -> Boolean, onMove: (key: Any, to: Int) -> Unit, onDrop: () -> Unit): ReorderState {
    val scope = rememberCoroutineScope()
    val reduced by rememberUpdatedState(LocalReducedMotion.current)
    val can by rememberUpdatedState(canMove)
    val move by rememberUpdatedState(onMove)
    val drop by rememberUpdatedState(onDrop)
    return remember(list) { ReorderState(list, scope, { reduced }, { can(it) }, { a, b -> move(a, b) }, { drop() }) }
}

/** On the row itself: it follows the finger, above the others. */
fun Modifier.reorderRow(state: ReorderState, key: Any): Modifier =
    zIndex(if (state.dragged == key) 1f else 0f).graphicsLayer { translationY = state.shift(key) }

/** On the handle: touching it and moving drags the row straight away. */
fun Modifier.reorderHandle(state: ReorderState, key: Any): Modifier = pointerInput(state, key) {
    detectDragGestures(
        onDragStart = { state.start(key) },
        onDragEnd = { state.end() },
        onDragCancel = { state.end() },
    ) { change, by ->
        change.consume()
        state.drag(by.y)
    }
}
