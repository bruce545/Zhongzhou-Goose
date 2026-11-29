/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class WebDavSyncState(
    val version: Int = 1,
    val files: Map<String, SyncRecord> = emptyMap()
)

/** Persists what was synced last time, so the next run can tell "changed here" from "changed there". */
class WebDavSyncStateStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): Map<String, SyncRecord> = runCatching {
        val text = file.readText()
        json.decodeFromString(WebDavSyncState.serializer(), text).files
    }.getOrDefault(emptyMap())

    fun save(files: Map<String, SyncRecord>) {
        val text = json.encodeToString(WebDavSyncState.serializer(), WebDavSyncState(files = files))
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(text)
        if (!temp.renameTo(file)) {
            file.writeText(text)
            temp.delete()
        }
    }
}
