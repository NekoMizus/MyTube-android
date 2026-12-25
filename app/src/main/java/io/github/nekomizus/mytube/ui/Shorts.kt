package io.github.nekomizus.mytube.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Comment
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.Player
import io.github.nekomizus.mytube.MainActivity
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*
import io.github.nekomizus.mytube.player.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ShortsScreen(initial: String?) {
    val browser = LocalBrowser.current
    val api = browser.api
    val list = pager(initial.orEmpty(), "shorts") { offset ->
        if (browser.viewer.fullSession) {
            val rows = api.http.request(api.instance.api("shorts").query("v" to initial?.takeUnless { it.startsWith("nv:") })).data
            val items = rows.getJSONArray("videos").mapItems(api.instance::card)
            val selected = rows.text("selected") ?: initial
            val extra = if (selected != null && items.none { it.id == selected }) listOf(api.video(selected)) else emptyList()
            Page(extra + items.sortedByDescending { it.id == selected })
        } else {
            val page = api.videos(offset, Filter.SHORTS)
            val first = if (initial != null && offset == 0) listOf(api.video(initial)) else emptyList()
            Page(first + page.items.filterNot { it.id == initial }, page.next)
        }
    }
    val window = if (browser.viewer.fullSession) pageWindow(list.items.size, initial) else null
    val state = rememberPagerState { minOf(window?.limit ?: Int.MAX_VALUE, list.items.size) }
    val scope = rememberCoroutineScope()
    val floating = (LocalActivity.current as? MainActivity)?.floating == true
    val route by browser.nav.currentBackStackEntryFlow.collectAsState(browser.nav.currentBackStackEntry)
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            if (list.items.isEmpty()) {
                PageEnd(list) { EmptyState(Icons.Outlined.VideoLibrary, "No Shorts available") }
            } else VerticalPager(state, Modifier.fillMaxSize(), userScrollEnabled = !floating) { index ->
                val video = list.items[index]
                if (index == state.settledPage && browser.playing == null &&
                    route?.destination?.route?.startsWith("shorts") == true) {
                    LaunchedEffect(index, state.pageCount, browser.discovery.infinite) {
                        if (browser.discovery.infinite && index + 2 >= state.pageCount && list.failure == null) {
                            if (window?.more == true) window.advance() else if (list.more) list.loadMore()
                        }
                    }
                    key(video.id) {
                        VideoScope {
                            ShortPlayer(video, state.pageCount > 1) {
                                scope.launch {
                                    if (index + 1 < state.pageCount) state.animateScrollToPage(index + 1)
                                    else if (state.pageCount > 1) state.scrollToPage(0)
                                }
                            }
                        }
                    }
                } else Artwork(video.thumbnail, Modifier.fillMaxSize())
            }
            if (!floating && state.pageCount > 0 && state.settledPage == state.pageCount - 1 &&
                (!browser.discovery.infinite || list.failure != null)) {
                Surface(Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 64.dp),
                    color = Color.Black.copy(.7f), contentColor = Color.White, shape = MaterialTheme.shapes.large) {
                    PageEnd(list, window)
                }
            }
            if (!floating) Row(Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                BackButton(browser::back)
                Text("Shorts", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                val prefs = browser.preferences
                FilterChip(prefs.scroll, { prefs.scroll = !prefs.scroll }, { Text("Auto-scroll", color = if (prefs.scroll) Ink else Color.White) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Gold, containerColor = Color.Black.copy(.5f)))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShortPlayer(video: Video, multiple: Boolean, next: () -> Unit) {
    val browser = LocalBrowser.current
    val store = browser.activity
    val id = video.id
    val model = viewModel<WatchModel> {
        WatchModel(browser.api, id, video, browser.viewer, browser.session.server.providers)
    }
    val auto = multiple && browser.preferences.scroll
    var comments by remember { mutableStateOf(false) }
    val player = rememberPlayer(model, store) { if (auto && !comments) next() }
    val liked = id in store.liked
    val saved = id in store.saved
    var pulse by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(true) }
    var progress by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val floating = (LocalActivity.current as? MainActivity)?.floating == true
    LaunchedEffect(player, auto, comments) {
        if (player == null) return@LaunchedEffect
        player.repeatMode = if (auto && !comments) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
        while (true) {
            playing = player.playWhenReady
            if (player.duration > 0) progress = player.currentPosition.toFloat() / player.duration
            delay(250)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            model.error != null || model.playbackFailed -> EmptyState(Icons.Outlined.ErrorOutline,
                model.error?.let { LocalContext.current.message(it) } ?: stringResource(R.string.playback_failed),
                action = model::retry)
            player != null -> {
                PlayerSurface(player, false, true, Modifier.fillMaxSize(), false, {}, {})
                if (!floating) {
                    Box(Modifier.fillMaxSize().pointerInput(player) {
                        detectTapGestures(onTap = { if (player.playWhenReady) player.pause() else player.play() },
                            onDoubleTap = {
                                if (id !in store.liked) store.toggleLike(id)
                                pulse++
                            })
                    })
                    if (pulse > 0) {
                        Icon(Icons.Rounded.Favorite, "Liked", Modifier.size(90.dp), tint = Gold)
                        LaunchedEffect(pulse) { delay(600); pulse = 0 }
                    } else if (!playing) Icon(Icons.Rounded.PlayArrow, "Paused", Modifier.size(72.dp))
                }
            }
            model.loading || model.video?.downloaded == true -> Loading()
            browser.viewer.canDownload && !browser.supports(id) -> Text(stringResource(R.string.provider_missing))
            browser.viewer.canDownload -> Button(model::download) { Text(stringResource(R.string.download_video)) }
            else -> Text(stringResource(R.string.no_download_access))
        }
        if (!floating) {
            Column(Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(end = 8.dp, bottom = 120.dp)
                .background(Color.Black.copy(.46f), CircleShape)) {
                IconButton({ store.toggleLike(id) }) {
                    Icon(if (liked) Icons.Rounded.ThumbUp else Icons.Outlined.ThumbUp, if (liked) "Unlike" else "Like")
                }
                IconButton({ store.toggleSaved(id, video) }) {
                    Icon(if (saved) Icons.Rounded.WatchLater else Icons.Outlined.WatchLater, "Watch later")
                }
                if (browser.viewer.canComment) IconButton({ comments = true }) {
                    Icon(Icons.AutoMirrored.Outlined.Comment, "Comments")
                }
                IconButton({ browser.watch(video) }) { Icon(Icons.Outlined.OndemandVideo, "Watch as video") }
                if (player != null) FloatingButton(player)
            }
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(.8f))))
                .safeDrawingPadding().padding(horizontal = 16.dp)) {
                Text(video.channel.name, style = MaterialTheme.typography.titleMedium)
                Text(video.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (player != null) Slider(dragging ?: progress, { dragging = it }, onValueChangeFinished = {
                    if (player.duration > 0) player.seekTo(((dragging ?: progress) * player.duration).toLong())
                    dragging = null
                }) else Spacer(Modifier.height(16.dp))
            }
        }
    }
    if (comments) ModalBottomSheet({ comments = false }) {
        val page = pager(id, "comments") { browser.api.comments(id, it) }
        LazyColumn(Modifier.fillMaxHeight(.75f)) {
            item { PrivateComments(id) }
            items(page.items) { CommentRow(it) }
            item { PageEnd(page, feed = false) }
        }
    }
}
