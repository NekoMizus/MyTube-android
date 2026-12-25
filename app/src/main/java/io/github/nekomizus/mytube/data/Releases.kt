package io.github.nekomizus.mytube.data

import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

const val RELEASE_PAGE = "https://github.com/NekoMizus/MyTube-android/releases"
private const val LATEST = "https://api.github.com/repos/NekoMizus/MyTube-android/releases/latest"

internal fun releaseStatus(installed: String, response: JSONObject): String {
    fun version(label: String): List<Int>? {
        val parts = label.removePrefix("v").split('.')
        if (parts.size != 3) return null
        return parts.map { it.toIntOrNull()?.takeIf { n -> n >= 0 && n.toString() == it } ?: return null }
    }
    val tag = response.optString("tag_name")
    if (response.optBoolean("draft") || response.optBoolean("prerelease")) return "No stable release found"
    val latest = version(tag) ?: return "Unrecognized release version"
    val current = version(installed) ?: return "Development build · Latest stable version $tag"
    val difference = current.indices.firstOrNull { current[it] != latest[it] }
    return when {
        difference == null -> "Up to date"
        current[difference] < latest[difference] -> "Update available · $tag"
        else -> "Ahead of the latest release · $tag"
    }
}

internal suspend fun checkRelease(
    installed: String, fetch: suspend () -> JSONObject = { Http(null) {}.request(LATEST.toHttpUrl()).data },
): String = try {
    releaseStatus(installed, fetch())
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    "Couldn’t check for updates. Try again later."
}
