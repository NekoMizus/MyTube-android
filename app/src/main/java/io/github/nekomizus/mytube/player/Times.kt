package io.github.nekomizus.mytube.player

import io.github.nekomizus.mytube.data.TimedText

private val timeFormat = Regex("""\d{1,9}(?::[0-5]?\d){0,2}(?:\.\d{1,3})?""")

fun parseTime(input: String): Long? {
    val value = input.trim()
    if (!timeFormat.matches(value)) return null
    val seconds = value.substringBefore('.').split(':').fold(0L) { n, s -> n * 60 + s.toLong() }
    val fraction = value.substringAfter('.', "").padEnd(3, '0').toLong()
    return seconds * 1000 + fraction
}

private val timestamp = Regex("""(?<![\d:])(?:\d{1,3}:)?\d{1,3}:[0-5]\d(?![\d:])""")

fun timedText(text: String, playbackMs: Long? = null): List<TimedText> {
    if (text.isBlank()) return emptyList()
    if (playbackMs != null) return listOf(TimedText(playbackMs, text.take(100)))
    val matches = timestamp.findAll(text).toList()
    return matches.mapIndexedNotNull { i, match ->
        val start = parseTime(match.value) ?: return@mapIndexedNotNull null
        val end = matches.getOrNull(i + 1)?.range?.first ?: text.length
        val message = text.substring(match.range.last + 1, end).trim().ifBlank {
            text.substring(0, matches.first().range.first).trim()
        }
        if (message.isBlank()) null else TimedText(start, message.take(100))
    }
}

// Assign fixed lanes by media time, so a seek can reconstruct the same frame.
data class Line(val comment: TimedText, val lane: Int)
const val TRAVEL_MS = 6000L

fun lanes(messages: List<TimedText>, rows: Int): List<Line> = buildList {
    val free = LongArray(rows)
    for (message in messages.sortedBy { it.time }) {
        val lane = free.indexOfFirst { it <= message.time }
        if (lane >= 0) {
            free[lane] = message.time + TRAVEL_MS
            add(Line(message, lane))
        }
    }
}
