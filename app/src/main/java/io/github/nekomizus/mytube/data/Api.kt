package io.github.nekomizus.mytube.data

import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.text(key: String) = if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }
internal fun JSONObject.count(key: String) = if (isNull(key)) null else optLong(key)
internal fun JSONObject.strings(key: String) = getJSONArray(key).let { a -> List(a.length()) { a.getString(it) } }
internal fun <T> JSONArray.mapItems(parse: (JSONObject) -> T) = List(length()) { parse(getJSONObject(it)) }
internal fun <T> JSONObject.page(parse: (JSONObject) -> T): Page<T> {
    val items = getJSONArray("items").mapItems(parse)
    val pagination = optJSONObject("pagination")
    val next = if (items.isNotEmpty() && pagination?.optBoolean("more") == true) {
        pagination.getInt("offset") + items.size
    } else null
    return Page(items, next)
}

internal fun HttpUrl.query(vararg params: Pair<String, Any?>) = newBuilder().apply {
    for ((key, value) in params) if (value != null) addQueryParameter(key, value.toString())
}.build()

internal fun HttpUrl.page(offset: Int) = query("offset" to offset, "limit" to 24)

class AuthResult(val token: String?, val restored: Boolean)

class Api(
    val instance: Instance,
    token: String? = null,
    onExpired: () -> Unit = {},
) {
    internal val http = Http(token, onExpired)
    internal val appToken = token?.startsWith("mt_", ignoreCase = true) == true

    private suspend fun get(url: HttpUrl) = http.request(url).data
    private suspend fun post(url: HttpUrl, data: JSONObject) = http.request(url, "POST", data)

    suspend fun info(): Server {
        val data = get(instance.api("info"))
        if (data.optString("server") != "MyTube" || data.optString("api_version") != "v1") throw ApiError(0)
        return Server(instance, data.getString("version"), data.getString("signup"), data.strings("providers"))
    }

    suspend fun authenticate(
        username: String, password: String, mode: String? = null, confirm: String = "", invite: String = "",
    ): AuthResult {
        val body = JSONObject().put("username", username.trim()).put("password", password)
            .put("device", "MyTube for Android")
        if (mode != null) body.put("mode", mode).put("confirm", confirm)
        if (mode == "invite") body.put("invite", invite.trim())
        val data = post(instance.api("auth", if (mode == null) "login" else "signup"), body).data
        if (mode != null && data.optBoolean("pending")) return AuthResult(null, false)
        val token = data.getString("token")
        if (token.isBlank() || token.any { it.code !in 33..126 }) throw ApiError(0)
        return AuthResult(token, data.optBoolean("restored"))
    }

    suspend fun me(): Viewer {
        val data = get(instance.api("me"))
        val scopes = data.strings("scopes").toSet()
        return Viewer(data.getLong("id"), data.getString("username"), if (appToken) scopes - "session" else scopes,
            if (data.has("permissions")) data.strings("permissions").toSet() else null, data.optBoolean("admin"))
    }

    suspend fun logout() {
        post(instance.api("auth", "logout"), JSONObject())
    }

    suspend fun videos(offset: Int, filter: Filter = Filter.ALL, short: Boolean? = null): Page<Video> {
        val url = instance.api("videos").page(offset)
        return get(when (filter) {
            Filter.ALL -> url
            Filter.DOWNLOADED -> url.query("downloaded" to true, "short" to short)
            Filter.SHORTS -> url.query("short" to true)
            Filter.YOUTUBE, Filter.NICO -> url.query("provider" to filter.name.lowercase())
        }).page(::video)
    }

    suspend fun search(term: String, provider: String?, offset: Int): Page<Video> {
        if (provider == null) return get(instance.api("search").query("q" to term).page(offset)).page(::video)
        return post(instance.api("search", provider), JSONObject().put("q", term)).data.page(::video)
    }

    suspend fun video(id: String) = video(get(instance.api("videos", id)))

    suspend fun related(id: String, offset: Int) =
        get(instance.api("videos", id, "related").query("offset" to offset, "limit" to 50)).page(::video)

    suspend fun resolve(ids: List<String>, offset: Int, previews: Map<String, Video> = emptyMap()): Page<Video> {
        val slice = ids.drop(offset).take(24)
        if (slice.isEmpty()) return Page(emptyList())
        val data = post(instance.api("library", "resolve"), JSONObject().put("ids", JSONArray(slice))).data
        val items = data.getJSONArray("items").mapItems {
            it.optJSONObject("video")?.let(::video) ?: previews[it.optString("requested_id")]
        }
        return Page(items.filterNotNull(), (offset + slice.size).takeIf { it < ids.size })
    }

    suspend fun playback(id: String): Playback {
        val data = get(instance.api("videos", id, "playback"))
        val sources = data.getJSONArray("sources").mapItems { source ->
            instance.media(source.text("url"))?.let { Source(it, source.count("height")?.toInt()) }
        }.filterNotNull()
        fun tracks(key: String) = data.optJSONArray(key)?.mapItems { track ->
            instance.media(track.text("url"))?.let { Track(it, track.getString("lang"), track.optBoolean("dub")) }
        }.orEmpty().filterNotNull()
        return Playback(sources, tracks("tracks"), tracks("audio"))
    }

    suspend fun comments(id: String, offset: Int, limit: Int = 24) =
        get(instance.api("videos", id, "comments").query("offset" to offset, "limit" to limit)).page {
            Comment(it.optString("author"), instance.media(it.text("avatar"), artwork = true),
                it.optString("text"), it.optLong("like_count"), it.text("parent")?.let { p -> p != "root" } == true,
                it.millis("playback_time"))
        }

    suspend fun channels(offset: Int) = get(instance.api("channels").page(offset)).page(::channel)
    suspend fun channel(id: String) = channel(get(instance.api("channels", id)))
    suspend fun channelVideos(id: String, offset: Int) =
        get(instance.api("channels", id, "videos").query("offset" to offset, "limit" to 100)).page(::video)

    suspend fun playlists(offset: Int) = get(instance.api("playlists").page(offset)).page(::playlist)
    suspend fun playlist(id: String, offset: Int, order: String = "mine", limit: Int = 24): Page<Video> {
        val data = get(instance.api("playlists", id).query("offset" to offset, "limit" to limit, "order" to order))
        val page = data.page(::video)
        val list = playlist(data)
        if (list.id != id || page.items.map { it.entry }.distinct().size != page.items.size) throw ApiError(0)
        return page.copy(playlist = list)
    }

    suspend fun myPlaylists() = get(instance.api("me", "playlists")).getJSONArray("playlists").mapItems(::playlist)
    suspend fun createPlaylist(title: String, videoId: String? = null, ids: List<String>? = null): Playlist {
        require(ids == null || videoId == null)
        val body = JSONObject().put("title", title.trim()).put("video_id", videoId)
        if (ids != null) body.put("video_ids", JSONArray(ids))
        return playlist(post(instance.api("playlists"), body).data)
    }

    suspend fun addVideo(playlistId: String, videoId: String) {
        post(instance.api("playlists", playlistId, "items"), JSONObject().put("video_id", videoId))
    }

    suspend fun removeVideo(playlistId: String, entryId: Long) {
        http.request(instance.api("playlists", playlistId, "items", entryId.toString()), "DELETE")
    }

    suspend fun download(id: String) = submit(DownloadRequest("video", id))

    suspend fun jobs(offset: Int) = get(instance.api("jobs").page(offset)).page { job(it) }
    suspend fun job(id: Long): Job {
        val res = http.request(instance.api("jobs", id.toString()))
        return job(res.data, res.retrySeconds)
    }

    private fun job(data: JSONObject, retrySeconds: Long = 2) = Job(
        data.getLong("id"), data.getString("kind"),
        data.text("video_id") ?: data.text("channel") ?: data.text("playlist_id") ?: data.optString("dataset"),
        data.getString("state"), data.optJSONObject("error")?.text("message"), data.optBoolean("downloaded"), retrySeconds,
        data.resultId(), data.text("action"), data.text("language"), data.optJSONObject("progress")?.let { progress ->
            val count = progress.count("completed")
            val total = progress.count("total")
            listOfNotNull(progress.text("stage"), count?.let { if (total == null) "$it" else "$it / $total" })
                .joinToString(" · ").ifBlank { null }
        }, data.optJSONObject("result")?.count("processed"),
    )

    internal fun playlist(data: JSONObject) = Playlist(
        data.getString("id"), data.getString("title"), data.text("creator"),
        instance.media(data.text("cover"), artwork = true), data.optInt("total"), data.optBoolean("editable"),
        data.text("description"), data.optString("source"), data.text("creator_id"), data.text("view_count")?.toLongOrNull(),
        data.optLong("revision", -1), data.optBoolean("can_set_default"),
        data.optString("mine", "inherit"), data.optString("shared", "source"),
    )

    private fun channel(data: JSONObject): Channel = Channel(
        data.text("id"), data.text("name") ?: data.text("handle").orEmpty(), data.text("handle"),
        instance.media(data.text("avatar"), artwork = true),
        data.optBoolean("verified") || data.optBoolean("channel_is_verified"),
        instance.media(data.text("banner"), artwork = true), data.text("description"), data.count("channel_follower_count"),
        data.text("layout"), data.optJSONArray("sources")?.mapItems(::channel).orEmpty(),
    )

    private fun video(data: JSONObject) = Video(
        data.getString("id"), data.getString("title"), channel(data.getJSONObject("channel")),
        data.getBoolean("downloaded"), instance.media(data.text("thumbnail"), artwork = true),
        data.optDouble("duration").takeIf { it.isFinite() && it > 0 }, data.count("view_count"),
        data.text("upload_date"), data.optBoolean("is_short"), data.count("entry_id"), data.text("description"),
        data.optJSONArray("chapters")?.mapItems {
            Chapter(it.getString("title"), (it.getDouble("start_time") * 1000).toLong())
        }.orEmpty(), data.count("timestamp"),
    )
}
