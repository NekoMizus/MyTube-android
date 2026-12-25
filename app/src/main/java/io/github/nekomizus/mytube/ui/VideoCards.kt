package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Locale

fun durationLabel(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = (seconds / 60) % 60
    val rest = (seconds % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$rest" else "$minutes:$rest"
}

@Composable
fun videoStats(video: Video): String {
    val views = video.views?.let {
        if (it == 1L) stringResource(R.string.view_one)
        else stringResource(R.string.views, NumberFormat.getIntegerInstance().format(it))
    }
    val date = remember(video.uploadDate) {
        video.uploadDate?.let {
            runCatching {
                val parsed = SimpleDateFormat("yyyyMMdd", Locale.US).apply { isLenient = false }.parse(it)
                SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(parsed!!)
            }.getOrNull()
        }
    }
    return listOfNotNull(views, date).joinToString(" · ")
}

@Composable
fun Artwork(url: String?, modifier: Modifier = Modifier, fallback: @Composable () -> Unit = {
    Image(painterResource(R.drawable.brand), null, Modifier.width(40.dp))
}) {
    val browser = LocalBrowser.current
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        var failed by remember(url) { mutableStateOf(false) }
        if (url == null || failed) fallback()
        else AsyncImage(
            model = url, imageLoader = browser.images, contentDescription = null,
            modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop,
            onError = { failed = true },
        )
    }
}

@Composable
fun Avatar(name: String, url: String?, modifier: Modifier = Modifier) {
    Artwork(url, modifier.clip(CircleShape)) {
        Text(name.take(1).uppercase().ifBlank { "?" }, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.secondaryContainer)
                .wrapContentSize(Alignment.Center))
    }
}

internal fun MediaState.visible(mode: String) = when (mode) {
    "disabled" -> false
    "downloaded" -> this == MediaState.READY
    "undownloaded" -> this != MediaState.READY
    else -> true
}

@Composable
fun Thumbnail(video: Video, modifier: Modifier = Modifier) {
    val browser = LocalBrowser.current
    val position = browser.activity.position(video.id)
    Box(modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))) {
        Artwork(video.thumbnail, Modifier.matchParentSize())
        video.duration?.let { duration ->
            Text(
                durationLabel(duration.toLong()), Modifier.align(Alignment.BottomEnd).padding(6.dp)
                    .background(Color.Black.copy(alpha = .8f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
            )
            if (position > 0) Box(
                Modifier.align(Alignment.BottomStart).height(3.dp)
                    .fillMaxWidth((position / (duration * 1000)).toFloat().coerceIn(0f, 1f)).background(Gold)
            )
        }
        val state = video.mediaState(browser.downloads.states)
        if (!state.visible(browser.preferences.indicators)) return@Box
        val (icon, label) = when (state) {
            MediaState.MISSING -> Icons.Outlined.CloudDownload to R.string.needs_download
            MediaState.QUEUED -> Icons.Outlined.Schedule to R.string.queued
            MediaState.RUNNING -> Icons.Outlined.Downloading to R.string.running
            MediaState.FAILED -> Icons.Outlined.ErrorOutline to R.string.failed
            MediaState.READY -> Icons.Outlined.CheckCircleOutline to R.string.media_ready
        }
        Icon(icon, stringResource(label),
            Modifier.padding(6.dp).background(Color.Black.copy(alpha = .8f), CircleShape).padding(5.dp).size(18.dp),
            tint = if (state == MediaState.FAILED) Color(0xFFFF9B94) else Color.White)
    }
}

@Composable
private fun VideoMenu(video: Video, remove: (() -> Unit)?) {
    val browser = LocalBrowser.current
    val saved = video.id in browser.activity.saved
    var expanded by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var storage by remember(video.id) { mutableStateOf(false) }
    if (storage) StorageDialog(StorageTarget("video", video.id)) { storage = false }
    var reporting by remember { mutableStateOf(false) }
    var assets by remember { mutableStateOf(false) }
    val state = video.mediaState(browser.downloads.states)
    Box {
        ActionIcon(Icons.Rounded.MoreVert, R.string.more) { expanded = true }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(if (saved) R.string.remove_later else R.string.save_later)) },
                leadingIcon = { Icon(Icons.Outlined.WatchLater, null) },
                onClick = { expanded = false; browser.activity.toggleSaved(video.id, video) },
            )
            if (browser.viewer.canDownload && browser.supports(video.id)) {
                if (state == MediaState.MISSING || state == MediaState.FAILED) DropdownMenuItem(
                    text = { Text(stringResource(if (state == MediaState.FAILED) R.string.retry_download else R.string.download_video)) },
                    leadingIcon = { Icon(Icons.Outlined.CloudDownload, null) },
                    onClick = { expanded = false; browser.downloads.start(DownloadRequest("video", video.id)) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.asset_actions)) },
                    leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                    onClick = { expanded = false; assets = true },
                )
            }
            if (browser.viewer.canEditPlaylists && state == MediaState.READY) DropdownMenuItem(
                text = { Text(stringResource(R.string.save_playlist)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null) },
                onClick = { expanded = false; adding = true },
            )
            video.channel.id?.let { id ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.open_channel)) },
                    leadingIcon = { Icon(Icons.Outlined.AccountCircle, null) },
                    onClick = { expanded = false; browser.channel(id) },
                )
            }
            if (browser.viewer.canSetStorage) DropdownMenuItem(
                text = { Text(stringResource(R.string.set_storage)) },
                leadingIcon = { Icon(Icons.Outlined.Storage, null) },
                onClick = { expanded = false; storage = true },
            )
            if (browser.activity.available) DropdownMenuItem(
                text = { Text(stringResource(R.string.duplicate_action)) },
                leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                onClick = { expanded = false; reporting = true },
            )
            if (browser.viewer.fullSession && remove == null) DropdownMenuItem(
                text = { Text("Not interested") },
                leadingIcon = { Icon(Icons.Outlined.Block, null) },
                onClick = { expanded = false; browser.hide(video) },
            )
            if (remove != null) DropdownMenuItem(
                text = { Text(stringResource(R.string.playlist_remove)) },
                leadingIcon = { Icon(Icons.Outlined.RemoveCircleOutline, null) },
                onClick = { expanded = false; remove() },
            )
        }
    }
    if (reporting) DuplicateDialog(ReportKind.VIDEO, video.id) { reporting = false }
    if (assets) AssetDialog(video.id) { assets = false }
    if (adding) PlaylistDialog(video.id) { adding = false }
}

@Composable
fun VideoCard(video: Video, compact: Boolean = false, remove: (() -> Unit)? = null,
              selected: Boolean? = null, watch: () -> Unit) {
    val browser = LocalBrowser.current
    val channel = video.channel
    val byline = channel.name.ifBlank { stringResource(R.string.unknown_channel) }
    val stats = videoStats(video)
    val frame = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
    val clickable = if (selected == null) frame.clickable(onClick = watch)
        else frame.toggleable(selected, role = Role.Checkbox) { watch() }
    if (compact) {
        Row(clickable.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumbnail(video, Modifier.fillMaxWidth(.4f).widthIn(max = 220.dp))
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(video.title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(byline, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (stats.isNotEmpty()) Text(stats, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (selected == null) VideoMenu(video, remove) else Checkbox(selected, null, Modifier.padding(12.dp))
        }
        return
    }
    Column(clickable) {
        Thumbnail(video, Modifier.fillMaxWidth())
        Row(Modifier.padding(top = 6.dp)) {
            val icon = Modifier.size(48.dp).clip(CircleShape)
            Avatar(byline, channel.avatar, (if (channel.id != null && selected == null) icon.clickable {
                browser.channel(channel.id)
            } else icon).padding(5.dp))
            Column(Modifier.weight(1f).padding(start = 6.dp, top = 4.dp)) {
                Text(video.title, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOf(byline, stats).filter(String::isNotEmpty).joinToString(" · "),
                    Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (selected == null) VideoMenu(video, remove) else Checkbox(selected, null, Modifier.padding(12.dp))
        }
    }
}

// GridCells measures the actual pane after rail, insets and padding.
internal fun videoColumns(compact: Boolean = false) =
    GridCells.Adaptive(if (compact) 360.dp else 272.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VideoGrid(
    pager: Pager<Video>, modifier: Modifier = Modifier, compact: Boolean = false,
    header: (@Composable () -> Unit)? = null, empty: (@Composable () -> Unit)? = null,
    snapshot: Boolean = false, remove: ((Video) -> Unit)? = null, listId: String? = null, batch: BatchModel? = null,
) {
    val browser = LocalBrowser.current
    val window = if (snapshot) pageWindow(pager.items.size) else null
    PullToRefreshBox(pager.refreshing, { browser.refreshBrowsing(); pager.refresh() }, modifier) {
        LazyVerticalGrid(
            columns = videoColumns(compact),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp, top = 6.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 20.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (header != null) item(span = { GridItemSpan(maxLineSpan) }) { header() }
            itemsIndexed(window?.let { pager.items.take(it.limit) } ?: pager.items, key = { _, video -> video.entryId ?: video.id }) { _, video ->
                val picks = batch?.takeIf { it.selecting }
                VideoCard(video, compact, remove?.let { { it(video) } }, picks?.selected?.contains(video.pickKey)) {
                    if (picks != null) picks.toggle(video.pickKey)
                    else if (listId != null) browser.watch(video, listId)
                    else browser.openCard(video)
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                PageEnd(pager, window) {
                    if (empty != null) empty()
                    else EmptyState(Icons.Outlined.VideoLibrary, stringResource(R.string.no_videos),
                        stringResource(R.string.no_videos_tip))
                }
            }
        }
    }
}
