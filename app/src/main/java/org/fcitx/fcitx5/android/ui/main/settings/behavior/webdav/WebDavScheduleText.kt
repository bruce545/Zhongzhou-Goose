/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.webdav

import android.content.Context
import java.util.Locale
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.webdav.WebDavSchedule

/** Turns a [WebDavSchedule] into the one-line plan shown under the controls. */
object WebDavScheduleText {
    fun summary(context: Context, schedule: WebDavSchedule): String = when {
        !schedule.enabled -> context.getString(R.string.webdav_sync_schedule_off)
        schedule.mode == WebDavSchedule.Mode.DAILY -> context.getString(
            R.string.webdav_sync_schedule_daily_at,
            time(schedule.hour, schedule.minute)
        )

        else -> context.getString(
            R.string.webdav_sync_schedule_every,
            interval(context, schedule)
        )
    }

    fun time(hour: Int, minute: Int): String =
        String.format(Locale.US, "%02d:%02d", hour, minute)

    fun interval(context: Context, schedule: WebDavSchedule): String {
        val total = schedule.normalizedIntervalMinutes
        val hours = total / 60
        val minutes = total % 60
        return when {
            hours > 0 && minutes > 0 -> context.getString(
                R.string.webdav_sync_interval_hours_minutes,
                context.getString(R.string.webdav_sync_interval_hours, hours),
                context.getString(R.string.webdav_sync_interval_minutes, minutes)
            )

            hours > 0 -> context.getString(R.string.webdav_sync_interval_hours, hours)
            else -> context.getString(R.string.webdav_sync_interval_minutes, minutes)
        }
    }
}
