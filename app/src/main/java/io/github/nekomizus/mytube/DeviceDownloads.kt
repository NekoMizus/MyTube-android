package io.github.nekomizus.mytube

import androidx.compose.runtime.mutableStateMapOf
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class DeviceTransfer(val title: String, val bytes: Long = 0, val total: Long = -1, val error: String? = null)

internal class DeviceDownloads(
    private val files: DeviceFiles, private val scope: CoroutineScope, private val api: Api?,
    initial: List<LocalVideo>,
) {
    val saved = mutableStateMapOf<String, LocalVideo>().apply { initial.forEach { put(it.id, it) } }
    val transfers = mutableStateMapOf<String, DeviceTransfer>()
    private val jobs = mutableMapOf<String, Job>()

    fun save(video: Video, quality: Int) {
        val id = video.id
        if (api == null || id in jobs || id in saved || !video.downloaded) return
        transfers[id] = DeviceTransfer(video.title)
        jobs[id] = scope.launch {
            try {
                saved[id] = files.save(api, video, quality) { bytes, total ->
                    transfers[id] = DeviceTransfer(video.title, bytes, total)
                }
                transfers.remove(id)
            } catch (e: CancellationException) {
                // Cancellation can race the final atomic rename.
                withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { files.remove(id) }
                transfers.remove(id)
                throw e
            } catch (e: Exception) {
                val message = if (e is LowSpace) "Free up space and try again" else "Couldn’t save video"
                transfers[id] = DeviceTransfer(video.title, error = message)
            } finally {
                jobs.remove(id)
            }
        }
    }

    fun cancel(id: String) {
        jobs[id]?.cancel() ?: transfers.remove(id)
    }

    fun remove(id: String) {
        if (id in jobs) return
        jobs[id] = scope.launch {
            if (withContext(Dispatchers.IO) { files.remove(id) }) {
                saved.remove(id)
                transfers.remove(id)
            } else transfers[id] = DeviceTransfer(saved[id]?.title.orEmpty(), error = "Couldn’t remove video")
            jobs.remove(id)
        }
    }

    suspend fun close() {
        val active = jobs.values.toList()
        active.forEach { it.cancel() }
        active.forEach { it.join() }
    }
}
