package io.github.nekomizus.mytube.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.github.nekomizus.mytube.MainActivity
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.Note
import io.github.nekomizus.mytube.data.Video
import io.github.nekomizus.mytube.player.Timeline
import io.github.nekomizus.mytube.player.PlayerSurface

// Keep only the active Watch model across Activity recreation. Screen pagers and
// their browser callbacks still belong to the current composition.
internal class ActiveWatch : ViewModel() {
    private val stores = mutableMapOf<String, ViewModelStoreOwner>()

    fun owner(key: String) = stores.getOrPut(key) {
        object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
    }

    fun release(key: String) { stores.remove(key)?.viewModelStore?.clear() }
    override fun onCleared() { stores.values.forEach { it.viewModelStore.clear() } }
}

@Composable
internal fun watchOwner(key: String): ViewModelStoreOwner {
    val active = viewModel<ActiveWatch> { ActiveWatch() }
    val activity = LocalActivity.current
    DisposableEffect(active, key) {
        onDispose { if (activity?.isChangingConfigurations != true) active.release(key) }
    }
    return active.owner(key)
}

/** Bound to the active video, independently of the screen under the miniplayer. */
@Composable
fun VideoScope(content: @Composable () -> Unit) {
    val owner = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
}

@Composable
fun FloatingButton(player: Player) {
    val activity = LocalActivity.current as? MainActivity ?: return
    val browser = LocalBrowser.current
    if (activity.canFloat) Surface(color = Color.Black.copy(.52f), contentColor = Color.White, shape = CircleShape) {
        IconButton({
            if (!activity.floatVideo(player.videoSize.width, player.videoSize.height))
                browser.message("Picture in picture is unavailable. Check Android app settings.")
        }) { Icon(Icons.Outlined.PictureInPictureAlt, "Picture in picture") }
    }
}

@Composable
fun MiniPlayer(player: ExoPlayer, title: String, tabs: Boolean, timeline: Timeline, advance: (Video) -> Unit) {
    val browser = LocalBrowser.current
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = if (tabs) 80.dp else 0.dp),
        contentAlignment = Alignment.BottomCenter) {
        Surface(tonalElevation = 5.dp, shadowElevation = 6.dp, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(Modifier.fillMaxWidth().height(78.dp).clickable { browser.mini = false },
                verticalAlignment = Alignment.CenterVertically) {
                if (timeline.countdown != null) {
                    CountdownRow(timeline, advance)
                    return@Row
                }
                Box(Modifier.width(108.dp).aspectRatio(16f / 9f)) {
                    PlayerSurface(player, false, false, Modifier.fillMaxSize(), false, {}, {})
                    Box(Modifier.matchParentSize().clickable { browser.mini = false })
                }
                Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 2,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                IconButton({
                    if (playing) player.pause() else {
                        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                        player.play()
                    }
                }) { Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play") }
                IconButton({ browser.playing = null }) { Icon(Icons.Rounded.Close, "Close miniplayer") }
            }
        }
    }
}

@Composable
fun PrivateComments(video: String) {
    val activity = LocalBrowser.current.activity
    val notes = activity.notes.filter { it.video == video }
    var target by remember(video) { mutableStateOf<Note?>(null) }
    var editing by remember(video) { mutableStateOf(false) }
    var text by remember(video) { mutableStateOf("") }
    var removing by remember { mutableStateOf<Note?>(null) }
    fun clear() {
        target = null
        editing = false
        text = ""
    }
    Column(Modifier.padding(16.dp)) {
        Text("Private comments", style = MaterialTheme.typography.titleMedium)
        Text(if (activity.connected) "Synced to your account" else "Only on this phone",
            style = MaterialTheme.typography.bodySmall)
        target?.let { Text(if (editing) "Edit comment" else "Reply to ${it.text.take(60)}") }
        OutlinedTextField(text, { if (it.length <= 10000) text = it }, Modifier.fillMaxWidth(),
            placeholder = { Text("Add a private comment") }, maxLines = 5)
        Row {
            TextButton({
                val note = target
                if (editing && note != null) activity.comment(video, text, note.parent, note.id)
                else activity.comment(video, text, note?.id ?: "root")
                clear()
            }, enabled = text.isNotBlank()) { Text(if (editing) "Save" else "Post") }
            if (target != null) TextButton(::clear) { Text("Cancel") }
        }
        notes.asReversed().forEach { note ->
            Column(Modifier.padding(start = if (note.parent == "root") 0.dp else 20.dp)) {
                if (note.parent != "root") Text("↳ " + (notes.find { it.id == note.parent }?.text?.take(60) ?: "Reply"),
                    color = MaterialTheme.colorScheme.primary)
                Text(note.text)
                Row {
                    TextButton({ clear(); target = note }) { Text("Reply") }
                    TextButton({ target = note; editing = true; text = note.text }) { Text("Edit") }
                    TextButton({ removing = note }) { Text("Delete") }
                }
            }
        }
    }
    removing?.let {
        Confirm(R.string.delete_comment, R.string.delete_prompt, R.string.remove, { removing = null }) {
            activity.delete(it)
            clear()
            removing = null
        }
    }
}
