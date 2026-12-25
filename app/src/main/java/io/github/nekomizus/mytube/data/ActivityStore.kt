package io.github.nekomizus.mytube.data

import android.content.Context
import android.util.Base64
import androidx.compose.runtime.*
import androidx.core.content.edit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.roundToLong

internal fun JSONArray.objects() = List(length()) { getJSONObject(it) }
internal fun change(kind: String, id: String? = null) =
    JSONObject().put("kind", kind).put("video_id", id)

data class Note(val video: String, val id: String, val parent: String, val text: String, val timestamp: Long)

/** A complete snapshot, stored oldest first in the API's import format. */
private class ActivityData(rows: List<JSONObject>) {
    private val items = linkedMapOf<Triple<String, String, String>, JSONObject>()
    init { rows.forEach(::apply) }

    fun apply(row: JSONObject) {
        val kind = row.getString("kind")
        val field = when (kind) {
            "pause", "clear" -> "history"
            "search" -> "query"
            "subscription" -> "channel"
            else -> "video_id"
        }
        val target = row.getString(field)
        val key = Triple(kind, target, row.optString("id"))
        if (kind == "clear") {
            items.keys.removeAll { it.first == target }
            return
        }
        items.remove(key)
        if (row.optBoolean("remove")) {
            if (kind == "comment") {
                val deleted = mutableSetOf(key.third)
                do {
                    val more = items.entries.removeAll { (k, v) ->
                        k.first == kind && k.second == target && v.optString("parent") in deleted &&
                            deleted.add(k.third)
                    }
                } while (more)
            }
            return
        }
        if (kind == "progress" && row.getDouble("seconds") == 0.0 ||
            kind == "rating" && row.getInt("value") == 0) return
        items[key] = row
        if (kind == "search") trim(kind, 100)
    }

    fun trim(kind: String, limit: Int): List<String> {
        val keys = items.keys.filter { it.first == kind }.dropLast(limit)
        keys.forEach(items::remove)
        return keys.map { it.second }
    }
    fun rows() = items.values.toList()
    fun paused(kind: String) = items[Triple("pause", kind, "")]?.optBoolean("paused") == true
    fun ids(kind: String, rating: Int? = null) = items.filter { (key, row) ->
        key.first == kind && (rating == null || row.optInt("value") == rating)
    }.keys.map { it.second }.asReversed()
    fun position(id: String) = ((items[Triple("progress", id, "")]?.optDouble("seconds") ?: 0.0) * 1000).roundToLong()
    fun previews() = items.values.filter { it.optString("kind") == "saved" }.mapNotNull { item ->
        val preview = item.optJSONObject("preview") ?: return@mapNotNull null
        val id = item.getString("video_id")
        id to Video(id, preview.getString("title"),
            Channel(preview.text("channel_id"), preview.getString("channel"), preview.text("uploader_id")),
            false, short = preview.optBoolean("is_short"))
    }.toMap()
    fun notes() = items.values.filter { it.optString("kind") == "comment" }.map {
        Note(it.getString("video_id"), it.getString("id"), it.getString("parent"), it.getString("text"), it.getLong("timestamp"))
    }
}

class ActivityStore(context: Context, instance: Instance, private val viewer: Viewer) {
    private val scope = MessageDigest.getInstance("SHA-256")
        .digest("${instance.address}\n${viewer.id}".encodeToByteArray())
    internal val prefs = context.getSharedPreferences(
        "activity-" + Base64.encodeToString(scope, Base64.URL_SAFE or Base64.NO_WRAP), Context.MODE_PRIVATE
    )
    val available = viewer.fullSession && viewer.canWatch
    private val mutex = Mutex()
    private var generation by mutableStateOf(if (available) prefs.getString("generation", null) else null)
    val connected get() = generation != null
    private var revision: String? = null
    private fun read(key: String) = JSONArray(prefs.getString(key, "[]")).objects()
    private val queue = if (connected) read("pending").toMutableList() else mutableListOf()
    private var data = if (connected) ActivityData(read("remote")) else local()
    var pending by mutableIntStateOf(queue.size)
        private set
    var failure by mutableStateOf<Exception?>(null)
        internal set
    var history by mutableStateOf(data.ids("watch"))
        private set
    var searches by mutableStateOf(data.ids("search"))
        private set
    var saved by mutableStateOf(data.ids("saved"))
        private set
    var previews by mutableStateOf(data.previews())
        private set
    var liked by mutableStateOf(data.ids("rating", 1))
        private set
    var disliked by mutableStateOf(data.ids("rating", -1))
        private set
    var subscriptions by mutableStateOf(data.ids("subscription"))
        private set
    var notes by mutableStateOf(if (viewer.canComment) data.notes() else emptyList())
        private set
    var paused by mutableStateOf(data.paused("watch"))
        private set
    var searchPaused by mutableStateOf(data.paused("search"))
        private set

    private fun local(): ActivityData {
        if (prefs.contains("local")) return ActivityData(read("local"))
        // Import 1.0 lists without changing the original until the first local edit.
        val rows = mutableListOf<JSONObject>()
        for (key in listOf("history", "liked", "saved", "subscriptions")) {
            val ids = JSONArray(prefs.getString(key, "[]"))
            for (i in ids.length() - 1 downTo 0) {
                val id = ids.getString(i)
                rows += when (key) {
                    "liked" -> change("rating", id).put("value", 1)
                    "saved" -> change("saved", id)
                    "subscriptions" -> change("subscription").put("channel", id)
                    else -> {
                        val ms = prefs.getLong("position:$id", 0)
                        if (ms > 0) rows += change("progress", id).put("seconds", ms / 1000.0)
                        change("watch", id)
                    }
                }
            }
        }
        if (prefs.getBoolean("paused", false)) rows += pause("watch", true)
        return ActivityData(rows)
    }

    internal var aliases by mutableStateOf(Aliases())
        private set

    internal fun resolveAliases(incoming: Aliases) {
        val updated = Aliases(aliases.videos + incoming.videos, aliases.channels + incoming.channels)
        if (updated == aliases) return
        aliases = updated
        val rows = data.rows()
        val resolved = rows.map(updated::resolve)
        if (rows == resolved) return
        data = ActivityData(resolved)
        save()
    }

    private fun save(progressOnly: Boolean = false) {
        prefs.edit {
            if (!connected && !prefs.contains("local")) {
                for (key in prefs.all.keys) {
                    if (key in listOf("history", "liked", "saved", "subscriptions", "paused") || key.startsWith("position:"))
                        remove(key)
                }
            }
            putString(if (connected) "remote" else "local", JSONArray(data.rows()).toString())
            if (connected) {
                putString("generation", generation)
                putString("pending", JSONArray(queue).toString())
            }
        }
        pending = queue.size
        if (progressOnly) return
        val nextHistory = data.ids("watch")
        val removed = history - nextHistory.toSet()
        if (removed.isNotEmpty()) prefs.edit { removed.forEach { remove("replay:$it") } }
        history = nextHistory
        searches = data.ids("search")
        previews = data.previews()
        liked = data.ids("rating", 1)
        disliked = data.ids("rating", -1)
        saved = data.ids("saved")
        subscriptions = data.ids("subscription")
        paused = data.paused("watch")
        searchPaused = data.paused("search")
        notes = if (viewer.canComment) data.notes() else emptyList()
    }

    private fun enqueue(rows: List<JSONObject>, merge: Boolean = false) {
        // Keep the exact body and receipt key across timeouts and process restarts.
        var batch = JSONArray()
        var bytes = 0
        fun flush() {
            if (batch.length() > 0) queue += JSONObject().put("generation", generation)
                .put("changes", batch).put("merge", merge).put("batch", UUID.randomUUID().toString())
            batch = JSONArray()
            bytes = 0
        }
        for (row in rows) {
            val size = row.toString().encodeToByteArray().size + 1
            if (batch.length() == 500 || bytes + size > 500_000) flush()
            batch.put(row)
            bytes += size
        }
        flush()
    }

    private fun edit(row: JSONObject) {
        data.apply(row)
        if (connected) enqueue(listOf(row))
        else if (row.optString("kind") == "watch") {
            data.trim("watch", 500).forEach { data.apply(change("progress", it).put("seconds", 0)) }
        }
        save(row.optString("kind") == "progress")
    }

    fun played(id: String) {
        if (paused) return
        prefs.edit { putInt("plays:$id", plays(id) + 1) }
        if (history.firstOrNull() != id) edit(change("watch", id))
    }
    fun plays(id: String) = prefs.getInt("plays:$id", 0)
    fun position(id: String) = data.position(id)
    fun setPosition(id: String, millis: Long) {
        if (!connected && (paused || id !in history)) return
        if (position(id) != millis) edit(change("progress", id).put("seconds", millis.coerceAtLeast(0) / 1000.0))
    }
    private fun pause(kind: String, value: Boolean) = change("pause").put("history", kind).put("paused", value)
    fun setHistoryPaused(value: Boolean) = edit(pause("watch", value))
    fun pauseSearch(value: Boolean) = edit(pause("search", value))
    fun clearHistory() {
        if (!connected) history.forEach { data.apply(change("progress", it).put("seconds", 0)) }
        prefs.edit { history.forEach { remove("plays:$it") } }
        edit(change("clear").put("history", "watch"))
    }
    fun clearSearch() = edit(change("clear").put("history", "search"))
    fun searched(query: String) {
        if (!searchPaused && query.isNotBlank() && !query.contains('\u0000')) edit(change("search").put("query", query.trim()))
    }
    fun forget(query: String) = edit(change("search").put("query", query).put("remove", true))
    fun toggleSaved(id: String, video: Video? = null) {
        val item = change("saved", id).put("remove", id in saved)
        if (id !in saved && video != null && !video.downloaded) {
            item.put("preview", JSONObject().put("title", video.title.ifBlank { id }.take(1000))
                .put("channel", video.channel.name.ifBlank { "Unknown channel" }.take(1000))
                .put("channel_id", video.channel.id?.takeIf { it.isNotBlank() }?.take(512))
                .put("is_short", video.short))
        }
        edit(item)
    }
    fun toggleLike(id: String) = edit(change("rating", id).put("value", if (id in liked) 0 else 1))
    fun toggleDislike(id: String) = edit(change("rating", id).put("value", if (id in disliked) 0 else -1))
    fun toggleSubscription(id: String) =
        edit(change("subscription").put("channel", id).put("remove", id in subscriptions))
    fun comment(video: String, text: String, parent: String = "root", id: String = UUID.randomUUID().toString()) {
        if (viewer.canComment && text.isNotBlank() && !text.contains('\u0000') && text.length <= 10000)
            edit(change("comment", video).put("id", id).put("text", text.trim()).put("parent", parent)
                .put("timestamp", System.currentTimeMillis() / 1000))
    }
    fun delete(note: Note) = edit(change("comment", note.video).put("id", note.id).put("remove", true))

    suspend fun connect(api: Api, copy: Boolean) = mutex.withLock {
        check(available && !connected)
        val reply = api.http.request(api.instance.api("me", "sync"), "PUT", JSONObject().put("enabled", true)).data
        check(reply.getLong("user") == viewer.id)
        generation = reply.getString("generation")
        if (copy) enqueue(data.rows().filter { viewer.canComment || it.optString("kind") != "comment" }
            .sortedBy { it.optString("kind") == "pause" }, merge = true)
        data = ActivityData(emptyList())
        save()
        exchange(api)
    }

    private fun reset() {
        generation = null
        revision = null
        failure = null
        queue.clear()
        prefs.edit { remove("generation"); remove("remote"); remove("pending") }
        data = ActivityData(local().rows().map(aliases::resolve))
        save()
    }
    suspend fun disconnect(api: Api, erase: Boolean) = mutex.withLock {
        val current = generation ?: return@withLock
        if (erase) {
            try {
                api.http.request(api.instance.api("me", "sync"), "DELETE", JSONObject().put("generation", current))
            } catch (e: ApiError) {
                if (e.status != 409) throw e
            }
        }
        reset()
    }

    suspend fun refresh(api: Api) = mutex.withLock { if (connected) exchange(api) }

    private suspend fun exchange(api: Api) {
        val url = api.instance.api("me", "sync")
        try {
            repeat(queue.size) {
                api.http.request(url, "PATCH", queue.first())
                queue.removeAt(0)
                // Always read back canonical IDs and the server's merge decisions.
                revision = null
                pending = queue.size
                prefs.edit { putString("pending", JSONArray(queue).toString()) }
            }
            repeat(4) {
                var next: String? = null
                var version: String? = null
                val rows = mutableListOf<JSONObject>()
                do {
                    val page = api.http.request(url.query("after" to next, "since" to revision.takeIf { next == null })).data
                    if (page.length() == 0) { failure = null; return }
                    if (page.getLong("user") != viewer.id || page.isNull("generation") ||
                        page.getString("generation") != generation) return reset()
                    if (version != null && version != page.getString("revision")) return@repeat
                    version = page.getString("revision")
                    rows.addAll(page.getJSONArray("items").objects())
                    next = page.text("next")
                } while (next != null)
                // Edits made while reading must survive until their own write succeeds.
                queue.forEach { rows.addAll(it.getJSONArray("changes").objects()) }
                data = ActivityData(rows.map(aliases::resolve))
                revision = version
                failure = null
                save()
                return
            }
            throw ApiError(503)
        } catch (e: ApiError) {
            if (e.status == 409) reset() else throw e
        }
    }
}
