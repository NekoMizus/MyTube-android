package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*

@Composable
fun ClipsScreen() {
    val browser = LocalBrowser.current
    if (!browser.viewer.fullSession) return
    val context = LocalContext.current
    val api = browser.api
    val clips = pager(browser.clipVersion, "clips", load = api::clips)
    var deleting by remember { mutableStateOf<Clip?>(null) }
    var busy by remember { mutableStateOf(false) }
    Column {
        Header(stringResource(R.string.clips), back = true)
        LazyColumn {
            items(clips.items, key = { it.id }) { clip ->
                val video = clip.video
                ListItem(
                    headlineContent = { Text(clip.name) },
                    supportingContent = {
                        Text(clip.title ?: video ?: "Video unavailable")
                        Text(time(clip.range.start) + " – " + time(clip.range.end))
                    },
                    trailingContent = {
                        Row {
                            if (video != null) IconButton({ context.share(api.instance.shareLink(video, clip.id)) }) {
                                Icon(Icons.Outlined.Share, "Share ${clip.name}")
                            }
                            IconButton({ deleting = clip }, enabled = !busy) {
                                Icon(Icons.Outlined.Delete, "Delete ${clip.name}")
                            }
                        }
                    },
                    modifier = Modifier.clickable(enabled = video != null) {
                        if (video != null) browser.watch(WatchLink(video, clip.id))
                    },
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            }
            item { PageEnd(clips) { EmptyState(Icons.Outlined.ContentCut, "Create a clip while watching a video.") } }
        }
    }
    deleting?.let { clip ->
        Confirm(R.string.delete_clip, R.string.delete_clip_prompt, R.string.delete_clip, { deleting = null }) {
            deleting = null
            busy = true
            browser.attempt {
                try {
                    api.deleteClip(clip.id)
                    browser.clipVersion++
                } finally { busy = false }
            }
        }
    }
}
