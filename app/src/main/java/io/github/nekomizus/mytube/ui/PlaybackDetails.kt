package io.github.nekomizus.mytube.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.github.nekomizus.mytube.data.*
import io.github.nekomizus.mytube.player.WatchModel

@Composable
internal fun Transcript(model: WatchModel, player: Player) {
    val tracks = model.playback?.captions.orEmpty()
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val track = tracks.getOrNull(selected) ?: tracks.firstOrNull()
    Column(Modifier.padding(horizontal = 12.dp)) {
        if (tracks.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tracks.forEach { item ->
                FilterChip(item == track, { selected = tracks.indexOf(item) },
                    { Text(item.language + if (item.dub) " (dub)" else "") })
            }
        }
        if (track == null) {
            Text("No captions for this video.")
            return@Column
        }
        key(track) {
            var retry by remember { mutableIntStateOf(0) }
            val cues by produceState<List<Cue>?>(null, retry) {
                value = null
                optional { value = transcript(track) }
                if (value == null) value = emptyList()
            }
            val rows = cues
            when {
                rows == null -> Loading()
                rows.isEmpty() -> TextButton({ retry++ }) { Text("Transcript unavailable · Retry") }
                else -> {
                    val state = rememberLazyListState()
                    LaunchedEffect(rows) {
                        val current = rows.indexOfLast { it.range.start <= model.timeline.position }
                        if (current > 0) state.scrollToItem(current)
                    }
                    LazyColumn(Modifier.heightIn(max = 360.dp), state) {
                        items(rows) { cue ->
                            val active by remember(cue) { derivedStateOf { model.timeline.position in cue.range } }
                            val colors = MaterialTheme.colorScheme
                            ListItem(
                                headlineContent = { Text(cue.text) },
                                leadingContent = { Text(durationLabel(cue.range.start / 1000)) },
                                colors = ListItemDefaults.colors(containerColor =
                                    if (active) colors.primaryContainer else colors.surface),
                                modifier = Modifier.clickable { player.seekTo(cue.range.start) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
internal fun Stats(model: WatchModel, player: ExoPlayer, id: String) {
    val api = LocalBrowser.current.api
    val timeline = model.timeline
    val source = model.playback?.sources?.getOrNull(model.quality)
    val audio = model.playback?.audio?.getOrNull(model.dub)
    val stats by produceState<StreamStats?>(null, source, audio) {
        value = null
        optional { value = api.stats(id, source.takeIf { model.quality != 0 }, audio) }
    }
    val frames = player.videoDecoderCounters
    frames?.ensureUpdated()
    val format = player.videoFormat
    val size = player.videoSize
    val resolution = if (size.width > 0) "${size.width} × ${size.height}" else null
    val fps = format?.frameRate?.takeIf { it > 0 }?.let { "$it fps" }
    val dropped = frames?.let { "${it.droppedBufferCount} dropped · ${it.renderedOutputBufferCount} rendered" }
    val metrics = linkedMapOf(
        "Source" to "$id · ${source?.height?.let { "${it}p" } ?: "Original"} · ${audio?.language ?: "Original audio"}",
        "Resolution" to listOfNotNull(resolution, fps).joinToString(" · ").ifEmpty { null },
        "Frames" to dropped,
        "Buffer" to "${player.totalBufferedDuration} ms",
        "Network estimate" to timeline.bandwidth.takeIf { it > 0 }?.let { "${it / 1000} kbps" },
        "Transferred" to timeline.transferred.takeIf { it > 0 }?.let { "${it / 1024} KiB" },
        "Video codec" to (stats?.video ?: format?.sampleMimeType),
        "Audio codec" to (stats?.audio ?: player.audioFormat?.sampleMimeType),
        "Color" to stats?.color,
        "File size" to stats?.size?.let { "$it bytes" },
        "Position" to time(timeline.position) + " · ${player.playbackParameters.speed}×",
    )
    metrics.forEach { (label, value) ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(label, Modifier.weight(.42f), style = MaterialTheme.typography.labelLarge)
            Text(value ?: "Unavailable", Modifier.weight(.58f), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
