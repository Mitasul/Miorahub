package me.rerere.rikkahub.data.ai

import java.net.URI

internal object MemoryPolicy {
    fun endpoint(address: String): String? {
        val uri = runCatching { URI(address) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
        if (uri.port !in -1..65535 || uri.port == 0 || uri.normalize() != uri) return null
        val host = uri.host?.lowercase() ?: return null
        val defaultPort = if (scheme == "https") 443 else 80
        val port = if (uri.port == -1 || uri.port == defaultPort) "" else ":${uri.port}"
        return "$scheme://$host$port${uri.rawPath.orEmpty()}"
    }

    fun matches(query: String, names: List<String>, description: String): Boolean {
        if (names.any { it.length >= 2 && query.contains(it, ignoreCase = true) }) return true
        return keywords.findAll(description).any { query.contains(it.value, ignoreCase = true) }
    }

    private val keywords = Regex("""[a-zA-Z0-9_-]{4,}|[\u3400-\u9fff]{2,6}""")
}
