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
import io.github.nekomizus.mytube.player.PlayerSurface
import io.github.nekomizus.mytube.player.WatchModel
import io.github.nekomizus.mytube.player.rememberPlayer
import java.util.Locale

@Composable
fun WatchScreen(id: String, list: String?, position: Int, tabs: Boolean) = VideoScope {
    WatchContent(id, list, position, tabs)
}

@Composable
private fun WatchContent(id: String, list: String?, position: Int, tabs: Boolean) {
    val browser = LocalBrowser.current
    val model = viewModel<WatchModel> { WatchModel(browser.api, id, browser.preview(id), list, position) }
    val video = model.video
    var full by rememberSaveable { mutableStateOf(false) }
    val detailsState = rememberSaveableStateHolder()
    val player = rememberPlayer(model, browser.activity) {
        if (browser.preferences.autoplay) model.next?.takeIf { it.downloaded }?.let {
            val minimized = browser.mini
            browser.watch(it, list, position + 1)
            browser.mini = minimized
        }
    }
    fun leave() {
        if (player == null || model.playbackFailed) browser.playing = null else browser.minimize()
    }
    val activity = LocalActivity.current
    val floating = (activity as? io.github.nekomizus.mytube.MainActivity)?.floating == true
    if (floating && player != null) {
        PlayerSurface(player, false, true, Modifier.fillMaxSize().background(Color.Black), false, {}, {})
        return
    }
    if (browser.mini && player != null && model.error == null && !model.playbackFailed) {
        MiniPlayer(player, video?.title.orEmpty(), tabs)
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
        val wide = maxWidth > maxHeight || maxWidth >= 760.dp
        val playing = when {
            full -> Modifier.fillMaxSize()
            wide -> Modifier.fillMaxWidth(.57f).fillMaxHeight()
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
                        full, Modifier.fillMaxSize(), controls = { controlsVisible = it }) { expanded ->
                        if (expanded) {
                            val size = player.videoSize
                            rotate = phone && video?.short != true && size.width >= size.height
                        }
                        full = expanded
                    }
                    video != null -> Artwork(video.thumbnail, Modifier.fillMaxSize())
                }
                if (controlsVisible && player != null) Row(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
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
            val details = if (wide) Modifier.fillMaxWidth(.43f).fillMaxHeight().align(Alignment.CenterEnd)
                else Modifier.fillMaxSize().padding(top = maxWidth * 9f / 16f)
            detailsState.SaveableStateProvider("details") {
                WatchDetails(model, video, player, details) { next ->
                    browser.watch(next, list, position + 1)
                }
            }
        }
    }
}

@Composable
private fun WatchDetails(model: WatchModel, video: Video, player: Player?, modifier: Modifier, playNext: (Video) -> Unit) {
    val browser = LocalBrowser.current
    val api = browser.api
    val profile = video.channel
    val viewer = browser.viewer
    val id = video.id
    var tab by rememberSaveable { mutableIntStateOf(R.string.up_next) }
    var adding by rememberSaveable { mutableStateOf(false) }
    val state = rememberLazyListState()
    val tabs = linkedMapOf(R.string.up_next to R.string.up_next)
    if (viewer.canComment) tabs[R.string.comments] = R.string.comments
    if (video.chapters.isNotEmpty()) tabs[R.string.chapters] = R.string.chapters
    val comments = if (tab == R.string.comments) pager(id, "comments") { api.comments(id, it) } else null
    val related = if (tab == R.string.up_next && video.downloaded) pager(id to browser.catalogVersion, "related") {
        if (!viewer.fullSession) api.related(id, it) else {
            val snapshot = api.snapshot("watch", id)
            val signals = browser.activity.signals()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                Page(rank(snapshot.items, snapshot.settings.getJSONObject("weights"), signals, snapshot.current).map { it.video })
            }
        }
    } else null

    LazyColumn(modifier, state = state, contentPadding = PaddingValues(bottom = 20.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(video.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                val stats = videoStats(video)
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
                    if (viewer.canDownload) {
                        Text(stringResource(R.string.not_ready), style = MaterialTheme.typography.bodyMedium)
                        MainButton(
                            when (model.jobState) {
                                "queued" -> R.string.download_queued
                                "running" -> R.string.downloading
                                else -> R.string.download_video
                            }, model.loading, action = model::download,
                        )
                    } else Text(stringResource(R.string.no_download_access))
                }
                if (video.downloaded) Actions(model, id) { adding = true }
                else WatchAction(Icons.Outlined.WatchLater, stringResource(
                    if (id in browser.activity.saved) R.string.remove_later else R.string.save_later
                )) { browser.activity.toggleSaved(id, video) }
                video.description?.let { Description(it) }
            }
        }
        model.next?.let { next ->
            item {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(stringResource(R.string.playlist_next), fontWeight = FontWeight.Bold)
                    VideoCard(next, compact = true) { playNext(next) }
                }
            }
        }
        if (video.downloaded) item {
            Choices(tabs, tab) { tab = it }
        }
        if (video.downloaded && comments != null) {
            item { PrivateComments(id) }
            items(comments.items) { CommentRow(it) }
            item { PageEnd(comments) { EmptyState(Icons.AutoMirrored.Outlined.Comment, stringResource(R.string.no_comments)) } }
        }
        if (related != null) {
            items(related.items.filterNot { it.id == model.next?.id || it.id in browser.hidden }) { item ->
                Box(Modifier.padding(horizontal = 12.dp)) {
                    VideoCard(item, compact = true) { browser.watch(item) }
                }
            }
            item { PageEnd(related) { EmptyState(Icons.Outlined.VideoLibrary, stringResource(R.string.no_related)) } }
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
private fun Actions(model: WatchModel, id: String, add: () -> Unit) {
    val browser = LocalBrowser.current
    val history = browser.activity
    val liked = id in history.liked
    val saved = id in history.saved
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
