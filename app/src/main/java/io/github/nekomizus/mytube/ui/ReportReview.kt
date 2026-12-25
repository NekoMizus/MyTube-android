package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.data.*
import org.json.JSONObject

internal fun LazyListScope.reports(panel: SettingsPanel, data: JSONObject) {
    items(data.rows, key = { it.getString("kind") + it.getLong("id") }) { report ->
        val kind = report.getString("kind")
        val pages = report.getJSONArray("pages").objects()
        val channel = kind == "channel"
        val canKeep = pages.filter { page -> channel || page.optBoolean("local") || pages.none { it.optBoolean("local") } }
        val author = report.text("username") ?: "Deleted user"
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${kind.replaceFirstChar { it.uppercase() }} · #${report.getLong("id")}", style = MaterialTheme.typography.titleMedium)
            Hint("$author · ${report.getString("created")} UTC")
            pages.forEach { Comparison(it, channel) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton({
                    panel.confirm("Dismiss report?", "Keep both pages separate and dismiss this report?", "Dismiss") {
                        panel.review(report, "dismiss")
                    }
                }) { Text("Dismiss") }
                Button({ panel.editor = { panel.MergeForm(report, canKeep, channel) } }) { Text("Review merge") }
            }
        }
        HorizontalDivider()
    }
}

@Composable
private fun Comparison(page: JSONObject, channel: Boolean) {
    val instance = LocalBrowser.current.api.instance
    val title = page.getString("title")
    val thumbnail = instance.media(page.text("thumbnail"), artwork = true)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (channel) Avatar(title, thumbnail, Modifier.size(64.dp))
        else Artwork(thumbnail, Modifier.width(100.dp).aspectRatio(16f / 9f))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Hint(page.getString("id"))
            val details = if (channel) listOfNotNull(page.text("handle"), page.count("total")?.let { "$it videos" },
                page.count("subscribers")?.let { "$it subscribers" })
            else listOfNotNull(page.text("channel"), page.text("uploaded"), page.count("duration")?.let(::durationLabel),
                page.count("view_count")?.let { "$it views" }, if (page.optBoolean("local")) "Downloaded" else "Remote")
            Hint(details.joinToString(" · "))
        }
    }
}

@Composable
private fun SettingsPanel.MergeForm(report: JSONObject, choices: List<JSONObject>, channel: Boolean) {
    var keep by remember { mutableStateOf<String?>(null) }
    var layout by remember { mutableStateOf<String?>(if (channel) null else "merge") }
    Form("Merge pages?", "Merge", keep != null && layout != null, {
        Text("Old links will open the retained page for everyone. This merge cannot be undone.")
        if (choices.size == 1) Hint("Only the downloaded page can be retained.")
        Picker("Page to keep", choices.associate {
            it.getString("id") to "${it.getString("title")} · ${it.getString("id")}"
        }, keep) { keep = it }
        if (channel) Picker("Channel layout", mapOf("tabs" to "Separate tabs", "combined" to "Combined uploads"),
            layout) { layout = it }
    }) { review(report, requireNotNull(layout), requireNotNull(keep)) }
}

private suspend fun SettingsPanel.review(report: JSONObject, decision: String, keep: String? = null) {
    try {
        send("POST", reviewBody(report, decision, keep), "duplicates", report.getString("kind"),
            report.getLong("id").toString())
    } finally {
        // Another administrator may have resolved this report or an overlapping pair.
        browser.catalogVersion++
        browser.playlistVersion++
        browser.clipVersion++
        browser.refreshBrowsing()
    }
}
