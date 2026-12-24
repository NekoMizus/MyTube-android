package io.github.nekomizus.mytube.ui

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.*
import coil.ImageLoader
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.SessionState
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private data class Tab(val route: String, val title: Int, val icon: ImageVector)

private val tabs = listOf(
    Tab("home", R.string.home, Icons.Rounded.Home),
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
    val nav: NavHostController,
    val images: ImageLoader,
    val activity: ActivityStore,
    private val snackbar: SnackbarHostState,
    private val scope: CoroutineScope,
) {
    val api get() = session.api
    val viewer get() = session.viewer
    var playlistVersion by mutableIntStateOf(0)
    var catalogVersion by mutableIntStateOf(0)
    private val previews = android.util.LruCache<String, Video>(24)
    fun preview(id: String): Video? = previews.get(id)

    fun open(route: String) = nav.navigate(route) { launchSingleTop = true }
    fun back() { nav.navigateUp() }
    fun channel(id: String) = open("channel/${Uri.encode(id)}")
    fun playlist(id: String) = open("playlist/${Uri.encode(id)}")
    fun watch(id: String) = open("watch/${Uri.encode(id)}")
    fun watch(video: Video, list: String? = null, position: Int = 0, replace: Boolean = false) {
        previews.put(video.id, video)
        val target = "watch/${Uri.encode(video.id)}" +
            if (list != null) "?list=${Uri.encode(list)}&position=$position" else ""
        nav.navigate(target) {
            if (replace) popUpTo(nav.currentDestination!!.id) { inclusive = true }
        }
    }

    fun message(text: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(text)
        }
    }
}

val LocalBrowser = staticCompositionLocalOf<Browser> { error("Missing signed-in session") }

@Composable
fun LibraryApp(session: SessionState.Online, signOut: (Boolean) -> Unit) {
    val context = LocalContext.current.applicationContext
    val nav = rememberNavController()
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val browser = remember(session, nav) {
        val images = ImageLoader.Builder(context).okHttpClient(network).diskCache(null).build()
        val activity = ActivityStore(context, session.server.instance, session.viewer)
        Browser(session, nav, images, activity, snack, scope)
    }
    DisposableEffect(browser) { onDispose { browser.images.shutdown() } }
    LaunchedEffect(session) { session.notice?.let(browser::message) }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val selected = tabs.firstOrNull { it.route == route }
    val watch = route?.startsWith("watch/") == true

    CompositionLocalProvider(LocalBrowser provides browser) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = if (watch) WindowInsets(0) else WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snack) },
            bottomBar = {
                if (selected != null && session.viewer.canWatch) {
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
                                onClick = {
                                    if (tab != selected) nav.navigate(tab.route) {
                                        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            NavHost(
                nav, startDestination = if (session.viewer.canWatch) "home" else "you",
                modifier = Modifier.padding(padding).consumeWindowInsets(padding),
            ) {
                composable("home") { HomeScreen() }
                composable("search") { SearchScreen() }
                composable("channels") { ChannelsScreen() }
                composable("channel/{id}") { ChannelScreen(it.arguments!!.getString("id")!!) }
                composable("playlists") { PlaylistsScreen() }
                composable("playlist/{id}") { PlaylistScreen(it.arguments!!.getString("id")!!) }
                composable("you") { ProfileScreen(signOut) }
                composable("downloads") { DownloadsScreen() }
                composable("collection/{name}") { CollectionScreen(Collection.valueOf(it.arguments!!.getString("name")!!)) }
                composable("watch/{id}?list={list}&position={position}") {
                    val args = it.arguments!!
                    WatchScreen(args.getString("id")!!, args.getString("list"), args.getString("position")?.toIntOrNull() ?: 0)
                }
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
