package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.Video
import io.github.nekomizus.mytube.data.entry

internal class QueueCursor(items: List<Video>, entry: Long, more: Boolean, loop: Boolean) {
    val index = items.indexOfFirst { it.entryId == entry }
    val pending = more && (index < 0 || index == items.lastIndex)
    val previous = items.getOrNull(index - 1)
    val next = when {
        index < 0 -> null
        index < items.lastIndex -> items[index + 1]
        !more && loop -> items.first()
        else -> null
    }
}

@Composable
internal fun QueueControls(
    queue: Pager<Video>, cursor: QueueCursor, unavailable: Boolean, select: (Video) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val list = queue.playlist
    val failure = queue.failure
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable { expanded = true }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.playlist_queue))
                    Column {
                        Text(list?.title ?: stringResource(R.string.playlist_queue), maxLines = 1,
                            overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                        if (list != null && cursor.index >= 0) Text(
                            stringResource(R.string.queue_position, cursor.index + 1, list.total),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                IconButton({ cursor.previous?.let(select) }, enabled = cursor.previous != null) {
                    Icon(Icons.Rounded.SkipPrevious, stringResource(R.string.previous_entry))
                }
                if (unavailable && cursor.next != null) {
                    TextButton({ select(cursor.next) }) { Text(stringResource(R.string.skip_entry)) }
                } else IconButton({ cursor.next?.let(select) }, enabled = cursor.next != null) {
                    Icon(Icons.Rounded.SkipNext, stringResource(R.string.playlist_next))
                }
            }
            when {
                failure != null -> {
                    Text(LocalContext.current.message(failure))
                    TextButton(queue::loadMore) { Text(stringResource(R.string.retry)) }
                }
                cursor.pending -> LinearProgressIndicator(Modifier.fillMaxWidth())
                cursor.index < 0 -> Text(stringResource(R.string.entry_removed))
                cursor.next == null -> Text(stringResource(R.string.end_playlist), style = MaterialTheme.typography.bodySmall)
                else -> Text(stringResource(R.string.playlist_next) + " · " + cursor.next.title,
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (expanded) AlertDialog(
        onDismissRequest = { expanded = false },
        title = { Text(list?.title ?: stringResource(R.string.playlist_queue), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            val state = rememberLazyListState((cursor.index - 1).coerceAtLeast(0))
            LazyColumn(Modifier.heightIn(max = 420.dp), state) {
                itemsIndexed(queue.items, key = { _, video -> video.entry }) { index, video ->
                    val current = index == cursor.index
                    ListItem(
                        headlineContent = { Text(video.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        leadingContent = {
                            if (current) Icon(Icons.Rounded.PlayArrow, stringResource(R.string.current_entry))
                            else Text((index + 1).toString())
                        },
                        colors = ListItemDefaults.colors(containerColor = if (current) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerHigh),
                        modifier = Modifier.semantics { selected = current }.clickable { expanded = false; select(video) },
                    )
                }
                item { PageEnd(queue, feed = false) }
            }
        },
        confirmButton = { TextButton({ expanded = false }) { Text(stringResource(R.string.close_queue)) } },
    )
}
