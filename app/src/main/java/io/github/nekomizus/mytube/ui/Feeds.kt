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
        VideoGrid(list, Modifier.weight(1f), compact = true, snapshot = true, empty = {
            EmptyState(Icons.Outlined.NotificationsNone, "No new uploads", "Turn on a channel bell to get alerts here.")
        })
    }
}

@Composable
internal fun FilteredLibrary(
    key: Any, compact: Boolean = false, snapshot: Boolean = false,
    empty: @Composable () -> Unit, load: suspend (Int, MediaFilter) -> Page<Video>,
) {
    var filter by rememberSaveable { mutableStateOf(MediaFilter.ALL) }
    val active = filter
    Choices(linkedMapOf(MediaFilter.ALL to R.string.all, MediaFilter.VIDEOS to R.string.uploads,
        MediaFilter.SHORTS to R.string.shorts), active) { filter = it }
    val list = pager(key to active) { offset -> load(offset, active) }
    key(active) {
        VideoGrid(list, Modifier.fillMaxSize(), compact = compact, snapshot = snapshot, empty = {
            if (active == MediaFilter.ALL) empty()
            else EmptyState(Icons.Outlined.VideoLibrary, stringResource(R.string.no_matching_videos))
        })
    }
}

@Composable
internal fun DownloadedScreen(header: Boolean = true) {
    val browser = LocalBrowser.current
    Column {
        if (header) Header(stringResource(R.string.queue), back = true)
        if (browser.viewer.canSetStorage) SettingsLink(Section.UNLABELED)
        FilteredLibrary(browser.catalogVersion, empty = {
            EmptyState(Icons.Outlined.DownloadDone, stringResource(R.string.no_videos))
        }) { offset, filter -> browser.api.videos(offset, Filter.DOWNLOADED, filter.short) }
    }
}

@Composable
fun UploadsScreen() {
    val browser = LocalBrowser.current
    val state = browser.activity
    val full = browser.viewer.fullSession
    Column {
        Header("Subscription uploads", back = true) { InboxButton() }
        FilteredLibrary(Triple(state.subscriptions, state.aliases, browser.catalogVersion), snapshot = full, empty = {
            EmptyState(Icons.Outlined.Subscriptions, "No uploads yet", stringResource(R.string.empty_subscriptions))
        }) { offset, filter ->
            if (state.subscriptions.isEmpty()) Page(emptyList())
            else if (full) {
                val data = browser.api.snapshot("subscriptions")
                state.resolveAliases(data.aliases)
                val signals = state.signals()
                Page(data.items.filter { it.followed(signals) && filter.accepts(it.video) }
                    .sortedByDescending { it.time }.map { it.video })
            } else {
                val followed = state.aliases.subscriptions(state.subscriptions)
                matchingPage(offset, filter) { cursor ->
                    val page = browser.api.videos(cursor)
                    page.copy(items = page.items.filter { it.channel.id in followed || it.channel.handle in followed })
                }
            }
        }
    }
}

@Composable
internal fun Browser.ranked(path: String, id: String? = null): Pager<Snapshot> {
    val state = activity
    return pager(listOf(id, catalogVersion, state.history, state.liked, state.subscriptions), path) {
        val snap = api.snapshot(path, id)
        discovery.fallback(snap.settings)
        state.resolveAliases(snap.aliases)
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
    var order by rememberSaveable { mutableStateOf(HomeOrder.RANKED) }
    var unwatched by rememberSaveable { mutableStateOf(false) }
    var topic by rememberSaveable { mutableStateOf<String?>(null) }
    val snapshot = list.items.firstOrNull()
    if (snapshot == null) {
        if ((list.failure as? ApiError)?.status == 404) {
            VideoGrid(pager(browser.catalogVersion, "fallback") { browser.api.videos(it) }, Modifier.fillMaxSize())
        } else PageEnd(list)
        return
    }
    val settings = snapshot.settings
    val topics = remember(snapshot) { snapshot.items.mapNotNull { it.topic }.distinct() }
    val active = topic?.takeIf { it in topics }
    val feed = remember(snapshot, active, browser.hidden, order, unwatched, browser.activity.history) {
        homeFeed(snapshot.items, settings.getJSONObject("blocks"), browser.activity.signals(), browser.hidden,
            active, order, unwatched)
    }
    val window = pageWindow(feed.regular.size, order, unwatched, active)
    val grid = key(active, order, unwatched) { rememberLazyGridState() }
    PullToRefreshBox(list.refreshing, { browser.refreshBrowsing(); list.refresh() }, Modifier.fillMaxSize()) {
        LazyVerticalGrid(GridCells.Adaptive(324.dp), state = grid, contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                val labels = mapOf(HomeOrder.RANKED to R.string.ranked, HomeOrder.UPLOAD_DATE to R.string.upload_date,
                    HomeOrder.VIEWS to R.string.view_order)
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    var expanded by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton({ expanded = true }) {
                            Text(stringResource(labels.getValue(order)))
                            Icon(Icons.Outlined.ArrowDropDown, null)
                        }
                        DropdownMenu(expanded, { expanded = false }) {
                            labels.forEach { (value, label) ->
                                DropdownMenuItem({ Text(stringResource(label)) }, { expanded = false; order = value })
                            }
                        }
                    }
                    FilterChip(unwatched, { unwatched = !unwatched }, { Text(stringResource(R.string.unwatched)) },
                        leadingIcon = if (unwatched) ({ Icon(Icons.Outlined.Check, null) }) else null)
                    IconButton({ browser.open("preferences") }) { Icon(Icons.Outlined.Tune, "Recommendations") }
                }
            }
            if (topics.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    topics.forEach { label ->
                        FilterChip(active == label, { topic = if (active == label) null else label }, { Text(label) })
                    }
                }
            }
            var start = 0
            val visible = feed.regular.take(window.limit)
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
                PageEnd(list, window, isEmpty = visible.isEmpty() && feed.blocks.isEmpty()) {
                    EmptyState(Icons.Outlined.VideoLibrary,
                        "No recommendations", "Try another filter or review your Home blocks and hidden suggestions.")
                }
            }
        }
    }
}

fun Browser.openCard(video: Video) {
    if (video.short) shorts(video.id) else watch(video)
}
