// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.update

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * When MNYBOXD looks for an update by itself, and when it may show the pop-up without being asked.
 * Pure rules on the user's local calendar days; [AppUpdater] and Home act on them.
 */
object AutoUpdate {
    /** After a version has been shown once, it waits this many days before coming up again. */
    const val REMIND_AFTER_DAYS = 3L

    /** One check a day: true unless one has already succeeded [today]. */
    fun isCheckDue(today: LocalDate, zone: ZoneId, checkedAt: Long?): Boolean =
        checkedAt == null || day(checkedAt, zone) != today

    /**
     * True when [version] may be shown on [today]: it's newer than [installed], and either it hasn't
     * been shown yet or that was [REMIND_AFTER_DAYS] days ago. A clock set back never blocks it.
     */
    fun isOfferDue(version: String, installed: String, today: LocalDate, zone: ZoneId, offeredVersion: String?, offeredAt: Long?): Boolean {
        if (!Releases.isNewer(version, installed)) return false
        if (version != offeredVersion || offeredAt == null) return true
        return ChronoUnit.DAYS.between(day(offeredAt, zone), today) !in 0 until REMIND_AFTER_DAYS
    }

    private fun day(millis: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
}
