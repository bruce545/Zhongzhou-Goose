/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Mirrors the Rime `sync` directory against a WebDAV collection.
 *
 * Both directions are supported: files that only exist on one side are copied over, files that
 * changed on one side since the last sync are copied over, and files that changed on both sides
 * ("conflict") are resolved by modification time — the newer copy wins, the path is reported so
 * the user knows it happened.
 *
 * Deletions are never propagated: a file missing on one side is treated as "copy it back", which
 * matches how Rime's per-schema `.userdb.txt` snapshots are meant to accumulate.
 */
class WebDavSyncEngine(
    private val config: WebDavConfig,
    private val localDir: File,
    private val stateStore: WebDavSyncStateStore,
    private val client: WebDavClient = WebDavClient(config)
) {
    data class Outcome(
        val uploaded: Int,
        val downloaded: Int,
        val conflicts: List<String>,
        val failures: List<String>
    ) {
        val total: Int get() = uploaded + downloaded
    }

    suspend fun run(
        onProgress: (done: Int, total: Int, path: String) -> Unit = { _, _, _ -> }
    ): Outcome = withContext(Dispatchers.IO) {
        check(localDir.isDirectory) { "local sync directory does not exist" }

        val local = localDir.walkTopDown()
            .filter { it.isFile }
            .associate { file ->
                file.relativeTo(localDir).invariantSeparatorsPath to LocalSnapshot(file.length(), file.lastModified())
            }
        val remote = client.listFiles()
            .associate { entry -> entry.path to RemoteSnapshot(entry.size, entry.lastModified, entry.etag) }

        val records = stateStore.load().toMutableMap()
        val plan = WebDavSyncPlanner.plan(local, remote, records)
        var uploaded = 0
        var downloaded = 0
        val conflicts = mutableListOf<String>()
        val failures = mutableListOf<String>()

        plan.forEachIndexed { index, item ->
            val path = item.path
            try {
                when (item.action) {
                    SyncAction.UPLOAD, SyncAction.CONFLICT_UPLOAD -> {
                        if (item.action == SyncAction.CONFLICT_UPLOAD) conflicts.add(path)
                        client.ensureDirectory(path.substringBeforeLast('/', ""))
                        val localFile = File(localDir, path)
                        client.upload(localFile, path)
                        val stat = client.stat(path)
                        records[path] = SyncRecord(
                            localSize = localFile.length(),
                            localModified = localFile.lastModified(),
                            remoteEtag = stat?.etag,
                            remoteModified = stat?.lastModified ?: 0L
                        )
                        uploaded++
                    }

                    SyncAction.DOWNLOAD, SyncAction.CONFLICT_DOWNLOAD -> {
                        if (item.action == SyncAction.CONFLICT_DOWNLOAD) conflicts.add(path)
                        val target = File(localDir, path)
                        client.download(path, target)
                        val entry = remote[path]
                        if (entry != null && entry.lastModified > 0) {
                            target.setLastModified(entry.lastModified)
                        }
                        records[path] = SyncRecord(
                            localSize = target.length(),
                            localModified = target.lastModified(),
                            remoteEtag = entry?.etag,
                            remoteModified = entry?.lastModified ?: 0L
                        )
                        downloaded++
                    }
                }
            } catch (e: CancellationException) {
                stateStore.save(records)
                throw e
            } catch (e: Exception) {
                failures.add("$path: ${e.message ?: e.javaClass.simpleName}")
            }
            onProgress(index + 1, plan.size, path)
        }

        stateStore.save(records)
        Outcome(uploaded, downloaded, conflicts, failures)
    }
}
