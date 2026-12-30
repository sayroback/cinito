package webtor.app

private val HEX_INFOHASH_REGEX = Regex("^[0-9a-fA-F]{40,64}$")

/**
 * Selects the oldest qualified history entries to evict when the number of
 * entries with `lastPlayedAt != null` exceeds [maxHistoryEntries].
 *
 * Only idle, non-busy, non-deleting `directPlay` entries with a valid 40-64 char
 * hex infohash key and no active playback lease or Cast protection are eligible.
 */
fun historyEvictionKeys(
    entries: List<DownloadEntry>,
    leasedKeys: Set<String>,
    castProtectedKeys: Set<String>,
    maxHistoryEntries: Int = 100,
    protectedTorrentHashes: Set<String> = emptySet(),
): Set<String> {
    val cap = maxHistoryEntries.coerceAtLeast(0)
    val protected = protectedTorrentHashes.mapTo(hashSetOf()) { it.lowercase() }
    val qualifiedCount = entries.count { it.lastPlayedAt != null && it.key.lowercase() !in protected }
    val excess = qualifiedCount - cap
    if (excess <= 0) return emptySet()

    return entries
        .asSequence()
        .filter { entry ->
            entry.lastPlayedAt != null &&
                entry.directPlay &&
                entry.engineId == null &&
                !entry.controlsBusy() &&
                !entry.isDeleting &&
                entry.key !in leasedKeys &&
                entry.key !in castProtectedKeys &&
                entry.key.lowercase() !in protected &&
                HEX_INFOHASH_REGEX.matches(entry.key)
        }
        .sortedWith(
            compareBy<DownloadEntry> { it.lastPlayedAt }
                .thenBy { it.addedAt }
                .thenBy { it.key },
        )
        .take(excess)
        .mapTo(linkedSetOf()) { it.key }
}
