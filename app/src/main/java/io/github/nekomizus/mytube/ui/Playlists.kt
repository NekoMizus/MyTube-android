package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
private fun playlistByline(list: Playlist): String {
    val count = pluralStringResource(R.plurals.videos_count, list.total, list.total)
    return listOfNotNull(list.creator, count).joinToString(" · ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistsScreen() {
    val browser = LocalBrowser.current
    val api = browser.api
    val content = pager(browser.playlistVersion, load = api::playlists)
    var creating by rememberSaveable { mutableStateOf(false) }
    var importing by rememberSaveable { mutableStateOf(false) }
    Column {
        Header(stringResource(R.string.playlists)) {
            if (browser.viewer.canDownload && browser.session.server.providers.isNotEmpty()) {
                ActionIcon(Icons.Rounded.CloudDownload, R.string.import_playlist) { importing = true }
            }
            if (browser.viewer.canEditPlaylists) {
                ActionIcon(Icons.Rounded.Add, R.string.create_playlist) { creating = true }
            }
        }
        PullToRefreshBox(content.refreshing, { browser.refreshBrowsing(); content.refresh() }, Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize()) {
                items(content.items.distinctBy { it.id }, key = { it.id }) { list ->
                    ListItem(
                        modifier = Modifier.clickable { browser.playlist(list.id) },
                        headlineContent = {
                            Text(list.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        },
                        supportingContent = { Text(playlistByline(list)) },
                        leadingContent = {
                            Artwork(list.cover, Modifier.width(104.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))) {
                                Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, null, Modifier.size(32.dp))
                            }
                        },
                    )
                }
                item {
                    PageEnd(content) {
                        EmptyState(Icons.AutoMirrored.Rounded.PlaylistPlay, stringResource(R.string.no_playlists),
                            button = R.string.create_playlist,
                            action = if (browser.viewer.canEditPlaylists) ({ creating = true }) else null)
                    }
                }
            }
        }
    }
    if (creating) PlaylistDialog(null) { creating = false }
    if (importing) ImportPlaylist { importing = false }
}

@Composable
fun PlaylistScreen(id: String) {
    val browser = LocalBrowser.current
    val api = browser.api
    val context = LocalContext.current
    val batch = viewModel<BatchModel>()
    val content = pager(Triple(id, browser.playlistVersion, browser.catalogVersion)) { api.playlist(id, it) }
    var removing by rememberSaveable { mutableStateOf<Long?>(null) }
    var ordering by rememberSaveable { mutableStateOf(false) }
    if (ordering) {
        OrderEditor(id) { ordering = false }
        return
    }
    val scope = rememberCoroutineScope()
    val list = content.playlist
    val load: suspend () -> List<Video> = { api.playlistEntries(id).items }
    Column {
        Header(stringResource(R.string.playlists), back = true) {
            if (list != null && !batch.selecting) PlaylistMenu(list)
        }
        if (batch.selecting) Box(Modifier.padding(horizontal = 8.dp)) {
            BatchActions(batch, playlist = true, load = load)
        }
        VideoGrid(
            content, Modifier.weight(1f).fillMaxWidth(), compact = true, listId = id, batch = batch,
            header = {
                content.playlist?.let {
                    Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(it.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        val views = it.views?.let { count -> stringResource(R.string.views, count.toString()) }
                        Text(listOfNotNull(playlistByline(it), views).joinToString(" · "),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!batch.selecting) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val first = content.items.firstOrNull()
                                if (first != null) Button({ browser.watch(first, id, playAll = true) }) {
                                    Icon(Icons.Rounded.PlayArrow, null)
                                    Text(stringResource(R.string.play_all))
                                }
                                if (browser.viewer.canEditPlaylists) OutlinedButton({ ordering = true }) {
                                    Text(stringResource(R.string.playlist_order))
                                }
                            }
                            if (content.items.isNotEmpty()) BatchActions(batch, playlist = true, load = load)
                        }
                        it.description?.let { description -> Description(description) }
                    }
                }
            },
            empty = { EmptyState(Icons.AutoMirrored.Rounded.PlaylistPlay, stringResource(R.string.no_entries)) },
            remove = if (browser.viewer.canEditPlaylists && list?.editable == true && list.source == "local")
                ({ removing = it.entryId }) else null,
        )
    }
    removing?.let { entry ->
        Confirm(R.string.playlist_remove, R.string.remove_entry_prompt, R.string.remove, { removing = null }) {
            removing = null
            scope.launch {
                try {
                    api.removeVideo(id, entry)
                    browser.playlistVersion++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    browser.message(context.message(e))
                }
            }
        }
    }
}

@Composable
fun PlaylistDialog(videoId: String?, copies: List<String>? = null, copied: () -> Unit = {}, dismiss: () -> Unit) {
    val browser = LocalBrowser.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var creating by rememberSaveable { mutableStateOf(videoId == null && copies == null) }
    var title by rememberSaveable { mutableStateOf("") }
    var choices by remember { mutableStateOf<List<Playlist>?>(null) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun submit(operation: suspend () -> Unit) {
        if (working) return
        error = null
        working = true
        scope.launch {
            try {
                operation()
                browser.playlistVersion++
                copied()
                dismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = context.message(e)
            } finally {
                working = false
            }
        }
    }
    LaunchedEffect(videoId) {
        if (!creating) {
            try {
                choices = browser.api.myPlaylists()
                if (choices.isNullOrEmpty()) creating = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = context.message(e)
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!working) dismiss() },
        title = { Text(stringResource(if (creating) R.string.create_playlist else R.string.save_playlist)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (creating) {
                    Text(stringResource(R.string.playlist_public))
                    OutlinedTextField(title, { title = it }, singleLine = true, enabled = !working,
                        label = { Text(stringResource(R.string.playlist_title)) })
                } else if (choices != null) {
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(choices.orEmpty(), key = { it.id }) { list ->
                            TextButton(
                                onClick = {
                                    submit {
                                        if (copies != null) browser.api.copyVideos(list.id, copies)
                                        else browser.api.addVideo(list.id, videoId!!)
                                        browser.message(context.getString(R.string.added_to_playlist, list.title))
                                    }
                                }, modifier = Modifier.fillMaxWidth(), enabled = !working,
                            ) { Text(list.title, Modifier.fillMaxWidth()) }
                        }
                    }
                } else if (error == null) Loading(Modifier.fillMaxWidth())
                if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Notice(it) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working && (!creating || title.trim().length in 1..150),
                onClick = {
                    if (!creating) creating = true
                    else submit {
                        val list = browser.api.createPlaylist(title, videoId, copies)
                        browser.message(context.getString(R.string.playlist_created, list.title))
                    }
                },
            ) { Text(stringResource(if (creating) R.string.create else R.string.create_playlist)) }
        },
        dismissButton = { TextButton(dismiss, enabled = !working) { Text(stringResource(R.string.cancel)) } },
    )
}
