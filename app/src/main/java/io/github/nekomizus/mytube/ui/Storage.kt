package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

internal fun LazyListScope.directories(panel: SettingsPanel, data: JSONObject) {
    val locations = data.getJSONArray("locations").objects()
    val choices = locations.associate { it.getLong("id") to it.getString("label") }
    val rules = data.getJSONObject("rules")
    val purposes = data.getJSONObject("purposes")
    item {
        SettingsLink(Section.UNLABELED)
        Hint("Choose Set storage on a video, channel, playlist or selection to move existing files.",
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        Heading("Server directories")
        AddButton("Add directory") { panel.editor = { panel.DirectoryForm() } }
    }
    items(locations, key = { it.getLong("id") }) { row ->
        val id = row.getLong("id")
        val label = row.getString("label")
        val total = row.getLong("total")
        val used = rules.fields.any { rules.getLong(it) == id }
        Entry(label, "${row.getString("path")}\nVideos · $total" + if (used) " · In use by a rule" else "")
        if (!used && total == 0L) TextButton({
            panel.confirm("Forget directory?", "Remove $label from MyTube? The directory stays on the server.", "Forget") {
                panel.send("DELETE", null, "storage", id.toString())
            }
        }, Modifier.padding(horizontal = 6.dp)) { Text("Forget $label") }
    }
    item {
        Heading("Routing rules")
        Hint("Rules affect future downloads. Topic rules take priority over provider rules.", Modifier.padding(16.dp))
    }
    val topics = rules.fields.filter { it.startsWith("topic:") }
    items(purposes.fields + topics) { key ->
        val id = rules.optLong(key, 0)
        val label = purposes.text(key) ?: "Topic · ${key.substringAfter(':')}"
        Entry(label, choices[id] ?: "Default") {
            panel.editor = { panel.RuleForm(label, key, id, choices) }
        }
    }
    if (choices.isNotEmpty()) item {
        AddButton("Add topic rule") { panel.editor = { panel.RuleForm("New topic", "topic", 0, choices) } }
    }
}

@Composable
private fun SettingsPanel.DirectoryForm() {
    var label by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("") }
    val valid = path.trim().length in 2..1024 && (path.trim().startsWith("/") ||
        path.trim().matches(Regex("""[A-Za-z]:[\\/].+""")) || path.trim().startsWith("\\\\"))
    Form("Add directory", "Add", label.trim().length in 1..60 && valid, {
        Field("Label", label, invalid = label.trim().length > 60) { label = it }
        Field("Absolute path on server", path, invalid = path.isNotBlank() && !valid) { path = it }
        Hint("Use an existing, writable server directory. For example, /mnt/archive/mytube.")
    }) { send("POST", JSONObject().put("label", label.trim()).put("path", path.trim()), "storage") }
}

@Composable
private fun SettingsPanel.RuleForm(title: String, key: String, current: Long, choices: Map<Long, String>) {
    val purpose = key.substringBefore(':')
    var topic by remember { mutableStateOf(key.substringAfter(':', "")) }
    var location by remember { mutableLongStateOf(current) }
    val valid = current != location && (purpose != "topic" || topic.trim().length in 1..100)
    Form(title, valid = valid, content = {
        if (key == "topic") Field("Topic", topic, invalid = topic.trim().length > 100) { topic = it }
        Picker("Directory", mapOf(0L to "No rule") + choices, location) { location = it }
        Hint("Choose No rule to restore the default routing.")
    }) { send("PUT", ruleBody(purpose, topic, location), "storage", "rules") }
}

internal fun LazyListScope.unlabeled(panel: SettingsPanel, data: JSONObject) {
    val videos = data.rows
    val selection = panel.selection
    item {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Hint("These downloads are in the default library. Select up to 10,000 videos to move together.")
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({
                    selection.clear()
                    if (videos.size <= 10000) videos.forEach { selection[it.getString("id")] = true }
                }, enabled = videos.size in 1..10000) { Text("Select all") }
                TextButton({ selection.clear() }) { Text("Clear") }
            }
            Button({
                val target = StorageTarget("selection", ids = selection.keys.toList())
                panel.editor = { StorageDialog(target, selection::clear) { panel.editor = null } }
            }, enabled = selection.size in 1..10000) { Text("Set storage (${selection.size})") }
        }
    }
    items(videos, key = { it.getString("id") }) { row ->
        val video = panel.browser.api.instance.card(row)
        val picked = video.id in selection
        ListItem(headlineContent = { Text(video.title) },
            supportingContent = { Text(video.channel.name) },
            leadingContent = { Artwork(video.thumbnail, Modifier.width(84.dp).aspectRatio(16f / 9f)) },
            trailingContent = { Checkbox(picked, null) },
            modifier = Modifier.toggleable(picked, role = Role.Checkbox, enabled = picked || selection.size < 10000) {
                if (it) selection[video.id] = true else selection.remove(video.id)
            })
    }
}

@Composable
internal fun StorageDialog(target: StorageTarget, complete: () -> Unit = {}, dismiss: () -> Unit) {
    val browser = LocalBrowser.current
    val access = browser.session.access
    if (!browser.viewer.canSetStorage) return
    var options by remember(target) { mutableStateOf<StorageOptions?>(null) }
    var location by remember(target) { mutableStateOf<Long?>(null) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(target, retry) {
        error = null
        try { options = target.options(access) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e }
    }
    val choices = options
    val destinations = mapOf(0L to stringResource(R.string.default_storage)) + choices?.locations.orEmpty()
    val valid = choices != null && choices.total > 0 && location in destinations && location != choices.current
    EditDialog(stringResource(R.string.set_storage), stringResource(R.string.set_storage), valid, dismiss, {
        when {
            error != null -> {
                Notice(LocalContext.current.message(error!!))
                TextButton({ retry++ }) { Text(stringResource(R.string.retry)) }
            }
            choices == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            choices.total == 0 -> Hint("There are no videos to assign.")
            else -> {
                target.id?.let { Hint("${target.scope.replaceFirstChar { it.uppercase() }} · $it") }
                Text(stringResource(R.string.storage_hint, choices.total))
                Hint("Current · ${destinations[choices.current] ?: "Mixed or unassigned"}")
                destinations.forEach { (id, label) ->
                    val active = id == (location ?: choices.current)
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(active, role = Role.RadioButton,
                        onClick = { location = id }), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(active, null)
                        Text(label, Modifier.padding(start = 12.dp))
                    }
                }
            }
        }
    }) {
        browser.downloads.moveTo(target, requireNotNull(location))
        complete()
        dismiss()
    }
}

@Composable
internal fun StorageProgress() {
    val browser = LocalBrowser.current
    val downloads = browser.downloads
    val move = downloads.move ?: return
    val status = move.status
    val failure = move.error
    val done = status?.state == "done"
    val failed = status?.state == "failed"
    AlertDialog(onDismissRequest = downloads::hideMove,
        title = { Text(stringResource(R.string.storage_progress, requireNotNull(move.ticket.jobId))) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    status?.state == "failed" -> {
                        Notice(status.error ?: stringResource(R.string.failed))
                        Hint(stringResource(R.string.storage_partial))
                    }
                    failure != null -> Notice(LocalContext.current.message(failure))
                    done -> Text(status.processed?.let { androidx.compose.ui.res.pluralStringResource(R.plurals.storage_done, it.toInt(), it) }
                        ?: stringResource(R.string.done))
                    else -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(status?.progress ?: stringResource(if (status == null || status.state == "queued")
                            R.string.queued else R.string.job_running))
                        Hint("Follow this job in Settings → Download queue.")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(downloads::hideMove) {
                Text(stringResource(if (done || failed || failure != null) R.string.done else R.string.hide_job))
            }
        },
        dismissButton = {
            if (failure != null && status?.state != "failed") TextButton({
                downloads.trackMove(move.ticket)
            }) { Text(stringResource(R.string.retry)) }
        })
}
