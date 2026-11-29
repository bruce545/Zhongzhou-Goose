/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.webdav

import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar as Toolbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.webdav.WebDavSchedule
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncPreferences
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncScheduler
import org.fcitx.fcitx5.android.ui.common.SettingsUiActivity

/**
 * Schedules for the WebDAV sync: either a fixed interval or a fixed time of day. Both share the
 * same hour / minute dropdowns, so switching the mode keeps the numbers the user just picked.
 */
class WebDavScheduleActivity : SettingsUiActivity() {
    private lateinit var enabledSwitch: SwitchCompat
    private lateinit var intervalRadio: RadioButton
    private lateinit var dailyRadio: RadioButton
    private lateinit var hourSpinner: Spinner
    private lateinit var minuteSpinner: Spinner
    private lateinit var summary: TextView

    private val preferences by lazy { WebDavSyncPreferences(this) }
    private var rendering = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        rendering = true
        render(preferences.loadSchedule())
        rendering = false
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    private fun buildUi() {
        val padding = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val toolbar = Toolbar(this).apply {
            id = R.id.toolbar
            setTitle(R.string.webdav_sync_schedule_open)
            setNavigationIcon(R.drawable.ic_baseline_arrow_back_24)
            setNavigationContentDescription(androidx.appcompat.R.string.abc_action_bar_up_description)
        }
        root.addView(toolbar)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        enabledSwitch = SwitchCompat(this).apply {
            setText(R.string.webdav_sync_schedule_title)
            setOnCheckedChangeListener { _, _ -> onChanged() }
        }
        content.addView(enabledSwitch, LinearLayout.LayoutParams(-1, -2))

        val modes = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            setOnCheckedChangeListener { _, _ -> onChanged() }
        }
        intervalRadio = RadioButton(this).apply {
            id = View.generateViewId()
            setText(R.string.webdav_sync_schedule_interval)
        }
        dailyRadio = RadioButton(this).apply {
            id = View.generateViewId()
            setText(R.string.webdav_sync_schedule_daily)
        }
        modes.addView(intervalRadio)
        modes.addView(dailyRadio)
        content.addView(modes, LinearLayout.LayoutParams(-1, -2))

        hourSpinner = numericSpinner(content, HOURS, R.string.webdav_sync_schedule_hour_label, padding)
        minuteSpinner = numericSpinner(content, MINUTES, R.string.webdav_sync_schedule_minute_label, padding)

        summary = TextView(this).apply {
            textSize = 12f
            alpha = 0.7f
        }
        content.addView(
            summary,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = padding / 2 }
        )
        content.addView(
            TextView(this).apply {
                setText(R.string.webdav_sync_schedule_hint)
                textSize = 12f
                alpha = 0.7f
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = padding / 3 }
        )

        root.addView(ScrollView(this).apply { addView(content) })
        setContentView(root)
        setSupportActionBar(toolbar)
    }

    private fun numericSpinner(
        parent: LinearLayout,
        values: List<Int>,
        labelRes: Int,
        padding: Int
    ): Spinner {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        row.addView(
            TextView(this).apply {
                setText(labelRes)
                textSize = 14f
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@WebDavScheduleActivity,
                android.R.layout.simple_spinner_item,
                values.map { String.format(java.util.Locale.US, "%02d", it) }
            ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) = onChanged()

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        row.addView(spinner, LinearLayout.LayoutParams(0, -2, 1f))
        parent.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = padding / 3 })
        return spinner
    }

    private fun render(schedule: WebDavSchedule) {
        enabledSwitch.isChecked = schedule.enabled
        if (schedule.mode == WebDavSchedule.Mode.DAILY) {
            dailyRadio.isChecked = true
        } else {
            intervalRadio.isChecked = true
        }
        val hour = if (schedule.mode == WebDavSchedule.Mode.DAILY) {
            schedule.hour
        } else {
            schedule.normalizedIntervalMinutes / 60
        }
        val minute = if (schedule.mode == WebDavSchedule.Mode.DAILY) {
            schedule.minute
        } else {
            schedule.normalizedIntervalMinutes % 60
        }
        hourSpinner.setSelection(HOURS.indexOf(hour).coerceAtLeast(0), false)
        minuteSpinner.setSelection(minuteIndex(minute), false)
        updateControls()
        updateSummary()
    }

    private fun onChanged() {
        if (rendering) return
        val schedule = currentSchedule()
        preferences.saveSchedule(schedule)
        updateControls()
        updateSummary()
        applySchedule()
    }

    private fun currentSchedule(): WebDavSchedule {
        val hour = HOURS[hourSpinner.selectedItemPosition.coerceIn(0, HOURS.lastIndex)]
        val minute = MINUTES[minuteSpinner.selectedItemPosition.coerceIn(0, MINUTES.lastIndex)]
        return WebDavSchedule(
            enabled = enabledSwitch.isChecked,
            mode = if (dailyRadio.isChecked) WebDavSchedule.Mode.DAILY else WebDavSchedule.Mode.INTERVAL,
            intervalMinutes = hour * 60 + minute,
            hour = hour,
            minute = minute
        )
    }

    private fun updateControls() {
        val enabled = enabledSwitch.isChecked
        intervalRadio.isEnabled = enabled
        dailyRadio.isEnabled = enabled
        hourSpinner.isEnabled = enabled
        minuteSpinner.isEnabled = enabled
    }

    private fun updateSummary() {
        val schedule = currentSchedule()
        summary.text = when {
            !schedule.enabled -> getString(R.string.webdav_sync_schedule_off)
            schedule.mode == WebDavSchedule.Mode.DAILY -> getString(
                R.string.webdav_sync_schedule_daily_at,
                String.format(java.util.Locale.US, "%02d:%02d", schedule.hour, schedule.minute)
            )

            else -> getString(R.string.webdav_sync_schedule_every, intervalText(schedule))
        }
    }

    private fun intervalText(schedule: WebDavSchedule): String {
        val total = schedule.normalizedIntervalMinutes
        val hours = total / 60
        val minutes = total % 60
        return when {
            hours > 0 && minutes > 0 -> getString(
                R.string.webdav_sync_interval_hours_minutes,
                getString(R.string.webdav_sync_interval_hours, hours),
                getString(R.string.webdav_sync_interval_minutes, minutes)
            )

            hours > 0 -> getString(R.string.webdav_sync_interval_hours, hours)
            else -> getString(R.string.webdav_sync_interval_minutes, minutes)
        }
    }

    /** A schedule without a usable server URL stays stored but is not enqueued. */
    private fun applySchedule() {
        val schedule = preferences.loadSchedule()
        val config = preferences.load()
        val active = schedule.enabled && config != null && config.isValid()
        val effective = if (active) schedule else schedule.copy(enabled = false)
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { WebDavSyncScheduler.apply(applicationContext, effective) }
        }
    }

    /** Snaps a minute value to the closest entry of the 5-minute dropdown. */
    private fun minuteIndex(value: Int): Int {
        val snapped = (value.coerceIn(0, 55) + 2) / 5 * 5
        return MINUTES.indexOf(snapped).coerceAtLeast(0)
    }

    companion object {
        private val HOURS = (0..23).toList()
        private val MINUTES = (0..55 step 5).toList()
    }
}
