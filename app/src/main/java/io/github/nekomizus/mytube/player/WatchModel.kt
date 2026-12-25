package io.github.nekomizus.mytube.player

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class WatchModel(
    private val api: Api,
    private val requested: String,
    initial: Video?,
    val listId: String?,
    position: Int,
    private val link: WatchLink? = null,
) : ViewModel() {
    var video by mutableStateOf(initial)
        private set
    var playback by mutableStateOf<Playback?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<Throwable?>(null)
        private set
    var jobState by mutableStateOf<String?>(null)
        private set
    var next by mutableStateOf<Video?>(null)
        private set
    var revision by mutableIntStateOf(0)
        private set
    var quality by mutableIntStateOf(0)
    var dub by mutableIntStateOf(-1)
    var playbackFailed by mutableStateOf(false)
        private set
    val timeline = Timeline()
    private val accepted = mutableSetOf<String>()
    private var batch: kotlinx.coroutines.Job? = null
    var playlistLoaded by mutableStateOf(listId == null)
        private set
    var queueSize by mutableIntStateOf(1)
    var resumeMs: Long? = link?.startMs
    var recorded by mutableStateOf(false)
    var clipDraft = ""
    private var checkedClip = false
    var playWhenReady = true
    private var job: Download? = null
    private var renewed = false

    init {
        load()
        if (listId != null) viewModelScope.launch {
            try {
                val videos = api.playlist(listId, position).items
                if (videos.firstOrNull()?.id == requested) next = videos.getOrNull(1)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // An unavailable playlist should not interrupt the current video.
            } finally {
                playlistLoaded = true
            }
        }
    }

    private fun load(download: Boolean = false, renew: Boolean = false) {
        if (loading) return
        loading = true
        error = null
        playbackFailed = false
        viewModelScope.launch {
            try {
                if (!checkedClip && link?.clip != null) {
                    val clip = api.openClip(link.clip)
                    if (clip.video != requested || !clip.range.valid(Long.MAX_VALUE, 100)) throw ApiError(404)
                    timeline.repeat(Loop(clip.range, clip.name, clip.id))
                    resumeMs = clip.range.start
                    checkedClip = true
                }
                if (download && job == null) {
                    jobState = "queued"
                    job = api.download(video?.id ?: requested)
                }
                waitForDownload()
                if (!renew) {
                    video = try {
                        api.video(requested)
                    } catch (e: ApiError) {
                        // A provider search can return a video that is not yet in the catalog.
                        if (e.status != 404 || video?.downloaded == true) throw e
                        video ?: Video(requested, requested, Channel(null, ""), false)
                    }
                }
                val current = video ?: return@launch
                if (current.downloaded) {
                    val links = api.playback(current.id)
                    if (quality !in links.sources.indices) quality = 0
                    if (dub !in links.audio.indices) dub = -1
                    playback = links
                    revision++
                    if (links.sources.isEmpty()) playbackFailed = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
            } finally {
                jobState = null
                loading = false
            }
        }
    }

    private suspend fun waitForDownload() {
        val download = job ?: return
        val id = download.jobId
        if (id != null) {
            var seconds = download.retrySeconds
            jobState = "queued"
            while (true) {
                delay(seconds * 1000)
                val status = api.job(id)
                if (status.ready || status.state == "done") break
                if (status.state == "failed") {
                    job = null
                    throw ApiError(502, status.error)
                }
                jobState = status.state
                seconds = status.retrySeconds
            }
        }
        job = null
    }

    fun queue(viewer: Viewer, upcoming: Video?, ranked: List<Video>, size: Int) {
        val id = video?.id ?: return
        if (batch != null) return
        batch = viewModelScope.launch {
            try {
                api.queueWatch(viewer, id, upcoming, ranked, size, accepted)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // An ambiguous transport failure must not resubmit potentially accepted jobs.
            }
        }
    }

    fun stopQueue() { batch?.cancel() }

    fun download() = load(download = true)

    fun retry() {
        renewed = false
        load()
    }

    fun playerError(expired: Boolean) {
        if (expired && !renewed) {
            renewed = true
            load(renew = true)
        } else playbackFailed = true
    }

    fun playing() {
        renewed = false
    }
}
