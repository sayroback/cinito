package webtor.app.local

/**
 * «Elegir archivos» (fase 2): videos the user picks one by one with `OPEN_DOCUMENT`. Each gets its own
 * persisted READ grant; they are never rescanned. Pure logic: the caller takes the grant and
 * reads the provider columns.
 */
data class PickedFile(
    val uri: String,
    val authority: String,
    val docId: String,
    val name: String,
    val size: Long,
    val mimeType: String? = null,
)

sealed interface PickOutcome {
    val name: String
    data class Added(override val name: String, val key: String) : PickOutcome
    /** Picked again: it was hidden or stale and is back. */
    data class Restored(override val name: String, val key: String) : PickOutcome
    /** The same file moved to another document: state kept (position, watched). */
    data class Relinked(override val name: String, val key: String, val fromKey: String) : PickOutcome
    data class AlreadyThere(override val name: String, val key: String) : PickOutcome
    /** Owned by a CiniTo download: it already shows up as «Descargado». */
    data class IsDownload(override val name: String) : PickOutcome
    data class NotVideo(override val name: String) : PickOutcome
    /** Partial or temporary name, or empty. */
    data class Unusable(override val name: String) : PickOutcome
    /** Provider cannot be read with a seekable descriptor, so it could not be cast (R-AA-14). */
    data class UnsupportedSource(override val name: String) : PickOutcome
}

data class PickResult(val states: List<LocalVideoState>, val outcomes: List<PickOutcome>) {
    /** Grants to keep: picked URIs that ended up in a state. */
    val keptUris: Set<String> get() = states.mapNotNull { it.fileUri }.toSet()
}

/** Applies [picked] to [states]. Every outcome is reported; nothing is silently dropped. */
fun applyPickedFiles(
    states: List<LocalVideoState>,
    picked: List<PickedFile>,
    claims: LocalClaims,
    now: Long,
): PickResult {
    var current = states
    val outcomes = ArrayList<PickOutcome>()
    for (p in picked) {
        val name = sanitizeLocalName(p.name)
        val authorityOk = LocalFolderScanner.isScannableAuthority(p.authority)
        val isVideo = LocalCompleteness.isVideoName(name) || p.mimeType?.startsWith("video/") == true
        if (!isVideo) { outcomes += PickOutcome.NotVideo(name); continue }
        if (!authorityOk) { outcomes += PickOutcome.UnsupportedSource(name); continue }
        val size = p.size.coerceAtLeast(0L)
        val key = localKey(p.authority, p.docId, size)
        val video = LocalVideo(
            key = key, rootId = LOCAL_FILES_ROOT_ID, authority = p.authority, docId = p.docId, name = name,
            size = size, lastModified = 0L, mimeType = p.mimeType, ancestorDocIds = emptyList(), ancestorNames = emptyList(),
        )
        when (val c = LocalCompleteness.classify(video, claims, now, sampler = null, confirmed = true)) {
            is Completeness.Skip -> {
                outcomes += when (c.reason) {
                    SkipReason.Claimed -> PickOutcome.IsDownload(name)
                    SkipReason.NotVideo -> PickOutcome.NotVideo(name)
                    else -> PickOutcome.Unusable(name)
                }
                continue
            }
            Completeness.Complete -> Unit
        }
        val existing = current.firstOrNull { it.key == key }
        if (existing != null) {
            if (existing.hidden || existing.isStale) {
                current = current.map {
                    if (it.key == key) it.copy(hidden = false, staleSince = null, fileUri = if (it.isPicked) p.uri else null) else it
                }
                outcomes += PickOutcome.Restored(name, key)
            } else {
                outcomes += PickOutcome.AlreadyThere(name, key)
            }
            continue
        }
        val relinkFrom = uniquePickedRelink(current, name, size)
        if (relinkFrom != null) {
            val moved = relinkFrom.copy(
                key = key, rootId = LOCAL_FILES_ROOT_ID, authority = p.authority, docId = p.docId,
                size = size, name = name, staleSince = null, hidden = false, fileUri = p.uri,
            )
            current = current.filterNot { it.key == relinkFrom.key } + moved
            outcomes += PickOutcome.Relinked(name, key, relinkFrom.key)
            continue
        }
        current = current + LocalVideoState(
            key = key, rootId = LOCAL_FILES_ROOT_ID, authority = p.authority, docId = p.docId,
            size = size, name = name, firstSeenAt = now, fileUri = p.uri,
        )
        outcomes += PickOutcome.Added(name, key)
    }
    return PickResult(current, outcomes)
}

/** The only stale picked state with exactly this (size, name); ambiguous or none gives null (never relink on doubt). */
internal fun uniquePickedRelink(states: List<LocalVideoState>, name: String, size: Long): LocalVideoState? {
    val matches = states.filter { it.isPicked && it.isStale && it.size == size && it.name == name }
    return matches.singleOrNull()
}

/** What an availability probe found for one picked file. */
sealed interface PickedProbe {
    /** Reachable; [size] is what the provider reports now (-1 when it does not say). */
    data class Present(val size: Long) : PickedProbe
    object Missing : PickedProbe
    /** Could not tell (I/O error). The state is left alone. */
    object Unknown : PickedProbe
}

data class PickedAvailability(val states: List<LocalVideoState>, val purged: List<String>)

/**
 * Updates stale marks of picked files from [probes] (by state key). A file that vanished or changed
 * size becomes stale and keeps its facts for [LOCAL_STALE_RETENTION_MS]; one that is reachable
 * with the recorded size comes back. Scanned states are never touched here.
 */
fun applyPickedAvailability(states: List<LocalVideoState>, probes: Map<String, PickedProbe>, now: Long): PickedAvailability {
    val purged = ArrayList<String>()
    val out = ArrayList<LocalVideoState>(states.size)
    for (s in states) {
        if (!s.isPicked) { out += s; continue }
        val gone = when (val p = probes[s.key]) {
            null, PickedProbe.Unknown -> null
            PickedProbe.Missing -> true
            is PickedProbe.Present -> !localSizeMatches(p.size, s.size)
        }
        val next = when (gone) {
            true -> if (s.staleSince == null) s.copy(staleSince = now) else s
            false -> if (s.staleSince != null) s.copy(staleSince = null) else s
            null -> s
        }
        if (next.staleSince != null && now - next.staleSince >= LOCAL_STALE_RETENTION_MS) { purged += next.key; continue }
        out += next
    }
    return PickedAvailability(out, purged)
}

/**
 * Joins the reconciled scan states with the picked ones. A picked file that a scan also found
 * (same key) becomes a normal scanned state that keeps the picked file's facts.
 */
fun mergeScannedAndPicked(scanned: List<LocalVideoState>, picked: List<LocalVideoState>): List<LocalVideoState> {
    val scannedByKey = scanned.associateBy { it.key }
    val merged = scanned.map { s ->
        val p = picked.firstOrNull { it.key == s.key } ?: return@map s
        p.copy(
            rootId = s.rootId, authority = s.authority, docId = s.docId, size = s.size, name = s.name,
            staleSince = s.staleSince, fileUri = null, firstSeenAt = minOf(p.firstSeenAt, s.firstSeenAt).takeIf { it > 0L } ?: s.firstSeenAt,
        )
    }
    return merged + picked.filter { it.key !in scannedByKey }
}

/** Copy of the «Elegir archivos» result Snackbar (glosario cerrado, español). */
object LocalPickCopy {
    const val NO_RESCAN = "CiniTo no vuelve a buscar archivos sueltos: si los mueves o renombras, elígelos otra vez."
    const val NOTHING = "No se agregó ningún video."

    private fun n(count: Int, one: String, many: String) = if (count == 1) "1 $one" else "$count $many"

    fun summary(outcomes: List<PickOutcome>): String {
        if (outcomes.isEmpty()) return NOTHING
        val added = outcomes.count { it is PickOutcome.Added }
        val back = outcomes.count { it is PickOutcome.Restored || it is PickOutcome.Relinked }
        val there = outcomes.count { it is PickOutcome.AlreadyThere }
        val parts = ArrayList<String>()
        if (added > 0) parts += n(added, "video agregado", "videos agregados")
        if (back > 0) parts += n(back, "video recuperado", "videos recuperados")
        if (there > 0) parts += n(there, "ya estaba en la biblioteca", "ya estaban en la biblioteca")
        val notVideo = outcomes.count { it is PickOutcome.NotVideo }
        val dl = outcomes.count { it is PickOutcome.IsDownload }
        val unusable = outcomes.count { it is PickOutcome.Unusable }
        val unsupported = outcomes.count { it is PickOutcome.UnsupportedSource }
        if (notVideo > 0) parts += n(notVideo, "no es un video", "no son videos")
        if (dl > 0) parts += n(dl, "ya es una descarga de CiniTo", "ya son descargas de CiniTo")
        if (unusable > 0) parts += n(unusable, "está incompleto o vacío", "están incompletos o vacíos")
        if (unsupported > 0) parts += n(unsupported, "viene de un origen que no se puede reproducir ni transmitir", "vienen de orígenes que no se pueden reproducir ni transmitir")
        val head = parts.joinToString(" · ").ifEmpty { NOTHING }
        return if (added + back > 0) "$head. $NO_RESCAN" else head
    }
}
