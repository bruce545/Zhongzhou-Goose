/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.webdav

import android.app.TimePickerDialog
import android.os.Bundle
import android.text.InputType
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
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.DirectRimeConfig
import org.fcitx.fcitx5.android.data.webdav.WebDavClient
import org.fcitx.fcitx5.android.data.webdav.WebDavConfig
import org.fcitx.fcitx5.android.data.webdav.WebDavSchedule
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncEngine
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncPreferences
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncScheduler
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncStateStore
import org.fcitx.fcitx5.android.ui.common.OperationStatusView
import org.fcitx.fcitx5.android.ui.common.SettingsUiActivity

/**
 * Settings page for mirroring the Rime `sync` directory with a WebDAV collection
 * (Nutstore, Nextcloud, Synology, ...), either manually or on a schedule.
 */
class WebDavSyncActivity : SettingsUiActivity() {
    private lateinit var baseUrlField: TextInputEditText
    private lateinit var remoteDirField: TextInputEditText
    private lateinit var usernameField: TextInputEditText
    private lateinit var passwordField: TextInputEditText
    private lateinit var testButton: MaterialButton
    private lateinit var syncButton: MaterialButton
    private lateinit var status: OperationStatusView
    private lateinit var localInfo: TextView

    private lateinit var scheduleSwitch: SwitchCompat
    private lateinit var intervalRadio: RadioButton
    private lateinit var dailyRadio: RadioButton
    private lateinit var intervalSpinner: Spinner
    private lateinit var dailyTimeButton: MaterialButton
    private lateinit var scheduleInfo: TextView
    private var selectedHour = WebDavSchedule.DEFAULT_HOUR
    private var selectedMinute = 0
    private var rendering = false

    private val preferences by lazy { WebDavSyncPreferences(this) }
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        rendering = true
        preferences.load()?.let(::render)
        renderSchedule(preferences.loadSchedule())
        rendering = false
        updateLocalInfo()
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    override fun onPause() {
        super.onPause()
        if (::baseUrlField.isInitialized) {
            preferences.save(currentConfig())
            applySchedule()
        }
    }

    private fun buildUi() {
        val padding = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val toolbar = Toolbar(this).apply {
            id = R.id.toolbar
            setTitle(R.string.webdav_sync_title)
            setNavigationIcon(R.drawable.ic_baseline_arrow_back_24)
            setNavigationContentDescription(androidx.appcompat.R.string.abc_action_bar_up_description)
        }
        root.addView(toolbar)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        content.addView(TextView(this).apply {
            setText(R.string.webdav_sync_description)
            textSize = 14f
        })
        content.addView(
            TextView(this).apply {
                textSize = 12f
                alpha = 0.7f
                localInfo = this
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = padding / 2 }
        )
        baseUrlField = addField(
            content,
            R.string.webdav_sync_server_label,
            R.string.webdav_sync_server_hint,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        )
        remoteDirField = addField(
            content,
            R.string.webdav_sync_remote_dir_label,
            R.string.webdav_sync_remote_dir_hint,
            InputType.TYPE_CLASS_TEXT
        )
        usernameField = addField(
            content,
            R.string.webdav_sync_username_label,
            R.string.webdav_sync_username_hint,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        )
        passwordField = addField(
            content,
            R.string.webdav_sync_password_label,
            R.string.webdav_sync_password_hint,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )

        buildScheduleSection(content, padding)

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        testButton = MaterialButton(this).apply {
            setText(R.string.webdav_sync_test)
            setOnClickListener { testConnection() }
        }
        syncButton = MaterialButton(this).apply {
            setText(R.string.webdav_sync_start)
            setOnClickListener { startSync() }
        }
        buttons.addView(testButton, LinearLayout.LayoutParams(0, -2, 1f))
        buttons.addView(syncButton, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = padding / 2 })

        status = OperationStatusView(this)
        content.addView(
            status,
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = padding
                bottomMargin = padding
            }
        )

        root.addView(ScrollView(this).apply { addView(content) })
        setContentView(root)
        setSupportActionBar(toolbar)
    }

    private fun buildScheduleSection(parent: LinearLayout, padding: Int) {
        scheduleSwitch = SwitchCompat(this).apply {
            setText(R.string.webdav_sync_schedule_title)
            setOnCheckedChangeListener { _, _ -> onScheduleChanged() }
        }
        parent.addView(
            scheduleSwitch,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = padding }
        )

        val modes = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            setOnCheckedChangeListener { _, _ -> onScheduleChanged() }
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
        parent.addView(modes, LinearLayout.LayoutParams(-1, -2))

        val labels = intervalMinutes().map { minutes ->
            if (minutes < 60) {
                getString(R.string.webdav_sync_interval_minutes, minutes)
            } else {
                getString(R.string.webdav_sync_interval_hours, minutes / 60)
            }
        }
        intervalSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@WebDavSyncActivity,
                android.R.layout.simple_spinner_item,
                labels
            ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) = onScheduleChanged()

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        parent.addView(intervalSpinner, LinearLayout.LayoutParams(-1, -2))

        dailyTimeButton = MaterialButton(this).apply {
            setOnClickListener { pickDailyTime() }
        }
        parent.addView(dailyTimeButton, LinearLayout.LayoutParams(-1, -2))

        scheduleInfo = TextView(this).apply {
            textSize = 12f
            alpha = 0.7f
            setText(R.string.webdav_sync_schedule_hint)
        }
        parent.addView(
            scheduleInfo,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = padding / 3 }
        )
    }

    private fun addField(
        parent: LinearLayout,
        labelRes: Int,
        hintRes: Int,
        inputType: Int
    ): TextInputEditText {
        val layout = TextInputLayout(this).apply {
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            hint = getString(labelRes)
            helperText = getString(hintRes)
        }
        val field = TextInputEditText(this).apply { this.inputType = inputType }
        layout.addView(field, LinearLayout.LayoutParams(-1, -2))
        parent.addView(layout, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12 })
        return field
    }

    private fun render(config: WebDavConfig) {
        baseUrlField.setText(config.baseUrl)
        remoteDirField.setText(config.remoteDir)
        usernameField.setText(config.username)
        passwordField.setText(config.password)
    }

    private fun renderSchedule(schedule: WebDavSchedule) {
        scheduleSwitch.isChecked = schedule.enabled
        selectedHour = schedule.hour
        selectedMinute = schedule.minute
        if (schedule.mode == WebDavSchedule.Mode.DAILY) {
            dailyRadio.isChecked = true
        } else {
            intervalRadio.isChecked = true
        }
        val minutes = intervalMinutes()
        val index = minutes.indexOf(schedule.normalizedIntervalMinutes)
            .takeIf { it >= 0 } ?: minutes.indexOf(WebDavSchedule.DEFAULT_INTERVAL_MINUTES)
        intervalSpinner.setSelection(index.coerceAtLeast(0), false)
        updateDailyTimeButton()
        updateScheduleControls()
        updateScheduleInfo()
    }

    private fun currentSchedule(): WebDavSchedule {
        val minutes = intervalMinutes()
        return WebDavSchedule(
            enabled = scheduleSwitch.isChecked,
            mode = if (dailyRadio.isChecked) WebDavSchedule.Mode.DAILY else WebDavSchedule.Mode.INTERVAL,
            intervalMinutes = minutes.getOrElse(intervalSpinner.selectedItemPosition) {
                WebDavSchedule.DEFAULT_INTERVAL_MINUTES
            },
            hour = selectedHour,
            minute = selectedMinute
        )
    }

    private fun onScheduleChanged() {
        if (rendering) return
        val schedule = currentSchedule()
        preferences.saveSchedule(schedule)
        updateScheduleControls()
        updateScheduleInfo()
        applySchedule()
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

    private fun updateScheduleControls() {
        val enabled = scheduleSwitch.isChecked
        intervalRadio.isEnabled = enabled
        dailyRadio.isEnabled = enabled
        intervalSpinner.isEnabled = enabled && intervalRadio.isChecked
        dailyTimeButton.isEnabled = enabled && dailyRadio.isChecked
    }

    private fun updateScheduleInfo() {
        val enabled = scheduleSwitch.isChecked
        scheduleInfo.text = when {
            !enabled -> getString(R.string.webdav_sync_schedule_off)
            dailyRadio.isChecked -> getString(
                R.string.webdav_sync_schedule_daily_at,
                formatTime(selectedHour, selectedMinute)
            )

            else -> getString(
                R.string.webdav_sync_schedule_every,
                intervalLabel(currentSchedule().normalizedIntervalMinutes)
            )
        }
    }

    private fun pickDailyTime() {
        TimePickerDialog(
            this,
            { _, hourOfDay, minute ->
                selectedHour = hourOfDay
                selectedMinute = minute
                updateDailyTimeButton()
                onScheduleChanged()
            },
            selectedHour,
            selectedMinute,
            true
        ).apply { setTitle(R.string.webdav_sync_schedule_time_title) }.show()
    }

    private fun updateDailyTimeButton() {
        dailyTimeButton.text = getString(
            R.string.webdav_sync_schedule_daily_at,
            formatTime(selectedHour, selectedMinute)
        )
    }

    private fun formatTime(hour: Int, minute: Int): String =
        String.format(Locale.US, "%02d:%02d", hour, minute)

    private fun intervalLabel(minutes: Int): String = if (minutes < 60) {
        getString(R.string.webdav_sync_interval_minutes, minutes)
    } else {
        getString(R.string.webdav_sync_interval_hours, minutes / 60)
    }

    private fun intervalMinutes(): List<Int> = INTERVAL_MINUTES

    private fun currentConfig(): WebDavConfig = WebDavConfig(
        baseUrl = baseUrlField.text?.toString().orEmpty().trim(),
        remoteDir = remoteDirField.text?.toString().orEmpty().trim(),
        username = usernameField.text?.toString().orEmpty().trim(),
        password = passwordField.text?.toString().orEmpty()
    )

    private fun collectConfig(): WebDavConfig? {
        val config = currentConfig()
        if (!config.isValid()) {
            status.show(getString(R.string.webdav_sync_invalid_url), "", OperationStatusView.State.ERROR)
            return null
        }
        if (config.normalizedRemoteDir.isEmpty()) {
            status.show(getString(R.string.webdav_sync_missing_remote_dir), "", OperationStatusView.State.ERROR)
            return null
        }
        return config
    }

    private fun testConnection() {
        if (busy) return
        val config = collectConfig() ?: return
        preferences.save(config)
        applySchedule()
        setBusy(true)
        status.show(getString(R.string.webdav_sync_testing), "", OperationStatusView.State.WORKING, 0)
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { WebDavClient(config).checkConnection() }
                status.show(getString(R.string.webdav_sync_test_ok), config.normalizedBaseUrl, OperationStatusView.State.SUCCESS)
            } catch (e: Exception) {
                status.show(getString(R.string.webdav_sync_test_failed, describe(e)), "", OperationStatusView.State.ERROR)
            } finally {
                setBusy(false)
            }
        }
    }

    private fun startSync() {
        if (busy) return
        val config = collectConfig() ?: return
        preferences.save(config)
        applySchedule()
        setBusy(true)
        status.show(getString(R.string.webdav_sync_syncing), "", OperationStatusView.State.WORKING, 0)
        lifecycleScope.launch {
            try {
                val syncDir = withContext(Dispatchers.IO) { localSyncDirectory() }
                if (syncDir == null || !syncDir.isDirectory) {
                    status.show(getString(R.string.webdav_sync_no_local_dir), "", OperationStatusView.State.ERROR)
                    return@launch
                }
                val hasFiles = withContext(Dispatchers.IO) { syncDir.walkTopDown().any { it.isFile } }
                if (!hasFiles) {
                    status.show(getString(R.string.webdav_sync_empty_local), "", OperationStatusView.State.ERROR)
                    return@launch
                }
                val engine = WebDavSyncEngine(
                    config = config,
                    localDir = syncDir,
                    stateStore = WebDavSyncStateStore(File(filesDir, STATE_FILE))
                )
                val outcome = engine.run { done, total, path ->
                    runOnUiThread {
                        val percent = if (total <= 0) 0 else done * 100 / total
                        status.show(
                            getString(R.string.webdav_sync_syncing),
                            getString(R.string.webdav_sync_progress, done, total, path),
                            OperationStatusView.State.WORKING,
                            percent
                        )
                    }
                }
                preferences.lastSyncAt = System.currentTimeMillis()
                showOutcome(outcome)
            } catch (e: Exception) {
                status.show(getString(R.string.webdav_sync_failed, describe(e)), "", OperationStatusView.State.ERROR)
            } finally {
                setBusy(false)
                updateLocalInfo()
            }
        }
    }

    private fun showOutcome(outcome: WebDavSyncEngine.Outcome) {
        val title = getString(R.string.webdav_sync_done, outcome.uploaded, outcome.downloaded)
        val details = buildList {
            if (outcome.conflicts.isNotEmpty()) {
                add(getString(R.string.webdav_sync_conflicts, outcome.conflicts.size))
            }
            if (outcome.failures.isNotEmpty()) {
                add(
                    getString(
                        R.string.webdav_sync_failed_files,
                        outcome.failures.size,
                        outcome.failures.take(MAX_DETAILED_FAILURES).joinToString("\n")
                    )
                )
            }
        }.joinToString("\n")
        status.show(
            title,
            details,
            if (outcome.failures.isEmpty()) OperationStatusView.State.SUCCESS else OperationStatusView.State.ERROR
        )
    }

    private fun setBusy(value: Boolean) {
        busy = value
        testButton.isEnabled = !value
        syncButton.isEnabled = !value
        baseUrlField.isEnabled = !value
        remoteDirField.isEnabled = !value
        usernameField.isEnabled = !value
        passwordField.isEnabled = !value
        scheduleSwitch.isEnabled = !value
        if (value) {
            intervalRadio.isEnabled = false
            dailyRadio.isEnabled = false
            intervalSpinner.isEnabled = false
            dailyTimeButton.isEnabled = false
        } else {
            updateScheduleControls()
        }
    }

    private fun updateLocalInfo() {
        val lastSync = preferences.lastSyncAt
        val lastText = if (lastSync > 0) {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(lastSync))
        } else {
            getString(R.string.webdav_sync_never)
        }
        lifecycleScope.launch {
            val (directory, count) = withContext(Dispatchers.IO) {
                val dir = localSyncDirectory()
                val files = dir?.takeIf { it.isDirectory }?.walkTopDown()?.count { it.isFile } ?: 0
                dir to files
            }
            localInfo.text = getString(
                R.string.webdav_sync_local_info,
                directory?.absolutePath ?: "-",
                count,
                lastText
            )
        }
    }

    private fun localSyncDirectory(): File? = runCatching {
        val config = DirectRimeConfig(this).apply { load() }
        File(config.user, "sync")
    }.getOrNull()

    private fun describe(e: Exception): String =
        e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName

    companion object {
        private const val STATE_FILE = "webdav-sync-state.json"
        private const val MAX_DETAILED_FAILURES = 5
        private val INTERVAL_MINUTES = listOf(30, 60, 120, 240, 360, 720, 1440)
    }
}
