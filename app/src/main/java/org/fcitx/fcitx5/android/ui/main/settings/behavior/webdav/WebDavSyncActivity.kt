/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.webdav

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar as Toolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.DirectRimeConfig
import org.fcitx.fcitx5.android.data.webdav.WebDavClient
import org.fcitx.fcitx5.android.data.webdav.WebDavConfig
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncEngine
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncPreferences
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncScheduler
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncStateStore
import org.fcitx.fcitx5.android.ui.common.OperationStatusView
import org.fcitx.fcitx5.android.ui.common.SettingsUiActivity

/**
 * Settings page for mirroring the Rime `sync` directory with a WebDAV collection
 * (Nutstore, Nextcloud, Synology, ...). Scheduling lives on [WebDavScheduleActivity].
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

    private val preferences by lazy { WebDavSyncPreferences(this) }
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        preferences.load()?.let(::render)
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

        content.addView(
            MaterialButton(this).apply {
                setText(R.string.webdav_sync_schedule_open)
                setOnClickListener {
                    startActivity(Intent(this@WebDavSyncActivity, WebDavScheduleActivity::class.java))
                }
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = padding / 2 }
        )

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

    /**
     * A schedule without a usable server URL stays stored but is not enqueued; the server
     * settings are edited on this page, so the schedule has to be re-evaluated after saving.
     */
    private fun applySchedule() {
        val schedule = preferences.loadSchedule()
        val config = preferences.load()
        val active = schedule.enabled && config != null && config.isValid()
        val effective = if (active) schedule else schedule.copy(enabled = false)
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { WebDavSyncScheduler.apply(applicationContext, effective) }
        }
    }

    companion object {
        private const val STATE_FILE = "webdav-sync-state.json"
        private const val MAX_DETAILED_FAILURES = 5
    }
}
