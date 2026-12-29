package webtor.app.local

import java.security.MessageDigest

/** Non-hex prefix so sweeps that assume infohash-like keys never match a local key. */
const val LOCAL_KEY_PREFIX = "lf:"

fun isLocalKey(key: String): Boolean = key.startsWith(LOCAL_KEY_PREFIX)

/** `lf:` + sha1(authority|docId|size) first 16 hex chars. Identity is the document, never a path. */
fun localKey(authority: String, docId: String, size: Long): String {
    val digest = MessageDigest.getInstance("SHA-1").digest("$authority|$docId|$size".toByteArray(Charsets.UTF_8))
    val hex = StringBuilder(digest.size * 2)
    for (b in digest) hex.append(String.format("%02x", b.toInt() and 0xff))
    return LOCAL_KEY_PREFIX + hex.substring(0, 16)
}

/**
 * Relink by exact (size, name). Returns the candidate only when exactly one [pool] entry
 * matches; zero or several matches return null (ambiguous never relinks).
 */
fun uniqueSizeNameMatch(size: Long, name: String, pool: List<LocalVideo>): LocalVideo? {
    var found: LocalVideo? = null
    for (v in pool) {
        if (v.size == size && v.name == name) {
            if (found != null) return null
            found = v
        }
    }
    return found
}
