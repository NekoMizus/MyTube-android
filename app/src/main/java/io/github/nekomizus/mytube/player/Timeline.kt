package io.github.nekomizus.mytube.player

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.runtime.*
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class EndMode(val label: String) {
    OFF("Off"), AUTO("Autoplay"), LOOP("Loop video"), REPEAT_LIST("Loop playlist");
    val advances get() = this == AUTO || this == REPEAT_LIST
}

class SleepTimer {
    var remaining by mutableLongStateOf(0)
        private set
    private var since: Long? = null

    fun set(minutes: Int, now: Long = SystemClock.elapsedRealtime()) {
        require(minutes in 0..1440)
        remaining = minutes * 60000L
        if (since != null) since = now
    }

    fun update(now: Long, playing: Boolean): Boolean {
        val elapsed = since?.let { (now - it).coerceAtLeast(0) } ?: 0L
        since = if (playing) now else null
        if (remaining == 0L) return false
        remaining = (remaining - elapsed).coerceAtLeast(0)
        return remaining == 0L
    }
}

data class Loop(val range: Segment, val label: String, val clipId: String? = null)
data class Countdown(val video: Video, val seconds: Int)

class Timeline {
    var position by mutableLongStateOf(0)
        private set
    var duration by mutableLongStateOf(0)
        private set
    var loop by mutableStateOf<Loop?>(null)
        private set
    var countdown by mutableStateOf<Countdown?>(null)
        private set
    var scrolling = false
    var scrub by mutableStateOf<Long?>(null)
    var bandwidth by mutableLongStateOf(0)
        private set
    var transferred by mutableLongStateOf(0)
        private set
    var ended by mutableStateOf(false)
    private var deadline = 0L

    fun repeat(value: Loop?, player: Player? = null) {
        cancel()
        loop = value
        if (value != null && player != null) {
            player.seekTo(value.range.start)
            player.play()
        }
    }

    fun cancel() { ended = false; countdown = null }

    fun start(video: Video, now: Long = SystemClock.elapsedRealtime()) {
        if (loop != null || countdown != null) return
        deadline = now + 5000
        countdown = Countdown(video, 5)
    }

    fun advance(now: Long, play: (Video) -> Unit) {
        val pending = countdown ?: return
        if (now >= deadline) {
            cancel()
            play(pending.video)
        } else countdown = pending.copy(seconds = ((deadline - now + 999) / 1000).toInt())
    }

    /** Attached once per active player, above Watch, fullscreen, PiP and mini surfaces. */
    @OptIn(UnstableApi::class)
    fun attach(
        scope: CoroutineScope, player: ExoPlayer, history: ActivityStore, id: String,
        sleep: SleepTimer, save: () -> Unit, play: (Video) -> Unit,
    ): () -> Unit {
        var last = player.currentPosition
        var playing = player.isPlaying
        fun sample(at: Long) {
            if (playing) history.watched(id, last, at, duration)
            last = at
            position = at
        }
        fun updateSleep(active: Boolean) {
            if (sleep.update(SystemClock.elapsedRealtime(), active)) {
                cancel()
                player.pause()
            }
        }
        val listener = object : Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int,
            ) {
                sample(oldPosition.positionMs)
                last = newPosition.positionMs
                position = last
                if (reason == Player.DISCONTINUITY_REASON_SEEK) cancel()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                sample(player.currentPosition)
                playing = isPlaying
                if (playing) cancel()
                updateSleep(playing)
            }
        }
        val analytics = object : AnalyticsListener {
            override fun onBandwidthEstimate(
                eventTime: AnalyticsListener.EventTime, totalLoadTimeMs: Int, totalBytesLoaded: Long, bitrateEstimate: Long,
            ) {
                transferred += totalBytesLoaded
                bandwidth = bitrateEstimate
            }
        }
        player.addListener(listener)
        player.addAnalyticsListener(analytics)
        val clock = scope.launch {
            var lastSave = SystemClock.elapsedRealtime()
            while (true) {
                duration = player.duration.coerceAtLeast(0)
                val at = player.currentPosition
                sample(at)
                updateSleep(player.isPlaying)
                val range = loop?.range
                if (range != null && duration > 0 && player.playbackState == Player.STATE_READY && at !in range) {
                    if (range.start >= duration) repeat(null) else player.seekTo(range.start)
                }
                val now = SystemClock.elapsedRealtime()
                if (playing && now - lastSave >= 5000) {
                    save()
                    lastSave = now
                }
                advance(now, play)
                val untilEnd = if (range != null && playing) ((range.end - at) / player.playbackParameters.speed).toLong()
                    else 100L
                delay(untilEnd.coerceIn(16, if (scrolling && playing) 32 else 100))
            }
        }
        return {
            clock.cancel()
            sample(player.currentPosition)
            updateSleep(false)
            player.removeListener(listener)
            player.removeAnalyticsListener(analytics)
        }
    }
}
