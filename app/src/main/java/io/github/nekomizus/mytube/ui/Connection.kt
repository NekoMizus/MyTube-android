package io.github.nekomizus.mytube.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.SessionModel
import io.github.nekomizus.mytube.SessionState
import io.github.nekomizus.mytube.data.Instance

@Composable
fun ConnectionScreen(state: SessionState, model: SessionModel) {
    var offline by rememberSaveable(state) { mutableStateOf(false) }
    val device = model.device
    if (state is SessionState.Disconnected && offline && device != null) {
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            DeviceScreen(device) { offline = false }
        }
        return
    }
    val height = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val compact = height < 720.dp
    Box(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = if (compact) 12.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
        ) {
            when (state) {
                SessionState.Starting -> Loading(Modifier.fillMaxWidth())
                is SessionState.Setup -> SetupForm(state, height, model::connect, model::forgetAddress)
                is SessionState.SignIn -> SignInForm(state, model)
                is SessionState.Disconnected -> {
                    Brand()
                    Heading(R.string.server_unavailable, state.address)
                    Notice(state.error)
                    if (device?.saved?.isNotEmpty() == true) {
                        MainButton(R.string.on_device, false, action = { offline = true })
                    }
                    MainButton(R.string.retry, false, action = model::restore)
                    if (device?.saved?.isNotEmpty() == true) {
                        Text("Changing instances removes videos saved on this device.", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton({ model.signOut(true) }, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.edit_instance))
                    }
                }
                is SessionState.Online -> Unit
            }
        }
    }
}

@Composable
private fun Heading(title: Int, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(title), fontSize = 29.sp, lineHeight = 35.sp, letterSpacing = (-0.8).sp,
            fontWeight = FontWeight.Bold)
        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ConnectionArt(compact: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth().height(if (compact) 88.dp else 134.dp).background(
            Brush.horizontalGradient(listOf(colors.surfaceContainerLow, colors.secondaryContainer, colors.surfaceContainerLow)),
            RoundedCornerShape(24.dp),
        ), contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val step = 16.dp.toPx()
            for (x in -12..12) for (y in -3..3) {
                val point = center + Offset(x * step, y * step)
                if (point.x in step..size.width - step && point.y in 0f..size.height) {
                    drawCircle(colors.onSurface.copy(alpha = .09f), 1.dp.toPx(), point)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(.79f), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Device(Icons.Outlined.Dns)
            ConnectionLine()
            Image(painterResource(R.drawable.brand), null, Modifier.size(70.dp, 49.dp).rotate(-8f))
            ConnectionLine()
            Device(Icons.Outlined.Smartphone)
        }
    }
}

@Composable
private fun Device(icon: ImageVector) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 2.dp) {
        Icon(icon, null, Modifier.padding(11.dp).size(26.dp))
    }
}

@Composable
private fun RowScope.ConnectionLine() {
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f)
    Canvas(Modifier.weight(1f).height(6.dp)) {
        val count = (size.width / 8.dp.toPx()).toInt()
        repeat(count) { drawCircle(color, 1.6.dp.toPx(), Offset((it + .5f) * size.width / count, center.y)) }
    }
}

@Composable
private fun SetupForm(
    state: SessionState.Setup, height: Dp, connect: (Instance) -> Unit, forget: (String) -> Unit,
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val saved = remember(state.address) { state.address.takeIf { it.isNotBlank() }?.let { Instance.parse(it) } }
    var address by rememberSaveable { mutableStateOf(saved?.addressWithoutPort.orEmpty()) }
    var port by rememberSaveable { mutableStateOf(saved?.customPort.orEmpty()) }
    var recent by remember { mutableStateOf(false) }
    var submitted by rememberSaveable { mutableStateOf(false) }
    var help by rememberSaveable { mutableStateOf(false) }
    var edited by remember { mutableStateOf(false) }
    LaunchedEffect(state.notice, state.busy) { if (state.notice != null) edited = false }
    val result = remember(address, port) { runCatching { Instance.parse(address, port) } }
    val instance = result.getOrNull()
    val problem = if (submitted) result.exceptionOrNull() as? Instance.Invalid else null
    fun submit() {
        submitted = true
        if (instance != null) {
            focus.clearFocus()
            connect(instance)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Brand(Modifier.weight(1f))
        if (state.recent.isNotEmpty()) Box {
            ActionIcon(Icons.Rounded.History, R.string.recent_instances) { recent = true }
            DropdownMenu(recent, onDismissRequest = { recent = false }) {
                Text(stringResource(R.string.recent_instances), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                state.recent.forEach { url ->
                    Row(Modifier.widthIn(max = 300.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = {
                                val selected = Instance.parse(url)
                                address = selected.addressWithoutPort
                                port = selected.customPort
                                edited = true
                                recent = false
                            }, enabled = !state.busy, modifier = Modifier.weight(1f),
                        ) {
                            Text(url, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface)
                        }
                        IconButton(
                            onClick = {
                                if (instance?.address == url) {
                                    address = ""
                                    port = ""
                                    submitted = false
                                }
                                if (state.recent.size == 1) recent = false
                                forget(url)
                            }, enabled = !state.busy,
                        ) { Icon(Icons.Rounded.Close, stringResource(R.string.forget_instance, url)) }
                    }
                }
            }
        }
        ActionIcon(Icons.AutoMirrored.Rounded.HelpOutline, R.string.address_help) { help = true }
    }
    if (height >= 560.dp) ConnectionArt(compact = height < 720.dp)
    Heading(R.string.connect_title, stringResource(R.string.connect_intro))
    Input(address, {
        if (address == saved?.addressWithoutPort && port == saved.customPort && it != address &&
            (it.isEmpty() || it.length > address.length + 1)) port = ""
        address = it
        edited = true
    }, R.string.instance_address, Icons.Rounded.Link,
        placeholder = R.string.address_hint, kind = KeyboardType.Uri, enabled = !state.busy,
        error = problem?.problem == Instance.Problem.ADDRESS)
    Input(port, { port = it; edited = true }, R.string.port, Icons.Rounded.Numbers,
        placeholder = R.string.port_hint, kind = KeyboardType.Number, enabled = !state.busy, onDone = ::submit,
        error = problem != null && problem.problem != Instance.Problem.ADDRESS)
    if (problem != null) Notice(context.message(problem))
    else if (state.notice != null && !edited) Notice(state.notice)
    if (instance != null) InstanceLabel(instance)
    MainButton(if (state.busy) R.string.connecting else R.string.connect, state.busy, action = ::submit)
    if (help) AlertDialog(
        onDismissRequest = { help = false },
        title = { Text(stringResource(R.string.address_help)) },
        text = { Text(stringResource(R.string.address_help_body)) },
        confirmButton = { TextButton({ help = false }) { Text(stringResource(R.string.ok)) } },
    )
}

@Composable
private fun InstanceLabel(instance: Instance) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(if (instance.secure) Icons.Outlined.Lock else Icons.Outlined.LockOpen, null, Modifier.size(19.dp), tint = color)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(instance.address, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (!instance.secure) Text(stringResource(R.string.plain_warning), color = color,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

private enum class Method { PASSWORD, TOKEN, REGISTER }

@Composable
private fun SignInForm(state: SessionState.SignIn, model: SessionModel) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var method by rememberSaveable { mutableStateOf(Method.PASSWORD) }
    var username by rememberSaveable { mutableStateOf("") }
    // Credentials live only in this composition. Never put them in an Activity state bundle.
    var secret by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var edited by remember { mutableStateOf(false) }
    val token = method == Method.TOKEN
    val signup = method == Method.REGISTER
    val pending = state.notice == stringResource(R.string.approval_pending)
    fun switch(target: Method) {
        method = target
        secret = ""
        confirm = ""
        invite = ""
        error = null
        edited = true
    }
    LaunchedEffect(state.notice, state.busy) {
        if (state.notice != null) {
            if (pending) switch(Method.PASSWORD)
            edited = false
        }
    }
    fun back() {
        if (!state.busy) {
            if (method == Method.PASSWORD) model.changeAddress() else switch(Method.PASSWORD)
        }
    }
    BackHandler { back() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        BackButton(::back)
        Brand(Modifier.padding(start = 8.dp))
    }
    if (state.server.signup == "setup") {
        Heading(R.string.setup_required, stringResource(R.string.setup_info))
        InstanceLabel(state.server.instance)
        MainButton(R.string.edit_instance, false, action = ::back)
        return
    }
    val requiresInvite = signup && state.server.signup == "invite"
    val enabled = !state.busy && secret.isNotEmpty() && (token || username.isNotBlank()) &&
        (!signup || confirm.isNotEmpty()) && (!requiresInvite || invite.isNotBlank())
    fun submit() {
        if (!enabled) return
        focus.clearFocus()
        error = when {
            token && !Regex("mt_[a-zA-Z0-9_-]{43}").matches(secret.trim()) -> context.getString(R.string.token_format)
            signup && confirm != secret -> context.getString(R.string.password_confirm_error)
            else -> null
        }
        if (error != null) return
        if (token) model.signIn(token = secret.trim())
        else model.signIn(username, secret, mode = state.server.signup.takeIf { signup }, confirm = confirm, invite = invite)
    }

    val title = when (method) {
        Method.PASSWORD -> R.string.sign_in
        Method.TOKEN -> R.string.auth_token_title
        Method.REGISTER -> if (state.server.signup == "approval") R.string.request_account else R.string.sign_up
    }
    Heading(title, stringResource(when {
        token -> R.string.auth_token_intro
        signup && state.server.signup == "approval" -> R.string.approval_info
        signup -> R.string.signup_info
        else -> R.string.sign_in_intro
    }))
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Box(Modifier.fillMaxWidth().padding(14.dp)) { InstanceLabel(state.server.instance) }
    }
    if (!token) Input(username, { username = it; edited = true }, R.string.username, Icons.Outlined.Person,
        enabled = !state.busy)
    key(method) {
        Input(secret, { secret = it; error = null; edited = true },
            if (token) R.string.auth_token_title else R.string.password, if (token) Icons.Outlined.Key else Icons.Outlined.Lock,
            enabled = !state.busy, kind = KeyboardType.Password, onDone = if (signup) null else ::submit)
    }
    if (signup) {
        Input(confirm, { confirm = it; error = null; edited = true }, R.string.confirm_password, Icons.Outlined.Lock,
            kind = KeyboardType.Password, enabled = !state.busy, onDone = if (requiresInvite) null else ::submit)
        if (requiresInvite) Input(invite, { invite = it; edited = true }, R.string.invite, Icons.Outlined.Mail,
            kind = KeyboardType.Password, enabled = !state.busy, onDone = ::submit)
    }
    val notice = error ?: state.notice?.takeUnless { edited }
    if (notice != null) Notice(notice, error = !pending)
    MainButton(if (token) R.string.sign_in else title, state.busy, enabled = enabled, action = ::submit)
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        TextButton({ switch(if (method == Method.PASSWORD) Method.TOKEN else Method.PASSWORD) }, enabled = !state.busy) {
            Text(stringResource(if (method == Method.PASSWORD) R.string.auth_token else R.string.auth_password))
        }
        if (method == Method.PASSWORD && state.server.signup in setOf("open", "invite", "approval")) {
            TextButton({ switch(Method.REGISTER) }, enabled = !state.busy) { Text(stringResource(R.string.sign_up)) }
        }
    }
}

@Composable
internal fun Input(
    value: String, change: (String) -> Unit, label: Int, icon: ImageVector,
    kind: KeyboardType = KeyboardType.Text, placeholder: Int? = null, enabled: Boolean = true,
    error: Boolean = false, onDone: (() -> Unit)? = null,
) {
    var reveal by remember { mutableStateOf(false) }
    val protected = kind == KeyboardType.Password
    OutlinedTextField(
        value, onValueChange = change, enabled = enabled, singleLine = true, isError = error,
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        label = { Text(stringResource(label)) },
        leadingIcon = { Icon(icon, null) },
        placeholder = placeholder?.let { { Text(stringResource(it), maxLines = 1) } },
        visualTransformation = if (protected && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (protected) ({
            ActionIcon(if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                if (reveal) R.string.password_hide else R.string.password_show) { reveal = !reveal }
        }) else null,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = kind,
            imeAction = if (onDone != null) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
    )
}
