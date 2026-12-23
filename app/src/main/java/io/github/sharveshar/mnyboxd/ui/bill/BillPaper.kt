// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.bill

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.sharveshar.mnyboxd.ui.components.wordmarkText
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlin.math.roundToInt
import kotlin.random.Random

// Paper is paper: the same white and ink in every theme.
private val Paper = Color(0xFFFBFBF8)
private val Ink = Color(0xFF1B1B1D)
private val FadedInk = Color(0xFF66666B)
private val PaperShadow = Color(0xFF000000)

val BillWidth: Dp = 292.dp
private val Tooth = 6.dp

/** Paper torn off a roll: straight sides, a saw-tooth edge at the top and bottom. */
private object TornPaper : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val depth = with(density) { Tooth.toPx() }
        val teeth = (size.width / (depth * 2f)).roundToInt().coerceAtLeast(1)
        val step = size.width / teeth
        return Outline.Generic(
            Path().apply {
                moveTo(0f, depth)
                for (i in 0 until teeth) {
                    lineTo(step * (i + 0.5f), 0f)
                    lineTo(step * (i + 1), depth)
                }
                lineTo(size.width, size.height - depth)
                for (i in teeth downTo 1) {
                    lineTo(step * (i - 0.5f), size.height)
                    lineTo(step * (i - 1), size.height - depth)
                }
                close()
            },
        )
    }
}

/** The bill itself, as it comes off the printer. [maxNoteLines] keeps a long note from making it endless. */
@Composable
fun BillPaper(bill: Bill, modifier: Modifier = Modifier, maxNoteLines: Int = Int.MAX_VALUE) {
    val print = remember { TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp, color = Ink) }
    Box(modifier.width(BillWidth)) {
        // The shadow of the sheet between its torn edges (elevation needs a simple outline).
        Box(Modifier.matchParentSize().padding(vertical = Tooth).shadow(14.dp, RectangleShape, clip = false, ambientColor = PaperShadow, spotColor = PaperShadow))
        Column(
            Modifier
                .fillMaxWidth()
                .background(Paper, TornPaper)
                .padding(horizontal = Space.xl, vertical = Space.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(remember { wordmarkText(Ink) }, style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp, letterSpacing = 3.6.sp), color = Ink)
            Text(bill.heading, style = print.copy(fontSize = 12.sp, color = FadedInk))
            Perforation()
            PrintedLine("Date", bill.date, print)
            PrintedLine("Time", bill.time, print)
            bill.lines.forEach { line ->
                PrintedLine(line.label, line.value, print, maxLines = if (line.label == "Note") maxNoteLines else 2)
            }
            Perforation()
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                Text(bill.totalLabel, style = print.copy(fontWeight = FontWeight.Bold, fontSize = 14.sp))
                Spacer(Modifier.width(Space.md))
                Text(
                    bill.total,
                    style = MaterialTheme.typography.displaySmall.copy(fontSize = 24.sp, lineHeight = 30.sp),
                    color = Ink,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
            bill.balance?.let { PrintedLine(it.label, it.value, print) }
            Perforation()
            Barcode(bill.transactionId, Modifier.fillMaxWidth().height(30.dp))
        }
    }
}

@Composable
private fun PrintedLine(label: String, value: String, style: TextStyle, maxLines: Int = 1) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).semantics(mergeDescendants = true) {}) {
        Text(label, style = style.copy(color = FadedInk), maxLines = 1)
        Spacer(Modifier.width(Space.lg))
        Text(value, style = style, textAlign = TextAlign.End, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Perforation() {
    Canvas(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(1.dp)) {
        val dash = 4.dp.toPx()
        drawLine(FadedInk.copy(alpha = 0.55f), Offset(0f, center.y), Offset(size.width, center.y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)))
    }
}

/** Decoration only: bars that are always the same for the same transaction. */
@Composable
private fun Barcode(seed: Long, modifier: Modifier = Modifier) {
    val bars = remember(seed) { Random(seed * 7919 + 17).let { r -> List(64) { 1 + r.nextInt(3) } } }
    Canvas(modifier) {
        val unit = size.width / bars.sum()
        var x = 0f
        bars.forEachIndexed { i, w ->
            if (i % 2 == 0) drawRect(Ink, Offset(x, 0f), Size(w * unit, size.height))
            x += w * unit
        }
    }
}
