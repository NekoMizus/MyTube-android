package io.github.nekomizus.mytube.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.github.nekomizus.mytube.data.*
import io.github.nekomizus.mytube.player.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class Panel(val label: String) {
    TOOLS("Playback"), LOOP("A–B loop"), TIMER("Sleep timer"), MARKS("Bookmarks"),
    CLIP("Create clip"), SHARE("Share video"), STATS("Stats for nerds"),
}

@Composable
internal fun ModePicker(list: Boolean) {
    val prefs = LocalBrowser.current.preferences
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(if (list) "In playlists" else "Outside playlists", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            EndMode.entries.filter { list || it != EndMode.REPEAT_LIST }.forEach { mode ->
                FilterChip(prefs.endMode(list) == mode, { prefs.setMode(list, mode) }, { Text(mode.label) })
            }
        }
    }
}

internal fun Context.share(url: String) {
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
    startActivity(Intent.createChooser(intent, null))
}

@Composable
internal fun PlayerPanel(panel: Panel, model: WatchModel, player: ExoPlayer, id: String, show: (Panel?) -> Unit) {
    val browser = LocalBrowser.current
    val prefs = browser.preferences
    val context = LocalContext.current
    val timeline = model.timeline
    val close = { show(null) }
    Dialog(close) {
        Surface(shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(panel.label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(close) { Icon(Icons.Outlined.Close, "Close") }
                }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (panel == Panel.TOOLS) {
                        ModePicker(model.listId != null)
                        HorizontalDivider()
                        val tools = listOf(Panel.LOOP to Icons.Outlined.Repeat,
                            Panel.TIMER to Icons.Outlined.Timer, Panel.MARKS to Icons.Outlined.BookmarkBorder,
                            Panel.CLIP to Icons.Outlined.ContentCut, Panel.SHARE to Icons.Outlined.Share,
                            Panel.STATS to Icons.Outlined.Insights)
                        for ((tool, icon) in tools) {
                            if (tool == Panel.CLIP && !browser.viewer.fullSession) continue
                            ListItem(headlineContent = { Text(tool.label) }, leadingContent = { Icon(icon, null) },
                                trailingContent = {
                                    if (tool == Panel.TIMER) Remaining()
                                    if (tool == Panel.LOOP && timeline.loop != null) Text("On")
                                }, modifier = Modifier.clickable { show(tool) })
                        }
                        HorizontalDivider()
                        if (browser.viewer.canComment) Toggle("Scrolling comments", prefs.scrolling) { prefs.scrolling = it }
                        if (!id.startsWith("nv:")) Toggle("SponsorBlock", prefs.sponsors) { prefs.sponsors = it }
                    } else Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (panel) {
                            Panel.LOOP, Panel.CLIP -> RangeEditor(model, player, id, panel == Panel.CLIP, close)
                            Panel.MARKS -> Bookmarks(player, id, close)
                            Panel.TIMER -> TimerControls(close)
                            Panel.SHARE -> {
                                val position = rememberSaveable { player.currentPosition.coerceAtLeast(0) }
                                var timed by rememberSaveable { mutableStateOf(false) }
                                Toggle("Start at " + durationLabel(position / 1000), timed) { timed = it }
                                timeline.loop?.clipId?.let { token ->
                                    OutlinedButton({
                                        context.share(browser.api.instance.shareLink(id, token))
                                        close()
                                    }) { Text("Share clip") }
                                }
                                Button({
                                    context.share(browser.api.instance.shareLink(id, startMs = position.takeIf { timed }))
                                    close()
                                }) { Text("Share") }
                            }
                            Panel.STATS -> Stats(model, player, id)
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Remaining() {
    val sleep = LocalBrowser.current.session.sleep
    val seconds by remember(sleep) { derivedStateOf { (sleep.remaining + 999) / 1000 } }
    if (seconds > 0) Text(durationLabel(seconds) + " left")
}

@Composable
private fun TimerControls(close: () -> Unit) {
    val sleep = LocalBrowser.current.session.sleep
    Remaining()
    Text("Counts only time spent playing, across videos.")
    var input by rememberSaveable { mutableStateOf("") }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(15, 30, 45, 60).forEach {
            FilterChip(input == it.toString(), { input = it.toString() }, { Text("$it min") })
        }
    }
    val minutes = input.toIntOrNull() ?: 0
    OutlinedTextField(input, { input = it }, label = { Text("Minutes (1–1,440)") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        isError = input.isNotEmpty() && minutes !in 1..1440)
    Row {
        Button({ sleep.set(minutes); close() }, enabled = minutes in 1..1440) { Text("Set timer") }
        if (sleep.remaining > 0) TextButton({ sleep.set(0); close() }) { Text("Turn off") }
    }
}

internal fun time(ms: Long) = durationLabel(ms / 1000) + "." + (ms % 1000).toString().padStart(3, '0')

@Composable
private fun Bookmarks(player: Player, id: String, close: () -> Unit) {
    val store = LocalBrowser.current.activity
    var items by remember { mutableStateOf(store.bookmarks(id)) }
    var name by rememberSaveable { mutableStateOf("") }
    fun update(marks: List<Bookmark>) {
        store.saveBookmarks(id, marks)
        items = marks
    }
    if (items.size < 10) {
        OutlinedTextField(name, { name = it.take(100) }, singleLine = true, label = { Text("Name (optional)") })
        Button({
            val number = (1..10).first { n -> items.none { it.name == "#$n" } }
            update(items + Bookmark(name.trim().ifBlank { "#$number" }, player.currentPosition.coerceIn(0, player.duration.coerceAtLeast(0))))
            name = ""
        }) { Text("Bookmark now · ${items.size}/10") }
    } else Text("10/10 saved. Remove one to add another.")
    items.forEachIndexed { index, mark ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable { player.seekTo(mark.position); close() }.padding(6.dp)) {
                Text(mark.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(time(mark.position), style = MaterialTheme.typography.labelMedium)
            }
            IconButton({ update(items.filterIndexed { i, _ -> i != index }) }) {
                Icon(Icons.Outlined.Delete, "Remove ${mark.name}")
            }
        }
    }
}

@Composable
private fun RangeEditor(model: WatchModel, player: Player, id: String, clip: Boolean, close: () -> Unit) {
    val timeline = model.timeline
    val active = timeline.loop
    val browser = LocalBrowser.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var start by rememberSaveable {
        mutableStateOf(time(active?.range?.start ?: player.currentPosition.takeIf { it < timeline.duration } ?: 0))
    }
    var end by rememberSaveable { mutableStateOf(active?.range?.end?.let(::time).orEmpty()) }
    var name by rememberSaveable { mutableStateOf(model.clipDraft) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    if (active != null) {
        Text(active.label + " · " + time(active.range.start) + " – " + time(active.range.end))
        TextButton({ timeline.repeat(null); close() }) { Text("Watch full video") }
    }
    if (clip) OutlinedTextField(name, { name = it.take(100); model.clipDraft = name }, singleLine = true, label = { Text("Clip name") })
    Text("Use seconds or h:mm:ss.sss. End after the start, within " + time(timeline.duration) + ".",
        style = MaterialTheme.typography.bodySmall)
    for (first in listOf(true, false)) {
        val letter = if (first) "A" else "B"
        fun change(value: String) { if (first) start = value else end = value }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(if (first) start else end, ::change, Modifier.weight(1f), singleLine = true,
                label = { Text(if (first) "Start" else "End") })
            TextButton({ change(time(player.currentPosition.coerceAtMost(timeline.duration))) }) { Text("Set $letter now") }
        }
    }
    val range = Segment(parseTime(start) ?: -1, parseTime(end) ?: -1)
    val valid = range.valid(timeline.duration, if (clip) 100 else 1)
    if (!valid && end.isNotEmpty()) Text(if (clip) "Choose a valid interval of at least 100 ms." else "Check the start and end.",
        color = MaterialTheme.colorScheme.error)
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (clip) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton({ timeline.repeat(Loop(range, name.trim().ifEmpty { "Preview" }), player); close() }, enabled = valid && !busy) { Text("Preview") }
            Button({
                busy = true
                scope.launch {
                    try {
                        val saved = browser.api.saveClip(id, name, range)
                        browser.clipVersion++
                        model.clipDraft = ""
                        timeline.repeat(Loop(saved.range, saved.name, saved.id), player)
                        close()
                        browser.message("Saved to Your clips")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = context.message(e)
                    } finally { busy = false }
                }
            }, enabled = valid && name.isNotBlank() && !busy) { Text(if (busy) "Saving…" else "Save clip") }
        }
        TextButton({ close(); browser.open("clips") }) { Text("Your clips") }
    } else Button({ timeline.repeat(Loop(range, "A–B"), player); close() }, enabled = valid) { Text("Loop section") }
}
