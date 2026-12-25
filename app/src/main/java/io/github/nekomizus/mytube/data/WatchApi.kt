package io.github.nekomizus.mytube.data

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.text.webvtt.WebvttParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

data class Segment(val start: Long, val end: Long) {
    fun valid(duration: Long, minimum: Long = 1) = start >= 0 && start < end &&
        end <= duration && end - start >= minimum
    operator fun contains(position: Long) = position in start until end
}

data class Clip(val id: String, val video: String?, val name: String, val range: Segment, val title: String?)
data class Cue(val range: Segment, val text: String)
data class TimedText(val time: Long, val text: String)
data class StreamStats(val video: String?, val audio: String?, val color: String?, val size: Long?)

internal fun JSONObject.millis(field: String) = optDouble(field)
    .takeIf { it.isFinite() && it >= 0 }?.times(1000)?.roundToLong()

private fun clip(item: JSONObject) = Clip(item.getString("id"), item.text("video_id"), item.getString("name"),
    Segment(item.getLong("start_ms"), item.getLong("end_ms")), item.text("title"))

suspend fun Api.clips(offset: Int) = http.request(instance.api("clips").page(offset)).data.page(::clip)

suspend fun Api.openClip(id: String) = clip(http.request(instance.api("clips", id)).data)

suspend fun Api.saveClip(video: String, name: String, range: Segment): Clip {
    require(name.trim().length in 1..100 && range.valid(Long.MAX_VALUE, 100))
    val body = JSONObject().put("video_id", video).put("name", name.trim())
        .put("start_ms", range.start).put("end_ms", range.end)
    return clip(http.request(instance.api("clips"), "POST", body).data)
}

suspend fun Api.deleteClip(id: String) {
    http.request(instance.api("clips", id), "DELETE")
}

suspend fun Api.sponsors(id: String, enabled: Boolean): List<Segment> {
    if (!enabled || !id.matches(Regex("[a-zA-Z0-9_-]{11}"))) return emptyList()
    return http.request(instance.api("videos", id, "sponsors")).data.getJSONArray("segments").mapItems {
        Segment(it.millis("start") ?: -1, it.millis("end") ?: -1)
    }.filter { it.valid(Long.MAX_VALUE) }.sortedBy { it.start }
}

suspend fun Api.stats(id: String, source: Source?, audio: Track?): StreamStats {
    val url = instance.api("videos", id, "stats").query(
        "file" to source?.url?.toHttpUrl()?.pathSegments?.last(),
        "dub" to audio?.url?.toHttpUrl()?.pathSegments?.last(),
    )
    val row = http.request(url).data
    return StreamStats(row.text("video"), row.text("audio"), row.text("color"), row.count("size"))
}

suspend fun Api.chat(id: String, start: Long) =
    http.request(instance.api("videos", id, "chat").query("start" to start)).data.getJSONArray("items").mapItems {
        TimedText(it.millis("time") ?: -1, it.optString("text"))
    }.filter { it.time >= 0 && it.text.isNotBlank() }

// Only the first candidate gets normal priority. A partial reply commits a prefix,
// including cached files and joined jobs. Never replay that prefix after a delay.
internal suspend fun Api.queueWatch(
    viewer: Viewer, current: String, upcoming: Video?, ranked: List<Video>, size: Int,
    accepted: MutableSet<String>, wait: suspend (Long) -> Unit = { delay(it) },
) {
    if (!viewer.canWatch || !viewer.canDownload || size <= 0) return
    val ids = (listOfNotNull(upcoming) + ranked.take(size.coerceAtMost(50)))
        .filterNot { it.downloaded || it.id == current || it.id in accepted }.map { it.id }.distinct()
    var mode = if (ids.isNotEmpty() && ids.first() == upcoming?.id) "up_next" else "background"
    var pending = ids
    while (pending.isNotEmpty()) {
        val body = JSONObject().put("video_ids", JSONArray(pending)).put("mode", mode)
        val result = http.request(instance.api("downloads", "batch"), "POST", body).data
        val count = result.getInt("processed")
        if (count !in 0..pending.size) throw ApiError(0)
        accepted.addAll(pending.take(count))
        pending = pending.drop(count)
        if (pending.isEmpty()) return
        if (count > 0) mode = "background"
        val retry = result.count("retry_after") ?: return
        wait(retry.coerceIn(1, 86400) * 1000)
    }
}

@OptIn(UnstableApi::class)
internal fun parseTranscript(bytes: ByteArray): List<Cue> = buildList {
    WebvttParser().parse(bytes, SubtitleParser.OutputOptions.allCues()) { group ->
        val range = Segment(group.startTimeUs / 1000, group.endTimeUs / 1000)
        val text = group.cues.mapNotNull { it.text }.joinToString("\n").trim()
        if (range.valid(Long.MAX_VALUE) && text.isNotEmpty()) add(Cue(range, text))
    }
}.sortedBy { it.range.start }

suspend fun transcript(track: Track) = withContext(Dispatchers.IO) {
    // Playback tracks already have a signed URL. Never attach the API bearer.
    network.newCall(Request.Builder().url(track.url).build()).execute().use {
        val body = it.body ?: throw ApiError(it.code)
        if (!it.isSuccessful || body.source().request(MAX_RESPONSE_BYTES + 1)) throw ApiError(it.code)
        parseTranscript(body.bytes())
    }
}
