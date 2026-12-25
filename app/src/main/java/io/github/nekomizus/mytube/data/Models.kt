package io.github.nekomizus.mytube.data

data class Server(val instance: Instance, val version: String, val signup: String, val providers: List<String>)
data class Viewer(val id: Long, val username: String, val scopes: Set<String>, val permissions: Set<String>? = null,
                  val admin: Boolean = false) {
    val fullSession get() = "session" in scopes
    val canWatch get() = "library:read" in scopes && permissions?.contains("watch") != false
    val canSearch get() = "search:remote" in scopes && permissions?.contains("download") != false
    val canDownload get() = "downloads:write" in scopes && permissions?.contains("download") != false
    val canComment get() = "comments:read" in scopes && permissions?.contains("comments") != false
    val canEditPlaylists get() = canWatch && "playlists:write" in scopes
    val administrator get() = fullSession && admin
    val canChangePassword get() = fullSession && !admin && id != 1L
    val canSetStorage get() = administrator && canWatch
}

data class Page<T>(val items: List<T>, val next: Int? = null, val playlist: Playlist? = null)

data class Channel(
    val id: String?,
    val name: String,
    val handle: String? = null,
    val avatar: String? = null,
    val verified: Boolean = false,
    val banner: String? = null,
    val description: String? = null,
    val followers: Long? = null,
    val layout: String? = null,
    val sources: List<Channel> = emptyList(),
)

data class Video(
    val id: String,
    val title: String,
    val channel: Channel,
    val downloaded: Boolean,
    val thumbnail: String? = null,
    val duration: Double? = null,
    val views: Long? = null,
    val uploadDate: String? = null,
    val short: Boolean = false,
    val entryId: Long? = null,
    val description: String? = null,
    val chapters: List<Chapter> = emptyList(),
    val timestamp: Long? = null,
    val listPosition: Long? = null,
)

data class Playlist(
    val id: String,
    val title: String,
    val creator: String? = null,
    val cover: String? = null,
    val total: Int = 0,
    val editable: Boolean = false,
    val description: String? = null,
    val source: String = "",
    val creatorId: String? = null,
    val views: Long? = null,
    val revision: Long = -1,
    val canSetDefault: Boolean = false,
    val mine: String = "inherit",
    val shared: String = "source",
)

data class Chapter(val title: String, val startMs: Long)
data class Source(val url: String, val height: Int?)
data class Track(val url: String, val language: String, val dub: Boolean = false)
data class Playback(val sources: List<Source>, val captions: List<Track>, val audio: List<Track>)
data class Comment(val author: String, val avatar: String?, val text: String, val likes: Long, val reply: Boolean,
                   val playbackMs: Long? = null)

data class Job(
    val id: Long,
    val kind: String,
    val target: String,
    val state: String,
    val error: String?,
    val ready: Boolean,
    val retrySeconds: Long,
    val resultId: String? = null,
    val action: String? = null,
    val language: String? = null,
    val progress: String? = null,
    val processed: Long? = null,
)
data class Download(val jobId: Long?, val retrySeconds: Long, val resultId: String? = null)

enum class Filter { ALL, DOWNLOADED, SHORTS, YOUTUBE, NICO }
