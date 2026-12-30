package webtor.app.local

import webtor.app.Availability
import webtor.app.DownloadEntry
import webtor.app.EntryLifecycleState
import webtor.app.SavedFile
import webtor.app.naturalMediaKey

/** The only root id of the MVP: a single SAF tree (the downloads folder). */
const val LOCAL_ROOT_ID = "main"

/**
 * `LocalRoot` from the persisted tree URI (`content://AUTH/tree/T`). Returns null when [uri] is
 * null or is not a tree URI. Pure string logic, no `android.net.Uri`.
 */
fun localRootFromTreeUri(uri: String?, volumeRootAcknowledged: Boolean): LocalRoot? {
    if (uri.isNullOrBlank()) return null
    val rest = uri.removePrefix("content://").takeIf { it.length != uri.length } ?: return null
    val slash = rest.indexOf('/')
    if (slash <= 0) return null
    val authority = rest.substring(0, slash)
    val parts = rest.substring(slash + 1).substringBefore('?').split('/')
    val at = parts.indexOf("tree")
    if (at < 0 || at + 1 >= parts.size) return null
    val treeDocId = percentDecode(parts[at + 1])?.takeIf { it.isNotBlank() } ?: return null
    return LocalRoot(LOCAL_ROOT_ID, authority, treeDocId, volumeRootAcknowledged)
}

/** `lf:<key>` of a `content://<app>.playback/lf:<key>/<index>/<name>` URI; null for anything else. */
fun localKeyFromPlaybackUri(uri: String?): String? {
    if (uri.isNullOrBlank()) return null
    val base = uri.substringBefore('?')
    if (!base.startsWith("content://")) return null
    val path = base.removePrefix("content://").substringAfter('/', "")
    val decoded = percentDecode(path.substringBefore('/')) ?: return null
    return decoded.takeIf { isLocalKey(it) }
}

/** What the torrent library already owns, so the scanner never adopts it. */
fun localClaimsFromLibrary(entries: List<DownloadEntry>): LocalClaims {
    val fileUris = ArrayList<String>()
    val groupUris = ArrayList<String>()
    for (e in entries) {
        if (isLocalKey(e.key)) continue
        e.files.forEach { f -> f.uri?.let(fileUris::add) }
        e.downloadGroupUri?.let(groupUris::add)
    }
    return LocalClaims.fromUris(fileUris, groupUris)
}

/** Entries handed to metadata lookup. Locals never go (R-SEC-9); their names are private. */
fun metadataEligibleEntries(entries: List<DownloadEntry>): List<DownloadEntry> =
    entries.filterNot { isLocalKey(it.key) }

/** Read-only view of a recognised video for the UI. Never stored in `library`, never persisted as such. */
data class LocalItem(
    val key: String,
    val name: String,
    /** Title for display: user/lookup title, else guessed from the file name. */
    val title: String,
    val year: Int?,
    val season: Int?,
    val episode: Int?,
    /** Sanitised name of the folder holding the file (shown as «De tu carpeta · X»). */
    val folderName: String?,
    val sizeBytes: Long,
    val positionMs: Long,
    val durationMs: Long,
    val watched: Boolean,
    val lastWatchedAt: Long,
    val firstSeenAt: Long,
    val hidden: Boolean,
    /** Adopted in a recent scan and not yet seen: «+N nuevos». */
    val isNew: Boolean,
    val availability: Availability,
    /**
     * Synthetic, read-only adapter so playback, Cast and Details can treat the item like a download.
     * It never enters `UiState.library`.
     */
    val entry: DownloadEntry,
    /** Picked with «Elegir archivos»: not rescanned, and its folder is unknown. */
    val isPicked: Boolean = false,
    /** Last network lookup (0 = never) and whether a title was already set (by the user or a lookup). */
    val lookupAt: Long = 0L,
    val hasTitleOverride: Boolean = false,
) {
    val progressFraction: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    /** «Seguir viendo»: a position was saved and the video is not finished. */
    val isContinueCandidate: Boolean
        get() = !hidden && !watched && positionMs > 0L && availability == Availability.Available
}

/** Synthetic `DownloadEntry` for [state]. Null when the state does not belong to [root]. */
fun syntheticLocalEntry(state: LocalVideoState, root: LocalRoot, parsed: ParsedLocalName? = null): DownloadEntry? =
    syntheticLocalEntryFor(state, root, parsed)

/**
 * Same, for any origin: a scanned file needs its [root] (null or another authority gives null); a picked
 * file («Elegir archivos») carries its own document URI and needs no root.
 */
fun syntheticLocalEntryFor(state: LocalVideoState, root: LocalRoot?, parsed: ParsedLocalName? = null): DownloadEntry? {
    val p = parsed ?: LocalFilenameParser.parse(state.name)
    val title = state.title?.takeIf { it.isNotBlank() } ?: p.title
    val uri = state.fileUri ?: run {
        if (root == null || state.authority != root.authority) return null
        localDocumentUri(LocalRoot(root.id, state.authority, root.treeDocId), state.docId)
    }
    val position = state.positionMs
    val file = SavedFile(
        index = 0,
        name = state.name,
        path = state.name,
        length = state.size,
        uri = uri,
        progress = 1.0,
        verifiedBytes = state.size,
        playbackPositionMs = position,
        playbackDurationMs = state.durationMs,
        bookmarkUpdatedAt = if (position > 0L) state.lastWatchedAt.coerceAtLeast(1L) else 0L,
        completedAt = if (state.watched) state.lastWatchedAt.coerceAtLeast(1L) else 0L,
    )
    return DownloadEntry(
        key = state.key,
        title = title,
        source = "",
        metadata = "",
        engineId = null,
        destination = "",
        files = listOf(file),
        selected = setOf(0),
        paused = true,
        addedAt = state.firstSeenAt,
        lifecycleState = EntryLifecycleState.COMPLETED,
        metadataReady = true,
        autoSelect = false,
        directPlay = false,
        lastPlayedAt = state.lastWatchedAt.takeIf { it > 0L },
    )
}

/**
 * Builds the visible and hidden item lists. [visibleKeys] null means "no scan yet": every
 * non-stale state is shown. [unreachable] marks items as «sin acceso a la carpeta» instead of dropping them.
 * Single-root form kept for the main folder; see the multi-root overload.
 */
fun buildLocalItems(
    states: List<LocalVideoState>,
    root: LocalRoot?,
    visibleKeys: Set<String>?,
    folderNames: Map<String, String?>,
    newKeys: Set<String>,
    unreachable: Boolean = false,
    parse: (String) -> ParsedLocalName = LocalFilenameParser::parse,
): Pair<List<LocalItem>, List<LocalItem>> =
    buildLocalItems(
        states, listOfNotNull(root), visibleKeys, folderNames, newKeys,
        if (unreachable) states.mapTo(HashSet()) { it.rootId } else emptySet(), parse,
    ).let { built ->
        // Legacy contract: with no root there is nothing to show at all, picked files included.
        if (root == null) emptyList<LocalItem>() to emptyList() else built
    }

/**
 * Multi-root builder. A scanned state is shown only when one of [roots] has its `rootId` (a removed folder
 * hides its videos; they wait as stale and come back with the folder). A picked state needs no root.
 * [unreachableRoots] are root ids whose last scan lost access or found the volume missing; picked
 * files are always judged by their own stale mark.
 */
fun buildLocalItems(
    states: List<LocalVideoState>,
    roots: List<LocalRoot>,
    visibleKeys: Set<String>?,
    folderNames: Map<String, String?>,
    newKeys: Set<String>,
    unreachableRoots: Set<String> = emptySet(),
    parse: (String) -> ParsedLocalName = LocalFilenameParser::parse,
): Pair<List<LocalItem>, List<LocalItem>> {
    val rootById = roots.associateBy { it.id }
    val visible = ArrayList<LocalItem>()
    val hidden = ArrayList<LocalItem>()
    for (s in states) {
        val picked = s.isPicked
        val root = if (picked) null else rootById[s.rootId] ?: continue
        val unreachable = !picked && s.rootId in unreachableRoots
        val keep = when {
            unreachable -> true
            s.isStale -> false
            picked -> true
            visibleKeys == null -> true
            else -> s.key in visibleKeys
        }
        if (!keep) continue
        val parsed = parse(s.name)
        val entry = syntheticLocalEntryFor(s, root, parsed) ?: continue
        val item = LocalItem(
            key = s.key,
            name = s.name,
            title = entry.title,
            year = s.year ?: parsed.year,
            season = parsed.season,
            episode = parsed.episode,
            folderName = if (picked) {
                PICKED_FOLDER_LABEL
            } else {
                folderNames[s.key]?.takeIf { it.isNotBlank() }
                    ?: root?.treeDocId?.substringAfterLast(':')?.substringAfterLast('/')?.trim()?.takeIf { it.isNotBlank() }
            },
            sizeBytes = s.size,
            positionMs = s.positionMs,
            durationMs = s.durationMs,
            watched = s.watched,
            lastWatchedAt = s.lastWatchedAt,
            firstSeenAt = s.firstSeenAt,
            hidden = s.hidden,
            isNew = s.key in newKeys && !s.hidden,
            availability = if (unreachable) Availability.NoAccess else Availability.Available,
            entry = entry,
            isPicked = picked,
            lookupAt = s.lookupAt,
            hasTitleOverride = s.title != null,
        )
        if (s.hidden) hidden += item else visible += item
    }
    val order = compareByDescending<LocalItem> { it.firstSeenAt }.thenBy { it.name.lowercase() }.thenBy { it.key }
    return visible.sortedWith(order) to hidden.sortedWith(order)
}

/** Shown where the folder name goes for a file picked one by one. */
const val PICKED_FOLDER_LABEL = "Archivo elegido"

enum class LocalFolderStatus { NoFolder, NeedsVolumeAck, Ready, PermissionLost, Unavailable }

data class LocalScanUi(
    val scanning: Boolean = false,
    val folder: LocalFolderStatus = LocalFolderStatus.NoFolder,
    val lastScanAt: Long = 0L,
    /** A limit was hit: the listing may be incomplete (nothing was pruned). */
    val partial: Boolean = false,
    /** Videos adopted since the user last looked: chip «+N nuevos». */
    val newCount: Int = 0,
    /** «N videos aún no están completos · Reconocer». */
    val unconfirmed: Int = 0,
    /** False after the user dismissed the line, until the count grows. */
    val unconfirmedVisible: Boolean = false,
    /** Ids of the roots (main or extra) the last scan could not read: «sin acceso» in Ajustes. */
    val unreachableRootIds: Set<String> = emptySet(),
)

data class LocalSnapshot(
    val items: List<LocalItem> = emptyList(),
    val hidden: List<LocalItem> = emptyList(),
    val scan: LocalScanUi = LocalScanUi(),
)

/** Events the session turns into Snackbars. [userInitiated] scans only. */
sealed interface LocalNotice {
    data class ScanFinished(val newCount: Int, val unconfirmed: Int) : LocalNotice
    data class Hidden(val key: String, val title: String) : LocalNotice
}

/** Position/watched bookkeeping for a local file (same rules as `SavedFile.withPlaybackPosition`). */
fun LocalVideoState.withPlayback(positionMs: Long, durationMs: Long, now: Long): LocalVideoState {
    val atEnd = durationMs > 0 && positionMs >= durationMs - 3000
    val clamped = if (atEnd) 0L else positionMs.coerceAtLeast(0L).let { if (durationMs > 0) it.coerceAtMost(durationMs) else it }
    val finished = durationMs > 0 && positionMs * 10 >= durationMs * 9
    return copy(
        positionMs = clamped,
        durationMs = durationMs.coerceAtLeast(0L),
        watched = watched || finished,
        lastWatchedAt = if (positionMs > 0L) now else lastWatchedAt,
    )
}

/** Writes position at most every [minIntervalMs] per key, but always at the start, at the end and on 90 %. */
class LocalPositionDebouncer(private val minIntervalMs: Long = 5_000L) {
    private val lastWrite = HashMap<String, Long>()
    private val finishedSeen = HashSet<String>()

    @Synchronized
    fun shouldWrite(key: String, positionMs: Long, durationMs: Long, now: Long): Boolean {
        val last = lastWrite[key]
        val atEnd = durationMs > 0 && positionMs >= durationMs - 3000
        val finished = durationMs > 0 && positionMs * 10 >= durationMs * 9
        val firstFinish = finished && finishedSeen.add(key)
        val due = last == null || now - last >= minIntervalMs || atEnd || firstFinish
        if (due) lastWrite[key] = now
        return due
    }

    @Synchronized
    fun forget(key: String) {
        lastWrite.remove(key)
        finishedSeen.remove(key)
    }
}

/** Next episode in the same folder, only when both file names carry season/episode. */
fun nextLocalEpisode(current: LocalItem, items: List<LocalItem>): LocalItem? {
    val s = current.season
    val e = current.episode
    if (e == null) return null
    val siblings = items.filter {
        !it.hidden && it.availability == Availability.Available && it.folderName == current.folderName &&
            it.episode != null && it.key != current.key
    }
    return siblings
        .filter { (it.season ?: 0) > (s ?: 0) || ((it.season ?: 0) == (s ?: 0) && it.episode!! > e) }
        .minWithOrNull(compareBy<LocalItem>({ it.season ?: 0 }, { it.episode ?: 0 }, { naturalMediaKey(it.name) }))
}

/** The provider's size is trusted only when it equals the size recorded at scan time; a negative size means "unknown". */
fun localSizeMatches(actualSize: Long, expectedSize: Long): Boolean = actualSize < 0L || actualSize == expectedSize
