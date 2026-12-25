package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.nekomizus.mytube.R
import io.github.nekomizus.mytube.data.*
import org.json.JSONObject

@Composable
private fun NewPassword(password: String, confirm: String, change: (String) -> Unit, repeat: (String) -> Unit) {
    Input(password, change, R.string.new_password, Icons.Outlined.Lock, KeyboardType.Password)
    Hint(stringResource(R.string.password_length))
    Input(confirm, repeat, R.string.confirm_password, Icons.Outlined.Lock, KeyboardType.Password,
        error = confirm.isNotEmpty() && password != confirm)
    if (confirm.isNotEmpty() && password != confirm) Text(stringResource(R.string.password_confirm_error))
}

@Composable
internal fun PasswordAction() {
    val session = LocalBrowser.current.session
    var editing by remember { mutableStateOf(false) }
    val title = stringResource(R.string.change_password)
    TextButton({ editing = true }, Modifier.padding(horizontal = 6.dp)) { Text(title) }
    if (!editing) return
    var current by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    EditDialog(title, title, current.isNotEmpty() && validPassword(password, confirm), { editing = false }, {
        Text(stringResource(R.string.password_warning))
        Input(current, { current = it }, R.string.current_password, Icons.Outlined.Lock, KeyboardType.Password)
        NewPassword(password, confirm, { password = it }, { confirm = it })
    }) { session.changePassword(current, password, confirm) }
}

internal fun LazyListScope.tokens(panel: SettingsPanel, data: JSONObject) {
    val labels = data.getJSONObject("labels")
    val available = data.strings("available").intersect(panel.browser.viewer.scopes) - "session"
    item {
        if ("library:read" in available) AddButton("Create token") {
            panel.editor = { panel.TokenForm(available, labels) }
        } else Hint("Watch videos permission is required to create tokens.", Modifier.padding(16.dp))
    }
    items(data.rows, key = { it.getLong("id") }) { row ->
        val id = row.getLong("id")
        val name = row.getString("name")
        val expires = row.text("expires")?.let { if (row.optBoolean("expired")) "Expired $it" else "Expires $it" }
        val detail = listOf("#$id · ${expires ?: "No expiration"}",
            row.strings("scopes").joinToString("\n") { labels.text(it) ?: it }).joinToString("\n")
        Entry(name, detail) {
            panel.confirm("Revoke token?", "Disconnect $name (#$id) immediately? This cannot be undone.", "Revoke") {
                panel.access.revoke(id)
            }
        }
    }
}

@Composable
private fun SettingsPanel.TokenForm(available: Set<String>, labels: JSONObject) {
    var name by remember { mutableStateOf("") }
    var days by remember { mutableStateOf("") }
    var scopes by remember { mutableStateOf(setOf("library:read")) }
    Form("Create app token", "Create token", name.trim().length in 1..80 && validLifetime(days), {
        Field("App name", name, invalid = name.trim().length > 80) { name = it }
        Field("Lifetime in days", days, numeric = true, invalid = !validLifetime(days),
            hint = "1–3,650 days. Leave blank for no expiration.") { days = it }
        Text("Required access", style = MaterialTheme.typography.titleSmall)
        Hint(labels.text("library:read") ?: "library:read")
        for (key in available - "library:read") Toggle(labels.text(key) ?: key, key in scopes) {
            scopes = if (it) scopes + key else scopes - key
        }
    }) {
        secret = access.issue(name, days, scopes, available)
        offset = 0
    }
}

internal fun LazyListScope.users(panel: SettingsPanel, page: SettingsData) {
    item { AddButton("Add user") { panel.editor = { panel.AddUser(page) } } }
    items(page.data.rows, key = { it.getLong("id") }) { row ->
        val name = row.getString("username")
        if (row.getLong("id") == 1L || row.optBoolean("admin")) Entry(name, stringResource(R.string.admin_locked))
        else Entry(name, row.text("category")) { panel.editor = { panel.EditUser(page, row) } }
    }
}

@Composable
private fun SettingsPanel.AddUser(page: SettingsData) {
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var category by remember { mutableLongStateOf(page.defaultCategory) }
    val valid = name.trim().matches(Regex("[A-Za-z0-9_.-]{1,32}"))
    Form("Add user", "Create account", valid && validPassword(password, confirm) && category in page.choices, {
        Field("Username", name, invalid = name.isNotEmpty() && !valid,
            hint = "Use 1–32 letters, numbers, periods, underscores or hyphens.") { name = it }
        Picker("Category", page.choices, category) { category = it }
        NewPassword(password, confirm, { password = it }, { confirm = it })
    }) {
        send("POST", JSONObject().put("username", name.trim()).put("category_id", category)
            .put("password", password).put("confirm", confirm), "users")
    }
}

@Composable
private fun SettingsPanel.EditUser(page: SettingsData, row: JSONObject) {
    val source = row.getJSONObject("overrides")
    val permissions = page.categories!!.getJSONObject("permissions")
    var category by remember { mutableLongStateOf(row.getLong("category_id")) }
    val edits = remember { mutableStateMapOf<String, String>() }
    val patch = memberPatch(row, category, edits)
    val group = page.categories.rows.find { it.getLong("id") == category }
    Form(row.getString("username"), valid = group != null && patch.length() > 0, content = {
        Picker("Category", page.choices, category) { category = it }
        Hint("Individual choices override this category. Inherit follows future category changes.")
        for (key in source.fields) {
            val allowed = group?.getJSONObject("permissions")?.optBoolean(key) == true
            val options = mapOf("inherit" to "Inherit (${if (allowed) "allow" else "deny"})",
                "allow" to "Allow", "deny" to "Deny")
            Picker(permissions.getJSONObject(key).getString("label"), options, edits[key] ?: source.getString(key)) {
                edits[key] = it
            }
        }
        if (!page.categories.optBoolean("custom_css")) Hint("Custom CSS is disabled site-wide.")
    }) { send("PATCH", patch, "users", row.getLong("id").toString()) }
}

internal fun LazyListScope.categories(panel: SettingsPanel, page: SettingsData) {
    val permissions = page.data.getJSONObject("permissions")
    item {
        AddButton("Add category") { panel.editor = { panel.CategoryForm(permissions, null) } }
        val enabled = page.data.getBoolean("custom_css")
        Toggle("Allow custom CSS site-wide", enabled) { value ->
            panel.confirm("Custom CSS", if (value) "Allow members with permission to use custom CSS?"
                else "Disable custom CSS for everyone, including administrators?", "Apply") {
                panel.send("PUT", JSONObject().put("enabled", value), "custom-css")
            }
        }
    }
    items(page.data.rows, key = { it.getLong("id") }) { row ->
        val name = row.getString("name")
        val id = row.getLong("id")
        val default = id == page.defaultCategory
        val members = row.getInt("members")
        val granted = permissions.fields.filter { row.getJSONObject("permissions").getBoolean(it) }
            .joinToString { permissions.getJSONObject(it).getString("label") }.ifBlank { "No permissions" }
        Entry(name, "Members · $members${if (default) " · Default" else ""}\n$granted") {
            panel.editor = { panel.CategoryForm(permissions, row) }
        }
        if (members == 0 && !default) TextButton({
            panel.confirm("Delete category?", "Remove $name and its limits?", "Delete") {
                panel.send("DELETE", null, "categories", id.toString())
            }
        }, Modifier.padding(horizontal = 6.dp)) { Text("Delete $name") }
        HorizontalDivider()
    }
}

@Composable
private fun SettingsPanel.CategoryForm(permissions: JSONObject, row: JSONObject?) {
    var name by remember { mutableStateOf(row?.text("name").orEmpty()) }
    var allowed by remember {
        mutableStateOf(permissions.fields.filter { row?.getJSONObject("permissions")?.optBoolean(it) == true }.toSet())
    }
    val valid = name.trim().length in 1..40 && !name.trim().equals("admin", true)
    Form(if (row == null) "Add category" else "Edit category", valid = valid, content = {
        Field("Category name", name, invalid = name.isNotEmpty() && !valid) { name = it }
        for (key in permissions.fields) {
            val info = permissions.getJSONObject(key)
            Toggle(info.getString("label"), key in allowed) { allowed = if (it) allowed + key else allowed - key }
            Hint(info.getString("description"))
        }
    }) {
        val body = JSONObject().put("name", name.trim())
            .put("permissions", JSONObject(permissions.fields.associateWith { it in allowed }))
        if (row == null) send("POST", body, "categories")
        else send("PUT", body, "categories", row.getLong("id").toString())
    }
}

internal fun LazyListScope.signups(panel: SettingsPanel, page: SettingsData) {
    when (panel.section) {
        Section.SIGNUPS -> item {
            val data = page.data
            val modes = data.getJSONObject("modes")
            val current = modes.getJSONObject(data.getString("signup"))
            val category = page.choices[data.getLong("default_category")]
            Entry(current.getString("name"), current.getString("description") + "\nDefault category · $category") {
                panel.editor = { panel.SignupForm(page) }
            }
            HorizontalDivider()
            SettingsLink(Section.INVITES)
            SettingsLink(Section.REQUESTS)
        }
        Section.INVITES -> {
            item {
                if (page.mode == "invite") AddButton("Create invitation") {
                    panel.confirm("Create invitation?", "This private, single-use code expires in seven days.", "Create code") {
                        panel.secret = panel.send("POST", JSONObject(), "invites").getString("code")
                        panel.offset = 0
                    }
                } else Hint("Choose Invite only in Signups to issue codes.", Modifier.padding(16.dp))
            }
            items(page.data.rows, key = { it.getLong("id") }) { row ->
                val id = row.getLong("id")
                Entry("Invitation #$id", "Expires ${row.getString("expires")} UTC") {
                    panel.confirm("Revoke invitation?", "Code #$id will stop working immediately.", "Revoke") {
                        panel.send("DELETE", null, "invites", id.toString())
                    }
                }
            }
        }
        Section.REQUESTS -> {
            val approval = page.mode == "approval"
            item {
                Hint("Pending requests · ${page.data.getInt("total")}" +
                    if (approval) "" else "\nSwitch to Closed signups to approve requests.", Modifier.padding(16.dp))
            }
            items(page.data.rows, key = { it.getLong("id") }) { row ->
                val name = row.getString("username")
                Entry(name, row.text("created"))
                Row(Modifier.padding(horizontal = 8.dp)) {
                    for (decision in listOf("approve", "reject")) {
                        val label = decision.replaceFirstChar { it.uppercase() }
                        TextButton({
                            val prompt = if (decision == "approve") "Create an account for $name in the default category?"
                                else "Reject the request from $name and release the username?"
                            panel.confirm("$label request?", prompt, label) {
                                panel.send("POST", JSONObject().put("decision", decision), "requests", row.getLong("id").toString())
                            }
                        }, enabled = decision == "reject" || approval) { Text(label) }
                    }
                }
            }
        }
        else -> error("Unexpected signup section")
    }
}

@Composable
private fun SettingsPanel.SignupForm(page: SettingsData) {
    val data = page.data
    val modes = data.getJSONObject("modes")
    var mode by remember { mutableStateOf(data.getString("signup")) }
    var category by remember { mutableLongStateOf(data.getLong("default_category")) }
    Form("Signups", valid = category in page.choices, content = {
        Picker("Signup mode", modes.fields.associateWith { modes.getJSONObject(it).getString("name") }, mode) { mode = it }
        Hint(modes.getJSONObject(mode).getString("description"))
        Picker("Default category", page.choices, category) { category = it }
        Hint("Only new members receive this category.")
    }) {
        send("PUT", JSONObject().put("signup", mode).put("default_category", category), "signups")
        browser.session.signup = mode
    }
}
