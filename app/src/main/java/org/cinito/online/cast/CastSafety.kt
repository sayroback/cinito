package org.cinito.online.cast

import java.io.InputStream

/**
 * Small pure helpers behind the Cast hardening (docs/LIBRARY_FLOW_V2.md §7, R-SEC).
 * No Android types, so they run in plain JVM tests.
 */
internal object CastSafety {
    /** Largest subtitle file the server will read into memory. Real subtitle files are well under 1 MiB. */
    const val MAX_SUBTITLE_BYTES = 8 * 1024 * 1024

    /** Sources the media server may serve: loopback HTTP relay and SAF/MediaStore documents. Never `file://`. */
    private val ALLOWED_SOURCE_SCHEMES = setOf("http", "content")

    fun isAllowedSourceScheme(scheme: String?): Boolean =
        scheme?.lowercase(java.util.Locale.ROOT) in ALLOWED_SOURCE_SCHEMES

    /** The per-session URL path token is 128 bits as 32 hex characters. */
    private val PATH_TOKEN = Regex("(?<=/)[0-9a-fA-F]{32}(?![0-9a-fA-F])")

    /** Replaces the session token in any URL or path with `<token>`; safe to apply to a whole log line. */
    fun redactTokens(text: String): String = PATH_TOKEN.replace(text, "<token>")

    /**
     * Reads at most [max] bytes. Returns null when the stream holds more than [max] (the caller
     * treats it as "not found") instead of buffering an unbounded source in memory.
     */
    fun readBounded(input: InputStream, max: Int = MAX_SUBTITLE_BYTES): ByteArray? {
        require(max >= 0)
        val out = java.io.ByteArrayOutputStream(minOf(max, 64 * 1024))
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > max) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
