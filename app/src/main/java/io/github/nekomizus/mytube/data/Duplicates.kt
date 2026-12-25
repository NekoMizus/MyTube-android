package io.github.nekomizus.mytube.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

internal enum class ReportKind(val wire: String) { VIDEO("video"), CHANNEL("channel") }

internal data class ReportItem(val kind: ReportKind, val id: String, val title: String, val detail: String) {
    fun matches(term: String) = term.isBlank() || listOf(id, title, detail).any { it.contains(term, ignoreCase = true) }
}

internal fun Instance.reportTerm(kind: ReportKind, input: String): String {
    val term = input.trim()
    if (kind == ReportKind.VIDEO) return videoId(term) ?: term
    return channelLink(term) ?: term
}

internal fun Instance.channelLink(link: String): String? {
    val url = link.toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || '\\' in link) return null
    val parts = url.pathSegments
    val key = when {
        url.newBuilder().query(null).fragment(null).build() == root -> url.queryParameter("channel")
        url.host in setOf("youtube.com", "www.youtube.com", "m.youtube.com") ->
            if (parts.first() == "channel") parts.getOrNull(1) else parts.first().takeIf { it.startsWith("@") }
        url.host == "www.nicovideo.jp" && parts.first() == "user" -> parts.getOrNull(1)?.let { "nv:$it" }
        url.host == "ch.nicovideo.jp" -> "nv:${parts.first()}"
        else -> null
    }
    return key?.takeIf { it.isNotBlank() && it != "." && it != ".." && it.length <= 512 && '/' !in it && '\\' !in it }
}

internal suspend fun Api.savedPages(viewer: Viewer, kind: ReportKind): List<ReportItem> {
    check(viewer.fullSession && viewer.canWatch)
    val videos = kind == ReportKind.VIDEO
    val url = if (videos) instance.api("library", "choices") else instance.api("navigation")
    val data = http.request(url).data
    return withContext(Dispatchers.Default) {
        data.getJSONArray(if (videos) "videos" else "channels").mapItems { row ->
            val id = row.text(if (videos) "id" else "channel_id") ?: return@mapItems null
            val title = row.text(if (videos) "title" else "channel") ?: id
            val detail = listOfNotNull(row.text("channel").takeIf { videos }, row.text("uploader_id"),
                row.text("channel_id").takeIf { videos }, id).distinct().joinToString(" · ")
            ReportItem(kind, id, title, detail)
        }.filterNotNull().distinctBy { it.id }
    }
}

internal suspend fun Api.report(viewer: Viewer, first: ReportItem, second: ReportItem): Boolean {
    check(viewer.fullSession && viewer.canWatch)
    require(first.kind == second.kind && first.id != second.id)
    val body = JSONObject().put("kind", first.kind.wire).put("first_id", first.id).put("second_id", second.id)
    return http.request(instance.api("duplicates"), "POST", body).data.getBoolean("reported")
}
