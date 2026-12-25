package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.framework.CastContext
import io.github.nekomizus.mytube.player.Handoff
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

@Composable
internal fun CastDialog(player: Player, id: String, quality: Int, close: () -> Unit) {
    val browser = LocalBrowser.current
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val router = remember { MediaRouter.getInstance(context) }
    var cast by remember { mutableStateOf<CastContext?>(null) }
    var routes by remember { mutableStateOf(emptyList<MediaRouter.RouteInfo>()) }
    var selected by remember { mutableStateOf<MediaRouter.RouteInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val handoff = remember(selected) { Handoff(player) }
    LaunchedEffect(context) {
        cast = try {
            suspendCancellableCoroutine<CastContext?> { result ->
                CastContext.getSharedInstance(context, Dispatchers.IO.asExecutor()).addOnCompleteListener {
                    result.resume(if (it.isSuccessful) it.result else null)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { null }
        if (cast == null) error = "Google Cast needs Google Play services on this device."
    }
    val framework = cast
    val route = selected
    if (framework != null && route == null) DisposableEffect(framework) {
        val selector = framework.mergedSelector ?: return@DisposableEffect onDispose { }
        fun refresh() {
            routes = router.routes.filter { it.isEnabled && !it.isDefault && it.matchesSelector(selector) }
        }
        val callback = object : MediaRouter.Callback() {
            override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
            override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
            override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        }
        router.addCallback(selector, callback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
        refresh()
        onDispose { router.removeCallback(callback) }
    }
    if (framework != null && route != null) {
        val manager = framework.sessionManager
        LaunchedEffect(handoff) {
            try {
                handoff.transfer(manager, route, browser.api, id, quality)
                close()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "Couldn’t cast. Check that the TV can reach the server and supports this video format."
                selected = null
            }
        }
        DisposableEffect(handoff) {
            onDispose {
                handoff.disconnect(manager, route, lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
            }
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text(route?.name ?: "Cast to a device") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (route == null) {
                    error?.let { Text(it) }
                    if (routes.isEmpty() && error == null) Text("Looking for receivers on this network…")
                    if (routes.isNotEmpty()) Text("Only choose a trusted device. It receives a temporary video link.")
                    for (target in routes) TextButton({ selected = target; error = null }) {
                        Icon(Icons.Outlined.Cast, null)
                        Text(target.name, Modifier.padding(start = 12.dp))
                    }
                } else if (handoff.remote == null) Text("Connecting and checking playback…")
                else {
                    var drag by remember { mutableStateOf<Float?>(null) }
                    val position = drag?.toLong() ?: handoff.position
                    Text("${durationLabel(position / 1000)} / ${durationLabel(handoff.duration / 1000)}")
                    if (handoff.duration > 0) Slider(
                        value = position.toFloat(), onValueChange = { drag = it },
                        valueRange = 0f..handoff.duration.toFloat(),
                        onValueChangeFinished = { handoff.seek(position); drag = null },
                    )
                    Button(handoff::toggle) { Text(if (handoff.playing) "Pause" else "Play") }
                }
            }
        },
        confirmButton = { TextButton(close) { Text(if (route != null) "Disconnect" else "Cancel") } })
}
