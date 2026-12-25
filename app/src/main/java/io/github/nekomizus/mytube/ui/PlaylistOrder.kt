package io.github.nekomizus.mytube.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val modes = linkedMapOf(
    "inherit" to R.string.shared_default, "source" to R.string.source_order, "latest" to R.string.latest,
    "oldest" to R.string.oldest, "popular" to R.string.popular, "custom" to R.string.custom_order,
)

internal class OrderModel(private val api: Api, private val viewer: Viewer, private val id: String) : ViewModel() {
    var order by mutableStateOf<PlaylistOrder?>(null)
        private set
    var everyone by mutableStateOf(false)
        private set
    var mode by mutableStateOf("inherit")
        private set
    var preview by mutableStateOf(emptyList<Video>())
        private set
    var busy by mutableStateOf(false)
        private set
    var conflict by mutableStateOf(false)
        private set
    var error by mutableStateOf<Throwable?>(null)
        private set
    var saved by mutableStateOf(false)
        private set

    private var task: Job? = null

    private fun execute(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        task = viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
            } finally {
                busy = false
            }
        }
    }

    fun open() {
        if (order == null) execute { reload() }
    }

    private suspend fun reload() {
        order = null
        preview = emptyList()
        val latest = api.playlistOrder(id, viewer)
        order = latest
        scope(everyone && latest.list.canSetDefault)
    }

    fun close() {
        task?.cancel()
        task = null
        order = null
        preview = emptyList()
        everyone = false
        saved = false
        conflict = false
        error = null
    }

    fun scope(shared: Boolean) {
        val list = order?.list ?: return
        if (shared && !list.canSetDefault) return
        everyone = shared
        choose(if (shared) list.shared else list.mine)
    }

    fun choose(value: String) {
        val snapshot = order ?: return
        if (value !in modes || everyone && value == "inherit") return
        mode = value
        preview = snapshot.preview(value, everyone)
    }

    fun move(entry: Long, to: Int) {
        if (busy || to !in preview.indices) return
        val from = preview.indexOfFirst { it.entry == entry }
        if (from == -1 || from == to) return
        mode = "custom"
        preview = preview.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun save() {
        val snapshot = order ?: return
        execute {
            try {
                api.saveOrder(snapshot, everyone, mode, preview)
                saved = true
            } catch (e: ApiError) {
                if (e.status != 409) throw e
                conflict = true
                reload()
            }
        }
    }
}

@Composable
internal fun OrderEditor(id: String, dismiss: () -> Unit) {
    val browser = LocalBrowser.current
    val model = viewModel<OrderModel> { OrderModel(browser.api, browser.viewer, id) }
    val context = LocalContext.current
    fun close() {
        if (model.busy && model.order != null) return
        model.close()
        dismiss()
    }
    BackHandler { close() }
    LaunchedEffect(model) { model.open() }
    LaunchedEffect(model.saved) {
        if (model.saved) {
            browser.playlistVersion++
            browser.message(context.getString(R.string.order_saved))
            close()
        }
    }
    Column(Modifier.fillMaxSize()) {
        Header(stringResource(R.string.playlist_order), search = false) {
            ActionIcon(Icons.Rounded.Close, R.string.cancel, ::close)
        }
        val order = model.order
        if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (model.conflict) Notice(stringResource(R.string.order_changed), error = false)
        model.error?.let { Notice(context.message(it)) }
        if (order == null) {
            if (!model.busy) OutlinedButton(model::open) { Text(stringResource(R.string.retry)) }
            return@Column
        }
        var expanded by remember { mutableStateOf(false) }
        Row(Modifier.padding(horizontal = 12.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(!model.everyone, { model.scope(false) }, { Text(stringResource(R.string.my_order)) }, enabled = !model.busy)
            if (order.list.canSetDefault) FilterChip(model.everyone, { model.scope(true) },
                { Text(stringResource(R.string.everyone_order)) }, enabled = !model.busy)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TextButton({ expanded = true }, enabled = !model.busy) {
                    Text(stringResource(modes.getValue(model.mode)))
                    Icon(Icons.Rounded.ArrowDropDown, null)
                }
                DropdownMenu(expanded, { expanded = false }) {
                    modes.forEach { (value, label) ->
                        if (!model.everyone || value != "inherit") DropdownMenuItem(
                            text = { Text(stringResource(label)) },
                            onClick = { expanded = false; model.choose(value) },
                            trailingIcon = { if (value == model.mode) Icon(Icons.Rounded.Check, null) },
                        )
                    }
                }
            }
            Button(model::save, enabled = !model.busy) { Text(stringResource(R.string.save_order)) }
        }
        HorizontalDivider()
        key(order, model.everyone) { OrderPreview(model, order) }
    }
}

@Composable
private fun OrderPreview(model: OrderModel, order: PlaylistOrder) {
    val state = rememberLazyListState()
    val numbers = remember(order) { order.source.items.mapIndexed { index, item -> item.entry to index + 1 }.toMap() }
    var dragging by remember { mutableStateOf<Long?>(null) }
    var pointer by remember { mutableFloatStateOf(0f) }
    fun update() {
        val id = dragging ?: return
        val visible = state.layoutInfo.visibleItemsInfo
        val target = visible.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - pointer) } ?: return
        model.move(id, target.index)
    }
    LaunchedEffect(dragging) {
        while (dragging != null) {
            withFrameNanos { }
            val layout = state.layoutInfo
            val edge = (layout.visibleItemsInfo.firstOrNull()?.size ?: 0) / 2f
            val delta = when {
                pointer < edge -> -edge / 5
                pointer > layout.viewportEndOffset - edge -> edge / 5
                else -> 0f
            }
            if (delta != 0f && state.scrollBy(delta) != 0f) update()
        }
    }
    val scope = rememberCoroutineScope()
    LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
        itemsIndexed(model.preview, key = { _, video -> video.entry }) { index, video ->
            val entry = video.entry
            fun step(to: Int) {
                model.move(entry, to)
                val row = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == to }
                if (row == null || row.offset < 0 || row.offset + row.size > state.layoutInfo.viewportEndOffset)
                    scope.launch { state.scrollToItem(to) }
            }
            Surface(color = if (dragging == entry) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
                Row(Modifier.fillMaxWidth().heightIn(min = 68.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).pointerInput(entry, model.busy) {
                        if (!model.busy) detectDragGestures(
                            onDragStart = {
                                val row = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == entry }
                                if (row != null) {
                                    dragging = entry
                                    pointer = row.offset + row.size / 2f
                                }
                            },
                            onDragEnd = { dragging = null }, onDragCancel = { dragging = null },
                        ) { change, amount ->
                            change.consume()
                            pointer += amount.y
                            update()
                        }
                    }, contentAlignment = Alignment.Center) { Icon(Icons.Rounded.DragHandle, stringResource(R.string.drag_entry)) }
                    Column(Modifier.weight(1f)) {
                        Text(video.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(R.string.source_position, index + 1, numbers.getValue(entry)),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton({ step(index - 1) }, enabled = !model.busy && index > 0) {
                        Icon(Icons.Rounded.ArrowUpward, stringResource(R.string.move_up, index + 1))
                    }
                    IconButton({ step(index + 1) }, enabled = !model.busy && index < model.preview.lastIndex) {
                        Icon(Icons.Rounded.ArrowDownward, stringResource(R.string.move_down, index + 1))
                    }
                }
            }
        }
    }
}
