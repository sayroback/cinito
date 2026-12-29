package webtor.app.local

import java.io.ByteArrayOutputStream

/** `(authority, documentId)` identity of a SAF document. */
data class DocRef(val authority: String, val docId: String)

/**
 * What the torrent library already owns, so the scanner never adopts it:
 * `files[].uri`, `downloadGroupUri` (any ancestor folder) and MediaStore `_ID`.
 */
class LocalClaims(
    val fileDocs: Set<DocRef> = emptySet(),
    val groupDocs: Set<DocRef> = emptySet(),
    val mediaStoreIds: Set<Long> = emptySet(),
) {
    fun isClaimed(video: LocalVideo): Boolean {
        if (DocRef(video.authority, video.docId) in fileDocs) return true
        if (groupDocs.isNotEmpty() && video.ancestorDocIds.any { DocRef(video.authority, it) in groupDocs }) return true
        if (video.authority == MEDIA_AUTHORITY) {
            val id = video.docId.substringAfterLast(':').toLongOrNull()
            if (id != null && id in mediaStoreIds) return true
        }
        return false
    }

    companion object {
        const val MEDIA_AUTHORITY = "com.android.providers.media.documents"

        /** Builds claims from raw URI strings. Unparseable strings are ignored. */
        fun fromUris(fileUris: Collection<String>, groupUris: Collection<String>): LocalClaims {
            val files = HashSet<DocRef>()
            val groups = HashSet<DocRef>()
            val ids = HashSet<Long>()
            fun addTo(target: MutableSet<DocRef>, uri: String) {
                parseMediaStoreId(uri)?.let { ids += it; return }
                parseDocRef(uri)?.let { target += it }
            }
            fileUris.forEach { addTo(files, it) }
            groupUris.forEach { addTo(groups, it) }
            return LocalClaims(files, groups, ids)
        }
    }
}

/**
 * Parses `content://AUTH/tree/T/document/D` and `content://AUTH/document/D` (D decoded);
 * a bare `content://AUTH/tree/T` yields the tree document. Pure String logic.
 */
fun parseDocRef(uri: String): DocRef? {
    val rest = uri.removePrefix("content://").takeIf { it.length != uri.length } ?: return null
    val slash = rest.indexOf('/')
    if (slash <= 0) return null
    val authority = rest.substring(0, slash)
    val parts = rest.substring(slash + 1).substringBefore('?').split('/')
    val docIdx = parts.indexOf("document")
    val docRaw = when {
        docIdx >= 0 && docIdx + 1 < parts.size -> parts[docIdx + 1]
        parts.firstOrNull() == "tree" && parts.size >= 2 -> parts[1]
        else -> return null
    }
    val doc = percentDecode(docRaw) ?: return null
    if (doc.isEmpty()) return null
    return DocRef(authority, doc)
}

/** `content://media/external/video/media/123` (and the `file/` variant) to the MediaStore `_ID`. */
fun parseMediaStoreId(uri: String): Long? {
    if (!uri.startsWith("content://media/")) return null
    return uri.substringBefore('?').substringAfterLast('/').toLongOrNull()
}

internal fun percentDecode(s: String): String? {
    if (!s.contains('%')) return s
    val out = ByteArrayOutputStream(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '%') {
            if (i + 2 >= s.length) return null
            val hi = Character.digit(s[i + 1], 16)
            val lo = Character.digit(s[i + 2], 16)
            if (hi < 0 || lo < 0) return null
            out.write(hi * 16 + lo)
            i += 3
        } else {
            val bytes = c.toString().toByteArray(Charsets.UTF_8)
            if (Character.isHighSurrogate(c) && i + 1 < s.length) {
                val pair = s.substring(i, i + 2).toByteArray(Charsets.UTF_8)
                out.write(pair, 0, pair.size)
                i += 2
            } else {
                out.write(bytes, 0, bytes.size)
                i++
            }
        }
    }
    return String(out.toByteArray(), Charsets.UTF_8)
}
