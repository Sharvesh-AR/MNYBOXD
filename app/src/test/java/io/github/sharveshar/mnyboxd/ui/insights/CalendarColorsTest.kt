// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.insights

import io.github.sharveshar.mnyboxd.ui.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarColorsTest {
    @Test fun `dates are readable on every shade, in every theme`() {
        for (p in Palettes.all) {
            for (level in 0..4) {
                val ratio = CalendarColors.contrast(CalendarColors.date(level, p), CalendarColors.fill(level, p))
                assertTrue("${p.theme} level $level: $ratio", ratio >= 4.5f)
            }
            assertTrue(CalendarColors.contrast(p.textMuted, CalendarColors.fill(0, p)) >= 4.5f)
        }
    }
}
