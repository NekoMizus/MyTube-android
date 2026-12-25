package io.github.nekomizus.mytube.data

import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

data class Bookmark(val name: String, val position: Long)

fun ActivityStore.bookmarks(id: String) = JSONArray(prefs.getString("marks:$id", "[]")).mapItems {
    Bookmark(it.getString("name"), it.getLong("position"))
}

fun ActivityStore.saveBookmarks(id: String, marks: List<Bookmark>) {
    require(marks.size <= 10)
    val rows = JSONArray()
    marks.forEach { rows.put(JSONObject().put("name", it.name).put("position", it.position)) }
    prefs.edit { putString("marks:$id", rows.toString()) }
}

// At most 200 sections, with a minimum width of one second for longer videos.
internal fun sectionCount(duration: Long) = (duration / 1000).coerceIn(1, 200).toInt()

internal fun crossings(from: Long, to: Long, duration: Long): List<Int> {
    if (duration <= 0 || to <= from || from < 0) return emptyList()
    val count = sectionCount(duration)
    val first = (from * count / duration).toInt()
    val last = minOf(count - 1, (to * count / duration).toInt())
    return (first..last).filter { (2 * it + 1) * duration / (2 * count) in (from + 1)..to }
}

internal fun ActivityStore.watched(id: String, from: Long, to: Long, duration: Long) {
    if (paused) return
    val indices = crossings(from, to, duration)
    if (indices.isEmpty() || id !in history) return
    val counts = JSONArray(prefs.getString("replay:$id", "[]"))
    for (i in indices) counts.put(i, counts.optInt(i) + 1)
    prefs.edit { putString("replay:$id", counts.toString()) }
}

fun ActivityStore.replays(id: String, at: Long, duration: Long): Pair<Int, Boolean> {
    if (duration <= 0) return 0 to false
    val counts = JSONArray(prefs.getString("replay:$id", "[]"))
    val n = sectionCount(duration)
    val count = counts.optInt((at * n / duration).toInt().coerceIn(0, n - 1))
    return count to (count > 1 && (0 until counts.length()).none { counts.optInt(it) > count })
}
