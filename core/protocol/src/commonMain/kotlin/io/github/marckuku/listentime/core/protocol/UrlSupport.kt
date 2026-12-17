package io.github.marckuku.listentime.core.protocol

/** Lightweight RFC 3986 HTTP(S) URL parser usable across JVM and iOS without java.net.URI or OkHttp. */
internal data class ParsedHttpUrl(
    val scheme: String,
    val hasUserInfo: Boolean,
    val host: String,
    val port: Int?,
    val encodedPath: String,
    val encodedQuery: String?,
    val encodedFragment: String?,
) {
    val effectivePort: Int get() = port ?: if (scheme == "https") 443 else 80
}

private val SchemePrefix = Regex("^([A-Za-z][A-Za-z0-9+.\\-]*)://(.*)$")

/**
 * Parses an HTTP or HTTPS URL strictly enough for protocol validation.
 * Returns null for malformed URLs, non-http(s) schemes, control characters or invalid ports.
 */
internal fun parseHttpUrlOrNull(raw: String): ParsedHttpUrl? {
    if (raw.isEmpty() || raw.any { it.code <= 0x20 || it.code == 0x7F }) return null
    val match = SchemePrefix.matchEntire(raw) ?: return null
    val scheme = match.groupValues[1].lowercase()
    if (scheme != "http" && scheme != "https") return null
    val rest = match.groupValues[2]

    val hashIndex = rest.indexOf('#')
    val beforeHash = if (hashIndex >= 0) rest.substring(0, hashIndex) else rest
    val fragment = if (hashIndex >= 0) rest.substring(hashIndex + 1) else null

    val queryIndex = beforeHash.indexOf('?')
    val beforeQuery = if (queryIndex >= 0) beforeHash.substring(0, queryIndex) else beforeHash
    val query = if (queryIndex >= 0) beforeQueryTail(beforeHash, queryIndex) else null

    val slashIndex = beforeQuery.indexOf('/')
    val authority = if (slashIndex >= 0) beforeQuery.substring(0, slashIndex) else beforeQuery
    val path = if (slashIndex >= 0) beforeQuery.substring(slashIndex) else "/"
    if (authority.isEmpty()) return null

    val atIndex = authority.lastIndexOf('@')
    val hasUserInfo = atIndex >= 0
    val hostPort = if (atIndex >= 0) authority.substring(atIndex + 1) else authority
    if (hostPort.isEmpty()) return null

    val host: String
    val portText: String?
    if (hostPort.startsWith("[")) {
        val close = hostPort.indexOf(']')
        if (close <= 1) return null
        host = hostPort.substring(0, close + 1).lowercase()
        val after = hostPort.substring(close + 1)
        if (after.isNotEmpty() && !after.startsWith(":")) return null
        portText = if (after.isEmpty()) null else after.substring(1)
    } else {
        val colon = hostPort.lastIndexOf(':')
        if (colon >= 0) {
            host = hostPort.substring(0, colon).lowercase()
            portText = hostPort.substring(colon + 1)
        } else {
            host = hostPort.lowercase()
            portText = null
        }
        if (host.contains(':')) return null
    }
    if (host.isEmpty() || host.any { it == '/' || it == '\\' || it == '?' || it == '#' || it == '@' }) return null

    val port = if (portText == null) {
        null
    } else {
        if (portText.isEmpty() || !portText.all { it in '0'..'9' }) return null
        val parsed = portText.toIntOrNull() ?: return null
        if (parsed !in 1..65535) return null
        parsed
    }

    return ParsedHttpUrl(
        scheme = scheme,
        hasUserInfo = hasUserInfo,
        host = host,
        port = port,
        encodedPath = path,
        encodedQuery = query,
        encodedFragment = fragment,
    )
}

private fun beforeQueryTail(beforeHash: String, queryIndex: Int): String =
    beforeHash.substring(queryIndex + 1)

private const val UrlHexDigits = "0123456789ABCDEF"

internal fun percentEncode(text: String, safeChars: String, spaceAsPlus: Boolean = false): String {
    val bytes = utf8Bytes(text)
    val out = StringBuilder(bytes.size)
    for (byte in bytes) {
        val b = byte.toInt() and 0xFF
        val c = b.toChar()
        when {
            b < 128 && (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || safeChars.indexOf(c) >= 0) -> out.append(c)
            spaceAsPlus && b == 0x20 -> out.append('+')
            else -> out.append('%').append(UrlHexDigits[b ushr 4]).append(UrlHexDigits[b and 0x0F])
        }
    }
    return out.toString()
}

internal fun appendQueryParameters(baseUrl: String, query: Map<String, String>): String {
    if (query.isEmpty()) return baseUrl
    val separator = if ('?' in baseUrl) '&' else '?'
    val encoded = query.entries.joinToString("&") { (name, value) ->
        percentEncode(name, "-._~") + "=" + percentEncode(value, "-._~")
    }
    return "$baseUrl$separator$encoded"
}

internal fun encodeFormBody(fields: Map<String, String>): ByteArray {
    val encoded = fields.entries.joinToString("&") { (name, value) ->
        percentEncode(name, "-._*", spaceAsPlus = true) + "=" + percentEncode(value, "-._*", spaceAsPlus = true)
    }
    return encoded.encodeToByteArray()
}
