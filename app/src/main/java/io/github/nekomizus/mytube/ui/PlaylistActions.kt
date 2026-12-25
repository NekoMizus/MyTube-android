package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ImportPlaylist(dismiss: () -> Unit) {
    val browser = LocalBrowser.current
    var input by rememberSaveable { mutableStateOf("") }
    val request = browser.api.instance.playlistKey(input)?.let { DownloadRequest("playlist", it, "discover") }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.import_playlist)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.playlist_import_info))
                OutlinedTextField(input, { input = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.playlist_address)) },
                    isError = input.isNotBlank() && request == null)
                if (request != null) {
                    Text(stringResource(if (request.provider == "nico") R.string.nico else R.string.youtube) +
                        " · " + request.target.drop(2))
                    if (!browser.canSubmit(request)) Notice(stringResource(R.string.provider_missing))
                } else if (input.isNotBlank()) Notice(stringResource(R.string.invalid_playlist))
            }
        },
        confirmButton = {
            TextButton({ request?.let { dismiss(); browser.downloads.start(it) } },
                enabled = request != null && browser.canSubmit(request)) { Text(stringResource(R.string.import_playlist)) }
        },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun PlaylistMenu(list: Playlist) {
    val browser = LocalBrowser.current
    val context = LocalContext.current
    val local = browser.viewer.canEditPlaylists && list.source == "local" && list.editable
    val refreshes = listOf("metadata", "videos").map { DownloadRequest("playlist", list.id, it) }
        .filter { list.source != "local" && browser.canSubmit(it) }
    if (!local && refreshes.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Box {
        ActionIcon(Icons.Rounded.MoreVert, R.string.playlist_actions) { expanded = true }
        DropdownMenu(expanded, { expanded = false }) {
            if (local) {
                DropdownMenuItem(text = { Text(stringResource(R.string.edit_playlist)) },
                    onClick = { expanded = false; editing = true })
                DropdownMenuItem(text = { Text(stringResource(R.string.delete_playlist), color = MaterialTheme.colorScheme.error) },
                    onClick = { expanded = false; deleting = true })
            }
            refreshes.forEach { request ->
                DropdownMenuItem(text = { Text(stringResource(request.label())) },
                    onClick = { expanded = false; browser.downloads.start(request) })
            }
        }
    }
    if (editing && local) EditPlaylist(list) { editing = false }
    if (deleting && local) Confirm(R.string.delete_playlist, R.string.delete_playlist_prompt, R.string.delete_playlist,
        { deleting = false }) {
        deleting = false
        scope.launch {
            try {
                browser.api.deletePlaylist(list.id)
                browser.playlistVersion++
                browser.back()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                browser.message(context.message(e))
            }
        }
    }
}

@Composable
private fun EditPlaylist(list: Playlist, dismiss: () -> Unit) {
    val browser = LocalBrowser.current
    val scope = rememberCoroutineScope()
    var title by rememberSaveable { mutableStateOf(list.title) }
    var creator by rememberSaveable { mutableStateOf(list.creator.orEmpty()) }
    var description by rememberSaveable { mutableStateOf(list.description.orEmpty()) }
    var creatorId by rememberSaveable { mutableStateOf(list.creatorId.orEmpty()) }
    var views by rememberSaveable { mutableStateOf(list.views?.toString().orEmpty()) }
    var optional by rememberSaveable { mutableStateOf(creatorId.isNotBlank() || views.isNotBlank()) }
    val details = PlaylistDetails(title, creator, description, creatorId, views)
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text(stringResource(R.string.edit_playlist)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, singleLine = true, enabled = !busy,
                    isError = title.trim().length !in 1..150, label = { Text(stringResource(R.string.playlist_title)) })
                OutlinedTextField(creator, { creator = it }, singleLine = true, enabled = !busy,
                    isError = creator.trim().length > 100, label = { Text(stringResource(R.string.playlist_creator)) })
                OutlinedTextField(description, { description = it }, minLines = 2, maxLines = 5, enabled = !busy,
                    isError = description.trim().length > 5000, label = { Text(stringResource(R.string.playlist_description)) })
                TextButton({ optional = !optional }) { Text(stringResource(R.string.optional_details)) }
                if (optional) {
                    OutlinedTextField(creatorId, { creatorId = it }, singleLine = true, enabled = !busy,
                        label = { Text(stringResource(R.string.playlist_creator_id)) },
                        supportingText = { Text(stringResource(R.string.creator_id_hint)) })
                    OutlinedTextField(views, { views = it }, singleLine = true, enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = views.isNotBlank() && (views.trim().toLongOrNull() ?: -1) < 0,
                        label = { Text(stringResource(R.string.playlist_views)) })
                }
                failure?.let { Notice(LocalContext.current.message(it)) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton({
                busy = true
                failure = null
                scope.launch {
                    try {
                        browser.api.editPlaylist(list.id, details)
                        browser.playlistVersion++
                        dismiss()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failure = e
                    } finally {
                        busy = false
                    }
                }
            }, enabled = !busy && details.valid) { Text(stringResource(R.string.save_details)) }
        },
        dismissButton = { TextButton(dismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
    )
}

private enum class Selection { ALL, COPY, STORAGE }

@Composable
internal fun PlaylistSelection(model: BatchModel, load: suspend () -> List<Video>) {
    val browser = LocalBrowser.current
    val viewer = browser.viewer
    var expanded by remember { mutableStateOf(false) }
    var action by rememberSaveable { mutableStateOf<Selection?>(null) }
    Box {
        ActionIcon(Icons.Rounded.MoreVert, R.string.selection_actions) { expanded = true }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.select_all_entries)) },
                onClick = { expanded = false; action = Selection.ALL })
            if (viewer.canEditPlaylists) DropdownMenuItem(text = { Text(stringResource(R.string.copy_entries)) },
                enabled = model.selected.isNotEmpty(), onClick = { expanded = false; action = Selection.COPY })
            if (viewer.canSetStorage) DropdownMenuItem(text = { Text(stringResource(R.string.set_storage)) },
                enabled = model.selected.isNotEmpty(), onClick = { expanded = false; action = Selection.STORAGE })
        }
    }
    val operation = action ?: return
    var ids by remember(operation) { mutableStateOf<List<String>?>(null) }
    var failure by remember(operation) { mutableStateOf<Throwable?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    fun dismiss() { action = null }
    LaunchedEffect(operation, retry) {
        failure = null
        try {
            val items = load()
            if (operation == Selection.ALL) {
                model.selected = items.map { it.pickKey }.toSet()
                dismiss()
            } else {
                val picked = items.filter { it.pickKey in model.selected }.map { it.id }
                if (picked.size != model.selected.size) throw ApiError(409)
                ids = if (operation == Selection.STORAGE) picked.distinct() else picked
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e
        }
    }
    val selected = ids
    when {
        selected == null || selected.size !in 1..10000 -> AlertDialog(
            onDismissRequest = ::dismiss,
            text = {
                when {
                    selected != null -> Notice(stringResource(R.string.selection_limit))
                    failure != null -> Notice(LocalContext.current.message(failure!!))
                    else -> Loading(Modifier.fillMaxWidth())
                }
            },
            confirmButton = { if (failure != null) TextButton({ retry++ }) { Text(stringResource(R.string.retry)) } },
            dismissButton = { TextButton(::dismiss) { Text(stringResource(R.string.cancel)) } },
        )
        operation == Selection.COPY -> PlaylistDialog(null, selected, model::exit, ::dismiss)
        operation == Selection.STORAGE -> StorageDialog(selected, model::exit, ::dismiss)
    }
}

@Composable
private fun StorageDialog(ids: List<String>, complete: () -> Unit, dismiss: () -> Unit) {
    val browser = LocalBrowser.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var options by remember { mutableStateOf<StorageOptions?>(null) }
    var location by rememberSaveable { mutableStateOf<Long?>(null) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    var working by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(retry) {
        error = null
        try {
            options = browser.api.storageOptions(browser.viewer, ids)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e
        }
    }
    AlertDialog(
        onDismissRequest = { if (!working) dismiss() },
        title = { Text(stringResource(R.string.set_storage)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (options == null && error == null || working) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Notice(context.message(it)) }
                options?.let { choices ->
                    Text(stringResource(R.string.storage_hint, choices.total))
                    val destinations = mapOf(0L to stringResource(R.string.default_storage)) + choices.locations
                    destinations.forEach { (id, label) ->
                        val active = id == (location ?: choices.current)
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(active, enabled = !working,
                            role = Role.RadioButton, onClick = { location = id }), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(active, null)
                            Text(label, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            val target = location
            val choices = options
            if (choices == null && error != null) TextButton({ retry++ }) { Text(stringResource(R.string.retry)) }
            if (choices != null) TextButton({
                working = true
                error = null
                scope.launch {
                    try {
                        browser.api.assignStorage(browser.viewer, ids, requireNotNull(target))
                        browser.downloads.queueVersion++
                        browser.message(context.getString(R.string.storage_queued))
                        complete()
                        dismiss()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e
                    } finally {
                        working = false
                    }
                }
            }, enabled = !working && choices.total > 0 && target != choices.current &&
                (target == 0L || target in choices.locations)) { Text(stringResource(R.string.set_storage)) }
        },
        dismissButton = { TextButton(dismiss, enabled = !working) { Text(stringResource(R.string.cancel)) } },
    )
}
