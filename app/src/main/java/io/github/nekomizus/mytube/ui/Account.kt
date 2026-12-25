package io.github.nekomizus.mytube.ui

import androidx.compose.runtime.*
import androidx.core.content.edit
import io.github.nekomizus.mytube.player.EndMode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

class Preferences(activity: ActivityStore, continuous: MutableState<Boolean> = mutableStateOf(false)) {
    private val prefs = activity.prefs
    private fun flag(name: String, default: Boolean = false) = object {
        private var value by mutableStateOf(prefs.getBoolean(name, default))
        operator fun getValue(owner: Any?, property: kotlin.reflect.KProperty<*>) = value
        operator fun setValue(owner: Any?, property: kotlin.reflect.KProperty<*>, new: Boolean) {
            value = new
            prefs.edit { putBoolean(name, new) }
        }
    }
    var background by flag("background")
    var mini by flag("mini", true)
    var sponsors by flag("sponsors", true)
    var scrolling by flag("scrolling")
    var queueSize by mutableIntStateOf(prefs.getInt("watch_queue_size", 1).coerceIn(0, 50))
        private set
    fun queue(value: Int) {
        queueSize = value.coerceIn(0, 50)
        prefs.edit { putInt("watch_queue_size", queueSize) }
    }
    private fun mode(key: String, default: EndMode) =
        EndMode.entries.find { it.name == prefs.getString(key, null) } ?: default
    var ordinary by mutableStateOf(mode("ordinaryMode", EndMode.OFF))
        private set
    var playlist by mutableStateOf(mode("playlistMode", if (prefs.getBoolean("playlist", true)) EndMode.AUTO else EndMode.OFF))
        private set
    var playAll by continuous
    fun endMode(list: Boolean) = when {
        !list -> ordinary
        playAll && !playlist.advances -> EndMode.AUTO
        else -> playlist
    }
    fun setMode(list: Boolean, mode: EndMode) {
        if (list) playAll = false
        if (list) playlist = mode else ordinary = mode
        prefs.edit { putString(if (list) "playlistMode" else "ordinaryMode", mode.name) }
    }
    var scroll by flag("shorts")
    var dark by flag("dark")
    var system by flag("system", true)
    var suggestions by flag("suggestions", true)
    var indicators by mutableStateOf(prefs.getString("indicators", "undownloaded") ?: "undownloaded")
        private set
    fun indicators(mode: String) {
        if (mode == indicators) return
        indicators = mode
        prefs.edit { putString("indicators", mode) }
    }
}

class Alerts(private val api: Api) {
    var bells by mutableStateOf(emptySet<String>())
        private set
    var unread by mutableIntStateOf(0)
        private set
    private val lock = Mutex()
    private fun update(data: JSONObject) {
        bells = data.strings("channels").toSet()
        unread = data.getInt("unread")
    }
    suspend fun navigation(activity: ActivityStore) = lock.withLock {
        val data = api.http.request(api.instance.api("navigation").query("refresh" to false)).data
        activity.resolveAliases(data.aliases())
        data.optJSONObject("notifications")?.let(::update)
    }
    suspend fun refresh() = lock.withLock {
        update(api.http.request(api.instance.api("notifications")).data)
    }
    suspend fun toggle(id: String, enabled: Boolean) = lock.withLock {
        update(api.http.request(api.instance.api("channels", id, "notifications"), "PUT",
            JSONObject().put("enabled", enabled)).data)
    }
    suspend fun inbox(): Page<Video> = lock.withLock {
        val data = api.http.request(api.instance.api("notifications", "read"), "POST", JSONObject()).data
        update(data)
        Page(data.getJSONArray("videos").mapItems(api.instance::card))
    }
}

@Composable
internal fun AccountUpdates(browser: Browser) {
    val store = browser.activity
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (browser.viewer.canWatch && browser.viewer.canDownload) {
        LaunchedEffect(browser, lifecycle, browser.downloads.queueVersion) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    optional { browser.downloads.refreshAvailability() }
                    delay(5000)
                }
            }
        }
    }
    if (!store.available) return
    LaunchedEffect(browser, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch { browser.discovery.refresh() }
            launch {
                optional { browser.alerts.navigation(store) }
                while (true) {
                    try {
                        browser.alerts.refresh()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // The inbox has its own retry UI. Preserve the previous badge while offline.
                    }
                    delay(30000)
                }
            }
            launch {
                while (true) {
                    if (store.connected) browser.refreshSync()
                    delay(30000)
                }
            }
        }
    }
    LaunchedEffect(store) {
        snapshotFlow { store.pending }.collect {
            if (it > 0) {
                delay(400)
                browser.refreshSync()
            }
        }
    }
}

internal suspend fun Browser.refreshSync() {
    try {
        activity.refresh(api)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        activity.failure = e
    }
}
