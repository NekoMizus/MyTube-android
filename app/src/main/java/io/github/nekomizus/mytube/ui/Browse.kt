package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.Channel
import io.github.nekomizus.mytube.data.Filter
import io.github.nekomizus.mytube.data.Page
import io.github.nekomizus.mytube.data.watchLink
import kotlinx.coroutines.CancellationException
import java.text.NumberFormat

@Composable
fun <T> Choices(options: Map<T, Int>, selected: T, choose: (T) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (option, label) ->
            FilterChip(
                selected = option == selected, onClick = { choose(option) }, border = null,
                label = { Text(stringResource(label), fontWeight = FontWeight.Medium) },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = colors.surfaceContainer, selectedContainerColor = colors.onSurface,
                    labelColor = colors.onSurface, selectedLabelColor = colors.surface,
                ),
            )
        }
    }
}

@Composable
fun HomeScreen() {
    val browser = LocalBrowser.current
    val api = browser.api
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    val active = filter

    Column {
        Header {
            InboxButton()
            if (browser.viewer.canDownload) ActionIcon(Icons.Outlined.FileDownload, R.string.queue) {
                browser.open("downloads")
            }
        }
        Choices(linkedMapOf(Filter.ALL to R.string.all, Filter.DOWNLOADED to R.string.on_server,
            Filter.YOUTUBE to R.string.youtube, Filter.NICO to R.string.nico), active) {
            filter = it
        }
        if (active == Filter.ALL && browser.viewer.fullSession) Recommendations()
        else key(active) {
            VideoGrid(pager(active to browser.catalogVersion) { api.videos(it, active) }, Modifier.weight(1f).fillMaxWidth())
        }
    }
}

@Composable
fun SearchScreen() {
    val browser = LocalBrowser.current
    val api = browser.api
    val focus = LocalFocusManager.current
    val request = remember { FocusRequester() }
    var input by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var provider by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }
    fun search() {
        val term = input.trim()
        if (term.isEmpty()) return
        if (term.startsWith("https://", true) || term.startsWith("http://", true)) {
            val id = api.instance.watchLink(term)
            if (id == null) {
                error = R.string.unsupported_video_link
                return
            }
            focus.clearFocus()
            input = ""
            query = ""
            browser.watch(id)
            return
        }
        if (term.codePointCount(0, term.length) > 200) {
            error = R.string.query_limit
            return
        }
        browser.activity.searched(term)
        query = term
        focus.clearFocus()
    }
    LaunchedEffect(Unit) { if (query.isEmpty()) request.requestFocus() }
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            BackButton(browser::back)
            TextField(
                input, { input = it; error = null }, singleLine = true, isError = error != null,
                modifier = Modifier.weight(1f).focusRequester(request), shape = RoundedCornerShape(26.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                ),
                placeholder = { Text(stringResource(R.string.search_hint)) },
                trailingIcon = {
                    Row {
                        if (input.isNotEmpty()) ActionIcon(Icons.Rounded.Close, R.string.clear_query) {
                            input = ""
                            query = ""
                            error = null
                            request.requestFocus()
                        }
                        ActionIcon(Icons.Rounded.Search, R.string.search, ::search)
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
            )
        }
        error?.let { Text(stringResource(it), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
        if (browser.viewer.canSearch) {
            val options = linkedMapOf<String?, Int>(null to R.string.library)
            if ("youtube" in browser.session.server.providers) options["youtube"] = R.string.youtube
            if ("nico" in browser.session.server.providers) options["nico"] = R.string.nico
            Choices(options, provider) {
                provider = it
                search()
            }
        }
        val term = query
        val source = provider
        if (term.isBlank()) {
            val history = browser.activity
            if (history.searches.isEmpty() || !browser.preferences.suggestions)
                EmptyState(Icons.Rounded.Search, stringResource(R.string.search_empty), stringResource(R.string.search_help))
            else LazyColumn {
                items(history.searches) { previous ->
                    ListItem(headlineContent = { Text(previous) }, leadingContent = { Icon(Icons.Rounded.History, null) },
                        trailingContent = { IconButton({ history.forget(previous) }) { Icon(Icons.Rounded.Close, "Remove search") } },
                        modifier = Modifier.clickable { input = previous; search() })
                }
            }
        } else {
            val content = pager(Triple(term, source, browser.catalogVersion)) { api.search(term, source, it) }
            key(term, source) {
                VideoGrid(content, Modifier.weight(1f).fillMaxWidth(), compact = true, empty = {
                    EmptyState(Icons.Outlined.SearchOff, stringResource(R.string.no_results),
                        stringResource(R.string.no_results_tip))
                })
            }
        }
    }
}

@Composable
fun CollectionScreen(collection: Collection) {
    val browser = LocalBrowser.current
    val api = browser.api
    val ids = when (collection) {
        Collection.HISTORY -> browser.activity.history
        Collection.LIKED -> browser.activity.liked
        Collection.SAVED -> browser.activity.saved
    }
    val previews = if (collection == Collection.SAVED) browser.activity.previews else emptyMap()
    val list = pager(ids to previews) { api.resolve(ids, it, previews) }
    Column {
        Header(stringResource(collection.label), back = true)
        VideoGrid(list, Modifier.weight(1f).fillMaxWidth(), compact = true, empty = {
            EmptyState(collection.icon, stringResource(collection.label), stringResource(collection.hint))
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelsScreen() {
    val browser = LocalBrowser.current
    val api = browser.api
    var subscribed by rememberSaveable { mutableStateOf(false) }
    val ids = if (subscribed) browser.activity.subscriptions else null
    val content = pager(ids to browser.catalogVersion) { offset ->
        if (ids == null) api.channels(offset)
        else {
            val batch = ids.drop(offset).take(12)
            val channels = batch.mapNotNull { id ->
                try {
                    api.channel(id)
                } catch (e: io.github.nekomizus.mytube.data.ApiError) {
                    if (e.status == 404) null else throw e
                }
            }
            Page(channels, (offset + batch.size).takeIf { it < ids.size })
        }
    }
    Column {
        Header(stringResource(R.string.channels)) { InboxButton() }
        TextButton({ browser.open("uploads") }, Modifier.padding(horizontal = 12.dp)) {
            Icon(Icons.Outlined.Subscriptions, null)
            Text("  Subscription uploads")
        }
        Choices(linkedMapOf(false to R.string.all, true to R.string.subscriptions), subscribed) { subscribed = it }
        PullToRefreshBox(content.refreshing, content::refresh, Modifier.fillMaxSize()) {
            key(subscribed) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(content.items.distinctBy { it.id ?: it.name }, key = { it.id ?: it.name }) { channel ->
                        ListItem(
                            modifier = Modifier.clickable { channel.id?.let(browser::channel) },
                            leadingContent = { Avatar(channel.name, channel.avatar, Modifier.size(52.dp)) },
                            headlineContent = { ChannelName(channel) },
                            supportingContent = { ChannelDetails(channel) },
                            trailingContent = { Row { channel.id?.let { SubscribeButton(it, compact = true) } } },
                        )
                    }
                    item {
                        PageEnd(content) {
                            EmptyState(Icons.Outlined.Subscriptions, stringResource(R.string.no_channels),
                                if (subscribed) stringResource(R.string.empty_subscriptions) else null)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ChannelName(channel: Channel) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(channel.name.ifBlank { stringResource(R.string.unknown_channel) },
            Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
        if (channel.verified) Icon(Icons.Rounded.Verified, stringResource(R.string.verified),
            Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ChannelDetails(channel: Channel) {
    val followers = channel.followers?.let {
        stringResource(R.string.subscribers, NumberFormat.getIntegerInstance().format(it))
    }
    val details = listOfNotNull(channel.handle, followers).joinToString(" · ")
    if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
fun SubscribeButton(id: String, compact: Boolean = false) {
    val browser = LocalBrowser.current
    val activity = browser.activity
    val selected = id in activity.subscriptions
    val enabled = id in browser.alerts.bells
    val action = {
        if (selected && browser.viewer.fullSession && enabled) browser.attempt {
            browser.alerts.toggle(id, false)
            if (id in activity.subscriptions) activity.toggleSubscription(id)
        } else activity.toggleSubscription(id)
    }
    if ((selected || enabled) && browser.viewer.fullSession) {
        IconButton({ browser.attempt { browser.alerts.toggle(id, !enabled) } }) {
            Icon(if (enabled) Icons.Rounded.NotificationsActive else Icons.Outlined.NotificationsNone,
                if (enabled) "Turn off upload alerts" else "Turn on upload alerts")
        }
    }
    if (compact) {
        ActionIcon(if (selected) Icons.Rounded.CheckCircle else Icons.Outlined.AddCircleOutline,
            if (selected) R.string.unsubscribe else R.string.subscribe, action)
    } else if (selected) {
        FilledTonalButton(action) {
            Icon(Icons.Rounded.Check, null, Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.subscriptions_only))
        }
    } else Button(action, colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)) {
        Text(stringResource(R.string.subscribe))
    }
}

@Composable
fun Description(value: String) {
    var expanded by rememberSaveable(value) { mutableStateOf(false) }
    var expandable by remember(value) { mutableStateOf(false) }
    Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = if (expanded) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis, onTextLayout = { if (it.hasVisualOverflow) expandable = true })
    if (expandable || expanded) TextButton({ expanded = !expanded }) {
        Text(stringResource(if (expanded) R.string.show_less else R.string.show_more))
    }
}

@Composable
fun ChannelScreen(id: String) {
    val api = LocalBrowser.current.api
    val content = pager(id) { api.channelVideos(id, it) }
    var profile by remember { mutableStateOf<Channel?>(null) }
    var profileError by remember { mutableStateOf<Throwable?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(id, retry) {
        profileError = null
        try {
            profile = api.channel(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            profileError = e
        }
    }
    Column {
        Header(profile?.name ?: stringResource(R.string.channels), back = true)
        VideoGrid(content, Modifier.weight(1f).fillMaxWidth(), header = {
            profileError?.let { EmptyState(Icons.Outlined.CloudOff, LocalContext.current.message(it)) { retry++ } }
            profile?.let { channel ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    channel.banner?.let { Artwork(it, Modifier.fillMaxWidth().aspectRatio(5f).clip(RoundedCornerShape(14.dp))) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Avatar(channel.name, channel.avatar, Modifier.size(60.dp))
                        Column(Modifier.weight(1f)) { ChannelName(channel); ChannelDetails(channel) }
                        SubscribeButton(id)
                    }
                    channel.description?.let { Description(it) }
                    HorizontalDivider()
                }
            }
        })
    }
}
