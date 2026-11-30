package io.github.ishaansingla.focusroom.domain

/**
 * Accepts what people actually type: "192.168.1.5:8000", "focusroom.onrender.com/",
 * "https://x.y". A bare IP or localhost gets http://, anything else https://.
 */
fun normalizeServerUrl(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
    val scheme = listOf("http://", "https://").firstOrNull { trimmed.startsWith(it) }
    val rest = (if (scheme != null) trimmed.removePrefix(scheme) else trimmed).trimEnd('/')
    val host = rest.substringBefore('/').substringBefore(':')
    if (host.isEmpty()) return null
    val local = host == "localhost" || host.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))
    return (scheme ?: if (local) "http://" else "https://") + rest
}

/** http(s)://host → ws(s)://host/ws/CODE */
fun roomSocketUrl(serverUrl: String, code: String): String {
    val base = when {
        serverUrl.startsWith("https://") -> "wss://" + serverUrl.removePrefix("https://")
        serverUrl.startsWith("http://") -> "ws://" + serverUrl.removePrefix("http://")
        else -> serverUrl
    }
    return "$base/ws/${code.trim().uppercase()}"
}

val ROOM_CODE_REGEX = Regex("^[A-Za-z0-9]{4,8}$")

fun cleanRoomCode(raw: String): String = raw.filter { it.isLetterOrDigit() }.uppercase().take(8)
