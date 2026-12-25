package io.github.nekomizus.mytube.data

import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

internal val assets = listOf("metadata", "thumbnail", "comments", "subtitles", "dub")

internal fun validLanguage(code: String) = !code.equals("all", true) && code.length <= 32 &&
    code.matches(Regex("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{1,8}){0,3}"))

internal fun mediaProvider(id: String) = if (id.startsWith("nv:")) "nico" else "youtube"

internal data class DownloadRequest(
    val kind: String, val target: String, val action: String? = null, val language: String? = null,
) {
    val provider get() = when (kind) {
        "channel" -> if (target.startsWith("nv:") || target.contains("nicovideo.jp/")) "nico" else "youtube"
        "playlist" -> if (target.startsWith("nv")) "nico" else "youtube"
        else -> mediaProvider(target)
    }

    fun allowed(viewer: Viewer, providers: List<String>): Boolean {
        if (!viewer.canWatch || !viewer.canDownload || provider !in providers || target.isBlank()) return false
        return when (kind) {
            "channel" -> when (action) {
                "add", "metadata", "videos" -> true
                "shorts" -> provider == "youtube"
                "playlists" -> provider == "youtube" || target.matches(Regex("nv:[0-9]{1,18}"))
                else -> false
            }
            "playlist" -> action in listOf("discover", "metadata", "videos") && validPlaylistKey(target)
            "comments" -> viewer.canComment
            "subtitles", "dub" -> validLanguage(language.orEmpty())
            else -> kind in listOf("video", "metadata", "thumbnail")
        }
    }

    fun body(): JSONObject {
        val field = when (kind) {
            "channel" -> "channel"
            "playlist" -> "playlist_id"
            else -> "video_id"
        }
        return JSONObject().put("kind", kind).put(field, target).put("action", action).put("language", language)
    }
}

// The server validates provider URLs and resolves handles. Bare Nico IDs need the provider prefix.
internal fun addChannel(input: String): DownloadRequest {
    val raw = input.trim().substringBefore('?').substringBefore('#')
    val target = if (raw.matches(Regex("(ch)?[0-9]{1,18}"))) "nv:$raw" else raw
    return DownloadRequest("channel", target, "add")
}

internal fun JSONObject.resultId(): String? = optJSONObject("result")?.run {
    text("channel_id") ?: text("id") ?: text("video_id")
}

internal suspend fun Api.submit(request: DownloadRequest): Download {
    val reply = http.request(instance.api("downloads"), "POST", request.body())
    return Download(if (reply.data.optBoolean("cached")) null else reply.data.getLong("id"),
        reply.retrySeconds, reply.data.resultId())
}

internal suspend fun Api.follow(
    download: Download, wait: suspend (Long) -> Unit = { delay(it) }, update: (Job) -> Unit,
): String? {
    val id = download.jobId ?: return download.resultId
    var seconds = download.retrySeconds
    while (true) {
        wait(seconds * 1000)
        val status = job(id)
        if (status.id != id) throw ApiError(0)
        update(status)
        when {
            status.ready || status.state == "done" -> return status.resultId
            status.state == "failed" -> throw ApiError(502, status.error)
            status.state !in listOf("queued", "running") -> throw ApiError(0)
        }
        seconds = status.retrySeconds
    }
}

internal enum class MediaState { MISSING, QUEUED, RUNNING, FAILED, READY }

// A prefetch or another viewer action may already own the job. Poll its visible
// state without submitting anything. The owning Watch model is cancelled on exit.
internal suspend fun Api.awaitPlaylistMedia(
    item: Video, viewer: Viewer, wait: suspend (Long) -> Unit = { delay(it) }, update: (String) -> Unit,
): Video {
    if (item.downloaded || !viewer.canWatch || !viewer.canDownload) return item
    var waiting = false
    while (true) {
        when (val state = availability(viewer)[item.id]) {
            MediaState.QUEUED, MediaState.RUNNING -> {
                waiting = true
                update(state.name.lowercase())
                wait(2000)
            }
            MediaState.FAILED -> {
                update("failed")
                return item
            }
            else -> return if (waiting || state == MediaState.READY) video(item.id) else item
        }
    }
}

internal fun Video.mediaState(states: Map<String, MediaState>) =
    if (downloaded) MediaState.READY else states[id] ?: MediaState.MISSING

internal suspend fun Api.availability(viewer: Viewer): Map<String, MediaState> {
    if (!viewer.canWatch || !viewer.canDownload) return emptyMap()
    val data = http.request(instance.api("jobs", "availability")).data
    if (data.optLong("user", viewer.id) != viewer.id) throw ApiError(0)
    val videos = data.getJSONObject("videos")
    return buildMap {
        for (key in videos.keys()) {
            put(key, when (videos.optString(key)) {
                "downloaded" -> MediaState.READY
                "queued" -> MediaState.QUEUED
                "running" -> MediaState.RUNNING
                "failed" -> MediaState.FAILED
                else -> continue
            })
        }
    }
}

internal data class BatchProgress(
    val processed: Int = 0, val retrySeconds: Long? = null, val message: String? = null,
)

// The server commits an ordered prefix even when the queue fills. A transport error
// has no known prefix, so only an explicit retry_after can trigger another POST.
internal suspend fun Api.queueBatch(
    viewer: Viewer, ids: List<String>, mode: String = "normal",
    wait: suspend (Long) -> Unit = { delay(it) },
    progress: (BatchProgress) -> Unit = {},
) {
    if (!viewer.canWatch || !viewer.canDownload) throw ApiError(403)
    var offset = 0
    while (offset < ids.size) {
        val chunk = ids.subList(offset, minOf(offset + 250, ids.size))
        val priority = if (mode == "up_next" && offset > 0) "background" else mode
        val body = JSONObject().put("video_ids", JSONArray(chunk)).put("mode", priority)
        val result = http.request(instance.api("downloads", "batch"), "POST", body).data
        val count = result.getInt("processed")
        if (count !in 0..chunk.size) throw ApiError(0)
        offset += count
        val retry = result.count("retry_after")?.coerceIn(1, 86400)
        val message = result.text("message")
        progress(BatchProgress(offset, retry, message))
        if (offset == ids.size) return
        if (retry != null) {
            wait(retry * 1000)
        } else if (count < chunk.size || message != null) return
    }
}
