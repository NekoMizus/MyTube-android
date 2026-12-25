package io.github.nekomizus.mytube.ui

import android.net.Uri
import androidx.core.net.toUri
import android.content.Context
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.*
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.ImageLoader
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.SessionState
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private data class Tab(val route: String, val title: Int, val icon: ImageVector)

private val tabs = listOf(
    Tab("home", R.string.home, Icons.Rounded.Home),
    Tab("shorts", R.string.shorts, Icons.Rounded.SlowMotionVideo),
    Tab("channels", R.string.channels, Icons.Outlined.Subscriptions),
    Tab("playlists", R.string.playlists, Icons.AutoMirrored.Filled.PlaylistPlay),
    Tab("you", R.string.you, Icons.Outlined.AccountCircle),
)

enum class Collection(val label: Int, val hint: Int, val icon: ImageVector) {
    HISTORY(R.string.history, R.string.empty_history, Icons.Rounded.History),
    SAVED(R.string.watch_later, R.string.empty_saved, Icons.Outlined.WatchLater),
    LIKED(R.string.liked, R.string.empty_liked, Icons.Outlined.ThumbUp),
}

class Browser(
    val session: SessionState.Online,
    private val context: Context,
    private val current: MutableState<String?>,
    private val minimized: MutableState<Boolean>,
    val nav: NavHostController,
    val images: ImageLoader,
    val activity: ActivityStore,
    private val snackbar: SnackbarHostState,
    private val scope: CoroutineScope,
    continuous: MutableState<Boolean>,
) {
    val preferences = Preferences(activity, continuous)
    internal val discovery = Discovery(session.api, activity.available, preferences)
    val alerts = Alerts(session.api)

    fun refreshBrowsing() {
        if (!activity.available) return
        scope.launch { discovery.refresh() }
        scope.launch { optional { alerts.navigation(activity) } }
        if (activity.connected) scope.launch { refreshSync() }
    }
    internal var timeline: io.github.nekomizus.mytube.player.Timeline? = null
    var playing by current
    var mini by minimized
    var hidden by mutableStateOf(emptySet<String>())
    fun attempt(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message(context.message(e))
            }
        }
    }
    fun hide(video: Video) = attempt {
        api.http.request(api.instance.api("exclusions"), "POST",
            JSONObject().put("kind", "video").put("target", video.id).put("label", video.title.take(150)))
        hidden += video.id
        catalogVersion++
        message("Hidden from recommendations")
    }
    val api get() = session.api
    val viewer get() = session.viewer
    var clipVersion by mutableIntStateOf(0)
    internal val downloads get() = session.downloads
    var playlistVersion by downloads::playlistVersion
    var catalogVersion by downloads::catalogVersion
    private val previews = android.util.LruCache<String, Video>(24)
    fun preview(id: String): Video? = previews.get(id)

    fun open(route: String) {
        timeline?.cancel()
        if (playing != null) minimize()
        nav.navigate(route) { launchSingleTop = true }
    }
    fun minimize() {
        if (preferences.mini && nav.currentDestination?.route?.startsWith("shorts") != true) mini = true else playing = null
    }
    fun shorts(id: String? = null) {
        playing = null
        open(if (id == null) "shorts" else "shorts/${Uri.encode(id)}")
    }
    fun back() { timeline?.cancel(); nav.navigateUp() }
    fun channel(id: String) = open("channel/${Uri.encode(id)}")
    fun playlist(id: String) = open("playlist/${Uri.encode(id)}")
    fun watch(link: WatchLink) {
        timeline?.cancel()
        preferences.playAll = false
        // Reopening the same link must check that the clip still exists and reapply its start.
        playing = Uri.Builder().path(link.id).apply {
            link.clip?.let { appendQueryParameter("clip", it) }
            link.startMs?.let { appendQueryParameter("startMs", it.toString()) }
            appendQueryParameter("open", android.os.SystemClock.elapsedRealtimeNanos().toString())
        }.build().toString()
        mini = false
    }
    fun watch(id: String) {
        timeline?.cancel()
        preferences.playAll = false
        playing = Uri.encode(id)
        mini = false
    }
    fun watch(video: Video, list: String? = null, playAll: Boolean = false) {
        timeline?.cancel()
        previews.put(video.id, video)
        preferences.playAll = playAll
        playing = Uri.encode(video.id) + if (list != null) {
            "/${Uri.encode(list)}/${video.entry}?open=${android.os.SystemClock.elapsedRealtimeNanos()}"
        } else ""
        mini = false
    }

    fun playEntry(video: Video, list: String) = watch(video, list, preferences.playAll)

    fun message(text: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(text)
        }
    }
}

val LocalBrowser = staticCompositionLocalOf<Browser> { error("Missing signed-in session") }

@Composable
fun LibraryApp(
    session: SessionState.Online, signOut: (Boolean) -> Unit,
    incoming: IncomingLink?, consume: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val nav = rememberNavController()
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val current = rememberSaveable { mutableStateOf<String?>(null) }
    val minimized = rememberSaveable { mutableStateOf(false) }
    val continuous = rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(current.value) {
        if (current.value == null) continuous.value = false
    }
    val browser = remember(session, nav) {
        val images = ImageLoader.Builder(context).okHttpClient(network).diskCache(null).build()
        val activity = ActivityStore(context, session.server.instance, session.viewer)
        Browser(session, context, current, minimized, nav, images, activity, snack, scope, continuous)
    }
    DisposableEffect(browser) { onDispose { browser.images.shutdown() } }
    LaunchedEffect(session) { session.notice?.let(browser::message) }
    LaunchedEffect(browser, incoming) {
        val link = incoming?.resolve(browser.api.instance)
        if (incoming != null) {
            consume()
            when {
                link == null -> browser.message("Unsupported video link for this instance")
                !session.viewer.canWatch -> browser.message(context.getString(R.string.error_watch))
                else -> {
                    if (nav.currentDestination?.route == "device") nav.popBackStack()
                    browser.watch(link)
                }
            }
        }
    }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val selected = tabs.firstOrNull { it.route == route }
    val shorts = route?.startsWith("shorts") == true
    val size = LocalWindowInfo.current.containerSize
    val rail = with(LocalDensity.current) { size.width.toDp() >= 680.dp && size.height.toDp() >= 440.dp }
    val showTabs = !shorts && selected != null && session.viewer.canWatch
    fun select(tab: Tab) {
        if (tab != selected) snack.currentSnackbarData?.dismiss()
        browser.timeline?.cancel()
        if (tab.route == "shorts") browser.shorts()
        else if (tab != selected) nav.navigate(tab.route) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    AccountUpdates(browser)
    val preferences = browser.preferences
    val covered = browser.playing != null && !browser.mini
    MyTubeTheme(if (preferences.system) isSystemInDarkTheme() else preferences.dark) {
        CompositionLocalProvider(LocalBrowser provides browser) {
            Scaffold(
                modifier = if (covered) Modifier.fillMaxSize().clearAndSetSemantics { } else Modifier.fillMaxSize(),
                contentWindowInsets = if (shorts) WindowInsets(0) else WindowInsets.safeDrawing,
                snackbarHost = { if (!covered) SnackbarHost(snack, Modifier.padding(bottom = if (browser.playing == null) 0.dp else 78.dp)) },
                bottomBar = {
                    if (showTabs && !rail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp,
                            windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                        ) {
                            tabs.forEach { tab ->
                                NavigationBarItem(
                                    selected = tab == selected,
                                    icon = { Icon(tab.icon, null) },
                                    label = { Text(stringResource(tab.title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    colors = NavigationBarItemDefaults.colors(
                                        indicatorColor = Gold, selectedIconColor = Ink,
                                        selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                    ),
                                    onClick = { select(tab) },
                                )
                            }
                        }
                    }
                },
            ) { padding ->
                Row(Modifier.padding(padding).consumeWindowInsets(padding)
                    .padding(bottom = if (browser.mini && browser.playing != null) 78.dp else 0.dp)) {
                    if (showTabs && rail) NavigationRail(windowInsets = WindowInsets(0)) {
                        tabs.forEach { tab ->
                            NavigationRailItem(
                                selected = tab == selected, onClick = { select(tab) },
                                icon = { Icon(tab.icon, null) },
                                label = { Text(stringResource(tab.title), maxLines = 1) },
                                colors = NavigationRailItemDefaults.colors(indicatorColor = Gold, selectedIconColor = Ink),
                            )
                        }
                    }
                    NavHost(nav, startDestination = if (session.viewer.canWatch) "home" else "you") {
                        composable("home") { HomeScreen() }
                        composable("search") { SearchScreen() }
                        composable("channels") { ChannelsScreen() }
                        composable("channel/{id}") { ChannelScreen(it.arguments!!.getString("id")!!) }
                        composable("playlists") { PlaylistsScreen() }
                        composable("playlist/{id}") { PlaylistScreen(it.arguments!!.getString("id")!!) }
                        composable("you") { ProfileScreen(signOut) }
                        composable("clips") { ClipsScreen() }
                        composable("downloaded") { DownloadedScreen() }
                        composable("device") {
                            session.device?.let { DeviceScreen(it, browser::back) }
                        }
                        composable("downloads") { DownloadsScreen() }
                        composable("collection/{name}") { CollectionScreen(Collection.valueOf(it.arguments!!.getString("name")!!)) }
                        composable("settings") { SettingsScreen(signOut) }
                        Section.entries.forEach { section ->
                            composable("settings/${section.name}") { ManagementScreen(section) }
                        }
                        composable("preferences") { RecommendationSettings() }
                        composable("inbox") { InboxScreen() }
                        composable("uploads") { UploadsScreen() }
                        composable("shorts") { ShortsScreen(null) }
                        composable("shorts/{id}") { ShortsScreen(it.arguments!!.getString("id")) }
                    }
                }
            }
            browser.playing?.let { target ->
                val uri = "/$target".toUri()
                val parts = uri.pathSegments
                val list = parts.getOrNull(1)
                // Keep the ordered pages across video changes, and release them on leaving the list.
                val queue = if (list == null) null else key(list) {
                    val pages = viewModel<Pager<Video>>(
                        watchOwner("playlist/$list"), key = "queue",
                    ) { Pager() }
                    LaunchedEffect(pages, browser.playlistVersion) {
                        pages.attach(list, browser.playlistVersion) { session.api.playlist(list, it) }
                    }
                    pages
                }
                key(target) {
                    val link = WatchLink(parts.first(), uri.getQueryParameter("clip"),
                        uri.getQueryParameter("startMs")?.toLongOrNull())
                    WatchScreen(link, list, parts.getOrNull(2)?.toLongOrNull(), queue, showTabs && !rail)
                }
            }
            DownloadProgress()
            StorageProgress()
            if (covered) Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
                SnackbarHost(snack)
            }
        }
    }
}

@Composable
fun Header(
    title: String? = null, back: Boolean = false, search: Boolean = true, actions: @Composable RowScope.() -> Unit = {},
) {
    val browser = LocalBrowser.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = if (back) 4.dp else 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (back) BackButton(browser::back)
        if (title == null) Brand(Modifier.weight(1f))
        else Text(title, Modifier.weight(1f).padding(start = if (back) 4.dp else 0.dp),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
        if (search) ActionIcon(Icons.Rounded.Search, R.string.search) { browser.open("search") }
    }
}
