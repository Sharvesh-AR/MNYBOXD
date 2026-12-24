// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.core.graphics.withTranslation
import java.io.File

/**
 * Captures the whole screen: the activity window plus any dialog windows above it (Quick Add,
 * popups), composited bottom to top. `onRoot()` alone fails once a dialog is open, and would miss
 * it. The test framework lists the activity first, then each window opened over it.
 */
fun SemanticsNodeInteractionsProvider.captureScreen(): Bitmap {
    val roots = onAllNodes(isRoot())
    val windows = roots.fetchSemanticsNodes(atLeastOneRootRequired = true).map { (it.root as ViewRootForTest).view.rootView }
    val base = roots[0].captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(base)
    // captureToImage() on a dialog gives the activity's window again, so the others draw themselves.
    for (window in windows.drop(1)) {
        val at = IntArray(2).also(window::getLocationOnScreen)
        canvas.withTranslation(at[0].toFloat(), at[1].toFloat()) { window.draw(this) }
    }
    return base
}

fun Bitmap.savePng(file: File) = file.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
