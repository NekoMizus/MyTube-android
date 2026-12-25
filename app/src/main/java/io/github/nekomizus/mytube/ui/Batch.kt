package io.github.nekomizus.mytube.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Deselect
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.ServerDownloads
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

internal val Video.pickKey get() = entryId?.let { "entry:$it" } ?: id

internal data class Review(val ids: List<String>, val unavailable: Int, val picks: Map<String, List<String>>)

internal fun reviewDownloads(
    items: List<Video>, selection: Set<String>?, states: Map<String, MediaState>, providers: List<String>,
): Review {
    val chosen = if (selection == null) items else items.filter { it.pickKey in selection }
    val missing = distinctMedia(chosen).filter { it.mediaState(states) != MediaState.READY }
    val ids = missing.filter { mediaProvider(it.id) in providers }.map { it.id }
    return Review(ids, missing.size - ids.size, chosen.groupBy({ it.id }, { it.pickKey }))
}

/** One selection per navigation entry. Only the review snapshots the submission order. */
internal class BatchModel : ViewModel() {
    var selecting by mutableStateOf(false)
    var selected by mutableStateOf(emptySet<String>())
    var reviewing by mutableStateOf(false)
        private set
    var review by mutableStateOf<Review?>(null)
        private set
    var submitting by mutableStateOf(false)
        private set
    var progress by mutableStateOf(BatchProgress())
        private set
    var error by mutableStateOf<Throwable?>(null)
        private set
    var completed by mutableIntStateOf(0)
    private var task: Job? = null

    fun exit() {
        selecting = false
        selected = emptySet()
    }

    fun toggle(id: String) {
        selected = if (id in selected) selected - id else selected + id
    }

    fun dismiss() {
        task?.cancel()
        reviewing = false
        submitting = false
    }

    fun prepare(downloads: ServerDownloads, providers: List<String>, load: suspend () -> List<Video>) {
        if (submitting) return
        reviewing = true
        review = null
        progress = BatchProgress()
        error = null
        val picks = selected.takeIf { selecting }
        task = viewModelScope.launch {
            try {
                val states = downloads.states
                review = withContext(Dispatchers.Default) { reviewDownloads(load(), picks, states, providers) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
            }
        }
    }

    fun reviewRemaining() {
        val previous = review ?: return
        review = previous.copy(ids = previous.ids.drop(progress.processed))
        progress = BatchProgress()
        error = null
    }

    fun submit(api: Api, viewer: Viewer, downloads: ServerDownloads) {
        val pending = review ?: return
        val ids = pending.ids
        if (submitting || ids.isEmpty()) return
        submitting = true
        error = null
        task = viewModelScope.launch {
            try {
                api.queueBatch(viewer, ids) {
                    if (it.processed > progress.processed) {
                        if (selecting) selected -= ids.subList(progress.processed, it.processed)
                            .flatMap { id -> pending.picks[id].orEmpty() }.toSet()
                        downloads.queueVersion++
                    }
                    progress = it
                }
                if (progress.processed == ids.size) {
                    completed = ids.size
                    reviewing = false
                    if (selected.isEmpty()) exit()
                    downloads.catalogVersion++
                } else {
                    error = ApiError(409, progress.message)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
            } finally {
                submitting = false
                downloads.queueVersion++
            }
        }
    }
}

@Composable
internal fun BatchActions(
    model: BatchModel, tab: List<Video>? = null, channel: Boolean = false,
    playlist: Boolean = false, load: suspend () -> List<Video>,
) {
    val browser = LocalBrowser.current
    val viewer = browser.viewer
    if (!viewer.canDownload && !(playlist && (viewer.canEditPlaylists || viewer.canSetStorage))) return
    val context = LocalContext.current
    LaunchedEffect(model.completed) {
        if (model.completed > 0) {
            browser.message(context.getString(R.string.queue_progress, model.completed, model.completed))
            model.completed = 0
        }
    }
    fun prepare() = model.prepare(browser.downloads, browser.session.server.providers, load)
    BackHandler(model.selecting && !model.reviewing) { model.exit() }
    if (model.selecting) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ActionIcon(Icons.Rounded.Close, R.string.end_selection, model::exit)
            Text(pluralStringResource(R.plurals.picked_count, model.selected.size, model.selected.size), Modifier.weight(1f))
            if (viewer.canDownload) IconButton(::prepare, enabled = model.selected.isNotEmpty()) {
                Icon(Icons.Rounded.Download, stringResource(R.string.download_picks))
            }
            if (playlist) PlaylistSelection(model, load)
            if (channel && viewer.canSetStorage) {
                var storage by remember { mutableStateOf(false) }
                IconButton({ storage = true }, enabled = model.selected.size in 1..10000) {
                    Icon(Icons.Outlined.Storage, stringResource(R.string.set_storage))
                }
                if (storage) StorageDialog(StorageTarget("selection", ids = model.selected.toList()), model::exit) {
                    storage = false
                }
            }
            if (tab != null) ActionIcon(Icons.Rounded.SelectAll, R.string.select_tab) {
                model.selected += tab.map { it.id }
            }
            ActionIcon(Icons.Rounded.Deselect, R.string.clear_picks) { model.selected = emptySet() }
        }
    } else {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (viewer.canDownload) FilledTonalButton(::prepare) { Text(stringResource(R.string.download_all)) }
            OutlinedButton({ model.selecting = true }) { Text(stringResource(R.string.select_videos)) }
        }
    }
    if (!model.reviewing) return
    val review = model.review
    val progress = model.progress
    val failure = model.error
    AlertDialog(
        onDismissRequest = model::dismiss,
        title = { Text(stringResource(R.string.review_downloads)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (review != null) {
                    val count = review.ids.size + review.unavailable
                    Text(pluralStringResource(R.plurals.missing_count, count, count),
                        style = MaterialTheme.typography.titleLarge)
                    if (review.unavailable > 0) Notice(pluralStringResource(R.plurals.skipped_provider, review.unavailable, review.unavailable))
                    if (channel && !model.selecting) Text(stringResource(R.string.channel_coverage))
                    if (model.submitting || failure != null) {
                        Text(stringResource(R.string.queue_progress, progress.processed, review.ids.size))
                        if (model.submitting) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            progress.retrySeconds?.let { Text(pluralStringResource(R.plurals.waiting_queue, it.toInt(), it)) }
                        }
                        Text(stringResource(R.string.keep_jobs))
                    } else Text(stringResource(R.string.unique_media))
                } else if (failure == null) Loading(Modifier.fillMaxWidth())
                if (failure != null) Notice(if (failure is ApiError && failure.status == 409 && failure.detail == null)
                    stringResource(R.string.limit_reached) else LocalContext.current.message(failure))
            }
        },
        confirmButton = {
            when {
                failure != null -> TextButton({
                    if (review == null) prepare() else model.reviewRemaining()
                }) { Text(stringResource(R.string.retry)) }
                review != null && !model.submitting && review.ids.isNotEmpty() -> TextButton({
                    model.submit(browser.api, browser.viewer, browser.downloads)
                }) { Text(stringResource(R.string.download_video)) }
            }
        },
        dismissButton = {
            TextButton(model::dismiss) {
                Text(stringResource(if (model.submitting) R.string.stop_batch else R.string.cancel))
            }
        },
    )
}
