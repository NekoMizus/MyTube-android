package io.github.nekomizus.mytube.data

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import java.security.MessageDigest

/** Device-only activity. Each account on each installation gets a distinct namespace. */
class ActivityStore(context: Context, instance: Instance, viewer: Viewer) {
    private val scope = MessageDigest.getInstance("SHA-256")
        .digest("${instance.address}\n${viewer.id}".encodeToByteArray())
    private val prefs = context.getSharedPreferences(
        "activity-" + Base64.encodeToString(scope, Base64.URL_SAFE or Base64.NO_WRAP), Context.MODE_PRIVATE
    )
    var history by mutableStateOf(read("history"))
        private set
    var saved by mutableStateOf(read("saved"))
        private set
    var liked by mutableStateOf(read("liked"))
        private set
    var subscriptions by mutableStateOf(read("subscriptions"))
        private set
    var paused by mutableStateOf(prefs.getBoolean("paused", false))
        private set

    private fun read(name: String): List<String> {
        val list = JSONArray(prefs.getString(name, "[]"))
        return List(list.length()) { list.getString(it) }
    }

    fun played(id: String) {
        if (paused || history.firstOrNull() == id) return
        val updated = listOf(id) + (history - id)
        history = updated.take(500)
        prefs.edit {
            if (updated.size > 500) remove("position:${updated.last()}")
            putString("history", JSONArray(history).toString())
        }
    }

    fun position(id: String) = prefs.getLong("position:$id", 0)

    fun setPosition(id: String, millis: Long) {
        if (paused || id !in history) return
        prefs.edit {
            if (millis <= 0) remove("position:$id") else putLong("position:$id", millis)
        }
    }

    fun setHistoryPaused(value: Boolean) {
        paused = value
        prefs.edit { putBoolean("paused", value) }
    }

    fun clearHistory() {
        prefs.edit {
            remove("history")
            history.forEach { remove("position:$it") }
        }
        history = emptyList()
    }

    private fun toggle(name: String, items: List<String>, id: String): List<String> {
        val updated = if (id in items) items - id else listOf(id) + items
        prefs.edit { putString(name, JSONArray(updated).toString()) }
        return updated
    }

    fun toggleSaved(id: String) { saved = toggle("saved", saved, id) }
    fun toggleLike(id: String) { liked = toggle("liked", liked, id) }
    fun toggleSubscription(id: String) { subscriptions = toggle("subscriptions", subscriptions, id) }
}
