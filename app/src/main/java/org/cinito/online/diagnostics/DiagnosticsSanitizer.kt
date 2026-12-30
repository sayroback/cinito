package org.cinito.online.diagnostics

/**
 * Pure redaction helpers ensuring exported beta diagnostics never leak session tokens,
 * API keys, pre-shared keys, public IPs, or user storage paths.
 */
object DiagnosticsSanitizer {
    private const val MAX_TEXT_LENGTH = 1024

    private val PATH_TOKEN = Regex("(?<=/)[0-9a-fA-F]{32}(?![0-9a-fA-F])")
    private val MAGNET_URI = Regex("""(?i)magnet:\?[^\s"'<>]+""")
    private val CONTENT_URI = Regex("""content://([^/\s"'<>]+)/[^\s"'<>]+""")
    private val SECRET_KV = Regex(
        """(?i)(api[_-]?key|x-auth-psk|authorization|client[_-]?key|password|secret|bearer)\s*([:=]\s*)(?:"[^"]*"|'[^']*'|[^\s,&}]+)""",
    )
    private val STORAGE_PATH = Regex("""/(?:storage/emulated/\d+|data/user/\d+/[^/\s]+)""")
    private val IPV4 = Regex("""\b(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})\b""")

    fun sanitize(raw: String, maxLen: Int = MAX_TEXT_LENGTH): String {
        if (raw.isEmpty()) return raw
        var out = PATH_TOKEN.replace(raw, "<token>")
        out = MAGNET_URI.replace(out, "<magnet>")
        out = CONTENT_URI.replace(out) { m -> "content://${m.groupValues[1]}/<redacted>" }
        out = SECRET_KV.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}<redacted>" }
        out = STORAGE_PATH.replace(out, "<storage>")
        out = IPV4.replace(out) { m ->
            val a = m.groupValues[1].toIntOrNull() ?: return@replace m.value
            val b = m.groupValues[2].toIntOrNull() ?: return@replace m.value
            val c = m.groupValues[3].toIntOrNull() ?: return@replace m.value
            val d = m.groupValues[4].toIntOrNull() ?: return@replace m.value
            if (a > 255 || b > 255 || c > 255 || d > 255) return@replace m.value
            if (isPrivateOrLocalIpv4(a, b)) m.value else "<public-ip>"
        }
        return if (out.length > maxLen) out.take(maxLen) + "…" else out
    }

    fun sanitizeFields(fields: Map<String, String>): Map<String, String> {
        if (fields.isEmpty()) return emptyMap()
        return fields.entries.associate { (k, v) ->
            k to sanitize(v, maxLen = 256)
        }
    }

    private fun isPrivateOrLocalIpv4(a: Int, b: Int): Boolean = when {
        a == 10 -> true
        a == 127 -> true
        a == 192 && b == 168 -> true
        a == 172 && b in 16..31 -> true
        a == 169 && b == 254 -> true
        a == 0 -> true
        else -> false
    }
}
