package io.github.nekomizus.mytube.player

import android.content.Context
import androidx.annotation.Keep
import androidx.compose.runtime.*
import androidx.media3.common.Player
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.*
import com.google.android.gms.cast.framework.*
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import io.github.nekomizus.mytube.data.Api
import io.github.nekomizus.mytube.data.Instance
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.coroutines.resume

@Keep
class ReceiverOptions : OptionsProvider {
    override fun getCastOptions(context: Context) = CastOptions.Builder()
        .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
        .setResumeSavedSession(false)
        .setStopReceiverApplicationWhenEndingSession(true)
        .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

// Only forward a single-asset ticket for this installation. The receiver cannot use phone loopback.
internal fun Instance.receiverMedia(source: String): MediaInfo? {
    val url = media(source)?.toHttpUrlOrNull() ?: return null
    if (url.host in setOf("localhost", "::1", "0.0.0.0", "10.0.2.2") || url.host.startsWith("127.") ||
        url.querySize != 1 || url.queryParameter("ticket").isNullOrBlank() ||
        !url.encodedPath.startsWith(api("media").encodedPath + "/")) return null
    val mime = when (url.pathSegments.last().substringAfterLast('.').lowercase()) {
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        else -> "video/mp4"
    }
    return MediaInfo.Builder(url.toString()).setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
        .setContentType(mime).build()
}

private suspend fun RemoteMediaClient.start(info: MediaInfo, position: Long, playing: Boolean) =
    suspendCancellableCoroutine { continuation ->
        val request = MediaLoadRequestData.Builder().setMediaInfo(info)
            .setCurrentTime(position).setAutoplay(playing).build()
        load(request).setResultCallback { continuation.resume(it.status.isSuccess) }
    }

internal class Handoff(private val local: Player) {
    var playing by mutableStateOf(local.playWhenReady)
        private set
    var position by mutableLongStateOf(local.currentPosition.coerceAtLeast(0))
        private set
    val duration = local.duration.coerceAtLeast(0)
    var remote by mutableStateOf<RemoteMediaClient?>(null)
        private set
    private var session: CastSession? = null

    fun toggle() {
        if (playing) remote?.pause() else remote?.play()
    }

    fun seek(ms: Long) {
        remote?.seek(MediaSeekOptions.Builder().setPosition(ms.coerceIn(0, duration)).build())
    }

    suspend fun transfer(manager: SessionManager, route: MediaRouter.RouteInfo, api: Api, id: String, quality: Int) {
        local.pause()
        route.select()
        val connected = withTimeoutOrNull(20000) {
            while (manager.currentCastSession?.isConnected != true) delay(200)
            manager.currentCastSession
        } ?: error("No session")
        check(route.isSelected)
        session = connected
        val client = requireNotNull(connected.remoteMediaClient)
        // A successful sender request alone does not prove that the TV can fetch or decode the file.
        // Retry with one freshly signed URL, including on a later seek past ticket expiry.
        repeat(2) {
            val sources = api.playback(id).sources
            val source = sources.getOrNull(quality) ?: sources.first()
            val info = requireNotNull(api.instance.receiverMedia(source.url))
            check(connected.isConnected && route.isSelected)
            val ready = withTimeoutOrNull(20000) {
                if (!client.start(info, position, playing)) return@withTimeoutOrNull false
                while (connected.isConnected && client.idleReason != MediaStatus.IDLE_REASON_ERROR) {
                    if (client.mediaInfo?.contentId == info.contentId && (client.isPlaying || client.isPaused)) {
                        return@withTimeoutOrNull true
                    }
                    delay(250)
                }
                false
            }
            if (ready == true) {
                remote = client
                while (connected.isConnected && route.isSelected) {
                    if (client.idleReason == MediaStatus.IDLE_REASON_FINISHED) {
                        playing = false
                        position = 0
                        return
                    }
                    if (client.idleReason == MediaStatus.IDLE_REASON_ERROR) break
                    if (client.mediaInfo?.contentId != info.contentId) return
                    if (client.isPlaying || client.isPaused) {
                        position = client.approximateStreamPosition.coerceAtLeast(0)
                        playing = client.isPlaying
                    }
                    if (local.playWhenReady) local.pause()
                    delay(500)
                }
                remote = null
                if (!connected.isConnected || !route.isSelected) return
            }
        }
        error("Receiver could not play media")
    }

    fun disconnect(manager: SessionManager, route: MediaRouter.RouteInfo, resume: Boolean) {
        if (route.isSelected && (session == null || manager.currentCastSession === session)) {
            manager.endCurrentSession(true)
        }
        if (local.mediaItemCount > 0) {
            local.seekTo(position)
            if (resume && playing) local.play()
        }
    }
}
