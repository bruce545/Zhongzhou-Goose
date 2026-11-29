/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import android.content.Context
import kotlinx.coroutines.withTimeoutOrNull
import org.fcitx.fcitx5.android.core.DirectRimeStatusMenu
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import timber.log.Timber

/**
 * Runs the Rime user-dictionary sync (the engine's own "同步用户词典" action) before mirroring the
 * `sync` directory, so a device that never synced its dictionaries still produces the files the
 * WebDAV mirror is supposed to upload.
 *
 * The engine does the work through [FcitxDaemon]; failures are only logged, the mirror then works
 * with whatever files already exist.
 */
object WebDavRimeSync {
    private const val CLIENT = "webdav-rime-sync"
    private const val TIMEOUT_MS = 120_000L

    suspend fun syncUserData(@Suppress("UNUSED_PARAMETER") context: Context): Boolean {
        val connection = runCatching { FcitxDaemon.connect(CLIENT) }.getOrNull() ?: return false
        return try {
            val done = withTimeoutOrNull(TIMEOUT_MS) {
                connection.runOnReady { activateAction(DirectRimeStatusMenu.SYNC_ID) }
            }
            if (done == null) {
                Timber.w("Rime user dictionary sync timed out")
            }
            done != null
        } catch (e: Exception) {
            Timber.w(e, "Rime user dictionary sync failed")
            false
        } finally {
            runCatching { FcitxDaemon.disconnect(CLIENT) }
        }
    }
}
