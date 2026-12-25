package io.github.nekomizus.mytube.ui

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import io.github.nekomizus.mytube.DeviceDownloads
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.DeviceTransfer
import io.github.nekomizus.mytube.data.LocalVideo
import io.github.nekomizus.mytube.data.Video
import io.github.nekomizus.mytube.player.PlayerSurface
import io.github.nekomizus.mytube.player.newPlayer

@Composable
internal fun DeviceAction(device: DeviceDownloads, video: Video, quality: Int) {
    val transfer = device.transfers[video.id]
    when {
        video.id in device.saved -> OutlinedButton({ device.remove(video.id) }) { Text("Remove from device") }
        transfer != null && transfer.error == null -> Progress(transfer) { device.cancel(video.id) }
        else -> {
            OutlinedButton({ device.save(video, quality) }) {
                Icon(Icons.Outlined.PhoneAndroid, null)
                Text("Save to device", Modifier.padding(start = 8.dp))
            }
            Text(transfer?.error ?: "Signing out removes saved videos.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Progress(item: DeviceTransfer, cancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (item.error != null) Text(item.error) else {
                Text(Formatter.formatFileSize(LocalContext.current, item.bytes))
                if (item.total > 0) LinearProgressIndicator({ item.bytes.toFloat() / item.total })
                else LinearProgressIndicator()
            }
        }
        TextButton(cancel) { Text(if (item.error == null) "Cancel" else "Dismiss") }
    }
}

@Composable
internal fun DeviceScreen(device: DeviceDownloads, back: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val current = selected?.let { device.saved[it] }
    fun leave() { if (current != null) selected = null else back() }
    BackHandler { leave() }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BackButton(::leave)
            Text(current?.title ?: stringResource(R.string.on_device), style = MaterialTheme.typography.titleLarge,
                maxLines = 2, modifier = Modifier.padding(8.dp))
        }
        if (current != null) LocalPlayback(current) else LazyColumn {
            item {
                Text(if (device.saved.isEmpty()) "No videos saved yet" else "Signing out removes these videos.",
                    Modifier.padding(16.dp))
            }
            items(device.transfers.keys.toList()) { id ->
                device.transfers[id]?.let {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Text(it.title)
                        Progress(it) { device.cancel(id) }
                    }
                }
            }
            items(device.saved.values.sortedBy { it.title }, key = { it.id }) { item ->
                ListItem(headlineContent = { Text(item.title) },
                    supportingContent = { Text(Formatter.formatFileSize(LocalContext.current, item.bytes)) },
                    leadingContent = { IconButton({ selected = item.id }) { Icon(Icons.Outlined.PlayArrow, "Play ${item.title}") } },
                    trailingContent = { IconButton({ device.remove(item.id) }) { Icon(Icons.Outlined.Delete, "Remove ${item.title}") } })
            }
        }
    }
}

@Composable
private fun LocalPlayback(item: LocalVideo) {
    val context = LocalContext.current.applicationContext
    var failed by remember { mutableStateOf(false) }
    var position by rememberSaveable { mutableLongStateOf(0) }
    var full by rememberSaveable { mutableStateOf(false) }
    val player = remember(item) { newPlayer(context) }
    DisposableEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) { failed = true }
        })
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(item.file)), position)
        player.prepare()
        player.play()
        onDispose { player.release() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        position = player.currentPosition
        player.pause()
    }
    BackHandler(enabled = full) { full = false }
    if (failed) Text("Cannot play this copy. Remove it and save again.", Modifier.padding(16.dp))
    else PlayerSurface(player, false, full,
        (if (full) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f)).background(Color.Black),
        controls = {}, fullscreen = { full = it })
}
