package io.github.nekomizus.mytube.data

import org.json.JSONObject

internal enum class SearchLayout(val wire: String) {
    SIDE_BY_SIDE("side-by-side"), SEQUENTIAL("sequential"), TABBED("tabbed"),
}

internal suspend fun Api.searchLayout(): SearchLayout {
    val value = http.request(instance.api("me", "search")).data.getString("layout")
    return SearchLayout.entries.firstOrNull { it.wire == value } ?: throw ApiError(0)
}

internal suspend fun Api.saveLayout(layout: SearchLayout) {
    http.request(instance.api("me", "search"), "PUT", JSONObject().put("layout", layout.wire))
}

internal val availabilityModes = listOf("undownloaded", "downloaded", "both", "disabled")

// The editor holds complete drafts. A reverted slider or an unchanged block mode
// must not overwrite a preference just saved on another device.
internal fun recommendationPatch(
    original: JSONObject, edits: Map<String, JSONObject>, availability: String?,
): JSONObject {
    val patch = JSONObject()
    val rules = JSONObject()
    for ((key, edit) in edits) {
        val rule = original.getJSONObject("rules").getJSONObject(key)
        if (!rule.getBoolean("enabled")) continue
        val delta = JSONObject()
        val value = edit.optDouble("value", rule.getDouble("value"))
        if (value != rule.getDouble("value")) {
            require(value in rule.getDouble("minimum")..rule.getDouble("maximum"))
            if (value == value.toInt().toDouble()) delta.put("value", value.toInt()) else delta.put("value", value)
        }
        edit.text("mode")?.let { mode ->
            if (mode != rule.text("mode")) {
                require(rule.getJSONObject("modes").has(mode))
                delta.put("mode", mode)
            }
        }
        if (delta.length() > 0) rules.put(key, delta)
    }
    if (rules.length() > 0) patch.put("rules", rules)
    if (availability != null && availability != original.getJSONObject("display").text("availability")) {
        require(availability in availabilityModes)
        patch.put("display", JSONObject().put("availability", availability))
    }
    return patch
}

internal enum class MediaFilter(val short: Boolean?) {
    ALL(null), VIDEOS(false), SHORTS(true);

    fun accepts(video: Video) = short == null || video.short == short
}

// Resolution can drop unavailable items, and a whole server page may be
// outside the filter. Always advance by the server's original cursor.
internal suspend fun matchingPage(
    offset: Int, filter: MediaFilter, load: suspend (Int) -> Page<Video>,
): Page<Video> {
    var cursor = offset
    while (true) {
        val page = load(cursor)
        val matches = page.items.filter(filter::accepts)
        val next = page.next
        if (matches.isNotEmpty() || next == null) return Page(matches, next)
        if (next <= cursor) throw ApiError(0)
        cursor = next
    }
}
