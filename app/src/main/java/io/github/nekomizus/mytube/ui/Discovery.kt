package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewQuilt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** Owned by the signed-in browser, independently of download and playback jobs. */
internal class Discovery(private val api: Api, private val session: Boolean, private val prefs: Preferences) {
    private val lock = Mutex()
    private val url = api.instance.api("me", "recommendations")
    private var effective = false
    private var scroll by mutableStateOf<Boolean?>(null)
    val infinite get() = !session || scroll == true
    var pageSize by mutableIntStateOf(24)
        private set
    var layout by mutableStateOf<SearchLayout?>(null)
        private set
    var savingLayout by mutableStateOf(false)
        private set
    private val layoutLock = Mutex()

    fun fallback(settings: JSONObject) {
        if (effective || !session) return
        scroll = settings.optBoolean("infinite_scroll", true)
        settings.text("availability")?.let(prefs::indicators)
        pageSize = settings.optJSONObject("weights")?.optInt("page_size", 24)?.coerceIn(1, 500) ?: 24
    }

    suspend fun recommendations(patch: JSONObject? = null): JSONObject = lock.withLock {
        check(session)
        if (patch != null && patch.length() > 0) api.http.request(url, "PATCH", patch)
        val data = api.http.request(url).data
        val rules = data.getJSONObject("rules")
        val rule = rules.getJSONObject("infinite_scroll")
        scroll = rule.optBoolean("enabled", true) && rule.getInt("value") != 0
        pageSize = rules.optJSONObject("page_size")?.optInt("value", 24)?.coerceIn(1, 500) ?: 24
        data.getJSONObject("display").text("availability")?.let(prefs::indicators)
        effective = true
        data
    }

    suspend fun refreshLayout() = layoutLock.withLock {
        if (session) layout = api.searchLayout()
    }

    suspend fun chooseLayout(value: SearchLayout) {
        if (savingLayout || !session || layout == value) return
        savingLayout = true
        try {
            layoutLock.withLock {
                api.saveLayout(value)
                layout = value
            }
        } finally { savingLayout = false }
    }

    suspend fun refresh() {
        if (!session) return
        optional {
            try {
                recommendations()
            } catch (e: ApiError) {
                // Servers predating personalized feeds still support automatic catalog paging.
                if (e.status == 404 && scroll == null) scroll = true
                else throw e
            }
        }
    }
}

@Composable
internal fun LayoutPicker() {
    val browser = LocalBrowser.current
    val discovery = browser.discovery
    if (!browser.activity.available || !browser.viewer.canSearch) return
    var menu by remember { mutableStateOf(false) }
    val labels = mapOf(SearchLayout.SIDE_BY_SIDE to R.string.side_by_side,
        SearchLayout.SEQUENTIAL to R.string.sequential, SearchLayout.TABBED to R.string.tabbed)
    Box(Modifier.padding(horizontal = 8.dp)) {
        TextButton({ menu = true }, enabled = !discovery.savingLayout) {
            Icon(Icons.AutoMirrored.Outlined.ViewQuilt, null)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.layout_choice, stringResource(labels.getValue(discovery.layout ?: SearchLayout.TABBED))))
        }
        DropdownMenu(menu, { menu = false }) {
            labels.forEach { (value, label) ->
                DropdownMenuItem({ Text(stringResource(label)) }, {
                    menu = false
                    browser.attempt { discovery.chooseLayout(value) }
                })
            }
        }
    }
}
