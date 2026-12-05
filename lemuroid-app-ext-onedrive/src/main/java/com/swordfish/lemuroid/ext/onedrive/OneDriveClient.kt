package com.swordfish.lemuroid.ext.onedrive

import android.net.Uri
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Minimal Microsoft Graph client working inside the app folder
 * (OneDrive: /Apps/<app name>/). All methods are blocking.
 */
class OneDriveClient(private val auth: OneDriveAuth) {
    data class RemoteFile(
        val id: String,
        val relativePath: String,
        val size: Long,
        // Seconds since epoch (OneDrive keeps second precision for fileSystemInfo).
        val lastModifiedSeconds: Long,
        val quickXorHash: String?,
    )

    private class DeltaNode(val name: String, val parentId: String?, val json: JSONObject)

    /**
     * Lists the files of several top level folders of the app folder.
     * Result: folder name -> (path relative to that folder -> file).
     *
     * Uses a single delta query over the whole app folder (1-2 requests in total). Delta on a
     * sub folder is not available on work/school accounts: falls back to a recursive walk.
     */
    fun listAll(folders: Collection<String>): Map<String, Map<String, RemoteFile>> {
        return try {
            listWithDelta(folders.toSet())
        } catch (e: Exception) {
            Timber.w(e, "OneDrive delta listing failed, falling back to folder walk")
            folders.associateWith { listFiles(it) }
        }
    }

    private fun listWithDelta(folders: Set<String>): Map<String, Map<String, RemoteFile>> {
        val rootId =
            executeAuthorized(Request.Builder().url("$APPROOT_URL?\$select=id").get()).use { response ->
                ensureSuccess(response, "get approot")
                JSONObject(response.body!!.string()).getString("id")
            }

        val nodes = HashMap<String, DeltaNode>()
        var nextUrl: String? =
            "$APPROOT_URL/delta?\$select=id,name,size,file,folder,deleted,parentReference,fileSystemInfo"

        while (nextUrl != null) {
            val page =
                executeAuthorized(Request.Builder().url(nextUrl).get()).use { response ->
                    ensureSuccess(response, "delta")
                    JSONObject(response.body!!.string())
                }

            val items = page.optJSONArray("value")
            for (i in 0 until (items?.length() ?: 0)) {
                val item = items!!.getJSONObject(i)
                val id = item.getString("id")
                if (item.has("deleted")) {
                    nodes.remove(id)
                    continue
                }
                val parentId = item.optJSONObject("parentReference")?.optString("id")?.takeIf { it.isNotBlank() }
                nodes[id] = DeltaNode(item.optString("name"), parentId, item)
            }

            nextUrl = page.optString("@odata.nextLink").takeIf { it.isNotBlank() }
        }

        val result = folders.associateWith { mutableMapOf<String, RemoteFile>() }

        for ((id, node) in nodes) {
            if (!node.json.has("file")) continue

            // Rebuild the path by walking up the parents until the app folder.
            val segments = mutableListOf(node.name)
            var parentId = node.parentId
            var depth = 0
            while (parentId != null && parentId != rootId && depth < MAX_DEPTH) {
                val parent = nodes[parentId] ?: break
                segments.add(parent.name)
                parentId = parent.parentId
                depth++
            }
            if (parentId != rootId || segments.size < 2) continue

            segments.reverse()
            val target = result[segments.first()] ?: continue
            val relativePath = segments.drop(1).joinToString("/")
            target[relativePath] = toRemoteFile(id, relativePath, node.json)
        }

        return result
    }

    /** Lists every file under approot/[folder], recursively, keyed by path relative to [folder]. */
    fun listFiles(folder: String): Map<String, RemoteFile> {
        val folderJson = getItemByPath(folder) ?: return emptyMap()
        val result = mutableMapOf<String, RemoteFile>()
        walkFolder(folderJson.getString("id"), "", result)
        return result
    }

    /** Uploads (create or replace) [localFile] to approot/[folder]/[relativePath]. */
    fun upload(
        folder: String,
        relativePath: String,
        localFile: File,
    ) {
        val lastModifiedSeconds = localFile.lastModified() / 1000
        val timestamp = formatDate(lastModifiedSeconds)

        val sessionBody =
            JSONObject()
                .put(
                    "item",
                    JSONObject()
                        .put("@microsoft.graph.conflictBehavior", "replace")
                        .put("fileSystemInfo", JSONObject().put("lastModifiedDateTime", timestamp)),
                )
                .toString()
                .toRequestBody(JSON)

        val sessionUrl = "${approotPath("$folder/$relativePath")}:/createUploadSession"
        val uploadUrl =
            executeAuthorized(Request.Builder().url(sessionUrl).post(sessionBody)).use { response ->
                ensureSuccess(response, "createUploadSession")
                JSONObject(response.body!!.string()).getString("uploadUrl")
            }

        val total = localFile.length()
        var offset = 0L
        var lastResponseJson: JSONObject? = null

        RandomAccessFile(localFile, "r").use { raf ->
            while (offset < total) {
                val chunkSize = minOf(CHUNK_SIZE, total - offset).toInt()
                val buffer = ByteArray(chunkSize)
                raf.seek(offset)
                raf.readFully(buffer)

                // The upload URL is pre-authenticated: no Authorization header here.
                val request =
                    Request.Builder()
                        .url(uploadUrl)
                        .header("Content-Range", "bytes $offset-${offset + chunkSize - 1}/$total")
                        .put(buffer.toRequestBody(OCTET_STREAM))
                        .build()

                OneDriveAuth.httpClient.newCall(request).execute().use { response ->
                    ensureSuccess(response, "upload chunk")
                    if (response.code == 200 || response.code == 201) {
                        lastResponseJson = runCatching { JSONObject(response.body!!.string()) }.getOrNull()
                    }
                }
                offset += chunkSize
            }
        }

        // Make sure the remote modification time matches the local one, otherwise the
        // next sync would see a difference and transfer the file again.
        val item = lastResponseJson ?: return
        val remoteSeconds = parseLastModified(item)
        if (remoteSeconds != lastModifiedSeconds) {
            setLastModified(item.getString("id"), timestamp)
        }
    }

    /** Downloads [remoteFile] to [destination] and copies the remote modification time. */
    fun download(
        remoteFile: RemoteFile,
        destination: File,
    ) {
        destination.parentFile?.mkdirs()
        val tmpFile = File(destination.parentFile, ".${destination.name}.onedrive.tmp")

        // Graph answers with a redirect to a pre-authenticated URL. OkHttp follows it and
        // drops the Authorization header since the host changes.
        val url = "${OneDriveAuth.GRAPH_URL}/me/drive/items/${remoteFile.id}/content"
        executeAuthorized(Request.Builder().url(url).get()).use { response ->
            ensureSuccess(response, "download")
            tmpFile.outputStream().use { output -> response.body!!.byteStream().copyTo(output) }
        }

        if (destination.exists() && !destination.delete()) {
            tmpFile.delete()
            throw IOException("Unable to replace $destination")
        }
        if (!tmpFile.renameTo(destination)) {
            tmpFile.delete()
            throw IOException("Unable to move downloaded file to $destination")
        }
        destination.setLastModified(remoteFile.lastModifiedSeconds * 1000)
    }

    private fun walkFolder(
        folderId: String,
        prefix: String,
        result: MutableMap<String, RemoteFile>,
    ) {
        var nextUrl: String? =
            "${OneDriveAuth.GRAPH_URL}/me/drive/items/$folderId/children" +
                "?\$top=999&\$select=id,name,size,file,folder,fileSystemInfo"

        while (nextUrl != null) {
            val page =
                executeAuthorized(Request.Builder().url(nextUrl).get()).use { response ->
                    ensureSuccess(response, "list children")
                    JSONObject(response.body!!.string())
                }

            val items = page.optJSONArray("value")
            for (i in 0 until (items?.length() ?: 0)) {
                val item = items!!.getJSONObject(i)
                val name = item.getString("name")
                val path = if (prefix.isEmpty()) name else "$prefix/$name"

                when {
                    item.has("folder") -> walkFolder(item.getString("id"), path, result)
                    item.has("file") -> result[path] = toRemoteFile(item.getString("id"), path, item)
                }
            }

            nextUrl = page.optString("@odata.nextLink").takeIf { it.isNotBlank() }
        }
    }

    private fun getItemByPath(path: String): JSONObject? {
        executeAuthorized(Request.Builder().url(approotPath(path)).get()).use { response ->
            if (response.code == 404) return null
            ensureSuccess(response, "get item")
            return JSONObject(response.body!!.string())
        }
    }

    private fun setLastModified(
        itemId: String,
        timestamp: String,
    ) {
        val body =
            JSONObject()
                .put("fileSystemInfo", JSONObject().put("lastModifiedDateTime", timestamp))
                .toString()
                .toRequestBody(JSON)

        val url = "${OneDriveAuth.GRAPH_URL}/me/drive/items/$itemId"
        executeAuthorized(Request.Builder().url(url).patch(body)).use { response ->
            ensureSuccess(response, "set lastModified")
        }
    }

    /** Executes a Graph request with the bearer token, retrying on throttling. */
    private fun executeAuthorized(builder: Request.Builder): Response {
        var attempt = 0
        while (true) {
            val token = auth.getAccessToken() ?: throw IOException("OneDrive is not signed in")
            val request = builder.header("Authorization", "Bearer $token").build()
            val response = OneDriveAuth.httpClient.newCall(request).execute()

            if ((response.code == 429 || response.code == 503) && attempt < MAX_RETRIES) {
                val waitSeconds = response.header("Retry-After")?.toLongOrNull()?.coerceIn(1, 60) ?: 5L
                response.close()
                Timber.w("OneDrive throttled request, retrying in $waitSeconds s")
                Thread.sleep(waitSeconds * 1000)
                attempt++
                continue
            }
            return response
        }
    }

    private fun ensureSuccess(
        response: Response,
        operation: String,
    ) {
        if (!response.isSuccessful) {
            val error = runCatching { response.body?.string() }.getOrNull()
            throw IOException("OneDrive $operation failed (${response.code}): $error")
        }
    }

    /** Builds a path-based URL inside the app folder, encoding every segment. */
    private fun approotPath(path: String): String {
        val encoded = path.split('/').filter { it.isNotEmpty() }.joinToString("/") { Uri.encode(it) }
        return "$APPROOT_URL:/$encoded"
    }

    private fun toRemoteFile(
        id: String,
        relativePath: String,
        item: JSONObject,
    ): RemoteFile {
        val hash =
            item.optJSONObject("file")
                ?.optJSONObject("hashes")
                ?.optString("quickXorHash")
                ?.takeIf { it.isNotBlank() }

        return RemoteFile(
            id = id,
            relativePath = relativePath,
            size = item.optLong("size", 0L),
            lastModifiedSeconds = parseLastModified(item),
            quickXorHash = hash,
        )
    }

    private fun parseLastModified(item: JSONObject): Long {
        val value =
            item.optJSONObject("fileSystemInfo")?.optString("lastModifiedDateTime")
                ?.takeIf { it.isNotBlank() }
                ?: return 0L
        return parseDate(value)
    }

    companion object {
        private val JSON = "application/json".toMediaType()
        private val OCTET_STREAM = "application/octet-stream".toMediaType()

        // Must be a multiple of 320 KiB (Graph requirement), here 10 MiB.
        private const val CHUNK_SIZE = 320L * 1024 * 32
        private const val MAX_RETRIES = 3
        private const val MAX_DEPTH = 64
        private const val APPROOT_URL = "${OneDriveAuth.GRAPH_URL}/me/drive/special/approot"

        private fun dateFormat() =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }

        fun formatDate(epochSeconds: Long): String = dateFormat().format(epochSeconds * 1000)

        /** Parses "2026-12-04T10:00:00Z" or "2026-12-04T10:00:00.123Z" into epoch seconds. */
        fun parseDate(value: String): Long {
            val normalized = value.replace(Regex("\\.\\d+"), "").removeSuffix("Z") + "Z"
            return runCatching { dateFormat().parse(normalized)!!.time / 1000 }.getOrDefault(0L)
        }
    }
}
