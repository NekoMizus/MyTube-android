package io.github.nekomizus.mytube.ui

import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.Comment
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.Player
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*
import io.github.nekomizus.mytube.player.EndMode
import io.github.nekomizus.mytube.player.PlayerSurface
import io.github.nekomizus.mytube.player.WatchModel
import io.github.nekomizus.mytube.player.rememberPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun WatchScreen(link: WatchLink, list: String?, entry: Long?, queue: Pager<Video>?, tabs: Boolean) {
    val browser = LocalBrowser.current
    val owner = watchOwner(requireNotNull(browser.playing))
    val model = viewModel<WatchModel>(owner) {
        val id = browser.activity.aliases.video(link.id)
        WatchModel(browser.api, id, browser.preview(id), browser.viewer,
            browser.session.server.providers, list, entry, link.copy(id = id))
    }
    VideoScope { WatchContent(model, queue, tabs) }
}

@Composable
private fun WatchContent(model: WatchModel, queue: Pager<Video>?, tabs: Boolean) {
    val browser = LocalBrowser.current
    val list = model.listId
    val video = model.video
    val updated = browser.downloads.assetUpdates[video?.id]
    LaunchedEffect(updated) {
        if (updated != null) model.refreshAssets(updated)
    }
    var full by rememberSaveable { mutableStateOf(false) }
    val detailsState = rememberSaveableStateHolder()
    val timeline = model.timeline
    val target = browser.playing
    val prefs = browser.preferences
    val mode = prefs.endMode(list != null)
    val related = if (video != null && (video.downloaded || browser.activity.available && !model.loading))
        recommendations(model, video.id) else null
    val ranked = remember(related?.items, browser.hidden, video?.id) {
        related?.items.orEmpty().filterNot { it.id == video?.id || it.id in browser.hidden }
    }
    val cursor = if (queue != null && model.entryId != null) remember(queue.items, queue.more, mode, model.entryId) {
        QueueCursor(queue.items, model.entryId, queue.more, mode == EndMode.REPEAT_LIST)
    } else null
    LaunchedEffect(cursor, queue?.loading, queue?.failure) {
        if (cursor?.pending == true && queue?.failure == null) queue?.loadMore()
    }
    val upcoming = if (list == null) ranked.firstOrNull() else cursor?.next
    val size = if (browser.viewer.fullSession) model.queueSize else prefs.queueSize
    val ready = model.recorded && cursor?.pending != true && related != null && !related.loading && related.failure == null
    LaunchedEffect(ready, size) {
        if (size == 0) model.stopQueue()
        else if (ready) model.queue(browser.viewer, upcoming?.takeIf { browser.supports(it.id) },
            ranked.take(size).filter { browser.supports(it.id) }, size)
    }
    DisposableEffect(browser, timeline) {
        browser.timeline = timeline
        onDispose { if (browser.timeline === timeline) browser.timeline = null }
    }
    fun advance(next: Video) {
        val currentMode = prefs.endMode(list != null)
        if (browser.playing != target || !currentMode.advances) return
        // The player can attach before the next page arrives. Check the live order
        // again when its timer fires, including changes made under the miniplayer.
        if (queue != null && model.entryId != null) {
            val live = QueueCursor(queue.items, model.entryId, queue.more, currentMode == EndMode.REPEAT_LIST)
            if (live.next?.entryId != next.entryId) return
        }
        val minimized = browser.mini
        if (list != null) browser.playEntry(next, list) else browser.watch(next)
        browser.mini = minimized
    }
    val player = rememberPlayer(model, browser.activity, ::advance) { timeline.ended = true }
    LaunchedEffect(player, mode, timeline.loop) {
        player?.repeatMode = if (mode == EndMode.LOOP && timeline.loop == null)
            Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }
    LaunchedEffect(timeline.ended, mode, upcoming) {
        if (!timeline.ended) return@LaunchedEffect
        if (!mode.advances) timeline.cancel()
        else if (list != null) {
            if (timeline.countdown?.video?.entryId != null && timeline.countdown?.video?.entryId != upcoming?.entryId) {
                timeline.cancel()
            } else if (upcoming != null) timeline.start(upcoming)
        } else if (upcoming != null) optional {
            val next = if (upcoming.downloaded) upcoming else browser.api.video(upcoming.id)
            if (next.downloaded && timeline.ended) timeline.start(next)
        }
    }
    val sponsors by produceState(emptyList<Segment>(), video?.id, video?.downloaded, prefs.sponsors) {
        value = emptyList()
        if (video?.downloaded == true) optional { value = browser.api.sponsors(video.id, prefs.sponsors) }
    }
    var casting by remember { mutableStateOf(false) }
    if (casting && player != null && video != null) {
        CastDialog(player, video.id, model.quality) { casting = false }
    }
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    LaunchedEffect(timeline.countdown != null) { if (timeline.countdown != null) panel = null }
    fun leave() {
        if (player == null || model.playbackFailed) browser.playing = null else browser.minimize()
    }
    val activity = LocalActivity.current
    val floating = (activity as? io.github.nekomizus.mytube.MainActivity)?.floating == true
    if (floating && player != null) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            PlayerSurface(player, false, true, Modifier.fillMaxSize(), false, {}, {})
            timeline.countdown?.let { Text("Next in ${it.seconds} · ${it.video.title}", color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        return
    }
    if (browser.mini && player != null && model.error == null && !model.playbackFailed) {
        MiniPlayer(player, video?.title.orEmpty(), tabs, timeline, ::advance)
        return
    }
    LaunchedEffect(model.error, model.playbackFailed) {
        if (model.error != null || model.playbackFailed) browser.mini = false
    }
    BackHandler { if (full) full = false else leave() }
    val window = activity?.window
    val phone = LocalConfiguration.current.smallestScreenWidthDp < 600
    var rotate by rememberSaveable { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    DisposableEffect(full, window) {
        val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        // Capture the entering mode. Reading the mutable flag on disposal would see the new mode.
        val immersive = full
        val landscape = rotate
        if (immersive) {
            bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(WindowInsetsCompat.Type.systemBars())
            if (landscape) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose {
            if (immersive && activity?.isChangingConfigurations == false) {
                bars?.show(WindowInsetsCompat.Type.systemBars())
                bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
                if (landscape) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
    var previouslyLocal by rememberSaveable { mutableStateOf(video?.downloaded != false) }
    LaunchedEffect(video?.downloaded) {
        if (video?.downloaded == true && !previouslyLocal) {
            browser.catalogVersion++
            previouslyLocal = true
        }
    }

    // Give empty areas a hit target so taps never reach the library underneath.
    val overlay = Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope {
        while (true) awaitPointerEvent()
    } }
    BoxWithConstraints(if (full) overlay.background(Color.Black)
        else overlay.background(MaterialTheme.colorScheme.surface).safeDrawingPadding()) {
        // Avoid unusably narrow detail panes in split screen.
        val wide = maxWidth >= 580.dp && (maxWidth > maxHeight ||
            maxWidth >= 840.dp && maxHeight < maxWidth * 1.1f)
        val detailsWidth = (maxWidth * .4f).coerceIn(300.dp, 520.dp)
        val playing = when {
            full -> Modifier.fillMaxSize()
            wide -> Modifier.width(maxWidth - detailsWidth).fillMaxHeight()
            else -> Modifier.fillMaxWidth().aspectRatio(16f / 9f)
        }
        Box(playing.background(Color.Black), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                when {
                    model.loading -> Loading()
                    model.error != null || model.playbackFailed -> Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 42.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(model.error?.let { LocalContext.current.message(it) }
                            ?: stringResource(R.string.playback_failed), style = MaterialTheme.typography.bodyMedium)
                        TextButton(model::retry) { Text(stringResource(R.string.retry), color = Gold) }
                    }
                    player != null -> PlayerSurface(player, model.playback?.captions?.isNotEmpty() == true,
                        full, Modifier.fillMaxSize(), controls = { controlsVisible = it }, fullscreen = { expanded ->
                        if (expanded) {
                            val size = player.videoSize
                            rotate = phone && video?.short != true && size.width >= size.height
                        }
                        full = expanded
                    }, timeline = timeline, sponsors = sponsors)
                    video != null -> Artwork(video.thumbnail, Modifier.fillMaxSize())
                }
                if (player != null && video != null && !model.playbackFailed && model.error == null) {
                    PlayerOverlays(player, model, video.id, sponsors, ::advance)
                }
                if (controlsVisible && player != null && timeline.countdown == null) Row(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                    Surface(color = Color.Black.copy(.52f), contentColor = Color.White, shape = CircleShape) {
                        IconButton({ panel = Panel.TOOLS }) { Icon(Icons.Outlined.Tune, "Playback tools") }
                    }
                    Surface(color = Color.Black.copy(.52f), contentColor = Color.White, shape = CircleShape) {
                        IconButton({ casting = true }) { Icon(Icons.Outlined.Cast, "Cast") }
                    }
                    FloatingButton(player)
                    if (!full) Surface(color = Color.Black.copy(.52f), contentColor = Color.White, shape = CircleShape) {
                        IconButton({ browser.playing = null }) { Icon(Icons.Rounded.Close, "Close video") }
                    }
                }
                if (!full && (controlsVisible || player == null || model.error != null || model.playbackFailed)) Box(
                    Modifier.align(Alignment.TopStart).padding(6.dp).background(Color.Black.copy(.52f), CircleShape),
                ) {
                    BackButton(::leave)
                }
            }
        }
        if (!full && video != null) {
            val details = if (wide) Modifier.width(detailsWidth).fillMaxHeight().align(Alignment.CenterEnd)
                else Modifier.fillMaxSize().padding(top = maxWidth * 9f / 16f)
            detailsState.SaveableStateProvider("details") {
                WatchDetails(model, video, player, details, related, queue, cursor) { panel = it }
            }
        }
    }
    if (panel != null && player != null && video != null) {
        PlayerPanel(panel!!, model, player, video.id) { panel = it }
    }
}

internal suspend fun optional(action: suspend () -> Unit) {
    try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // A missing optional resource must not interrupt playback.
    }
}

@Composable
private fun recommendations(model: WatchModel, id: String): Pager<Video> {
    val browser = LocalBrowser.current
    val api = browser.api
    return pager(Triple(id, model.video?.downloaded, browser.catalogVersion), "related") { offset ->
        if (!browser.viewer.fullSession) api.related(id, offset) else {
            val snapshot = api.snapshot("watch", id)
            browser.activity.resolveAliases(snapshot.aliases)
            model.uploads = snapshot.uploads
            if (model.video?.downloaded != true) return@pager Page(emptyList())
            val signals = browser.activity.signals()
            val weights = snapshot.settings.getJSONObject("weights")
            model.queueSize = weights.optInt("watch_queue_size", 1).coerceIn(0, 50)
            withContext(Dispatchers.Default) {
                Page(rank(snapshot.items, weights, signals, snapshot.current).map { it.video })
            }
        }
    }
}

@Composable
private fun WatchDetails(
    model: WatchModel, video: Video, player: Player?, modifier: Modifier, suggestions: Pager<Video>?,
    queue: Pager<Video>?, cursor: QueueCursor?, show: (Panel) -> Unit,
) {
    val browser = LocalBrowser.current
    val api = browser.api
    val viewer = browser.viewer
    val id = video.id
    var source by rememberSaveable(id) { mutableStateOf<String?>(null) }
    val metadata = model.uploads.find { it.video.id == source } ?: model.uploads.firstOrNull()
    val display = metadata?.video ?: video
    val profile = display.channel
    var reporting by rememberSaveable(id) { mutableStateOf(false) }
    if (reporting) DuplicateDialog(ReportKind.VIDEO, id) { reporting = false }
    var tab by rememberSaveable { mutableIntStateOf(R.string.up_next) }
    var adding by rememberSaveable { mutableStateOf(false) }
    val state = rememberLazyListState()
    val tabs = linkedMapOf(R.string.up_next to R.string.up_next)
    if (viewer.canComment) tabs[R.string.comments] = R.string.comments
    if (video.chapters.isNotEmpty()) tabs[R.string.chapters] = R.string.chapters
    tabs[R.string.transcript] = R.string.transcript
    val comments = if (viewer.canComment && tab == R.string.comments) pager(id, "comments", browser.downloads.assetUpdates[id] ?: 0) { api.comments(id, it) } else null
    val related = suggestions.takeIf { video.downloaded && tab == R.string.up_next }
    val visible = remember(related?.items, cursor?.next?.id, browser.hidden) {
        related?.items.orEmpty().filterNot { it.id == id || it.id == cursor?.next?.id || it.id in browser.hidden }
    }
    val window = if (viewer.fullSession) pageWindow(visible.size, id) else null

    LazyColumn(modifier, state = state, contentPadding = PaddingValues(bottom = 20.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (metadata != null) {
                    Text(stringResource(R.string.compare_uploads), style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        model.uploads.forEachIndexed { index, info ->
                            val upload = info.video
                            val site = stringResource(if (mediaProvider(upload.id) == "nico") R.string.nico else R.string.youtube)
                            val label = if (index == 0) stringResource(R.string.retained_upload) else upload.channel.name
                            FilterChip(metadata == info, { source = upload.id }, { Text("$label · $site · ${upload.id}") })
                        }
                    }
                    Text(stringResource(R.string.retained_message), style = MaterialTheme.typography.bodySmall)
                }
                Text(display.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (queue != null && cursor != null && model.listId != null) {
                    QueueControls(queue, cursor, !video.downloaded || model.error != null || model.playbackFailed) {
                        browser.playEntry(it, model.listId)
                    }
                }
                val stats = listOfNotNull(videoStats(display).ifEmpty { null },
                    metadata?.likes?.let { pluralStringResource(R.plurals.source_likes, it.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), it) },
                    metadata?.comments?.let { pluralStringResource(R.plurals.source_comments, it.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), it) }).joinToString(" · ")
                if (stats.isNotBlank()) Text(stats, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.weight(1f).heightIn(min = 48.dp).clickable(enabled = profile.id != null) {
                            profile.id?.let(browser::channel)
                        }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Avatar(profile.name, profile.avatar, Modifier.size(40.dp))
                        Column { ChannelName(profile); ChannelDetails(profile) }
                    }
                    profile.id?.let { SubscribeButton(it) }
                }
                if (!video.downloaded && model.error == null) {
                    if (viewer.canDownload && !browser.supports(id)) Text(stringResource(R.string.provider_missing))
                    else if (viewer.canDownload) {
                        Text(stringResource(R.string.not_ready), style = MaterialTheme.typography.bodyMedium)
                        MainButton(
                            when (model.jobState) {
                                "queued" -> R.string.download_queued
                                "running" -> R.string.downloading
                                "failed" -> R.string.retry_download
                                else -> R.string.download_video
                            }, model.loading, action = model::download,
                        )
                    } else Text(stringResource(R.string.no_download_access))
                }
                if (video.downloaded) {
                    browser.session.device?.let { DeviceAction(it, video, model.quality) }
                    Actions(model, id, show) { adding = true }
                } else WatchAction(Icons.Outlined.WatchLater, stringResource(
                    if (id in browser.activity.saved) R.string.remove_later else R.string.save_later
                )) { browser.activity.toggleSaved(id, video) }
                if (viewer.fullSession) WatchAction(Icons.Outlined.ContentCopy, stringResource(R.string.duplicate_action)) {
                    reporting = true
                }
                key(display.id) {
                    display.description?.let { Description(it) }
                    if (metadata != null && metadata.tags.isNotEmpty()) Description(metadata.tags.joinToString(" · "))
                }
                if (video.downloaded) OutlinedButton({
                    tab = R.string.transcript
                    state.requestScrollToItem(1)
                }, enabled = player != null) {
                    Text("Show transcript")
                }
            }
        }
        if (video.downloaded) item {
            Choices(tabs, tab) { tab = it }
        }
        if (tab == R.string.transcript && player != null) item { Transcript(model, player) }
        if (video.downloaded && comments != null) {
            item { PrivateComments(id) }
            items(comments.items) { CommentRow(it) }
            item { PageEnd(comments, feed = false) { EmptyState(Icons.AutoMirrored.Outlined.Comment, stringResource(R.string.no_comments)) } }
        }
        if (related != null) {
            items(window?.let { visible.take(it.limit) } ?: visible, key = { it.id }) { item ->
                Box(Modifier.padding(horizontal = 12.dp)) {
                    VideoCard(item, compact = true) { browser.watch(item) }
                }
            }
            item { PageEnd(related, window, isEmpty = visible.isEmpty()) { EmptyState(Icons.Outlined.VideoLibrary, stringResource(R.string.no_related)) } }
        }
        if (tab == R.string.chapters) items(video.chapters) { chapter ->
            ListItem(
                headlineContent = { Text(chapter.title) },
                leadingContent = { Text(durationLabel(chapter.startMs / 1000), color = MaterialTheme.colorScheme.primary) },
                modifier = Modifier.clickable { player?.seekTo(chapter.startMs) },
            )
        }
    }
    if (adding) PlaylistDialog(id) { adding = false }
}

@Composable
private fun Actions(model: WatchModel, id: String, show: (Panel) -> Unit, add: () -> Unit) {
    val browser = LocalBrowser.current
    val history = browser.activity
    val liked = id in history.liked
    val saved = id in history.saved
    var updating by rememberSaveable { mutableStateOf(false) }
    if (updating) AssetDialog(id) { updating = false }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WatchAction(Icons.Outlined.Tune, "Playback") { show(Panel.TOOLS) }
        WatchAction(Icons.Outlined.Share, "Share") { show(Panel.SHARE) }
        if (browser.viewer.fullSession) WatchAction(Icons.Outlined.ContentCut, "Clip") { show(Panel.CLIP) }
        WatchAction(if (liked) Icons.Rounded.ThumbUp else Icons.Outlined.ThumbUp,
            stringResource(if (liked) R.string.liked_action else R.string.like)) { history.toggleLike(id) }
        val disliked = id in history.disliked
        WatchAction(if (disliked) Icons.Rounded.ThumbDown else Icons.Outlined.ThumbDown,
            if (disliked) "Disliked" else "Dislike") { history.toggleDislike(id) }
        WatchAction(if (saved) Icons.Rounded.WatchLater else Icons.Outlined.WatchLater,
            stringResource(if (saved) R.string.saved else R.string.watch_later)) { history.toggleSaved(id) }
        if (browser.viewer.canEditPlaylists) {
            WatchAction(Icons.AutoMirrored.Rounded.PlaylistAdd, stringResource(R.string.save), add)
        }
        if (browser.viewer.canDownload && browser.supports(id)) {
            WatchAction(Icons.Outlined.Refresh, stringResource(R.string.asset_actions)) { updating = true }
        }
        val links = model.playback
        if (links != null && links.sources.size > 1) {
            val original = stringResource(R.string.original)
            val options = links.sources.map { source -> source.height?.let { "${it}p" } ?: original }
            TrackMenu(Icons.Outlined.HighQuality, R.string.quality, options, model.quality) { model.quality = it }
        }
        if (links != null && links.audio.isNotEmpty()) {
            val options = listOf(stringResource(R.string.original)) + links.audio.map {
                Locale.forLanguageTag(it.language).displayLanguage.ifBlank { it.language }
            }
            TrackMenu(Icons.Outlined.Audiotrack, R.string.audio_track, options, model.dub + 1) { model.dub = it - 1 }
        }
    }
}

@Composable
private fun WatchAction(icon: ImageVector, title: String, action: () -> Unit) {
    FilledTonalButton(action, contentPadding = PaddingValues(horizontal = 14.dp),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface)) {
        Icon(icon, null, Modifier.size(19.dp))
        Spacer(Modifier.width(6.dp))
        Text(title)
    }
}

@Composable
private fun TrackMenu(icon: ImageVector, title: Int, labels: List<String>, index: Int, change: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        WatchAction(icon, labels[index]) { expanded = true }
        DropdownMenu(expanded, { expanded = false }) {
            Text(stringResource(title), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            labels.forEachIndexed { i, label ->
                DropdownMenuItem(text = { Text(label) }, onClick = { change(i); expanded = false },
                    trailingIcon = { if (i == index) Icon(Icons.Rounded.Check, null) })
            }
        }
    }
}

@Composable
fun CommentRow(comment: Comment) {
    val author = comment.author.ifBlank { stringResource(R.string.anonymous) }
    Row(Modifier.padding(start = if (comment.reply) 52.dp else 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Avatar(author, comment.avatar, Modifier.size(32.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(author, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(comment.text, style = MaterialTheme.typography.bodyMedium)
            if (comment.likes > 0) Text(stringResource(R.string.likes_count, comment.likes.toString()),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
