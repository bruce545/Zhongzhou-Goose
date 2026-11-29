/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import android.content.Context

/** Persisted WebDAV destination; the password is encrypted with [WebDavSecretStore]. */
class WebDavSyncPreferences(context: Context) {
    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun load(): WebDavConfig? {
        val baseUrl = prefs.getString(KEY_BASE_URL, "").orEmpty()
        if (baseUrl.isBlank()) return null
        val stored = prefs.getString(KEY_PASSWORD, "").orEmpty()
        val password = if (stored.isBlank()) "" else WebDavSecretStore.decrypt(stored).orEmpty()
        return WebDavConfig(
            baseUrl = baseUrl,
            remoteDir = prefs.getString(KEY_REMOTE_DIR, "").orEmpty(),
            username = prefs.getString(KEY_USERNAME, "").orEmpty(),
            password = password
        )
    }

    fun save(config: WebDavConfig) {
        prefs.edit()
            .putString(KEY_BASE_URL, config.baseUrl.trim())
            .putString(KEY_REMOTE_DIR, config.remoteDir.trim())
            .putString(KEY_USERNAME, config.username.trim())
            .putString(
                KEY_PASSWORD,
                if (config.password.isEmpty()) "" else WebDavSecretStore.encrypt(config.password)
            )
            .apply()
    }

    var lastSyncAt: Long
        get() = prefs.getLong(KEY_LAST_SYNC, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_SYNC, value).apply()
        }

    companion object {
        private const val PREF_NAME = "webdav_sync"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_REMOTE_DIR = "remote_dir"
        private const val KEY_USERNAME = "username"
        private const val KEY_PASSWORD = "password"
        private const val KEY_LAST_SYNC = "last_sync_at"
    }
}
