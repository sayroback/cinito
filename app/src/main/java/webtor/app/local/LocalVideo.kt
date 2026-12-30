package webtor.app.local

import java.net.URLEncoder

/**
 * A file found by the folder scan. Derived index: never persisted, never placed in `library`.
 * Every text field that reaches the UI has already been through [sanitizeLocalName].
 */
data class LocalVideo(
    /** `lf:` key, see [localKey]. */
    val key: String,
    /** [LocalRoot.id] the file was found under. */
    val rootId: String,
    val authority: String,
    val docId: String,
    val name: String,
    val size: Long,
    /** Epoch millis, 0 when the provider did not report it. */
    val lastModified: Long,
    val mimeType: String?,
    /** Folder document ids between the root (excluded) and the file, outermost first. */
    val ancestorDocIds: List<String>,
    /** Sanitised folder names matching [ancestorDocIds]. */
    val ancestorNames: List<String>,
) {
    val parentName: String? get() = ancestorNames.lastOrNull()
}

/** Document tree the scanner may walk. Read-only by construction. */
data class LocalRoot(
    val id: String,
    val authority: String,
    val treeDocId: String,
    /** Volume roots (`primary:`) include camera and messaging media; they need an explicit opt-in. */
    val volumeRootAcknowledged: Boolean = false,
) {
    val isVolumeRoot: Boolean get() = treeDocId.endsWith(":")
}

private const val MAX_NAME_CHARS = 255
const val LOCAL_UNNAMED = "Sin nombre"

/**
 * Provider file names are untrusted: strips control characters, bidi overrides/isolates
 * (U+202A–202E, U+2066–2069, U+200E/F) and path separators, then caps at 255 characters.
 */
fun sanitizeLocalName(raw: String?): String {
    if (raw == null) return LOCAL_UNNAMED
    val sb = StringBuilder(minOf(raw.length, MAX_NAME_CHARS))
    var i = 0
    while (i < raw.length && sb.length < MAX_NAME_CHARS) {
        val cp = raw.codePointAt(i)
        i += Character.charCount(cp)
        val bad = cp < 0x20 || cp in 0x7F..0x9F || cp in 0x202A..0x202E ||
            cp in 0x2066..0x2069 || cp == 0x200E || cp == 0x200F || cp == 0x061C
        if (bad) continue
        val out = if (cp == '/'.code || cp == '\\'.code) '_'.code else cp
        sb.appendCodePoint(out)
    }
    val cleaned = sb.toString().trim()
    return cleaned.ifEmpty { LOCAL_UNNAMED }
}

/** `content://` URI of a document inside a tree, built without `android.net.Uri` (pure, JVM-testable). */
fun localDocumentUri(root: LocalRoot, docId: String): String =
    "content://${root.authority}/tree/${percentEncode(root.treeDocId)}/document/${percentEncode(docId)}"

internal fun percentEncode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
