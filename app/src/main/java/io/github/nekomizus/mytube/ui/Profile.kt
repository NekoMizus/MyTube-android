package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.DownloadRequest
import kotlinx.coroutines.delay

@Composable
private fun Option(title: Int, icon: ImageVector, action: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        leadingContent = { Icon(icon, null) },
        trailingContent = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
        modifier = Modifier.clickable(onClick = action),
    )
}

@Composable
fun ProfileScreen(signOut: (Boolean) -> Unit) {
    val browser = LocalBrowser.current
    val viewer = browser.viewer
    val server = browser.session.server
    var exit by rememberSaveable { mutableStateOf<Boolean?>(null) }
    Column {
        Header(stringResource(R.string.you), search = viewer.canWatch)
        LazyColumn(contentPadding = PaddingValues(bottom = 18.dp)) {
            item {
                Surface(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Avatar(viewer.username, null, Modifier.size(52.dp))
                        Column {
                            Text(viewer.username, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(server.instance.address, style = MaterialTheme.typography.bodyMedium)
                            val type = stringResource(when {
                                viewer.administrator -> R.string.admin_session
                                viewer.fullSession -> R.string.account_session
                                else -> R.string.connected_token
                            })
                            Text(stringResource(R.string.session_info, server.version, type),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (!viewer.canWatch) Box(Modifier.padding(16.dp)) { Notice(stringResource(R.string.error_watch)) }
            }
            item { Option(R.string.settings, Icons.Outlined.Settings) { browser.open("settings") } }
            if (viewer.canWatch) {
                if (viewer.fullSession) item {
                    Option(R.string.clips, Icons.Outlined.ContentCut) { browser.open("clips") }
                }
                items(Collection.entries) { collection ->
                    Option(collection.label, collection.icon) { browser.open("collection/${collection.name}") }
                }
                if (browser.session.device != null) item {
                    Option(R.string.on_device, Icons.Outlined.PhoneAndroid) {
                        browser.playing = null
                        browser.open("device")
                    }
                }
                item { Option(R.string.queue, Icons.Outlined.DownloadDone) { browser.open("downloaded") } }
                if (viewer.canDownload) item {
                    Option(R.string.queue_title, Icons.Outlined.FileDownload) { browser.open("downloads") }
                }
                item { HorizontalDivider(Modifier.padding(16.dp)) }
            }
            item {
                Option(R.string.edit_instance, Icons.Outlined.Dns) { exit = true }
                Option(R.string.sign_out, Icons.AutoMirrored.Rounded.Logout) { exit = false }
            }
        }
    }
    exit?.let { change ->
        val title = if (change) R.string.edit_instance else R.string.sign_out
        val detail = when {
            !viewer.fullSession -> R.string.forget_token
            change -> R.string.change_confirm
            else -> R.string.logout_confirm
        }
        Confirm(title, detail, R.string.sign_out, { exit = null }) { signOut(change) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen() {
    val browser = LocalBrowser.current
    val content = pager(Unit, revision = browser.downloads.queueVersion, load = browser.api::jobs)
    val active = content.items.any { it.state == "running" || it.state == "queued" }
    LaunchedEffect(active, content.failure) {
        if (active && content.failure == null) {
            while (true) {
                delay(5000)
                if (!content.loading) content.refresh()
            }
        }
    }
    Column {
        Header(stringResource(R.string.queue_title), back = true, search = false) {
            ActionIcon(Icons.Rounded.Refresh, R.string.refresh, content::refresh)
        }
        PullToRefreshBox(content.refreshing, content::refresh, Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Text(stringResource(R.string.queue_info), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                items(content.items.distinctBy { it.id }, key = { it.id }) { job ->
                    val status = when (job.state) {
                        "done" -> R.string.done
                        "running" -> R.string.job_running
                        "failed" -> R.string.failed
                        else -> R.string.queued
                    }
                    val playable = job.kind == "video" && (job.ready || job.state == "done")
                    val retry = DownloadRequest(job.kind, job.target, job.action, job.language)
                    ListItem(
                        headlineContent = {
                            Text(job.target.ifBlank { stringResource(R.string.job_number, job.id) },
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        },
                        supportingContent = {
                            Text(listOfNotNull(job.kind, job.action, job.language, stringResource(status)).joinToString(" · "))
                            job.progress?.let { Text(it) }
                            job.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        },
                        leadingContent = {
                            when {
                                job.state == "failed" -> Icon(Icons.Outlined.ErrorOutline, null)
                                playable -> Icon(Icons.Rounded.PlayCircle, null)
                                job.state == "done" -> Icon(Icons.Rounded.CheckCircle, null)
                                else -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            }
                        },
                        trailingContent = {
                            if (job.state == "failed" && browser.canSubmit(retry)) {
                                ActionIcon(Icons.Rounded.Refresh, R.string.retry_download) { browser.downloads.start(retry) }
                            }
                        },
                        modifier = when {
                            playable -> Modifier.clickable { browser.watch(job.target) }
                            job.kind == "channel" && job.resultId != null -> Modifier.clickable { browser.channel(job.resultId) }
                            job.kind == "playlist" && job.resultId != null -> Modifier.clickable { browser.playlist(job.resultId) }
                            else -> Modifier
                        },
                    )
                }
                item { PageEnd(content, feed = false) { EmptyState(Icons.Outlined.FileDownload, stringResource(R.string.queue_empty)) } }
            }
        }
    }
}
