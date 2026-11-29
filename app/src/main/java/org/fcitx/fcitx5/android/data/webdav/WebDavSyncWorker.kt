/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.DirectRimeConfig
import timber.log.Timber

/**
 * WebDAV sync run by [WebDavSyncScheduler], either as the periodic background job or as a manual
 * one-shot that keeps running after the settings page is closed and shows its progress in a
 * foreground notification.
 */
class WebDavSyncWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    private var lastForegroundUpdate = 0L

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(0, 0, "")

    override suspend fun doWork(): Result {
        val preferences = WebDavSyncPreferences(applicationContext)
        val manual = inputData.getBoolean(MANUAL, false)
        return try {
            if (manual) runCatching { setForeground(foregroundInfo(0, 0, "")) }
            runSync(preferences, manual)
        } finally {
            refreshNextSync(preferences)
        }
    }

    private suspend fun runSync(preferences: WebDavSyncPreferences, manual: Boolean): Result {
        val context = applicationContext
        val config = preferences.load()
        if (config == null || !config.isValid()) {
            return reportSkip(manual, context.getString(R.string.webdav_sync_invalid_url))
        }
        val schedule = preferences.loadSchedule()
        if (!schedule.enabled && !manual) return Result.success()

        val syncDir = runCatching {
            val rime = DirectRimeConfig(context).apply { load() }
            File(rime.user, "sync")
        }.getOrNull()
        if (syncDir == null || !syncDir.isDirectory) {
            return reportSkip(manual, context.getString(R.string.webdav_sync_no_local_dir))
        }
        if (syncDir.walkTopDown().none { it.isFile }) {
            return reportSkip(manual, context.getString(R.string.webdav_sync_empty_local))
        }

        return try {
            val engine = WebDavSyncEngine(
                config = config,
                localDir = syncDir,
                stateStore = WebDavSyncStateStore(File(context.filesDir, STATE_FILE))
            )
            val outcome = engine.run { done, total, path ->
                onProgress(manual, done, total, path)
            }
            preferences.lastSyncAt = System.currentTimeMillis()
            val resultText = context.getString(
                R.string.webdav_notify_result_text,
                outcome.uploaded,
                outcome.downloaded
            )
            if (manual || preferences.notifyOnResult) {
                WebDavNotifications.showResult(
                    context,
                    context.getString(R.string.webdav_notify_result_title),
                    resultText
                )
            }
            Timber.d("WebDAV sync: %d uploaded, %d downloaded, %d conflicts, %d failures",
                outcome.uploaded, outcome.downloaded, outcome.conflicts.size, outcome.failures.size)
            if (outcome.failures.isEmpty()) {
                Result.success(
                    workDataOf(
                        OUT_UPLOADED to outcome.uploaded,
                        OUT_DOWNLOADED to outcome.downloaded,
                        OUT_CONFLICTS to outcome.conflicts.size
                    )
                )
            } else {
                Result.failure(
                    workDataOf(
                        OUT_UPLOADED to outcome.uploaded,
                        OUT_DOWNLOADED to outcome.downloaded,
                        OUT_CONFLICTS to outcome.conflicts.size,
                        OUT_FAILED to outcome.failures.size,
                        OUT_ERROR to outcome.failures.take(MAX_ERROR_ITEMS).joinToString("\n")
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "WebDAV sync failed")
            val message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            if (manual || preferences.notifyOnResult) {
                WebDavNotifications.showResult(
                    context,
                    context.getString(R.string.webdav_notify_failed_title),
                    message
                )
            }
            Result.failure(workDataOf(OUT_ERROR to message))
        }
    }

    private suspend fun reportSkip(manual: Boolean, message: String): Result {
        if (!manual) return Result.success()
        WebDavNotifications.showResult(
            applicationContext,
            applicationContext.getString(R.string.webdav_notify_failed_title),
            message
        )
        return Result.failure(workDataOf(OUT_ERROR to message))
    }

    private suspend fun onProgress(manual: Boolean, done: Int, total: Int, item: String) {
        runCatching {
            setProgress(workDataOf(PROGRESS_DONE to done, PROGRESS_TOTAL to total, PROGRESS_ITEM to item))
        }
        if (!manual) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastForegroundUpdate < FOREGROUND_UPDATE_INTERVAL_MS && done < total) return
        lastForegroundUpdate = now
        runCatching { setForeground(foregroundInfo(done, total, item)) }
    }

    private fun foregroundInfo(done: Int, total: Int, item: String): ForegroundInfo {
        val notification = WebDavNotifications.progress(applicationContext, done, total, item)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                WebDavNotifications.PROGRESS_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(WebDavNotifications.PROGRESS_NOTIFICATION_ID, notification)
        }
    }

    /** After a run the periodic job is due again one period later. */
    private fun refreshNextSync(preferences: WebDavSyncPreferences) {
        val schedule = preferences.loadSchedule()
        if (!schedule.enabled) {
            preferences.nextSyncAt = 0L
            return
        }
        val now = System.currentTimeMillis()
        preferences.nextSyncAt = if (schedule.mode == WebDavSchedule.Mode.DAILY) {
            now + WebDavSchedule.dailyInitialDelayMillis(
                now, schedule.hour, schedule.minute, TimeZone.getDefault()
            )
        } else {
            now + schedule.normalizedIntervalMinutes.toLong() * 60_000L
        }
    }

    companion object {
        const val MANUAL = "manual"
        const val PROGRESS_DONE = "done"
        const val PROGRESS_TOTAL = "total"
        const val PROGRESS_ITEM = "item"
        const val OUT_UPLOADED = "uploaded"
        const val OUT_DOWNLOADED = "downloaded"
        const val OUT_CONFLICTS = "conflicts"
        const val OUT_FAILED = "failed"
        const val OUT_ERROR = "error"
        const val STATE_FILE = "webdav-sync-state.json"
        private const val FOREGROUND_UPDATE_INTERVAL_MS = 400L
        private const val MAX_ERROR_ITEMS = 3
    }
}
