package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun InboxButton() {
    val browser = LocalBrowser.current
    if (!browser.viewer.fullSession) return
    val count = browser.alerts.unread
    IconButton({ browser.open("inbox") }) {
        BadgedBox(badge = { if (count > 0) Badge { Text(if (count > 99) "99+" else count.toString()) } }) {
            Icon(Icons.Outlined.Notifications, "Notifications, $count unread")
        }
    }
}

@Composable
fun InboxScreen() {
    val browser = LocalBrowser.current
    val list = pager(Unit) { browser.alerts.inbox() }
    Column {
        Header("Notifications", back = true, search = false)
        VideoGrid(list, Modifier.weight(1f), compact = true, empty = {
            EmptyState(Icons.Outlined.NotificationsNone, "No new uploads", "Turn on a channel bell to get alerts here.")
        })
    }
}

@Composable
fun UploadsScreen() {
    val browser = LocalBrowser.current
    val state = browser.activity
    val list = pager(state.subscriptions to browser.catalogVersion) { offset ->
        if (browser.viewer.fullSession) {
            val data = browser.api.snapshot("subscriptions")
            val signals = state.signals()
            Page(data.items.filter { it.followed(signals) }.sortedByDescending { it.time }.map { it.video })
        } else {
            val page = browser.api.videos(offset)
            Page(page.items.filter { it.channel.id in state.subscriptions }, page.next)
        }
    }
    Column {
        Header("Subscription uploads", back = true) { InboxButton() }
        VideoGrid(list, Modifier.weight(1f), empty = {
            EmptyState(Icons.Outlined.Subscriptions, "No uploads yet", stringResource(R.string.empty_subscriptions))
        })
    }
}

@Composable
internal fun Browser.ranked(path: String, id: String? = null): Pager<Snapshot> {
    val state = activity
    return pager(listOf(id, catalogVersion, state.history, state.liked, state.subscriptions), path) {
        val snap = api.snapshot(path, id)
        val signals = state.signals()
        val items = withContext(Dispatchers.Default) {
            rank(snap.items, snap.settings.getJSONObject("weights"), signals, snap.current)
        }
        Page(listOf(snap.copy(items = items)))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Recommendations() {
    val browser = LocalBrowser.current
    val list = browser.ranked("home")
    val snapshot = list.items.firstOrNull()
    if (snapshot == null) {
        if ((list.failure as? ApiError)?.status == 404) {
            VideoGrid(pager(browser.catalogVersion, "fallback") { browser.api.videos(it) }, Modifier.fillMaxSize())
        } else PageEnd(list)
        return
    }
    val settings = snapshot.settings
    LaunchedEffect(settings) {
        settings.text("availability")?.let(browser.preferences::indicators)
    }
    var topic by rememberSaveable { mutableStateOf<String?>(null) }
    val topics = remember(snapshot) { snapshot.items.mapNotNull { it.topic }.distinct() }
    val active = topic?.takeIf { it in topics }
    val feed = remember(snapshot, active, browser.hidden) {
        sections(snapshot.items.filter { (active == null || it.topic == active) && it.id !in browser.hidden },
            settings.getJSONObject("blocks"), browser.activity.signals())
    }
    val size = settings.getJSONObject("weights").optInt("page_size", 24).coerceAtLeast(1)
    var limit by remember(feed) { mutableIntStateOf(size) }
    val grid = key(active) { rememberLazyGridState() }
    PullToRefreshBox(list.refreshing, list::refresh, Modifier.fillMaxSize()) {
        LazyVerticalGrid(GridCells.Adaptive(324.dp), state = grid, contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (topics.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    topics.forEach { label ->
                        FilterChip(active == label, { topic = if (active == label) null else label }, { Text(label) })
                    }
                }
            }
            var start = 0
            val visible = feed.regular.take(limit)
            for (index in 0..feed.blocks.size) {
                val end = if (index == feed.blocks.size) visible.size else minOf(visible.size, start + 4)
                items(visible.subList(start, end), key = { it.id }) { video ->
                    VideoCard(video) { browser.openCard(video) }
                }
                start = end
                val block = feed.blocks.getOrNull(index) ?: break
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Text(block.title, style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(block.items, key = { it.id }) { video ->
                                Box(Modifier.width(254.dp)) { VideoCard(video) { browser.openCard(video) } }
                            }
                        }
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                when {
                    list.failure != null -> PageEnd(list)
                    limit < feed.regular.size -> {
                        if (settings.optBoolean("infinite_scroll", true)) LaunchedEffect(limit) { limit += size }
                        OutlinedButton({ limit += size }) { Text(stringResource(R.string.load_more)) }
                    }
                    visible.isEmpty() && feed.blocks.isEmpty() -> EmptyState(Icons.Outlined.VideoLibrary,
                        "No recommendations", "Try another filter or review your Home blocks and hidden suggestions.")
                }
            }
        }
    }
}

fun Browser.openCard(video: Video) {
    if (video.short) shorts(video.id) else watch(video)
}
