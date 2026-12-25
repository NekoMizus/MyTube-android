package io.github.nekomizus.mytube.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

private val Section.title get() = when (this) {
    Section.TOKENS -> R.string.tokens_settings
    Section.QUEUE -> R.string.visible_queue
    Section.USERS -> R.string.members_settings
    Section.CATEGORIES -> R.string.categories_settings
    Section.SIGNUPS -> R.string.signups_settings
    Section.INVITES -> R.string.invites_settings
    Section.REQUESTS -> R.string.requests_settings
    Section.PROVIDERS -> R.string.provider_settings
    Section.DOWNLOADER -> R.string.downloader_settings
    Section.STORAGE -> R.string.storage_settings
    Section.UNLABELED -> R.string.unlabeled_settings
    Section.LIMITS -> R.string.limits_settings
    Section.RATES -> R.string.rates_settings
    Section.DUPLICATES -> R.string.review_settings
}

@Composable
internal fun SettingsLink(section: Section) {
    val browser = LocalBrowser.current
    if (!section.visible(browser.viewer)) return
    ListItem(headlineContent = { Text(stringResource(section.title)) },
        trailingContent = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
        modifier = Modifier.clickable { browser.open("settings/${section.name}") })
}

internal fun LazyListScope.managementLinks(viewer: Viewer) {
    for (section in Section.entries.filter { it.visible(viewer) }) {
        if (section == Section.USERS) item { Heading(stringResource(R.string.management)) }
        if (section !in listOf(Section.INVITES, Section.REQUESTS, Section.UNLABELED, Section.RATES))
            item { SettingsLink(section) }
    }
}

@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Field(label: String, value: String, numeric: Boolean = false, invalid: Boolean = false,
                   hint: String? = null, update: (String) -> Unit) {
    OutlinedTextField(value, update, label = { Text(label) }, singleLine = true, isError = invalid,
        modifier = Modifier.fillMaxWidth(), supportingText = hint?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text))
}

@Composable
internal fun <T> Picker(title: String, choices: Map<T, String>, value: T?, pick: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = true }, Modifier.fillMaxWidth(), enabled = choices.isNotEmpty()) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.labelSmall)
                Text(choices[value] ?: "Choose…")
            }
            Icon(Icons.Outlined.ArrowDropDown, null)
        }
        DropdownMenu(expanded, { expanded = false }) {
            choices.forEach { (id, name) ->
                DropdownMenuItem({ Text(name) }, { expanded = false; pick(id) },
                    trailingIcon = { if (value == id) Icon(Icons.Outlined.Check, null) })
            }
        }
    }
}

@Composable
internal fun Entry(title: String, detail: String? = null, open: (() -> Unit)? = null) {
    ListItem(headlineContent = { Text(title) }, supportingContent = detail?.let { { Text(it) } },
        trailingContent = { if (open != null) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
        modifier = if (open != null) Modifier.clickable(onClick = open) else Modifier)
}

@Composable
internal fun AddButton(label: String, action: () -> Unit) {
    Button(action, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Icon(Icons.Outlined.Add, null)
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

// Only the current composition owns editors, inputs and newly issued secrets.
internal class SettingsPanel(val browser: Browser, val section: Section) {
    val access get() = browser.session.access
    val selection = mutableStateMapOf<String, Boolean>()
    var offset by mutableIntStateOf(0)
    var target by mutableStateOf("category")
    var revision by mutableIntStateOf(0)
    var editor by mutableStateOf<(@Composable () -> Unit)?>(null)
    var secret by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)
    fun refresh() {
        editor = null
        revision++
    }

    fun confirm(title: String, prompt: String, action: String, submit: suspend () -> Unit) {
        editor = { Form(title, action, content = { Text(prompt) }, submit = submit) }
    }

    suspend fun send(method: String, body: JSONObject?, vararg path: String) =
        access.admin(section, method, body, *path)
}

@Composable
internal fun SettingsPanel.Form(
    title: String, action: String = stringResource(R.string.save_setting), valid: Boolean = true,
    content: @Composable ColumnScope.() -> Unit, submit: suspend () -> Unit,
) {
    val context = LocalContext.current
    EditDialog(title, action, valid, dismiss = { editor = null }, content = content, submit = {
        try {
            submit()
            if (secret == null) browser.message(context.getString(R.string.settings_saved))
            notice = null
            refresh()
        } catch (e: ApiError) {
            if (e.status in setOf(403, 404, 409) || section == Section.DUPLICATES && e.status == 400) {
                notice = if (e.status == 403 && section in listOf(Section.INVITES, Section.REQUESTS))
                    context.getString(R.string.settings_stale) else context.message(e)
                refresh()
            } else throw e
        }
    })
}

@Composable
internal fun EditDialog(title: String, action: String, valid: Boolean, dismiss: () -> Unit,
                        content: @Composable ColumnScope.() -> Unit, submit: suspend () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
                error?.let { Notice(it) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton({
                if (!busy) {
                    busy = true
                    error = null
                    scope.launch {
                        try { submit() }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = context.message(e) }
                        finally { busy = false }
                    }
                }
            }, enabled = valid && !busy) { Text(action) }
        },
        dismissButton = { TextButton(dismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun SettingsPanel.IssuedSecret(value: String) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn, dismissOnClickOutside = false),
        onDismissRequest = { secret = null },
        title = { Text(stringResource(if (section == Section.TOKENS) R.string.new_token else R.string.new_invite)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.once_only))
                Text(value, style = MaterialTheme.typography.titleMedium)
                OutlinedButton({
                    val clip = ClipData.newPlainText("MyTube", value)
                    if (Build.VERSION.SDK_INT >= 24) {
                        clip.description.extras = PersistableBundle().apply {
                            // Clip extras predate the public constant.
                            val sensitive = if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE
                                else "android.content.extra.IS_SENSITIVE"
                            putBoolean(sensitive, true)
                        }
                    }
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                    copied = true
                }) { Text(stringResource(if (copied) R.string.secret_copied else R.string.copy_secret)) }
            }
        },
        confirmButton = { TextButton({ secret = null }) { Text(stringResource(R.string.done)) } },
    )
}

@Composable
internal fun ManagementScreen(section: Section) {
    val browser = LocalBrowser.current
    if (!section.visible(browser.viewer)) {
        LaunchedEffect(Unit) { browser.back() }
        return
    }
    val panel = remember(browser, section) { SettingsPanel(browser, section) }
    val offset = panel.offset
    val target = panel.target
    val list = rememberLazyListState()
    var result by remember(offset, target, panel.revision) { mutableStateOf<SettingsData?>(null) }
    var failure by remember(offset, target, panel.revision) { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    val context = LocalContext.current
    val changes = if (section == Section.UNLABELED) browser.catalogVersion else 0
    LaunchedEffect(offset, target, panel.notice) { list.scrollToItem(0) }
    LaunchedEffect(offset, target, panel.revision, changes) {
        loading = true
        failure = null
        var poll = false
        try {
            do {
                val page = panel.access.load(section, offset, target, verifyFirst = !poll)
                if (offset > 0 && page.data.rows.isEmpty()) {
                    panel.offset = 0
                    break
                }
                val policy = if (section == Section.SIGNUPS) page.data else page.policy
                policy?.text("signup")?.let { browser.session.signup = it }
                if (section == Section.UNLABELED) {
                    panel.selection.keys.retainAll(page.data.rows.map { it.getString("id") }.toSet())
                }
                result = page
                loading = false
                poll = section == Section.QUEUE && page.data.rows.any { it.text("state") in listOf("running", "queued") }
                if (poll) delay(4000)
            } while (poll)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            result = null
            failure = context.message(e)
        } finally { loading = false }
    }
    Column {
        Header(stringResource(section.title), back = true, search = false) {
            ActionIcon(Icons.Outlined.Refresh, R.string.refresh) { panel.notice = null; panel.refresh() }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        failure?.let { EmptyState(Icons.Outlined.CloudOff, it, action = panel::refresh) }
        result?.let { page ->
            LazyColumn(state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
                panel.notice?.let { item { Notice(it) } }
                when (section) {
                    Section.TOKENS -> tokens(panel, page.data)
                    Section.USERS -> users(panel, page)
                    Section.CATEGORIES -> categories(panel, page)
                    Section.SIGNUPS, Section.INVITES, Section.REQUESTS -> signups(panel, page)
                    Section.PROVIDERS -> providers(panel, page.data)
                    Section.DOWNLOADER, Section.RATES -> profiles(panel, page.data)
                    Section.LIMITS -> limits(panel, page.data)
                    Section.QUEUE -> queue(panel, page.data)
                    Section.STORAGE -> directories(panel, page.data)
                    Section.UNLABELED -> unlabeled(panel, page.data)
                    Section.DUPLICATES -> reports(panel, page.data)
                }
                if (page.data.optJSONArray("items")?.length() == 0)
                    item { Hint(stringResource(R.string.no_settings_entries), Modifier.padding(16.dp)) }
                val more = page.data.optJSONObject("pagination")?.optBoolean("more") == true
                if (offset > 0 || more) item {
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ panel.offset = (offset - 24).coerceAtLeast(0) }, enabled = offset > 0) { Text("Previous") }
                        Text("${offset + 1}–${offset + page.data.rows.size}")
                        TextButton({ panel.offset += page.data.rows.size }, enabled = more) { Text("Next") }
                    }
                }
            }
        }
    }
    panel.editor?.invoke()
    panel.secret?.let { panel.IssuedSecret(it) }
}
