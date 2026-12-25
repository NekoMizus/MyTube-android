package io.github.nekomizus.mytube

import androidx.compose.runtime.*
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal class Transfer(val request: DownloadRequest) {
    var ticket by mutableStateOf<Download?>(null)
    var status by mutableStateOf<Job?>(null)
    var failure by mutableStateOf<Throwable?>(null)
    var complete by mutableStateOf(false)
    var resultId: String? = null
}

/** Keeps accepted work attached to one login across rotation and navigation. */
internal class ServerDownloads(
    private val server: Server, private val viewer: Viewer, private val api: Api, parent: CoroutineScope,
    private val access: SettingsAccess,
) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[kotlinx.coroutines.Job]))
    var dialog by mutableStateOf<Transfer?>(null)
        private set
    var catalogVersion by mutableIntStateOf(0)
    var playlistVersion by mutableIntStateOf(0)
    var queueVersion by mutableIntStateOf(0)
    var states by mutableStateOf(emptyMap<String, MediaState>())
        private set
    val assetUpdates = mutableStateMapOf<String, Int>()

    var move by mutableStateOf<StorageMove?>(null)
        private set

    fun hideMove() { move = null }

    suspend fun moveTo(target: StorageTarget, location: Long) = scope.async {
        trackMove(target.assign(access, location))
    }.await()

    fun trackMove(ticket: Download) {
        val current = StorageMove(ticket)
        move = current
        queueVersion++
        scope.launch {
            try {
                access.checked(Section.STORAGE, verifyFirst = false) {
                    follow(ticket) {
                        if (it.kind != "storage") throw ApiError(0)
                        current.status = it
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                current.error = e
            } finally {
                // A failed move can still have changed the locations of some videos.
                catalogVersion++
                playlistVersion++
                queueVersion++
            }
        }
    }

    fun close() = scope.cancel()
    fun hide() { dialog = null }

    fun start(request: DownloadRequest) {
        if (!request.allowed(viewer, server.providers) || dialog != null) return
        val transfer = Transfer(request)
        dialog = transfer
        run(transfer)
    }

    fun retry() {
        dialog?.takeIf { it.failure != null }?.let(::run)
    }

    private fun run(transfer: Transfer) {
        transfer.failure = null
        val request = transfer.request
        scope.launch {
            try {
                val ticket = transfer.ticket ?: api.submit(request).also {
                    transfer.ticket = it
                    queueVersion++
                }
                val result = api.follow(ticket) {
                    transfer.status = it
                    transfer.ticket = ticket.copy(retrySeconds = it.retrySeconds)
                }
                if (request.action == "add" && result == null) throw ApiError(0)
                transfer.resultId = result
                transfer.complete = true
                if (request.kind == "playlist") playlistVersion++
                if (request.kind in assets) assetUpdates[request.target] = catalogVersion + 1
                catalogVersion++
                queueVersion++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // On a transient poll failure, resume the accepted job instead of re-posting it.
                if (transfer.status?.state in listOf("failed", "done") || (e as? ApiError)?.status == 404) {
                    transfer.ticket = null
                    transfer.status = null
                }
                transfer.failure = e
                queueVersion++
            }
        }
    }

    suspend fun refreshAvailability() {
        val latest = api.availability(viewer)
        val finished = states.any { (id, state) ->
            (state == MediaState.QUEUED || state == MediaState.RUNNING) &&
                (latest[id] == MediaState.READY || id !in latest)
        }
        states = latest
        if (finished) catalogVersion++
    }
}

internal class StorageMove(val ticket: Download) {
    var status by mutableStateOf<Job?>(null)
    var error by mutableStateOf<Throwable?>(null)
}
