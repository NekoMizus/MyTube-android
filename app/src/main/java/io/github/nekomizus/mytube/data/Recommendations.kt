package io.github.nekomizus.mytube.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.Normalizer
import kotlin.math.*

internal fun Instance.card(row: JSONObject) = Video(
    row.getString("id"), row.text("title") ?: row.getString("id"),
    Channel(row.text("channel_id"), row.text("channel").orEmpty(), row.text("uploader_id"),
        media(row.text("avatar"), true), row.optBoolean("channel_is_verified"),
        followers = row.count("channel_follower_count")),
    row.optBoolean("local"), media(row.text("thumbnail"), true),
    row.optDouble("duration").takeIf { it > 0 }, row.count("view_count"),
    row.text("upload_date"), row.optBoolean("is_short"),
    timestamp = row.count("timestamp"), listPosition = row.count("list_position"),
)

internal data class Signals(
    val history: List<String>, val liked: Set<String>, val subscriptions: Set<String>,
    val partial: Set<String>, val plays: Map<String, Int>,
)

private fun String.normalized() = Normalizer.normalize(trim(), Normalizer.Form.NFKC).lowercase()
private val words = Regex("[\\p{L}\\p{N}]+")

internal class Candidate(val video: Video, val row: JSONObject) {
    private fun terms(key: String) = row.optJSONArray(key)?.let { a ->
        List(a.length()) { a.optString(it).normalized() }.toSet()
    }.orEmpty()
    val topic = row.text("topic")
    val tags = terms("tags") + listOfNotNull(topic?.normalized())
    val keywords = words.findAll(video.title.normalized()).map { it.value }.toSet()
    val commenters = terms("commenters")
    val playlists = terms("playlists")
    val next = row.optJSONArray("next_ids")?.let { row.strings("next_ids").toSet() }.orEmpty()
    val creator = if (row.optBoolean("unknown_channel")) null else video.channel.run { id ?: handle ?: name.ifBlank { null } }
    val time = row.optLong("timestamp")
    val id = video.id
    fun followed(state: Signals) = creator != null && (creator in state.subscriptions || video.channel.handle in state.subscriptions)
}

private fun overlap(a: Set<String>, b: Set<String>): Double {
    if (a.isEmpty() || b.isEmpty()) return 0.0
    val n = if (a.size <= b.size) a.count { it in b } else b.count { it in a }
    return n.toDouble() / (a.size + b.size - n)
}

internal fun rank(
    items: List<Candidate>, weights: JSONObject, state: Signals, current: Candidate? = null,
    now: Long = System.currentTimeMillis() / 1000,
): List<Candidate> {
    fun weight(key: String) = weights.optDouble(key, 0.0)
    if (weight("random") != 0.0) return items.shuffled()
    val seen = state.history.toSet()
    val recent = state.history.take(weights.optInt("history").coerceAtLeast(0)).toSet()
    val refs = if (current != null) listOf(current to 1.0) else items.mapNotNull {
        val influence = (if (it.id in recent) 1.0 else 0.0) + if (it.id in state.liked) weight("likes") else 0.0
        if (influence > 0) it to influence else null
    }
    val total = refs.sumOf { it.second }
    fun strength(value: Double, ceiling: Double) = min(1.0, ln1p(max(0.0, value)) / ln1p(ceiling))
    fun score(c: Candidate): Double {
        val days = if (c.time == 0L) Double.POSITIVE_INFINITY else max(0L, now - c.time) / 86400.0
        val views = c.video.views?.toDouble() ?: 0.0
        val likes = c.row.optDouble("like_count", 0.0)
        var result = weight("recency") * 30 / (30 + days) + weight("views") * strength(views, 1e9) +
            weight("velocity") * strength(views / max(1.0, days), 1e6) +
            weight("subscribers") * strength(c.row.optDouble("channel_follower_count", 0.0), 1e8) +
            weight("comments") * strength(c.row.optDouble("comment_count", 0.0), 1e5) +
            weight("like_count") * strength(likes, 1e7)
        if (views > 0) result += weight("like_ratio") * min(1.0, likes / views)
        if (c.video.views != null) result += weight("low_views") * (1 - strength(views, 1e4))
        if (c.video.downloaded) result += weight("easy")
        if (current == null) {
            if (c.followed(state)) result += weight("subscribed")
            if (c.id !in seen) result += weight("unwatched")
            if (c.id in state.partial) result += weight("partial")
        }
        for ((ref, influence) in refs) {
            if (ref.id == c.id) continue
            val channel = if (ref.creator != null && ref.creator == c.creator) 1.0 else 0.0
            val tags = overlap(c.tags, ref.tags)
            val keywords = overlap(c.keywords, ref.keywords)
            val a = c.video.duration ?: 0.0
            val b = ref.video.duration ?: 0.0
            var similar = channel * weight("channel") + tags * weight("tags") + keywords * weight("keywords") +
                overlap(c.commenters, ref.commenters) * weight("commenters") +
                (1 - maxOf(channel, tags, keywords)) * weight("novelty")
            if (a > 0 && b > 0) similar += weight("duration") * min(a,b) / max(a,b)
            if (c.playlists.any { it in ref.playlists }) similar += weight("playlists")
            if (c.id in ref.next) similar += weight("next")
            result += similar * influence / total
        }
        return result
    }
    val points = items.associateWith(::score)
    val ranked = items.sortedByDescending { points[it] }.toMutableList()
    val group = weights.optInt("shuffle_count", 1).coerceIn(1, max(1, items.size))
    if (current == null && weight("diversity") > 0) {
        // Compare each group with ten groups on either side, committing only the winners.
        for (start in ranked.indices step group) {
            val owners = mutableMapOf<String, Int>()
            val tags = mutableMapOf<String, Int>()
            fun count(map: MutableMap<String, Int>, key: String): Int {
                val n = map[key] ?: 0
                map[key] = n + 1
                return n
            }
            val end = min(start + 10 * group, items.size)
            val scores = mutableMapOf<Candidate, Double>()
            for (index in max(0, start - 10 * group) until end) {
                val c = ranked[index]
                scores[c] = points.getValue(c) - (c.creator?.let { count(owners, it) } ?: 0) * weight("creator_penalty") -
                    c.tags.sumOf { count(tags, it) } * weight("tag_penalty")
            }
            val window = ranked.subList(start, end)
            val winners = window.sortedByDescending { scores[it] }.take(group).toSet()
            (winners + window).forEachIndexed { i, candidate -> window[i] = candidate }
        }
    }
    for (i in (if (current == null) 0 else 1) until ranked.size step group)
        ranked.subList(i, min(i + group, ranked.size)).shuffle()
    return ranked
}

internal data class Block(val title: String, val items: List<Video>)
internal data class Feed(val regular: List<Video>, val blocks: List<Block>)

internal fun sections(ranked: List<Candidate>, blocks: JSONObject, state: Signals): Feed {
    val history = state.history.withIndex().associate { it.value to it.index }
    val known = ranked.filter { it.id in history || it.followed(state) }.mapNotNull { it.creator }.toMutableSet()
    val chosen = mutableSetOf<String>()
    val rows = mutableListOf<Block>()
    for (type in listOf("shorts", "music", "again", "subscriptions", "creators")) {
        val rule = blocks.optJSONObject("block_$type") ?: continue
        val mode = rule.optString("mode")
        val pool = ranked.filter { c ->
            c.id !in chosen && c.video.short == (type == "shorts") &&
                (mode != "unwatched" || c.id !in history) && when (type) {
                "music" -> c.tags.any { it in setOf("music", "music video", "音楽") }
                "again" -> c.id in history
                "subscriptions" -> c.followed(state)
                else -> true
            }
        }
        val sorted = when (mode) {
            "latest" -> pool.sortedByDescending { it.time }
            "popular" -> pool.sortedByDescending { it.video.views }
            "low_views" -> pool.sortedBy { it.video.views ?: Long.MAX_VALUE }
            "small" -> pool.sortedBy { it.video.channel.followers ?: Long.MAX_VALUE }
            "recent" -> pool.sortedBy { history[it.id] }
            "oldest" -> pool.sortedByDescending { history[it.id] }
            "plays", "listens" -> pool.sortedByDescending { state.plays[it.id] ?: 0 }
            "least" -> pool.sortedBy { state.plays[it.id] ?: 0 }
            else -> pool
        }
        val picks = sorted.asSequence().filter { type != "creators" || it.creator != null && known.add(it.creator) }
            .take(8).map { it.video }.toList()
        if (picks.size >= 2) {
            chosen.addAll(picks.map { it.id })
            rows += Block(rule.getString("label"), picks)
        }
    }
    val shorts = blocks.optJSONObject("block_shorts")
    return Feed(ranked.filter { it.id !in chosen && (!it.video.short ||
        shorts != null && (shorts.optString("mode") != "unwatched" || it.id !in history)) }.map { it.video }, rows)
}

internal enum class HomeOrder { RANKED, UPLOAD_DATE, VIEWS }

internal fun homeFeed(
    ranked: List<Candidate>, blocks: JSONObject, state: Signals, hidden: Set<String>,
    topic: String?, order: HomeOrder, unwatched: Boolean,
): Feed {
    val seen = if (unwatched) state.history.toSet() else emptySet()
    val filtered = ranked.filter { (topic == null || it.topic == topic) && it.id !in hidden && it.id !in seen }
    if (order == HomeOrder.RANKED) return sections(filtered, blocks, state)
    // Explicit ordering is global. A personalized shelf would pull its picks out of order.
    val shorts = blocks.optJSONObject("block_shorts")
    val videos = filtered.filter { !it.video.short || shorts != null &&
        (shorts.optString("mode") != "unwatched" || it.id !in state.history) }.map { it.video }
    val sort = if (order == HomeOrder.VIEWS) UploadSort.POPULAR else UploadSort.LATEST
    return Feed(sortedUploads(videos).getValue(sort), emptyList())
}

internal data class Snapshot(
    val items: List<Candidate>, val settings: JSONObject, val current: Candidate?,
    val aliases: Aliases, val uploads: List<UploadInfo>,
)

internal suspend fun Api.snapshot(path: String, id: String? = null): Snapshot {
    val url = when (path) {
        "watch" -> instance.api("watch", requireNotNull(id))
        "subscriptions" -> instance.api("home").query("feed" to path)
        else -> instance.api(path)
    }
    val data = http.request(url).data
    return withContext(Dispatchers.Default) {
        fun candidate(row: JSONObject) = Candidate(instance.card(row), row)
        val rows = data.getJSONArray(if (path == "watch") "related" else "videos")
        Snapshot(rows.mapItems(::candidate).distinctBy { it.id }, data.getJSONObject("settings"),
            data.optJSONObject("video")?.let(::candidate), data.aliases(),
            if (data.optJSONArray("alternates")?.length() ?: 0 > 0) {
                (listOf(data.getJSONObject("video")) + data.getJSONArray("alternates").objects())
                    .map(instance::uploadInfo).distinctBy { it.video.id }
            } else emptyList())
    }
}

internal fun ActivityStore.signals(): Signals {
    val positions = history.filter { position(it) > 0 }.toSet()
    return Signals(history, liked.toSet(), aliases.subscriptions(subscriptions), positions, history.associateWith(::plays))
}
