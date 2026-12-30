package webtor.app

// Shared contracts for the Library redesign (docs/LIBRARY_REDESIGN.md §2, §2.2, §7.3 C5).
// Frozen in wave 1: later waves consume these signatures and fill the TODO bodies,
// but must not change names, parameters or return types without the orchestrator.

/** Why a playback ended. Only [USER] discards an unqualified sample (§2.2.1). */
enum class ExitReason { USER, PLAYER_ERROR, CAST_ERROR, NETWORK, STALL }

/** One card of "Seguir viendo". Every variant exposes [entry] and [file] (§2.2.3). */
sealed interface ContinueWatchingTarget {
    val entry: DownloadEntry
    val file: SavedFile

    /** Resume an unfinished bookmark of [file]. */
    data class Resume(override val entry: DownloadEntry, override val file: SavedFile) : ContinueWatchingTarget

    /** Start the next episode after the highest completed one of the title. */
    data class Next(override val entry: DownloadEntry, override val file: SavedFile) : ContinueWatchingTarget
}

// ---- L2 · row derivations (webtor/app/LibraryShelves.kt owner fills the bodies) ----

/** Stable title identity: `media.id` when known, otherwise `"bt:" + infohash`. Never `lookupKey`. */
fun titleKey(entry: DownloadEntry): String = deriveTitleKey(entry)

/** "Mi lista": saved titles, newest `savedAt` first. Optional [kindFilter] filters Catalog vs Torrent. */
fun List<SavedTitle>.myList(
    hideAdult: Boolean,
    limit: Int = Int.MAX_VALUE,
    kindFilter: SavedKind? = null,
): List<SavedTitle> =
    deriveMyList(hideAdult, limit, kindFilter)

/** "Historial" (chronological per-episode/per-file log, NEVER collapsed by titleKey), newest `watchedAt` first. */
fun List<HistoryItem>.historyItems(hideAdult: Boolean, limit: Int = Int.MAX_VALUE): List<HistoryItem> =
    deriveHistoryItems(hideAdult, limit)

/** Legacy entry-level history derivation (kept for compatibility with existing callers/tests). */
fun List<DownloadEntry>.historyRows(hideAdult: Boolean, limit: Int = Int.MAX_VALUE): List<DownloadEntry> =
    deriveHistoryRows(hideAdult, limit)

/** All app downloads (`directPlay == false`), finished or not. Shelves use [transferRows] / [completedDownloadRows]. */
fun List<DownloadEntry>.downloadRows(hideAdult: Boolean, limit: Int = Int.MAX_VALUE): List<DownloadEntry> =
    deriveDownloadRows(hideAdult, limit)

/**
 * "Seguir viendo": one target per [titleKey], at most [limit]. Excludes `completedAt > 0`
 * and unqualified samples (`directPlay && lastPlayedAt == null`). Series may yield [ContinueWatchingTarget.Next].
 */
fun List<DownloadEntry>.continueRow(hideAdult: Boolean, limit: Int = 10): List<ContinueWatchingTarget> =
    deriveContinueRow(hideAdult, limit)

/** "Descargas" (v2): only transfers that are active, paused or with error. Finished ones live in «En este teléfono». */
fun List<DownloadEntry>.transferRows(hideAdult: Boolean, limit: Int = Int.MAX_VALUE): List<DownloadEntry> =
    deriveTransferRows(hideAdult, limit)

/** Finished downloads of the app (torrent half of «En este teléfono»), newest first. */
fun List<DownloadEntry>.completedDownloadRows(hideAdult: Boolean, limit: Int = Int.MAX_VALUE): List<DownloadEntry> =
    deriveCompletedDownloadRows(hideAdult, limit)
