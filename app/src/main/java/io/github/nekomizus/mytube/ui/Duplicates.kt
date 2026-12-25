package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
private fun Preview(item: ReportItem, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(item.title, style = MaterialTheme.typography.titleSmall)
        Text(item.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun DuplicateDialog(kind: ReportKind, id: String, dismiss: () -> Unit) {
    val browser = LocalBrowser.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var retry by remember { mutableIntStateOf(0) }
    var pages by remember { mutableStateOf<List<ReportItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var choice by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(retry) {
        error = null
        try {
            pages = browser.api.savedPages(browser.viewer, kind)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { error = context.message(e) }
    }
    val first = pages?.find { it.id == id }
    val second = pages?.find { it.id == choice && it.id != id }
    val matches = remember(pages, query) {
        val term = browser.api.instance.reportTerm(kind, query)
        pages.orEmpty().filter { it.id != id && it.matches(term) }
    }
    AlertDialog(onDismissRequest = { if (!sending) dismiss() },
        title = { Text(stringResource(R.string.duplicate_action)) },
        text = {
            when {
                pages == null && error != null -> EmptyState(Icons.Outlined.CloudOff, error!!, action = { retry++ })
                pages == null -> Loading(Modifier.fillMaxWidth())
                first == null -> Text(stringResource(R.string.duplicate_unavailable))
                else -> LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    item { Preview(first); HorizontalDivider() }
                    if (second != null) {
                        item {
                            Preview(second)
                            error?.let { Notice(it) }
                            TextButton({ choice = null; error = null }, enabled = !sending) {
                                Text(stringResource(R.string.duplicate_change))
                            }
                        }
                    } else {
                        item {
                            OutlinedTextField(query, { query = it }, singleLine = true, label = {
                                Text(stringResource(if (kind == ReportKind.VIDEO) R.string.find_video else R.string.find_channel))
                            })
                        }
                        if (matches.isEmpty()) item { Text(stringResource(R.string.no_results), Modifier.padding(12.dp)) }
                        items(matches, key = { it.id }) { item ->
                            Preview(item, Modifier.clickable { choice = item.id })
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (first != null && second != null) Button(enabled = !sending, onClick = {
                sending = true
                error = null
                scope.launch {
                    try {
                        val sent = browser.api.report(browser.viewer, first, second)
                        browser.message(context.getString(if (sent) R.string.duplicate_sent else R.string.duplicate_exists))
                        dismiss()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) { error = context.message(e) }
                    finally { sending = false }
                }
            }) { Text(stringResource(R.string.duplicate_send)) }
        },
        dismissButton = { TextButton(dismiss, enabled = !sending) { Text(stringResource(R.string.cancel)) } },
    )
}
