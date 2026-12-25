package io.github.nekomizus.mytube.data

import android.content.Intent
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val youtubeId = Regex("[A-Za-z0-9_-]{11}")
private val nicoId = Regex("(?:[a-z]{2})?[0-9]{1,18}")

/** Extract a catalog ID locally. Never request a pasted URL or forward its tracking parameters. */
fun Instance.videoId(link: String): String? {
    if (link.any { it.isWhitespace() || it.isISOControl() } ||
        !link.startsWith("https://", true) && !link.startsWith("http://", true)) return null
    val url = link.toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || '\\' in link) return null
    val path = url.encodedPath.trimEnd('/')
    fun youtube(value: String?) = value?.takeIf(youtubeId::matches)
    fun nico(value: String?) = value?.takeIf(nicoId::matches)?.let { "nv:$it" }
    return when {
        url.scheme == root.scheme && url.host == root.host && url.port == root.port &&
            path.startsWith(root.encodedPath) -> {
            val route = path.removePrefix(root.encodedPath)
            when {
                route == "watch" -> {
                    val id = url.queryParameter("v")
                    nico(url.queryParameter("nv")) ?: youtube(id) ?: nico(id?.removePrefix("nv:"))
                }
                route.startsWith("shorts/") -> youtube(route.removePrefix("shorts/"))
                else -> null
            }
        }
        url.port != okhttp3.HttpUrl.defaultPort(url.scheme) -> null
        url.host == "youtu.be" -> youtube(path.removePrefix("/"))
        url.host in setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com") -> when {
            path == "/watch" -> youtube(url.queryParameter("v"))
            path.substringBeforeLast('/') in setOf("/shorts", "/live", "/embed") -> youtube(path.substringAfterLast('/'))
            else -> null
        }
        url.host == "nico.ms" -> nico(path.removePrefix("/"))
        url.host in setOf("nicovideo.jp", "www.nicovideo.jp", "sp.nicovideo.jp") &&
            path.startsWith("/watch/") -> nico(path.removePrefix("/watch/"))
        else -> null
    }
}

data class WatchLink(val id: String, val clip: String? = null, val startMs: Long? = null)

fun Instance.watchLink(link: String): WatchLink? {
    val id = videoId(link) ?: return null
    val url = link.toHttpUrlOrNull() ?: return null
    val local = url.newBuilder().query(null).fragment(null).build() == root.resolve("watch")
    val clip = if (local) url.queryParameter("clip") else null
    if (clip != null && !clip.matches(Regex("[a-zA-Z0-9_-]{1,128}"))) return null
    val time = url.queryParameter("t")?.removeSuffix("s")?.toLongOrNull()?.takeIf { it in 0..999999999 }
    return WatchLink(id, clip, time?.times(1000))
}

fun Instance.shareLink(id: String, clip: String? = null, startMs: Long? = null): String =
    root.newBuilder().addPathSegment("watch").build()
        .query("v" to id, "clip" to clip, "t" to startMs?.div(1000)).toString()

/** Keep the candidate inert until the signed-in installation can validate it. */
class IncomingLink private constructor(private val url: String?) {
    fun resolve(instance: Instance) = url?.let(instance::watchLink)

    companion object {
        private val sharedUrl = Regex("""(?i)(?:^|\s)(https?://\S+)""")

        fun from(intent: Intent): IncomingLink? {
            val candidate = when (intent.action) {
                Intent.ACTION_VIEW -> intent.dataString
                Intent.ACTION_SEND -> {
                    val text = intent.takeIf { it.type == "text/plain" }
                        ?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
                    if (text.length > 8192) null else sharedUrl.findAll(text).singleOrNull()?.groupValues?.get(1)
                }
                else -> return null
            }
            return IncomingLink(candidate?.takeIf { it.length <= 4096 })
        }
    }
}
