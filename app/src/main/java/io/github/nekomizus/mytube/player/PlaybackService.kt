package io.github.nekomizus.mytube.player

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import androidx.annotation.OptIn
import androidx.compose.runtime.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import io.github.nekomizus.mytube.MainActivity

/** One process-local player. Media3 publishes its transport controls and manages foreground status. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var session: MediaSession
    private lateinit var player: ExoPlayer

    inner class LocalBinder : Binder() {
        fun player() = player
    }

    override fun onCreate() {
        super.onCreate()
        player = newPlayer(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, player).setSessionActivity(open).build()
        addSession(session)
    }

    override fun onBind(intent: Intent): IBinder? {
        val binder = super.onBind(intent)
        return if (intent.action == LOCAL) LocalBinder() else binder
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        pauseAllPlayersAndStopSelf()
    }

    override fun onDestroy() {
        session.release()
        player.release()
        super.onDestroy()
    }

    companion object {
        const val LOCAL = "io.github.nekomizus.mytube.PLAYBACK"
    }
}

@Composable
internal fun servicePlayer(context: Context, failure: () -> Unit): ExoPlayer? {
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    val failed by rememberUpdatedState(failure)
    DisposableEffect(context) {
        val intent = Intent(context, PlaybackService::class.java).setAction(PlaybackService.LOCAL)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                player = (binder as PlaybackService.LocalBinder).player()
            }
            override fun onServiceDisconnected(name: ComponentName) {
                player = null
                failed()
            }
        }
        val bound = context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        if (!bound) failed()
        onDispose {
            if (bound) context.unbindService(connection)
            context.stopService(intent)
        }
    }
    return player
}
