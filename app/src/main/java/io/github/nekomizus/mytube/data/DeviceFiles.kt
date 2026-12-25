package io.github.nekomizus.mytube.data

import kotlinx.coroutines.*
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

internal data class LocalVideo(val id: String, val title: String, val file: File, val bytes: Long)
internal class LowSpace : IOException()

private const val RESERVE = 32L * 1024 * 1024

internal class DeviceFiles(root: File, key: String) {
    private val folder = File(root, UUID.fromString(key).toString())
    private fun directory(id: String) = File(folder, UUID.nameUUIDFromBytes(id.encodeToByteArray()).toString())

    // Publish metadata and video together. A process death can only leave a hidden staging folder.
    fun read(): List<LocalVideo> = folder.listFiles().orEmpty().mapNotNull { dir ->
        if (dir.name.endsWith(".part")) {
            dir.deleteRecursively()
            return@mapNotNull null
        }
        runCatching {
            val info = JSONObject(File(dir, "info").readText())
            val file = File(dir, "video")
            val id = info.getString("id")
            require(directory(id) == dir && file.length() == info.getLong("bytes") && file.length() > 0)
            LocalVideo(id, info.getString("title"), file, file.length())
        }.getOrNull()
    }

    fun remove(id: String) = directory(id).deleteRecursively()

    suspend fun save(
        api: Api, video: Video, quality: Int, progress: (Long, Long) -> Unit,
    ): LocalVideo = withContext(Dispatchers.IO) {
        val destination = directory(video.id)
        val staging = File(folder, destination.name + ".part")
        if (!staging.mkdirs()) throw IOException()
        try {
            val file = File(staging, "video")
            for (attempt in 0..1) {
                val sources = api.playback(video.id).sources
                val source = sources.getOrNull(quality) ?: sources.firstOrNull() ?: throw ApiError(404)
                if (copy(source.url, file, progress)) break
                if (attempt == 1) throw ApiError(403)
            }
            val bytes = file.length()
            if (bytes == 0L) throw IOException()
            File(staging, "info").writeText(JSONObject().put("id", video.id).put("title", video.title)
                .put("bytes", bytes).toString())
            ensureActive()
            if (!staging.renameTo(destination)) throw IOException()
            LocalVideo(video.id, video.title, File(destination, "video"), bytes)
        } finally {
            staging.deleteRecursively()
        }
    }

    private suspend fun copy(url: String, file: File, progress: (Long, Long) -> Unit): Boolean = supervisorScope {
        val call = network.newCall(Request.Builder().url(url).build())
        // Interrupt a blocking read on cancellation and join it before cleaning up.
        val transfer = async(Dispatchers.IO) {
            call.execute().use { response ->
                if (response.code in listOf(401, 403)) return@async false
                if (response.code != 200) throw ApiError(response.code)
                val body = response.body ?: throw IOException()
                val length = body.contentLength()
                if (length > folder.usableSpace - RESERVE) throw LowSpace()
                val buffer = ByteArray(64 * 1024)
                var bytes = 0L
                var next = 0L
                val input = body.byteStream()
                file.outputStream().use { output ->
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (bytes >= next) {
                            if (folder.usableSpace <= RESERVE) throw LowSpace()
                            progress(bytes, length)
                            next = bytes + 512 * 1024
                        }
                        output.write(buffer, 0, count)
                        bytes += count
                    }
                }
                if (length >= 0 && length != bytes) throw IOException()
                true
            }
        }
        try { transfer.await() } finally { call.cancel() }
    }
}
