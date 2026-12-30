package webtor.app

/**
 * In-memory watch-time accumulator for a single [DownloadEntry] (§2.1.1–§2.1.2).
 * Tracks the last observed playback position per file URI while summing real
 * forward progress across all files of the entry.
 */
data class WatchAccumulator(
    val lastPositionByUri: Map<String, Long> = emptyMap(),
    val watchedMs: Long = 0L,
)

/**
 * Updates [prev] with a playback position report for [uri] at [positionMs].
 * Only positive deltas in `1..maxDeltaMs` count as watched time; seeks and pauses
 * add `0L` and relocate the tracked position for [uri].
 */
fun accumulateWatch(
    prev: WatchAccumulator?,
    uri: String,
    positionMs: Long,
    maxDeltaMs: Long = 10_000L,
): WatchAccumulator {
    val currentPos = positionMs.coerceAtLeast(0L)
    val prevMap = prev?.lastPositionByUri ?: emptyMap()
    val prevPos = prevMap[uri]
    val delta = if (prevPos != null) currentPos - prevPos else 0L
    val added = if (prevPos != null && delta in 1L..maxDeltaMs) delta else 0L
    return WatchAccumulator(
        lastPositionByUri = prevMap + (uri to currentPos),
        watchedMs = (prev?.watchedMs ?: 0L) + added,
    )
}

/** Returns true once accumulated watch time reaches [thresholdMs] (§2.1.3). */
fun qualifiesForHistory(
    acc: WatchAccumulator,
    thresholdMs: Long = 60_000L,
): Boolean = acc.watchedMs >= thresholdMs

/**
 * External players do not emit position deltas; qualification requires both
 * elapsed wall time and returned playback position to reach [thresholdMs] (§2.1.10).
 */
fun externalPlaybackQualifies(
    launchedAtMs: Long,
    returnedAtMs: Long,
    positionMs: Long,
    thresholdMs: Long = 60_000L,
): Boolean = (returnedAtMs - launchedAtMs) >= thresholdMs && positionMs >= thresholdMs

/**
 * Returns true if an entry should be discarded when its playback leases drop to 0 (§2.1.7).
 * Never discards downloads, already-qualified history entries, entries being deleted,
 * or entries still held by a playback lease or Cast session.
 */
fun shouldDiscardOnExit(
    entry: DownloadEntry,
    leased: Boolean,
    protectedByCast: Boolean,
    isSavedTorrent: Boolean = false,
): Boolean = entry.directPlay &&
    entry.lastPlayedAt == null &&
    !entry.isDeleting &&
    !leased &&
    !protectedByCast &&
    !isSavedTorrent

/**
 * Legacy qualification (§2.1.11): latest bookmark timestamp of a file watched
 * at least 60 s, or finished (position reset to 0 with a known duration).
 */
fun legacyQualifiedAt(entry: DownloadEntry): Long? = entry.files.asSequence()
    .filter { file ->
        file.bookmarkUpdatedAt > 0L &&
            (file.playbackPositionMs >= 60_000L ||
                (file.playbackPositionMs == 0L && file.playbackDurationMs > 0L))
    }
    .maxOfOrNull { it.bookmarkUpdatedAt }

/**
 * Returns the keys of unqualified `directPlay` samples to purge on startup (§2.1.8).
 * Legacy `directPlay` entries are migrated with a non-null `lastPlayedAt` on load,
 * so only schema >= 2 unqualified samples match.
 */
fun startupSweepKeys(
    entries: List<DownloadEntry>,
    protectedTorrentHashes: Set<String> = emptySet(),
): Set<String> {
    val protected = protectedTorrentHashes.mapTo(hashSetOf()) { it.lowercase() }
    return entries.asSequence()
        .filter { it.directPlay && it.lastPlayedAt == null && it.key.lowercase() !in protected }
        .map { it.key }
        .toSet()
}

/** Returns keys present in [before] that are no longer active in [after] (§2.1.5). */
fun keysReleased(before: Set<String>, after: Set<String>): Set<String> = before - after

/** Grace period before discarding an unqualified sample on exit (§2.2.2). */
fun exitGraceMs(touchExploration: Boolean): Long = if (touchExploration) 30_000L else 8_000L

/**
 * A Direct Play sample that has not qualified for History (<60 s watched): hidden from every
 * shelf and discarded on exit. Marking it (Mi lista) or asking to download it never makes it visible
 * by itself; a download request promotes it ([LibrarySession] `promoteDirectPlayToDownload`).
 */
fun isHiddenSample(
    entry: DownloadEntry,
    isSavedTorrent: Boolean = false,
): Boolean =
    entry.directPlay && entry.lastPlayedAt == null && !entry.isDeleting && !isSavedTorrent
