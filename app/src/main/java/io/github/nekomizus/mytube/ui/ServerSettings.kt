package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.data.*
import org.json.JSONObject

internal fun LazyListScope.providers(panel: SettingsPanel, data: JSONObject) {
    val providers = data.getJSONObject("providers")
    val current = data.getString("provider")
    item {
        Entry(providers.getString(current), "Preferred metadata reader. Video downloads still use yt-dlp.") {
            panel.editor = {
                var selected by remember { mutableStateOf(current) }
                panel.Form("Metadata reader", valid = selected != current, content = {
                    Picker("Provider", providers.fields.associateWith { providers.getString(it) }, selected) { selected = it }
                }) { panel.send("PUT", JSONObject().put("provider", selected), "sources") }
            }
        }
    }
}

internal fun LazyListScope.profiles(panel: SettingsPanel, configs: JSONObject) {
    val rates = panel.section == Section.RATES
    if (!rates) item { SettingsLink(Section.RATES) }
    val keys = configs.fields.filter { (it == "queue") == rates }
    items(keys, key = { it }) { key ->
        val profile = configs.getJSONObject(key)
        val description = profile.getString("description")
        val values = profileOptions(profile).joinToString("\n") {
            it.field.getString("label") + " · " + it.label(it.effective)
        }
        Entry(if (rates) "Edit rate limits" else profile.getString("label"), if (rates) "$description\n\n$values" else description) {
            panel.editor = { panel.ProfileForm(key, profile) }
        }
        HorizontalDivider()
    }
}

@Composable
private fun SettingsPanel.ProfileForm(key: String, config: JSONObject) {
    val edits = remember { mutableStateMapOf<String, String?>() }
    val options = remember(config) { profileOptions(config) }
    val valid = options.all { field -> edits[field.key]?.let { field.valid(it) } != false }
    val patch = if (valid) profilePatch(config, edits) else JSONObject()
    Form(config.getString("label"), valid = patch.length() > 0, content = {
        Text(config.getString("description"))
        for (option in options) {
            HorizontalDivider()
            val name = option.key
            val field = option.field
            val title = field.getString("label")
            val value = if (name in edits) edits[name] ?: option.fallback else option.effective
            val choices = option.choices
            if (choices != null) {
                Picker(title, choices.fields.associateWith { choices.getString(it) }, value) { edits[name] = it }
            } else {
                Field(title, value, numeric = true, invalid = !option.valid(value),
                    hint = "${field.getLong("minimum")}–${field.getLong("maximum")}") { edits[name] = it }
            }
            Hint(field.getString("hint"))
            val source = when {
                option.override != null -> "Override"
                option.inherited != null -> "Inherited"
                else -> "Default"
            }
            Hint("$source · ${option.label(option.effective)}")
            if (option.override != null && (name !in edits || edits[name] != null)) {
                TextButton({ edits[name] = null }) { Text("Reset to ${option.label(option.fallback)}") }
            } else if (name in edits) {
                TextButton({ edits.remove(name) }) { Text("Undo change") }
            }
        }
    }) { send("PATCH", patch, "downloader", key) }
}

internal fun LazyListScope.limits(panel: SettingsPanel, data: JSONObject) {
    val target = data.getString("target")
    val labels = data.getJSONObject("windows")
    item {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Picker("Apply limits to", mapOf("category" to "Categories", "user" to "Users"), target) {
                panel.target = it
                panel.offset = 0
            }
            Hint("Category limits are shared. Each request counts toward both category and user limits. " +
                "Zero blocks new requests. A blank window is unlimited.")
        }
    }
    items(data.rows.filterNot { target == "user" && it.getLong("target") == 1L }, key = { it.getLong("target") }) { row ->
        val summary = windows.joinToString("  ·  ") { "${labels.getString(it)} — ${row.count(it) ?: "Unlimited"}" }
        Entry(row.getString("name"), summary) {
            panel.editor = {
                val values = remember {
                    mutableStateMapOf<String, String>().apply {
                        for (key in windows) put(key, row.count(key)?.toString().orEmpty())
                    }
                }
                panel.Form(row.getString("name"), valid = values.values.all(::validLimit), content = {
                    Hint("Leave blank for unlimited or enter 0 to block requests.")
                    for (key in windows) {
                        val value = values.getValue(key)
                        Field(labels.getString(key), value, numeric = true, invalid = !validLimit(value), hint = when {
                            value.isBlank() -> "Unlimited"
                            !validLimit(value) -> "Enter 0–1,000,000,000"
                            value.toInt() == 0 -> "Blocked"
                            else -> "Requests"
                        }) { values[key] = it }
                    }
                }) { panel.send("PUT", limitBody(target, row.getLong("target"), values), "limits") }
            }
        }
    }
}

internal fun LazyListScope.queue(panel: SettingsPanel, data: JSONObject) {
    if (panel.browser.viewer.administrator) item { SettingsLink(Section.RATES) }
    item { Heading("Waiting · ${data.getInt("waiting")}") }
    items(data.rows, key = { it.getLong("id") }) { row ->
        val id = row.getLong("id")
        val title = row.text("title") ?: row.text("target") ?: row.getString("kind")
        val progress = row.optJSONObject("progress")
        val status = listOfNotNull(row.text("kind"), row.text("action"), row.text("language"),
            row.text("username"), row.text("state")).joinToString(" · ")
        val detail = listOfNotNull(progress?.text("stage"), progress?.count("completed")?.let {
            "$it / ${progress.count("total") ?: "?"}"
        }, progress?.count("downloaded_bytes")?.let { "${it / 1024} KiB" },
            progress?.count("speed")?.let { "${it / 1024} KiB/s" },
            progress?.count("eta")?.let { "${it}s left" }).joinToString(" · ")
        Entry("#$id  $title", listOfNotNull(status, detail.takeIf { it.isNotBlank() }, row.text("created")).joinToString("\n"))
        row.text("error")?.let { Notice(it) }
        HorizontalDivider()
    }
}
