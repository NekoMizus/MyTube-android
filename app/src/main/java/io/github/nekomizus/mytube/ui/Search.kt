package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.SearchLayout
import io.github.nekomizus.mytube.data.Video

@Composable
private fun SectionHeading(label: Int, collapsed: Boolean, toggle: (() -> Unit)?) {
    val modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    Row(if (toggle == null) modifier else modifier.clickable(onClick = toggle),
        verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (toggle != null) Icon(if (collapsed) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess,
            stringResource(if (collapsed) R.string.show_more else R.string.show_less))
    }
}

private fun LazyListScope.results(source: String, page: Pager<Video>) {
    items(page.items, key = { "$source:${it.id}" }) { video ->
        val browser = LocalBrowser.current
        VideoCard(video, compact = true) { browser.openCard(video) }
    }
    item(key = "$source:end") {
        PageEnd(page) {
            EmptyState(Icons.Outlined.SearchOff, stringResource(R.string.no_results), stringResource(R.string.no_results_tip))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchResults(term: String, submission: Int) {
    val browser = LocalBrowser.current
    val providers = linkedMapOf<String, Int>()
    if (browser.viewer.canSearch) {
        if ("youtube" in browser.session.server.providers) providers["youtube"] = R.string.youtube
        if ("nico" in browser.session.server.providers) providers["nico"] = R.string.nico
    }
    val layout = browser.discovery.layout ?: SearchLayout.TABBED
    val tabbed = layout == SearchLayout.TABBED || providers.isEmpty()
    var selected by rememberSaveable(tabbed) { mutableStateOf<String?>(null) }
    val provider = selected?.takeIf { it in providers } ?: providers.keys.firstOrNull().takeUnless { tabbed }
    val sourceKey = term to submission
    // Separate navigation-entry owners retain each source's pages and retry cursor.
    // In tabbed mode even constructing a provider pager would start its request.
    val local = if (!tabbed || provider == null) pager(sourceKey to browser.catalogVersion, "search:local") {
        browser.api.search(term, null, it)
    } else null
    val online = provider?.let { source ->
        pager(sourceKey, "search:$source") { browser.api.search(term, source, it) }
    }
    val tabs = linkedMapOf<String?, Int>()
    if (tabbed) tabs[null] = R.string.local_results
    tabs.putAll(providers)
    val sequential = layout == SearchLayout.SEQUENTIAL
    var hideLocal by rememberSaveable(layout, submission) { mutableStateOf(false) }
    var hideOnline by rememberSaveable(layout, submission) { mutableStateOf(false) }
    fun LazyListScope.localSection() {
        if (local == null) return
        if (!tabbed) item {
            SectionHeading(R.string.local_results, hideLocal,
                if (sequential) ({ hideLocal = !hideLocal }) else null)
        }
        if (!hideLocal) results("local", local)
    }
    fun LazyListScope.providerSection() {
        if (online == null) return
        if (!tabbed) item {
            SectionHeading(R.string.provider_results, hideOnline,
                if (sequential) ({ hideOnline = !hideOnline }) else null)
            if (!hideOnline) Choices(tabs, provider) { selected = it }
        }
        if (!hideOnline) results(provider, online)
    }
    if (tabbed && providers.isNotEmpty()) Choices(tabs, provider) { selected = it }
    PullToRefreshBox(local?.refreshing == true || online?.refreshing == true, {
        browser.refreshBrowsing()
        local?.refresh()
        if (providers.isNotEmpty()) browser.attempt {
            browser.discovery.refreshLayout()
            // A second client may have switched to Local-first tabs since the last query.
            if (tabbed || browser.discovery.layout != SearchLayout.TABBED) online?.refresh()
        }
    }, Modifier.fillMaxSize()) {
        key(submission, layout) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                if (layout == SearchLayout.SIDE_BY_SIDE && !tabbed && maxWidth >= 720.dp) {
                    Row {
                        LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = padding) { localSection() }
                        VerticalDivider()
                        LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = padding) { providerSection() }
                    }
                } else key(if (tabbed) provider else null) {
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                        localSection()
                        providerSection()
                    }
                }
            }
        }
    }
}
