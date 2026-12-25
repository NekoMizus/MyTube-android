package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*

internal fun Browser.supports(id: String) = mediaProvider(id) in session.server.providers

internal fun Browser.canSubmit(request: DownloadRequest) = request.allowed(viewer, session.server.providers)

internal fun DownloadRequest.label() = when (kind) {
    "channel" -> when (action) {
        "add" -> R.string.add_channel
        "videos" -> R.string.refresh_videos
        "shorts" -> R.string.get_shorts
        "playlists" -> R.string.get_playlists
        else -> R.string.refresh_profile
    }
    "playlist" -> when (action) {
        "metadata" -> R.string.refresh_profile
        "videos" -> R.string.refresh_videos
        else -> R.string.import_playlist
    }
    "metadata" -> R.string.refresh_profile
    "thumbnail" -> R.string.get_thumbnail
    "comments" -> R.string.get_comments
    "subtitles" -> R.string.get_subtitles
    "dub" -> R.string.get_dub
    else -> R.string.download_video
}

@Composable
internal fun DownloadProgress() {
    val browser = LocalBrowser.current
    val downloads = browser.downloads
    val transfer = downloads.dialog ?: return
    val error = transfer.failure
    val status = transfer.status
    val canHide = transfer.ticket != null || error != null
    val title = stringResource(transfer.request.label())
    val done = stringResource(R.string.done)
    if (transfer.complete) {
        LaunchedEffect(transfer) {
            downloads.hide()
            val id = transfer.resultId
            when {
                transfer.request.action == "add" && id != null -> browser.channel(id)
                transfer.request.kind == "playlist" && transfer.request.action == "discover" ->
                    browser.playlist(id ?: transfer.request.target)
                else -> browser.message("$title · $done")
            }
        }
        return
    }
    AlertDialog(
        onDismissRequest = { if (canHide) downloads.hide() },
        icon = { Icon(Icons.Outlined.CloudDownload, null) },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(listOfNotNull(transfer.request.target, transfer.request.language).joinToString(" · "))
                if (error != null) Notice(LocalContext.current.message(error))
                else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(status?.progress ?: stringResource(when {
                        transfer.ticket == null -> R.string.submitting
                        status?.state == "running" -> R.string.job_running
                        else -> R.string.queued
                    }))
                }
            }
        },
        confirmButton = {
            if (error != null) TextButton(downloads::retry) { Text(stringResource(R.string.retry)) }
            else if (canHide) TextButton(downloads::hide) { Text(stringResource(R.string.hide_job)) }
        },
        dismissButton = {
            if (error != null) TextButton(downloads::hide) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
internal fun AddChannelDialog(dismiss: () -> Unit) {
    val browser = LocalBrowser.current
    var input by rememberSaveable { mutableStateOf("") }
    val request = addChannel(input)
    val providers = browser.session.server.providers
    val names = providers.map { stringResource(if (it == "nico") R.string.nico else R.string.youtube) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.add_channel)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.add_channel_info, names.joinToString(" / ")))
                OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.channel_address)) })
                if (input.isNotBlank() && request.provider !in providers) Notice(stringResource(R.string.provider_missing))
            }
        },
        confirmButton = {
            TextButton({ dismiss(); browser.downloads.start(request) }, enabled = browser.canSubmit(request)) {
                Text(stringResource(R.string.add_channel))
            }
        },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun AssetDialog(id: String, dismiss: () -> Unit) {
    val browser = LocalBrowser.current
    var kind by rememberSaveable { mutableStateOf<String?>(null) }
    var language by rememberSaveable { mutableStateOf("") }
    fun submit(request: DownloadRequest) {
        dismiss()
        browser.downloads.start(request)
    }
    val track = kind?.let { DownloadRequest(it, id, language = language.trim()) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(track?.label() ?: R.string.asset_actions)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (track != null) {
                    OutlinedTextField(language, { language = it }, singleLine = true,
                        isError = language.isNotBlank() && !validLanguage(language.trim()),
                        label = { Text(stringResource(R.string.track_language)) },
                        supportingText = { Text(stringResource(R.string.language_example)) })
                } else assets.forEach { asset ->
                    val request = DownloadRequest(asset, id)
                    val needsLanguage = asset == "subtitles" || asset == "dub"
                    if (needsLanguage || browser.canSubmit(request)) {
                        TextButton({ if (needsLanguage) kind = asset else submit(request) }, Modifier.fillMaxWidth()) {
                            Text(stringResource(request.label()), Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (track != null) TextButton({ submit(track) }, enabled = browser.canSubmit(track)) {
                Text(stringResource(track.label()))
            }
        },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
