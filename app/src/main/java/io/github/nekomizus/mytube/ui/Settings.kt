package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.BuildConfig
import kotlinx.coroutines.launch
import android.os.Build
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.nekomizus.mytube.UploadAlerts
import io.github.nekomizus.mytube.data.*
import org.json.JSONObject
import java.math.BigDecimal

@Composable
internal fun Toggle(label: String, value: Boolean, update: (Boolean) -> Unit) {
    ListItem(headlineContent = { Text(label) }, trailingContent = { Switch(value, null) },
        modifier = Modifier.toggleable(value, role = Role.Switch, onValueChange = update))
}

@Composable
internal fun Heading(text: String) {
    HorizontalDivider()
    Text(text, Modifier.padding(16.dp, 12.dp), color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun ConfirmButton(title: Int, prompt: Int, action: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    TextButton({ confirming = true }, Modifier.padding(horizontal = 6.dp)) { Text(stringResource(title)) }
    if (confirming) Confirm(title, prompt, title, { confirming = false }) {
        confirming = false
        action()
    }
}

@Composable
private fun SyncSettings() {
    val browser = LocalBrowser.current
    val store = browser.activity
    var copy by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    fun run(block: suspend () -> Unit) {
        working = true
        browser.attempt {
            try { block() } finally { working = false }
        }
    }
    Heading("Sync across devices")
    Column(Modifier.padding(horizontal = 16.dp)) {
        if (store.connected) {
            Text(if (store.pending == 0) "Connected to this account" else "Waiting to send changes")
            store.failure?.let { Notice(LocalContext.current.message(it)) }
            TextButton({ run { store.refresh(browser.api) } }, enabled = !working) { Text("Sync now") }
            ConfirmButton(R.string.disconnect_sync, R.string.disconnect_prompt) {
                run { store.disconnect(browser.api, false) }
            }
            ConfirmButton(R.string.erase_sync, R.string.erase_prompt) {
                run { store.disconnect(browser.api, true) }
            }
        } else {
            Text("Keep history, searches, positions, ratings, Watch later, subscriptions and private comments on your server. Its operator can read them.")
            Toggle("Copy existing activity from this phone", copy) { copy = it }
            Text("Existing account items take priority. Disconnect to return to local activity.",
                style = MaterialTheme.typography.bodySmall)
            Button({ run { store.connect(browser.api, copy) } }, enabled = !working) { Text("Turn on sync") }
        }
        if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun Sessions() {
    val browser = LocalBrowser.current
    var expanded by remember { mutableStateOf(false) }
    TextButton({ expanded = !expanded }, Modifier.padding(horizontal = 6.dp)) { Text("Signed-in devices") }
    if (!expanded) return
    val sessions = pager(Unit, "sessions") { offset ->
        browser.session.access.account {
            http.request(instance.api("me", "sessions").page(offset)).data.page { it }
        }
    }
    sessions.items.forEach { item ->
        key(item.getLong("id")) {
            ListItem(headlineContent = { Text(item.text("name") ?: item.getString("kind")) },
                supportingContent = { Text("Expires " + item.optString("expires")) },
                trailingContent = {
                    if (item.optBoolean("current")) Text("This phone")
                    else ConfirmButton(R.string.revoke_device, R.string.revoke_prompt) {
                        browser.attempt {
                            browser.session.access.account {
                                http.request(instance.api("me", "sessions", item.getLong("id").toString()), "DELETE")
                            }
                            sessions.refresh()
                        }
                    }
                })
        }
    }
    PageEnd(sessions, feed = false)
}

@Composable
private fun NotificationOption(key: String) {
    val context = LocalContext.current
    var enabled by remember(key) { mutableStateOf(UploadAlerts.enabled(context, key)) }
    var blocked by rememberSaveable { mutableStateOf(false) }
    fun enable() {
        enabled = UploadAlerts.enable(context, key)
        blocked = !enabled
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) enable() else blocked = true
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        enabled = UploadAlerts.enabled(context, key)
        if (enabled && !UploadAlerts.allowed(context)) {
            UploadAlerts.stop(context, key)
            enabled = false
            blocked = true
        }
    }
    Toggle("Upload notifications", enabled) {
        if (!it) {
            UploadAlerts.stop(context, key)
            enabled = false
        } else if (Build.VERSION.SDK_INT >= 33 && !UploadAlerts.allowed(context)) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else enable()
    }
    Text(if (blocked) "Allow notifications in Android settings, then try again."
        else "Periodically check for uploads from channels with the bell turned on.",
        Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun UpdateCheck() {
    val version = BuildConfig.VERSION_NAME
    val browser = LocalBrowser.current
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        Text("MyTube $version" + if (BuildConfig.DEBUG) " (debug)" else "")
        if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodyMedium)
        FlowRow {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    result = checkRelease(version)
                    busy = false
                }
            }) { Text(if (busy) "Checking…" else "Check for updates") }
            TextButton({
                try { uri.openUri(RELEASE_PAGE) }
                catch (_: IllegalArgumentException) { browser.message("No browser available") }
            }) { Text("Open releases") }
        }
    }
}

@Composable
fun SettingsScreen(signOut: (Boolean) -> Unit) {
    val browser = LocalBrowser.current
    val prefs = browser.preferences
    val store = browser.activity
    LaunchedEffect(browser) {
        optional { browser.session.access.verify() }
        if (store.available && browser.viewer.canSearch) optional { browser.discovery.refreshLayout() }
    }
    Column {
        Header(stringResource(R.string.settings), back = true, search = false)
        LazyColumn(contentPadding = PaddingValues(bottom = 18.dp)) {
            item {
                Heading("Account")
                ListItem(headlineContent = { Text(browser.viewer.username) },
                    supportingContent = { Text(browser.api.instance.address) },
                    trailingContent = { ConfirmButton(R.string.sign_out, if (browser.viewer.fullSession)
                        R.string.logout_confirm else R.string.forget_token) { signOut(false) } })
                if (browser.viewer.fullSession) {
                    Sessions()
                    if (browser.viewer.canChangePassword) PasswordAction()
                    else Text(stringResource(R.string.admin_locked), Modifier.padding(horizontal = 16.dp))
                } else Text("Sign in with a password for sync, recommendations and alerts.", Modifier.padding(16.dp))
            }
            managementLinks(browser.viewer)
            item {
                Heading("Device")
                browser.session.alertKey?.let { NotificationOption(it) }
                UpdateCheck()
            }
            item {
                Heading("Appearance")
                Toggle("Use device theme", prefs.system) { prefs.system = it }
                if (!prefs.system) Toggle("Dark theme", prefs.dark) { prefs.dark = it }
            }
            if (browser.viewer.canWatch) {
                item {
                    Heading("Playback")
                    Toggle("Minimize when leaving a video", prefs.mini) { prefs.mini = it }
                    Toggle("Play audio in the background", prefs.background) { prefs.background = it }
                    ModePicker(false)
                    ModePicker(true)
                    Toggle("SponsorBlock", prefs.sponsors) { prefs.sponsors = it }
                    Text("Your server checks YouTube sponsor times with SponsorBlock using a partial video hash. Data licensed under CC BY-NC-SA 4.0.",
                        Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
                    if (browser.viewer.canComment) Toggle("Scrolling comments", prefs.scrolling) { prefs.scrolling = it }
                    if (!browser.viewer.fullSession && browser.viewer.canDownload) {
                        ListItem(headlineContent = { Text("Recommendations to queue on Watch") },
                            supportingContent = { Text("0 turns off automatic downloads") })
                        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Slider(prefs.queueSize.toFloat(), { prefs.queue(it.toInt()) }, Modifier.weight(1f),
                                valueRange = 0f..50f, steps = 49)
                            Text(prefs.queueSize.toString())
                        }
                    }
                    Toggle("Auto-scroll Shorts", prefs.scroll) { prefs.scroll = it }
                }
                if (store.available) {
                    item {
                        ListItem(headlineContent = { Text("Recommendations") },
                            supportingContent = { Text("Home blocks, ranking weights and diversity") },
                            trailingContent = { Icon(Icons.Outlined.Tune, null) },
                            modifier = Modifier.clickable { browser.open("preferences") })
                    }
                    item { SyncSettings() }
                }
                item {
                    Heading("Privacy")
                    Text(if (store.connected) "Changes apply to all synced devices." else "Activity stays on this phone.",
                        Modifier.padding(horizontal = 16.dp))
                    Toggle("Pause watch history", store.paused, store::setHistoryPaused)
                    ConfirmButton(R.string.clear_history, if (store.connected) R.string.clear_remote else R.string.clear_history_prompt,
                        store::clearHistory)
                    Heading("Search")
                    LayoutPicker()
                    Toggle("Show recent searches", prefs.suggestions) { prefs.suggestions = it }
                    Toggle("Pause search history", store.searchPaused, store::pauseSearch)
                    ConfirmButton(R.string.clear_search_history, R.string.clear_search_prompt, store::clearSearch)
                }
            }
        }
    }
}

@Composable
private fun Rule(row: JSONObject, pending: JSONObject?, change: (JSONObject) -> Unit) {
    val min = row.getDouble("minimum")
    val max = row.getDouble("maximum")
    val value = pending?.optDouble("value", row.getDouble("value")) ?: row.getDouble("value")
    val step = row.getDouble("step")
    val label = row.getString("label")
    val modes = row.optJSONObject("modes")
    val mode = pending?.text("mode") ?: row.text("mode")
    fun update(number: Double, selected: String? = mode) {
        val data = JSONObject().put("value", BigDecimal.valueOf(number).setScale(2, java.math.RoundingMode.HALF_UP).toDouble())
        if (modes != null) data.put("mode", selected)
        change(data)
    }
    if (!row.optBoolean("enabled") || min == max) {
        ListItem(headlineContent = { Text(label) }, supportingContent = { Text("Set by your administrator") })
        if (!row.optBoolean("enabled")) return
    } else if (min == 0.0 && max == 1.0 && step == 1.0) {
        Toggle(label, value == 1.0) { update(if (it) 1.0 else 0.0) }
    } else {
        ListItem(headlineContent = { Text(label) }, supportingContent = { Text(row.optString("description")) })
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ update((value - step).coerceAtLeast(min)) }, enabled = value > min) {
                Icon(Icons.Outlined.Remove, "Decrease $label")
            }
            var draft by remember(value) { mutableFloatStateOf(value.toFloat()) }
            Slider(draft, { draft = it }, Modifier.weight(1f), valueRange = min.toFloat()..max.toFloat(),
                onValueChangeFinished = {
                    val rounded = (min + kotlin.math.round((draft - min) / step) * step).coerceIn(min, max)
                    draft = rounded.toFloat()
                    update(rounded)
                })
            Text(BigDecimal.valueOf(draft.toDouble()).setScale(2, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString(), Modifier.padding(start = 8.dp))
            IconButton({ update((value + step).coerceAtMost(max)) }, enabled = value < max) {
                Icon(Icons.Outlined.Add, "Increase $label")
            }
        }
    }
    if (modes != null && value > 0) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            modes.keys().forEach { key ->
                FilterChip(mode == key, { update(value, key) }, { Text(modes.getString(key)) })
            }
        }
    }
}

@Composable
fun RecommendationSettings() {
    val browser = LocalBrowser.current
    val api = browser.api
    val list = pager(Unit, "rules") { Page(listOf(browser.discovery.recommendations())) }
    var saved by remember { mutableStateOf<JSONObject?>(null) }
    val data = saved ?: list.items.firstOrNull()
    var availability by remember { mutableStateOf<String?>(null) }
    val edits = remember { mutableStateMapOf<String, JSONObject>() }
    var saving by remember { mutableStateOf(false) }
    val patch = data?.let { recommendationPatch(it, edits, availability) } ?: JSONObject()
    Column {
        Header("Recommendations", back = true, search = false) {
            TextButton(enabled = !saving && patch.length() > 0, onClick = {
                saving = true
                val changes = edits.toMap()
                val display = availability
                browser.attempt {
                    try {
                        saved = browser.discovery.recommendations(patch)
                        if (patch.optJSONObject("rules")?.keys()?.asSequence()?.any { it != "infinite_scroll" } == true)
                            browser.catalogVersion++
                        if (availability == display) availability = null
                        changes.forEach { (key, sent) -> if (edits[key] === sent) edits.remove(key) }
                        browser.message("Preferences saved")
                    } finally { saving = false }
                }
            }) { Text("Save") }
        }
        LazyColumn {
            item {
                ConfirmButton(R.string.restore_suggestions, R.string.restore_prompt) {
                    browser.attempt {
                        api.http.request(api.instance.api("exclusions"), "DELETE")
                        browser.hidden = emptySet()
                        browser.catalogVersion++
                        browser.message("Suggestions restored")
                    }
                }
            }
            if (data != null) item {
                Heading(stringResource(R.string.availability))
                val labels = listOf(R.string.undownloaded_only, R.string.downloaded_only, R.string.both, R.string.disabled)
                val options = availabilityModes.zip(labels).toMap()
                Choices(options, availability ?: data.getJSONObject("display").getString("availability")) {
                    availability = it
                }
            }
            if (data != null) for ((group, title) in listOf("blocks" to "Home blocks",
                    "options" to "Ranking and diversity", "basic" to "Recommendation weights")) {
                item { Heading(title) }
                items(data.getJSONObject("groups").strings(group).filter { it != "watch_queue_size" || browser.viewer.canDownload }) { key ->
                    Rule(data.getJSONObject("rules").getJSONObject(key), edits[key]) { edits[key] = it }
                }
            }
            item { PageEnd(list, feed = false) }
        }
    }
}
