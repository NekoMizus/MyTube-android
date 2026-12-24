package io.github.nekomizus.mytube

import android.os.Bundle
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
    private val session by viewModels<SessionModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyTubeTheme {
                Surface(Modifier.fillMaxSize()) {
                    val state by session.state.collectAsStateWithLifecycle()
                    when (val current = state) {
                        is SessionState.Online -> LibraryApp(current, session::signOut)
                        else -> ConnectionScreen(state, session)
                    }
                }
            }
        }
    }
}
