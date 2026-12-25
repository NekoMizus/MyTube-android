package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.Page
import io.github.nekomizus.mytube.data.Playlist
import io.github.nekomizus.mytube.data.Video
import io.github.nekomizus.mytube.data.entry
import io.github.nekomizus.mytube.data.sameOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Lives in the navigation entry so returning from a video preserves loaded pages. */
class Pager<T> : ViewModel() {
    var items by mutableStateOf(emptyList<T>())
        private set
    var playlist by mutableStateOf<Playlist?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var failure by mutableStateOf<Throwable?>(null)
        private set
    private var next by mutableStateOf<Int?>(0)
    val more get() = next != null
    val refreshing get() = items.isNotEmpty() && loading && next == 0
    private var source: Any? = null
    private var version = 0
    private var fetch: (suspend (Int) -> Page<T>)? = null
    private var task: Job? = null

    fun attach(key: Any, revision: Int, load: suspend (Int) -> Page<T>) {
        if (source == key && revision == version) return
        if (source != key) {
            items = emptyList()
            playlist = null
        }
        source = key
        version = revision
        fetch = load
        refresh()
    }

    fun refresh() {
        task?.cancel()
        next = 0
        request()
    }

    fun loadMore() {
        if (!loading && more) request()
    }

    private fun request() {
        val load = fetch ?: return
        val offset = next ?: return
        loading = true
        failure = null
        task = viewModelScope.launch {
            try {
                val result = load(offset)
                ensureActive()
                val header = result.playlist
                if (offset > 0 && header != null) {
                    // Personal custom orders can change without bumping the shared revision.
                    val incoming = result.items.filterIsInstance<Video>().map { it.entry }.toSet()
                    if (playlist?.sameOrder(header) == false || items.any { it is Video && it.entry in incoming }) {
                        refresh()
                        return@launch
                    }
                }
                items = if (offset == 0) result.items else items + result.items
                result.playlist?.let { playlist = it }
                next = result.next?.takeIf { it > offset }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
            }
            loading = false
        }
    }
}

@Composable
fun <T> pager(key: Any, name: String = "list", revision: Int = 0, load: suspend (Int) -> Page<T>): Pager<T> {
    val pager = viewModel<Pager<T>>(key = name) { Pager() }
    LaunchedEffect(pager, key, revision) { pager.attach(key, revision, load) }
    return pager
}

@Composable
fun PageEnd(pager: Pager<*>, empty: @Composable () -> Unit = {}) {
    val failure = pager.failure
    when {
        failure != null -> EmptyState(Icons.Outlined.CloudOff, LocalContext.current.message(failure), action = pager::loadMore)
        pager.loading -> Loading(Modifier.fillMaxWidth().padding(32.dp))
        pager.more -> {
            LaunchedEffect(pager, pager.items.size) { pager.loadMore() }
            OutlinedButton(pager::loadMore) { Text(stringResource(R.string.load_more)) }
        }
        pager.items.isEmpty() -> empty()
    }
}
