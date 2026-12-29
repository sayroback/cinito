package webtor.app.local

import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Extra read-only folders («Agregar carpeta de videos», fase 2). The main folder keeps id
 * [LOCAL_ROOT_ID]; every extra gets a stable id derived from its tree, so a removed and re-added
 * folder finds its old states again and two different trees never share one.
 */
const val MAX_EXTRA_ROOTS = 8

/** `x` + first 8 hex of sha1(authority|treeDocId): never equals [LOCAL_ROOT_ID], never collides with the file bucket. */
fun extraRootId(authority: String, treeDocId: String): String {
    val digest = MessageDigest.getInstance("SHA-1").digest("$authority|$treeDocId".toByteArray(Charsets.UTF_8))
    val hex = StringBuilder()
    for (b in digest.take(4)) hex.append(String.format("%02x", b.toInt() and 0xff))
    return "x$hex"
}

/** [localRootFromTreeUri] with the extra-root id; same validation. */
fun localExtraRootFromTreeUri(uri: String?, volumeRootAcknowledged: Boolean): LocalRoot? {
    val base = localRootFromTreeUri(uri, volumeRootAcknowledged) ?: return null
    return base.copy(id = extraRootId(base.authority, base.treeDocId))
}

/**
 * Roots the scanner walks: the main folder plus [extraUris], without duplicates (same authority and tree
 * as an earlier root) and capped at [MAX_EXTRA_ROOTS] extras. A volume root among the extras needs
 * its own acknowledgement ([acknowledgedExtraIds]); the main one uses [mainVolumeAck] (R-SEC-8).
 */
fun buildLocalRoots(
    mainUri: String?,
    mainVolumeAck: Boolean,
    extraUris: List<String>,
    acknowledgedExtraIds: Set<String> = emptySet(),
): List<LocalRoot> {
    val out = ArrayList<LocalRoot>()
    val seen = HashSet<Pair<String, String>>()
    localRootFromTreeUri(mainUri, mainVolumeAck)?.let {
        out += it
        seen += it.authority to it.treeDocId
    }
    var extras = 0
    for (uri in extraUris) {
        if (extras >= MAX_EXTRA_ROOTS) break
        val probe = localExtraRootFromTreeUri(uri, false) ?: continue
        if (!seen.add(probe.authority to probe.treeDocId)) continue
        out += probe.copy(volumeRootAcknowledged = probe.id in acknowledgedExtraIds)
        extras++
    }
    return out
}

sealed interface AddRootResult {
    data class Added(val uris: List<String>, val root: LocalRoot) : AddRootResult
    /** Already scanned: it is the main folder or an extra. */
    object Duplicate : AddRootResult
    object Invalid : AddRootResult
    object TooMany : AddRootResult
    /** The authority cannot be scanned (cloud provider: no seekable fd, R-AA-14). */
    object UnsupportedProvider : AddRootResult
}

/** Adds [uri] to [current]; pure list logic, the grant is taken by the caller. */
fun addExtraRoot(mainUri: String?, current: List<String>, uri: String): AddRootResult {
    val probe = localExtraRootFromTreeUri(uri, false) ?: return AddRootResult.Invalid
    if (!LocalFolderScanner.isScannableAuthority(probe.authority)) return AddRootResult.UnsupportedProvider
    val known = buildLocalRoots(mainUri, false, current)
    if (known.any { it.authority == probe.authority && it.treeDocId == probe.treeDocId }) return AddRootResult.Duplicate
    if (current.size >= MAX_EXTRA_ROOTS) return AddRootResult.TooMany
    return AddRootResult.Added(current + uri, probe)
}

fun removeExtraRoot(current: List<String>, rootId: String): List<String> =
    current.filterNot { localExtraRootFromTreeUri(it, false)?.id == rootId }

/** Persisted list of extra tree URIs (JSON array of strings). Malformed input yields an empty list. */
fun encodeExtraRoots(uris: List<String>): String = JsonArray(uris.map { JsonPrimitive(it) }).toString()

fun parseExtraRoots(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    val arr = try {
        Json.parseToJsonElement(raw) as? JsonArray ?: return emptyList()
    } catch (_: IllegalArgumentException) {
        return emptyList()
    }
    val out = LinkedHashSet<String>()
    for (el in arr) {
        val s = (el as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: continue
        if (localExtraRootFromTreeUri(s, false) != null) out += s
    }
    return out.take(MAX_EXTRA_ROOTS)
}

/** What Ajustes shows for an extra folder. [label] is the last path segment of the tree id, sanitised. */
data class ExtraRootInfo(val id: String, val uri: String, val label: String, val needsVolumeAck: Boolean)

fun describeExtraRoots(uris: List<String>, acknowledged: Set<String> = emptySet()): List<ExtraRootInfo> =
    uris.mapNotNull { uri ->
        val r = localExtraRootFromTreeUri(uri, false) ?: return@mapNotNull null
        val label = sanitizeLocalName(r.treeDocId.substringAfterLast(':').substringAfterLast('/').ifBlank { r.treeDocId })
        ExtraRootInfo(r.id, uri, label, r.isVolumeRoot && r.id !in acknowledged)
    }

/**
 * True when some stored reference still needs the persisted grant of [treeOrDocUri]: the main folder, an
 * extra root, or a picked file. Releasing a grant that is still referenced would silently break playback.
 * Compared by (authority, document id), never by string prefix.
 */
fun isGrantReferenced(
    treeOrDocUri: String,
    mainFolderUri: String?,
    extraUris: List<String>,
    pickedUris: List<String>,
): Boolean {
    val target = grantRef(treeOrDocUri) ?: return false
    return (listOfNotNull(mainFolderUri) + extraUris + pickedUris).any { grantRef(it) == target }
}

private fun grantRef(uri: String): DocRef? = parseDocRef(uri)

/** Id of the bucket that holds individually picked files. Never a scanned root. */
const val LOCAL_FILES_ROOT_ID = "files"

