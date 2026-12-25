package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import io.github.nekomizus.mytube.data.*
import io.github.nekomizus.mytube.player.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun CountdownRow(timeline: Timeline, advance: (Video) -> Unit) {
    val pending = timeline.countdown ?: return
    val foreground = LocalContentColor.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Up next in ${pending.seconds}", style = MaterialTheme.typography.labelMedium)
            Text(pending.video.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
        }
        TextButton(timeline::cancel) { Text("Cancel", color = foreground) }
        Button({ timeline.cancel(); advance(pending.video) }) { Text("Play now") }
    }
}

@Composable
internal fun BoxScope.PlayerOverlays(
    player: Player, model: WatchModel, id: String, sponsors: List<Segment>, advance: (Video) -> Unit,
) {
    val browser = LocalBrowser.current
    val timeline = model.timeline
    if (timeline.countdown != null) {
        Surface(Modifier.fillMaxWidth(), color = Ink.copy(.95f), contentColor = Color.White) {
            Box(Modifier.padding(vertical = 12.dp)) { CountdownRow(timeline, advance) }
        }
        return
    }
    if (browser.viewer.canComment && browser.preferences.scrolling) ScrollingComments(id, timeline)
    val scrub = timeline.scrub
    if (scrub != null) {
        val (count, peak) = browser.activity.replays(id, scrub, timeline.duration)
        Text((if (peak) "Most replayed · " else "") + "$count " + if (count == 1) "play" else "plays",
            Modifier.background(Ink.copy(.9f), MaterialTheme.shapes.medium).padding(12.dp))
        return
    }
    val sponsor by remember(sponsors) {
        derivedStateOf { sponsors.firstOrNull { timeline.position in it } }
    }
    sponsor?.let { range ->
        FilledTonalButton({ player.seekTo(range.end.coerceAtMost(timeline.duration)) },
            Modifier.align(Alignment.CenterEnd).padding(end = 4.dp), contentPadding = PaddingValues(8.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Skip sponsor", style = MaterialTheme.typography.labelMedium)
                Text("SponsorBlock", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    timeline.loop?.let {
        TextButton({ timeline.repeat(null) }, Modifier.align(Alignment.TopStart).padding(start = 54.dp, top = 6.dp),
            contentPadding = PaddingValues(horizontal = 8.dp),
            colors = ButtonDefaults.textButtonColors(containerColor = Ink.copy(.9f), contentColor = Gold)) {
            Text(if (it.clipId == null && it.label == "A–B") "Exit A–B loop" else "Watch full video")
        }
    }
}

@Composable
private fun ScrollingComments(id: String, timeline: Timeline) {
    val browser = LocalBrowser.current
    val api = browser.api
    DisposableEffect(timeline) {
        timeline.scrolling = true
        onDispose { timeline.scrolling = false }
    }
    var denied by remember(id) { mutableStateOf(false) }
    var comments by remember(id) { mutableStateOf(emptyList<TimedText>()) }
    var chat by remember(id) { mutableStateOf(emptyList<TimedText>()) }
    if (denied) return
    suspend fun load(action: suspend () -> Unit) {
        optional {
            try {
                action()
            } catch (e: ApiError) {
                if (e.status == 403) denied = true
            }
        }
    }
    LaunchedEffect(id) {
        load {
            val messages = mutableListOf<TimedText>()
            var offset = 0
            do {
                val page = api.comments(id, offset, 100)
                withContext(Dispatchers.Default) {
                    for (item in page.items) messages += timedText(item.text, item.playbackMs)
                }
                if (offset == 0) comments = messages.toList()
                offset = page.next ?: break
            } while (true)
            comments = messages.toList()
        }
    }
    val window by remember { derivedStateOf { (timeline.position / 100000 * 100 - 10).coerceAtLeast(0) } }
    LaunchedEffect(id, window) {
        load { chat = api.chat(id, window) }
    }
    val notes = browser.activity.notes
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val rows = (maxHeight / 32.dp).toInt().coerceIn(1, 6)
        val width = constraints.maxWidth
        val lines by produceState(emptyList<Line>(), comments, chat, notes, rows) {
            value = withContext(Dispatchers.Default) {
                val own = notes.filter { it.video == id }.flatMap { timedText(it.text) }
                lanes(comments + own + chat, rows)
            }
        }
        val at = timeline.position
        val first = lines.binarySearchBy(at - TRAVEL_MS) { it.comment.time }.let { if (it < 0) -it - 1 else it }
        for (i in first until lines.size) {
            val line = lines[i]
            if (line.comment.time > at) break
            val progress = (at - line.comment.time).toFloat() / TRAVEL_MS
            Text(line.comment.text.take(100), color = Color.White, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.bodyLarge.copy(shadow = Shadow(Color.Black, blurRadius = 5f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.absoluteOffset { IntOffset((width * (1 - 2 * progress)).toInt(), (line.lane * 30).dp.roundToPx()) }
                    .background(Color.Black.copy(.36f)))
        }
    }
}
