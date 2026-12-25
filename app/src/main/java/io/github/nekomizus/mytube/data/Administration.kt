package io.github.nekomizus.mytube.data

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

internal enum class Section {
    TOKENS, QUEUE, USERS, CATEGORIES, SIGNUPS, INVITES, REQUESTS, PROVIDERS, DOWNLOADER,
    STORAGE, UNLABELED, LIMITS, RATES, DUPLICATES;

    fun visible(viewer: Viewer) = when (this) {
        TOKENS -> viewer.fullSession
        QUEUE -> viewer.fullSession && viewer.canWatch
        STORAGE, UNLABELED -> viewer.canSetStorage
        else -> viewer.administrator
    }
}

internal val JSONObject.fields get() = keys().asSequence().toList()
internal val JSONObject.rows get() = getJSONArray("items").mapItems { it }

internal class SettingsData(
    val data: JSONObject,
    val policy: JSONObject? = null,
    val categories: JSONObject? = null,
) {
    val choices get() = categories!!.rows.associate { it.getLong("id") to it.getString("name") }
    val defaultCategory get() = policy!!.getLong("default_category")
    val mode get() = policy!!.getString("signup")
}

/** Bound to one verified login. Never replay a write after a failed request. */
internal class SettingsAccess(
    val api: Api, val viewer: Viewer, private val changed: (Viewer) -> Unit,
) {
    suspend fun verify() {
        val current = api.me()
        if (current != viewer) {
            changed(current)
            throw ApiError(403)
        }
    }

    suspend fun <T> checked(section: Section, verifyFirst: Boolean = true, block: suspend Api.() -> T): T {
        if (!section.visible(viewer)) throw ApiError(403)
        return account(verifyFirst, block)
    }

    suspend fun <T> account(verifyFirst: Boolean = true, block: suspend Api.() -> T): T {
        if (api.appToken || !viewer.fullSession) throw ApiError(403)
        if (verifyFirst) verify()
        try {
            return api.block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A 403 can also mean a disabled signup mode. Re-read identity before
            // deciding whether to discard this session's controls and cached pages.
            if ((e as? ApiError)?.status != 401) {
                try { verify() } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { }
            }
            throw e
        }
    }

    suspend fun password(current: String, password: String, confirm: String) {
        if (!viewer.canChangePassword) throw ApiError(403)
        require(current.isNotEmpty() && validPassword(password, confirm))
        account {
            http.request(instance.api("me", "password"), "PUT", JSONObject()
                .put("current", current).put("password", password).put("confirm", confirm))
        }
    }

    suspend fun load(section: Section, offset: Int = 0, target: String = "category",
                     verifyFirst: Boolean = true): SettingsData = checked(section, verifyFirst) {
        suspend fun admin(name: String) = http.request(instance.api("admin", name)).data
        suspend fun listing(name: String) = http.request(instance.api("admin", name).page(offset)).data
        when (section) {
            Section.TOKENS -> SettingsData(http.request(instance.api("me", "tokens").page(offset)).data)
            Section.QUEUE -> SettingsData(http.request(instance.api("queue")).data.also {
                if (it.getLong("user") != viewer.id) throw ApiError(0)
            })
            Section.USERS -> SettingsData(listing("users"), admin("signups"), categories())
            Section.CATEGORIES -> SettingsData(categories(), admin("signups"))
            Section.SIGNUPS -> SettingsData(admin("signups"), categories = categories())
            Section.INVITES -> SettingsData(listing("invites"), admin("signups"))
            Section.REQUESTS -> SettingsData(listing("requests"), admin("signups"))
            Section.PROVIDERS -> SettingsData(admin("sources"))
            Section.DOWNLOADER, Section.RATES -> SettingsData(admin("downloader").getJSONObject("configs"))
            Section.STORAGE -> SettingsData(admin("storage"))
            Section.UNLABELED -> {
                val home = http.request(instance.api("home").query("feed" to "downloads")).data
                if (home.getLong("user") != viewer.id) throw ApiError(0)
                val items = home.getJSONArray("videos").mapItems { it }.filter {
                    it.optBoolean("local") && it.optBoolean("unlabeled")
                }
                SettingsData(JSONObject().put("items", JSONArray(items)))
            }
            Section.LIMITS -> {
                require(target in listOf("category", "user"))
                SettingsData(http.request(instance.api("admin", "limits").page(offset).query("target" to target)).data)
            }
            Section.DUPLICATES -> SettingsData(listing("duplicates"))
        }
    }

    private suspend fun Api.categories(): JSONObject {
        // Category selectors must also offer the default and assignments beyond page one.
        val url = instance.api("admin", "categories")
        val result = http.request(url.page(0)).data
        val rows = result.getJSONArray("items")
        var page = result
        while (page.optJSONObject("pagination")?.optBoolean("more") == true) {
            if (page.getJSONArray("items").length() == 0) throw ApiError(0)
            page = http.request(url.page(rows.length())).data
            page.rows.forEach { rows.put(it) }
        }
        result.remove("pagination")
        return result
    }

    suspend fun issue(name: String, days: String, scopes: Set<String>, available: Set<String>): String {
        require(name.trim().length in 1..80 && validLifetime(days))
        require("library:read" in scopes && available.containsAll(scopes) && "session" !in scopes &&
            viewer.scopes.containsAll(scopes))
        val body = JSONObject().put("name", name.trim()).put("scopes", JSONArray(scopes))
        if (days.isNotBlank()) body.put("days", days.toInt())
        return checked(Section.TOKENS) {
            http.request(instance.api("me", "tokens"), "POST", body).data.getString("token")
        }
    }

    suspend fun revoke(id: Long) = checked(Section.TOKENS) {
        http.request(instance.api("me", "tokens", id.toString()), "DELETE")
    }

    suspend fun admin(section: Section, method: String, body: JSONObject?, vararg path: String): JSONObject {
        if (!viewer.administrator) throw ApiError(403)
        require(section != Section.TOKENS && section != Section.QUEUE)
        if (path.first() == "users" && path.getOrNull(1)?.toLongOrNull() == 1L) throw ApiError(403)
        return checked(section) { http.request(instance.api("admin", *path), method, body).data }
    }
}

internal fun validLifetime(days: String) = days.isBlank() ||
    (days.length <= 4 && days.all { it in '0'..'9' } && days.toIntOrNull() in 1..3650)

internal fun validPassword(password: String, confirm: String) =
    password.codePointCount(0, password.length) in 12..128 && confirm == password

internal fun memberPatch(user: JSONObject, category: Long, overrides: Map<String, String>): JSONObject {
    require(user.getLong("id") != 1L && !user.optBoolean("admin") && category > 0)
    val patch = JSONObject()
    if (category != user.count("category_id")) patch.put("category_id", category)
    val changes = JSONObject()
    overrides.forEach { (key, value) ->
        require(value in listOf("inherit", "allow", "deny"))
        if (user.getJSONObject("overrides").getString(key) != value) changes.put(key, value)
    }
    if (changes.length() > 0) patch.put("overrides", changes)
    return patch
}

internal val windows = listOf("hourly", "daily", "weekly", "monthly")

internal fun validLimit(value: String) = value.isBlank() ||
    (value.all { it in '0'..'9' } && value.toIntOrNull() in 0..1_000_000_000)

internal fun limitBody(target: String, id: Long, values: Map<String, String>): JSONObject {
    require(target in listOf("category", "user") && id > 0 && !(target == "user" && id == 1L))
    val body = JSONObject().put("${target}_id", id)
    for (key in windows) {
        val value = values.getValue(key)
        require(validLimit(value))
        body.put(key, value.toIntOrNull() ?: JSONObject.NULL)
    }
    return body
}

internal class ProfileOption(val key: String, val field: JSONObject, config: JSONObject) {
    val choices = field.optJSONObject("choices")
    val override = config.getJSONObject("values").text(key)
    val inherited = config.getJSONObject("inherited").text(key)
    val fallback = inherited ?: field.getString("default")
    val effective = override ?: fallback
    fun label(value: String) = choices?.text(value) ?: value
    fun valid(value: String) = choices?.has(value) ?: (value.length in 1..10 && value.all { it in '0'..'9' } &&
        value.toLong() in field.getLong("minimum")..field.getLong("maximum"))
}

internal fun profileOptions(config: JSONObject) = listOf("fields", "extra").flatMap { group ->
    val fields = config.getJSONObject(group)
    fields.fields.map { key -> ProfileOption(key, fields.getJSONObject(key), config) }
}

internal fun profilePatch(config: JSONObject, changes: Map<String, String?>): JSONObject {
    val patch = JSONObject()
    for (option in profileOptions(config)) {
        if (option.key !in changes) continue
        val value = changes[option.key]
        require(value == null || option.valid(value))
        if (value != option.override) patch.put(option.key, value ?: JSONObject.NULL)
    }
    return patch
}

internal fun reviewBody(report: JSONObject, decision: String, keep: String?): JSONObject {
    val body = JSONObject().put("decision", decision)
    val channel = report.getString("kind") == "channel"
    if (decision == "dismiss") return body
    require(if (channel) decision == "tabs" || decision == "combined" else decision == "merge")
    require(keep == report.getString("first_id") || keep == report.getString("second_id"))
    return body.put("keep", keep)
}
