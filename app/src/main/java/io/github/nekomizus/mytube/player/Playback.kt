package io.github.nekomizus.mytube.player

import android.content.Context
import android.view.View
import androidx.core.net.toUri
import androidx.compose.ui.graphics.toArgb
import androidx.annotation.OptIn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.FilteringMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.PlayerView
import androidx.media3.ui.DefaultTimeBar
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.ui.Gold
import io.github.nekomizus.mytube.data.ActivityStore
import io.github.nekomizus.mytube.data.Playback
import io.github.nekomizus.mytube.data.network
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
private fun media(context: Context, links: Playback, quality: Int, dub: Int): MediaSource {
    val factory = DefaultMediaSourceFactory(OkHttpDataSource.Factory(network))
    val subtitles = links.captions.map { track ->
        MediaItem.SubtitleConfiguration.Builder(track.url.toUri())
            .setMimeType(MimeTypes.TEXT_VTT).setLanguage(track.language)
            .setLabel(if (track.dub) context.getString(R.string.dub, track.language) else track.language)
            .build()
    }
    val video = MediaItem.Builder().setUri(links.sources[quality].url).setSubtitleConfigurations(subtitles).build()
    val original = factory.createMediaSource(video)
    val audio = links.audio.getOrNull(dub) ?: return original
    return MergingMediaSource(
        true,
        FilteringMediaSource(original, setOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_TEXT)),
        FilteringMediaSource(factory.createMediaSource(MediaItem.fromUri(audio.url)), C.TRACK_TYPE_AUDIO),
    )
}

private fun newPlayer(context: Context) = ExoPlayer.Builder(context)
    .setAudioAttributes(AudioAttributes.DEFAULT, true)
    .setHandleAudioBecomingNoisy(true)
    .setSeekBackIncrementMs(10_000)
    .setSeekForwardIncrementMs(10_000)
    .build()

private fun Player.savePosition(model: WatchModel, history: ActivityStore, id: String) {
    if (playbackState == Player.STATE_IDLE) return
    val millis = if (playbackState == Player.STATE_ENDED) 0L else currentPosition.coerceAtLeast(0L)
    model.resumeMs = millis
    model.playWhenReady = playWhenReady && playbackState != Player.STATE_ENDED
    history.setPosition(id, millis)
}

@Composable
@OptIn(UnstableApi::class)
fun rememberPlayer(model: WatchModel, history: ActivityStore, onEnded: () -> Unit): ExoPlayer? {
    val context = LocalContext.current.applicationContext
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val id = model.video?.id ?: return null
    val links = model.playback ?: return null
    if (links.sources.isEmpty() || !state.isAtLeast(Lifecycle.State.STARTED)) return null

    val ended by rememberUpdatedState(onEnded)
    val player = remember(id) { newPlayer(context) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    history.played(id)
                    model.playing()
                } else {
                    player.savePosition(model, history, id)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    player.savePosition(model, history, id)
                    ended()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                model.resumeMs = player.currentPosition.coerceAtLeast(0L)
                val expired = generateSequence<Throwable>(error) { it.cause }
                    .any { it is InvalidResponseCodeException && it.responseCode in listOf(401, 403) }
                model.playerError(expired)
            }
        }
        player.addListener(listener)
        onDispose {
            player.savePosition(model, history, id)
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(player, model.revision, model.quality, model.dub) {
        player.savePosition(model, history, id)
        val resume = model.resumeMs ?: history.position(id)
        player.setMediaSource(media(context, links, model.quality, model.dub), resume)
        player.playWhenReady = model.playWhenReady
        player.prepare()
    }
    LaunchedEffect(player) {
        while (true) {
            delay(5000)
            if (player.isPlaying) player.savePosition(model, history, id)
        }
    }
    return player
}

@Composable
@OptIn(UnstableApi::class)
fun PlayerSurface(
    player: ExoPlayer, captions: Boolean, full: Boolean, modifier: Modifier,
    controls: (Boolean) -> Unit, fullscreen: (Boolean) -> Unit,
) {
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    val onControls by rememberUpdatedState(controls)
    val onFullscreen by rememberUpdatedState(fullscreen)
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    AndroidView(
        modifier = modifier,
        factory = { context ->
            PlayerView(context).apply {
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                setShowPreviousButton(false)
                setShowNextButton(false)
                setEnableComposeSurfaceSyncWorkaround(true)
                setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { onControls(it == View.VISIBLE) })
                setFullscreenButtonClickListener { onFullscreen(it) }
                findViewById<DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)?.apply {
                    setPlayedColor(Gold.toArgb())
                    setScrubberColor(Gold.toArgb())
                }
            }
        },
        update = {
            it.player = player
            it.keepScreenOn = playing
            it.setShowSubtitleButton(captions)
            it.setFullscreenButtonState(full)
        },
        onRelease = { it.player = null },
    )
}
