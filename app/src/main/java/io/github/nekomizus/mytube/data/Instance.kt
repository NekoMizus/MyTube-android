package io.github.nekomizus.mytube.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A normalized installation root, including any reverse proxy prefix, ending in a slash. */
class Instance private constructor(val root: HttpUrl) {
    val address = root.toString().removeSuffix("/")
    val secure = root.isHttps
    val customPort = root.port.takeUnless { it == HttpUrl.defaultPort(root.scheme) }?.toString().orEmpty()
    val addressWithoutPort = root.newBuilder().port(HttpUrl.defaultPort(root.scheme)).build().toString().removeSuffix("/")
    private val apiRoot = root.newBuilder().addPathSegments("api/v1/").build()

    fun api(vararg segments: String): HttpUrl {
        val url = apiRoot.newBuilder()
        segments.forEach {
            require(it.isNotEmpty() && it != "." && it != ".." && '/' !in it && '\\' !in it)
            url.addPathSegment(it)
        }
        return url.build()
    }

    /** A proxy may strip its prefix before Flask builds a root-relative signed link. */
    fun media(link: String?, artwork: Boolean = false): String? {
        if (link.isNullOrBlank() || '\\' in link || link.startsWith("//")) return null
        val target = when {
            link.startsWith("/api/v1/") -> root.resolve(link.drop(1))
            else -> root.resolve(link)
        } ?: return null
        if (target.username.isNotEmpty() || target.password.isNotEmpty()) return null
        val sameOrigin = target.scheme == root.scheme && target.host == root.host && target.port == root.port
        if (sameOrigin && target.encodedPath.startsWith(root.encodedPath)) return target.toString()
        // Only public artwork may come from another server. Do not forward signed media tickets.
        if (artwork && target.isHttps && "ticket" !in target.queryParameterNames) return target.toString()
        return null
    }

    enum class Problem { ADDRESS, PORT, CONFLICT }
    class Invalid(val problem: Problem) : IllegalArgumentException()

    companion object {
        private val scheme = Regex("(?i)^(https?)://")
        private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

        fun parse(input: String, portInput: String = ""): Instance {
            val raw = input.trim()
            val portText = portInput.trim()
            if (raw.isBlank() || raw.length > 2048 || raw.any { it.isWhitespace() || it.isISOControl() } ||
                raw.any { it in "?#\\@" }) invalid()
            val protocol = scheme.find(raw)?.groupValues?.get(1)?.lowercase()
            val value = raw.replaceFirst(scheme, "")
            if ("://" in value || value.startsWith('/')) invalid()
            val authority = value.substringBefore('/')
            if ('%' in authority) invalid()
            val path = value.removePrefix(authority).trimEnd('/')
            if ("//" in path || path.split('/').any {
                    it.replace("%2e", ".", ignoreCase = true) in listOf(".", "..")
                }) invalid()

            // An unbracketed IPv6 literal has no inline port. The separate field still works.
            val hostPort = if ('[' !in authority && authority.count { it == ':' } > 1) "[$authority]" else authority
            val suffix = hostPort.substringAfterLast(']')
            val inline = if (':' in suffix) port(suffix.substringAfter(':')) else null
            val separate = portText.takeIf { it.isNotEmpty() }?.let(::port)
            if (separate != null && inline != null && separate != inline) throw Invalid(Problem.CONFLICT)

            val parsed = "https://$hostPort/".toHttpUrlOrNull() ?: invalid()
            val host = parsed.host
            val ipv4 = host.all { it in '0'..'9' || it == '.' }
            if (ipv4) {
                val parts = host.split('.')
                if (parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 || it != it.toInt().toString() }) invalid()
            } else if (':' !in host) {
                if (host.length > 253 || host.removeSuffix(".").split('.').any { !label.matches(it) }) invalid()
            }
            val local = host == "localhost" || host.endsWith(".local") || host == "::1" ||
                (':' in host && (host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80:"))) ||
                (ipv4 && (host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("127.") ||
                    host.startsWith("169.254.") || (host.startsWith("172.") && host.split('.')[1].toInt() in 16..31)))
            val direct = protocol == null && local && (separate ?: inline) != 443
            val transport = protocol ?: if (direct) "http" else "https"
            val chosenPort = separate ?: inline ?: when {
                direct -> 5001
                transport == "https" -> 443
                else -> 80
            }
            val prefix = path.removeSuffix("/api/v1/info").removeSuffix("/api/v1")
            val root = parsed.newBuilder().scheme(transport).port(chosenPort).encodedPath("$prefix/").build()
            return Instance(root)
        }

        private fun port(value: String): Int {
            if (value.length !in 1..5 || value.any { it !in '0'..'9' } || value.toInt() !in 1..65535) {
                throw Invalid(Problem.PORT)
            }
            return value.toInt()
        }

        private fun invalid(): Nothing = throw Invalid(Problem.ADDRESS)
    }
}
