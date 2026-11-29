/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.io.File
import java.util.TimeZone
import org.fcitx.fcitx5.android.core.DirectRimeConfig
import timber.log.Timber

/**
 * Background WebDAV sync started by [WebDavSyncScheduler].
 *
 * Periodic work keeps its schedule after a failed run, so an unreachable server or a rejected
 * password simply retries at the next occurrence instead of backing off forever.
 */
class WebDavSyncWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val preferences = WebDavSyncPreferences(applicationContext)
        return try {
            runSync(preferences)
        } finally {
            refreshNextSync(preferences)
        }
    }

    private suspend fun runSync(preferences: WebDavSyncPreferences): Result {
        val context = applicationContext
        val config = preferences.load() ?: return Result.success()
        if (!config.isValid()) return Result.failure()
        if (!preferences.loadSchedule().enabled) return Result.success()

        val syncDir = runCatching {
            val rime = DirectRimeConfig(context).apply { load() }
            File(rime.user, "sync")
        }.getOrNull()
        if (syncDir == null || !syncDir.isDirectory) return Result.success()
        if (syncDir.walkTopDown().none { it.isFile }) return Result.success()

        return try {
            val engine = WebDavSyncEngine(
                config = config,
                localDir = syncDir,
                stateStore = WebDavSyncStateStore(File(context.filesDir, STATE_FILE))
            )
            val outcome = engine.run()
            preferences.lastSyncAt = System.currentTimeMillis()
            Timber.d(
                "WebDAV scheduled sync: %d uploaded, %d downloaded, %d conflicts, %d failures",
                outcome.uploaded, outcome.downloaded, outcome.conflicts.size, outcome.failures.size
            )
            if (outcome.failures.isEmpty()) Result.success() else Result.failure()
        } catch (e: Exception) {
            Timber.w(e, "WebDAV scheduled sync failed")
            Result.failure()
        }
    }

    /** After a run, the periodic job is due again one period later. */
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
        const val STATE_FILE = "webdav-sync-state.json"
    }
}
