package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Uploads(val profile: Channel, val orders: Map<UploadSort, List<Video>>, val source: String?)
private enum class Section { VIDEOS, SHORTS, PLAYLISTS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelScreen(id: String) {
    val browser = LocalBrowser.current
    val api = browser.api
    val batch = viewModel<BatchModel>()
    val content = pager(id, "channel", browser.catalogVersion) {
        val profile = api.channel(id)
        val uploads = api.channelUploads(profile, browser.viewer, id)
        browser.activity.resolveAliases(uploads.aliases)
        val orders = withContext(Dispatchers.Default) { sortedUploads(uploads.videos) }
        Page(listOf(Uploads(profile, orders, uploads.source)))
    }
    val page = content.items.firstOrNull()
    val profile = page?.profile
    var sort by rememberSaveable { mutableStateOf(UploadSort.LATEST) }
    val ordered = page?.orders?.get(sort).orEmpty()
    val sources = profile?.origins.orEmpty()
    var sourceId by rememberSaveable { mutableStateOf<String?>(null) }
    val tabbed = profile?.layout == "tabs"
    val visibleSources = if (!tabbed || browser.viewer.canDownload) sources else sources.filter { source ->
        ordered.any { it.channel.id == source.id }
    }
    val source = if (tabbed) {
        visibleSources.find { it.id == (sourceId ?: page?.source ?: id) } ?: visibleSources.firstOrNull()
    } else sources.find { it.id == sourceId }
    val active = source?.let(::listOf) ?: sources
    var section by rememberSaveable { mutableStateOf(Section.VIDEOS) }
    val tabs = linkedMapOf(Section.VIDEOS to R.string.uploads)
    if (active.any { it.youtube }) tabs[Section.SHORTS] = R.string.shorts
    if (active.any { it.hasPlaylists }) tabs[Section.PLAYLISTS] = R.string.playlists
    val tab = section.takeIf { it in tabs } ?: Section.VIDEOS
    val shown = remember(ordered, source, tab) {
        ordered.filter { (source == null || it.channel.id == source.id) && it.short == (tab == Section.SHORTS) }
    }
    val window = pageWindow(shown.size, source?.id, tab, sort)
    val directory = if (tab == Section.PLAYLISTS && profile?.id != null)
        pager(profile.id to source?.id, "directory", browser.catalogVersion) { offset ->
            val lists = api.creatorPlaylists(profile.id, source?.id, offset)
            if (browser.viewer.canDownload) lists else lists.copy(items = lists.items.filter { it.imported })
        } else null
    Column {
        Header(profile?.name ?: stringResource(R.string.channels), back = true) {
            if (browser.viewer.canDownload && profile != null) {
                ActionIcon(Icons.Outlined.FileDownload, R.string.queue) { browser.open("downloads") }
            }
            if (profile?.id != null && (browser.viewer.canDownload || browser.activity.available)) {
                ChannelMenu(active, profile.id)
            }
        }
        if (profile == null) {
            PageEnd(content)
            return@Column
        }
        if (batch.selecting) BatchActions(batch, if (directory == null) shown else null, channel = true) { ordered }
        PullToRefreshBox(content.refreshing || directory?.refreshing == true, {
            browser.refreshBrowsing()
            content.refresh()
            directory?.refresh()
        }, Modifier.fillMaxSize()) {
            key(tab, source?.id, sort) {
                LazyVerticalGrid(GridCells.Adaptive(324.dp), contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            content.failure?.let {
                                EmptyState(Icons.Outlined.CloudOff, LocalContext.current.message(it), action = content::refresh)
                            }
                            ChannelHeader(profile)
                            if (!batch.selecting) BatchActions(batch, channel = true) { ordered }
                            HorizontalDivider()
                            if (tabbed) {
                                Row(Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    visibleSources.forEach { origin ->
                                        FilterChip(source == origin, { sourceId = origin.id },
                                            { SourceLabel(origin) }, Modifier.widthIn(max = 250.dp))
                                    }
                                }
                            } else if (sources.size > 1) SourcePicker(sources, source) { sourceId = it?.id }
                            if (tabs.size > 1) Choices(tabs, tab) { section = it }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween) {
                                if (tab != Section.PLAYLISTS) SortPicker(sort) { sort = it }
                                if (browser.viewer.canDownload && tab != Section.VIDEOS) {
                                    ChannelAction(active, if (tab == Section.SHORTS) "shorts" else "playlists")
                                }
                            }
                        }
                    }
                    if (directory != null) {
                        items(directory.items.distinctBy { it.id }, key = { it.id }) { CreatorList(it) }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            PageEnd(directory) {
                                EmptyState(Icons.Outlined.VideoLibrary, stringResource(R.string.empty_directory))
                            }
                        }
                    } else {
                        items(shown.take(window.limit), key = { it.id }) { video ->
                            Column {
                                if (source == null && sources.size > 1) {
                                    sources.find { it.id == video.channel.id }?.let { SourceLabel(it) }
                                }
                                VideoCard(video, selected = if (batch.selecting) video.id in batch.selected else null) {
                                    if (batch.selecting) batch.toggle(video.id) else browser.openCard(video)
                                }
                            }
                        }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            if (content.failure == null) PageEnd(content, window, isEmpty = shown.isEmpty()) {
                                EmptyState(Icons.Outlined.VideoLibrary, stringResource(R.string.no_videos))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelHeader(profile: Channel) {
    profile.banner?.let { Artwork(it, Modifier.fillMaxWidth().aspectRatio(5f).clip(RoundedCornerShape(14.dp))) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Avatar(profile.name, profile.avatar, Modifier.size(56.dp))
        Column(Modifier.weight(1f)) { ChannelName(profile); ChannelDetails(profile) }
    }
    profile.id?.let { Row(verticalAlignment = Alignment.CenterVertically) { SubscribeButton(it) } }
    profile.description?.let { Description(it) }
}

@Composable
private fun SourceLabel(source: Channel) {
    val site = stringResource(if (source.youtube) R.string.youtube else R.string.nico)
    Text(listOfNotNull(site, source.name, source.handle ?: source.id).distinct().joinToString(" · "),
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun SourcePicker(sources: List<Channel>, source: Channel?, choose: (Channel?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = true }) {
            Icon(Icons.Rounded.ArrowDropDown, null)
            if (source == null) Text(stringResource(R.string.all)) else SourceLabel(source)
        }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.all)) }, { choose(null); expanded = false })
            sources.forEach { item ->
                DropdownMenuItem({ SourceLabel(item) }, { choose(item); expanded = false })
            }
        }
    }
}

@Composable
private fun SortPicker(sort: UploadSort, choose: (UploadSort) -> Unit) {
    val options = mapOf(UploadSort.LATEST to R.string.latest, UploadSort.POPULAR to R.string.popular,
        UploadSort.OLDEST to R.string.oldest)
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton({ expanded = true }) {
            Icon(Icons.AutoMirrored.Rounded.Sort, null)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(options.getValue(sort)))
        }
        DropdownMenu(expanded, { expanded = false }) {
            options.forEach { (value, label) ->
                DropdownMenuItem({ Text(stringResource(label)) }, { expanded = false; choose(value) })
            }
        }
    }
}

@Composable
private fun ChannelMenu(active: List<Channel>, id: String) {
    val browser = LocalBrowser.current
    var reporting by rememberSaveable { mutableStateOf(false) }
    var storage by remember { mutableStateOf(false) }
    if (storage) StorageDialog(StorageTarget("channel", id)) { storage = false }
    if (reporting) DuplicateDialog(ReportKind.CHANNEL, id) { reporting = false }
    var expanded by remember { mutableStateOf(false) }
    Box {
        ActionIcon(Icons.Rounded.MoreVert, R.string.channel_actions) { expanded = true }
        DropdownMenu(expanded, { expanded = false }) {
            if (browser.viewer.canDownload) {
                ChannelAction(active, "metadata") { expanded = false }
                ChannelAction(active, "videos") { expanded = false }
            }
            if (browser.viewer.canSetStorage) DropdownMenuItem(
                { Text(stringResource(R.string.set_storage)) }, { expanded = false; storage = true })
            if (browser.activity.available) DropdownMenuItem(
                { Text(stringResource(R.string.duplicate_action)) }, { expanded = false; reporting = true })

        }
    }
}

@Composable
private fun ChannelAction(active: List<Channel>, action: String, closeMenu: (() -> Unit)? = null) {
    val browser = LocalBrowser.current
    var picking by remember { mutableStateOf(false) }
    fun request(item: Channel) = DownloadRequest("channel", item.id.orEmpty(), action)
    val eligible = active.filter { browser.canSubmit(request(it)) }
    val label = stringResource(DownloadRequest("channel", "", action).label())
    fun activate() {
        if (eligible.size == 1) {
            closeMenu?.invoke()
            browser.downloads.start(request(eligible.single()))
        } else picking = true
    }
    if (closeMenu != null) DropdownMenuItem({ Text(label) }, ::activate, enabled = eligible.isNotEmpty())
    else TextButton(::activate, enabled = eligible.isNotEmpty()) { Text(label) }
    if (picking) AlertDialog(
        onDismissRequest = { picking = false },
        title = { Text(stringResource(R.string.update_source)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                eligible.forEach { item ->
                    TextButton({
                        picking = false
                        closeMenu?.invoke()
                        browser.downloads.start(request(item))
                    }) { SourceLabel(item) }
                }
            }
        },
        confirmButton = { TextButton({ picking = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun CreatorList(list: CreatorPlaylist) {
    val browser = LocalBrowser.current
    val request = DownloadRequest("playlist", list.id, "discover")
    Row(Modifier.fillMaxWidth().clickable(enabled = list.imported) { browser.playlist(list.id) },
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Artwork(list.cover, Modifier.width(110.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)))
        Column(Modifier.weight(1f)) {
            Text(list.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val total = list.total?.let { pluralStringResource(R.plurals.videos_count, it, it) }
            Text(listOfNotNull(list.creator, total).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            if (list.imported) TextButton({ browser.playlist(list.id) }) { Text(stringResource(R.string.imported_playlist)) }
            else if (browser.viewer.canDownload) TextButton({ browser.downloads.start(request) },
                enabled = browser.canSubmit(request)) { Text(stringResource(R.string.import_playlist)) }
        }
    }
}
