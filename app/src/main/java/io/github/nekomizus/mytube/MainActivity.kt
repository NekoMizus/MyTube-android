package io.github.nekomizus.mytube

import android.os.Bundle
import android.content.Intent
import io.github.nekomizus.mytube.data.IncomingLink
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.os.Build
import android.util.Rational
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nekomizus.mytube.ui.ConnectionScreen
import io.github.nekomizus.mytube.ui.MyTubeTheme
import io.github.nekomizus.mytube.ui.LibraryApp

class MainActivity : ComponentActivity() {
    var floating by mutableStateOf(false)
        private set

    val canFloat get() = Build.VERSION.SDK_INT >= 26 &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    fun floatVideo(width: Int, height: Int): Boolean {
        if (Build.VERSION.SDK_INT < 26 || !canFloat) return false
        val aspect = if (width > 0 && height > 0) width.toDouble() / height else 16.0 / 9
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational((aspect.coerceIn(0.43, 2.38) * 1000).toInt(), 1000)).build()
        return try { enterPictureInPictureMode(params) } catch (_: IllegalStateException) { false }
    }

    private val session by viewModels<SessionModel>()

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        IncomingLink.from(intent)?.let { session.incoming = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) session.incoming = IncomingLink.from(intent)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 26) {
            floating = isInPictureInPictureMode
            addOnPictureInPictureModeChangedListener { floating = it.isInPictureInPictureMode }
        }
        setContent {
            MyTubeTheme {
                Surface(Modifier.fillMaxSize()) {
                    val state by session.state.collectAsStateWithLifecycle()
                    when (val current = state) {
                        is SessionState.Online -> androidx.compose.runtime.key(current.viewer) {
                            LibraryApp(current, session::signOut, session.incoming) { session.incoming = null }
                        }
                        else -> ConnectionScreen(state, session)
                    }
                }
            }
        }
    }
}
