// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.insights

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.insights.Recap
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.update.AppUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/**
 * A month's recap as a picture to share. Drawn here, saved to MNYBOXD's cache (replacing the last
 * one) and handed to the share sheet; nothing leaves the phone unless the user picks an app.
 * Without amounts it shows only the shape of the month and the change in percent.
 */
object RecapShare {
    private const val W = 1080
    private const val H = 1350
    private const val DIR = "shared"

    fun render(r: Recap, month: YearMonth, topCategory: String?, amounts: Boolean): Bitmap {
        val bmp = createBitmap(W, H)
        val c = Canvas(bmp)
        val bg = 0xFF101418.toInt()
        val fg = 0xFFF2F4F5.toInt()
        val muted = 0xFF8C969E.toInt()
        val accent = 0xFF7FD1AE.toInt()
        c.drawColor(bg)
        fun paint(color: Int, size: Float, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; textSize = size; typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
        val left = 96f
        val name = month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + month.year
        c.drawText("MY MONTH", left, 170f, paint(accent, 40f, true).apply { letterSpacing = 0.12f })
        c.drawText(name, left, 250f, paint(fg, 64f, true))
        var y = 420f
        if (amounts) {
            c.drawText(Money.format(r.spentPaise.coerceAtLeast(0)), left, y, paint(fg, 120f, true))
            y += 64f
            c.drawText("spent", left, y, paint(muted, 44f))
        } else {
            c.drawText("${r.noSpendDays} no-spend ${if (r.noSpendDays == 1) "day" else "days"}", left, y, paint(fg, 88f, true))
        }
        y += 80f
        r.change?.let { ch ->
            val text = when { ch > 0 -> "↑ $ch% on the month before"; ch < 0 -> "↓ ${-ch}% on the month before"; else -> "Same as the month before" }
            c.drawText(text, left, y, paint(if (ch > 0) 0xFFF2A65A.toInt() else accent, 46f, true))
        }
        // The month's days as bars.
        val top = 680f
        val bottom = 1000f
        val max = r.daily.maxOrNull()?.takeIf { it > 0 } ?: 1L
        val n = r.daily.size.coerceAtLeast(1)
        val gap = 6f
        val bw = (W - 2 * left - gap * (n - 1)) / n
        r.daily.forEachIndexed { i, v ->
            val h = if (v > 0) ((bottom - top) * v / max).coerceAtLeast(8f) else 4f
            val x = left + i * (bw + gap)
            c.drawRoundRect(RectF(x, bottom - h, x + bw, bottom), 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (v > 0) accent else 0xFF2A3036.toInt() })
        }
        // The first and last day, with their months when those aren't the one in the title.
        val ends = Formats.monthDates(r)?.split(" – ") ?: listOf("1", "${r.totalDays}")
        c.drawText(ends.first(), left, bottom + 50f, paint(muted, 32f))
        c.drawText(ends.last(), W - left - paint(muted, 32f).measureText(ends.last()), bottom + 50f, paint(muted, 32f))
        y = 1150f
        val facts = buildList {
            if (topCategory != null && r.topCategoryPaise > 0) add("Most on $topCategory" + if (amounts) " · ${Money.format(r.topCategoryPaise)}" else "")
            if (amounts && r.incomePaise > 0) add("${Money.format(r.incomePaise)} came in")
            if (amounts) add("${r.noSpendDays} no-spend ${if (r.noSpendDays == 1) "day" else "days"}")
        }
        facts.take(2).forEach { f -> c.drawText(f, left, y, paint(fg, 40f)); y += 60f }
        c.drawText("MNYBOXD", W - left - paint(muted, 34f, true).measureText("MNYBOXD"), H - 70f, paint(muted, 34f, true).apply { letterSpacing = 0.1f })
        return bmp
    }

    /** Saves [bitmap] and opens the share sheet. */
    suspend fun share(context: Context, bitmap: Bitmap, month: YearMonth) = share(context, bitmap, month.toString(), "Share your month")

    /** [name] ends the file's name ("2026-11", "2026"); [title] heads the share sheet. */
    suspend fun share(context: Context, bitmap: Bitmap, name: String, title: String) {
        val file = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, DIR).apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            File(dir, "mnyboxd-$name.png").also { f -> f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + AppUpdater.AUTHORITY_SUFFIX, file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK.takeIf { context !is android.app.Activity } ?: 0))
    }
}
