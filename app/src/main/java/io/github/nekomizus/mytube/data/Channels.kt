package io.github.nekomizus.mytube.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

internal enum class UploadSort { LATEST, POPULAR, OLDEST }

internal val Channel.origins get() = sources.ifEmpty { listOf(this) }
internal val Channel.youtube get() = id?.startsWith("nv:") == false
internal val Channel.hasPlaylists get() = youtube || id?.matches(Regex("nv:[0-9]{1,18}")) == true

internal data class CreatorPlaylist(
    val id: String, val title: String, val creator: String?, val cover: String?, val total: Int?, val imported: Boolean,
)

internal suspend fun Api.creatorPlaylists(id: String, source: String?, offset: Int): Page<CreatorPlaylist> {
    val url = instance.api("channels", id, "playlists").page(offset).query("source" to source)
    return http.request(url).data.page {
        CreatorPlaylist(it.getString("id"), it.getString("title"), it.text("creator"),
            instance.media(it.text("cover"), artwork = true), it.count("total")?.toInt(), it.getBoolean("imported"))
    }
}

internal suspend fun allVideos(load: suspend (Int) -> Page<Video>): List<Video> {
    val items = mutableListOf<Video>()
    var offset = 0
    while (true) {
        val page = load(offset)
        items.addAll(page.items)
        val next = page.next ?: return items
        if (next <= offset) throw ApiError(0)
        offset = next
    }
}

internal fun distinctMedia(items: List<Video>): List<Video> {
    val byId = linkedMapOf<String, Video>()
    for (item in items) {
        if (item.id !in byId || item.downloaded) byId[item.id] = item
    }
    return byId.values.toList()
}

internal fun sortedUploads(items: List<Video>): Map<UploadSort, List<Video>> {
    val format = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
        isLenient = false
    }
    val dates = items.associate { video ->
        video.id to (video.timestamp?.takeIf { it > 0 } ?: video.uploadDate?.let {
            runCatching { format.parse(it)!!.time / 1000 }.getOrNull()
        } ?: 0L)
    }
    val latest = items.sortedWith(compareByDescending<Video> { dates[it.id] }.thenBy { it.listPosition ?: 0L })
    return mapOf(
        UploadSort.LATEST to latest,
        UploadSort.OLDEST to latest.asReversed(),
        UploadSort.POPULAR to latest.sortedByDescending { it.views ?: 0L },
    )
}

internal data class ChannelUploads(val videos: List<Video>, val source: String?, val aliases: Aliases)

internal suspend fun Api.channelUploads(profile: Channel, viewer: Viewer, requested: String): ChannelUploads =
    withContext(Dispatchers.Default) {
    val id = requireNotNull(profile.id)
    // Home also contains unrelated library cards. Keep only the original source IDs
    // of this page, including the secondary sources of a merged channel.
    if (viewer.fullSession) {
        try {
            val home = http.request(instance.api("home").query("channel" to requested)).data
            val rows = home.getJSONArray("videos")
            val sources = profile.origins.mapNotNull { it.id }.toSet() + id
            val uploads = buildList {
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    if (row.text("channel_id") in sources) add(instance.card(row))
                }
            }
            return@withContext ChannelUploads(distinctMedia(uploads), home.text("source"), home.aliases())
        } catch (e: ApiError) {
            // An older server or a snapshot larger than the client's response cap.
            if (e.status !in listOf(0, 404, 413)) throw e
        }
    }
    val sources = profile.origins.mapNotNull { it.id }.associateWith { id }
    ChannelUploads(distinctMedia(allVideos { channelVideos(id, it) }), requested, Aliases(channels = sources))
}
