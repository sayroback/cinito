package webtor.app

import org.cinito.online.metadata.MediaKind
import org.cinito.online.metadata.MediaTitleParser
import org.cinito.online.search.SearchUtils

/**
 * Pure shelf derivations for the Library redesign (docs/LIBRARY_REDESIGN.md §2, §2.2).
 *
 * The public contract entrypoints (`titleKey`, `myList`, `historyRows`, `downloadRows`,
 * `continueRow`) live in [LibraryContracts.kt] and delegate here.
 */

enum class DownloadShelfState {
    ACTIVE,
    PAUSED,
    COMPLETED,
    ERROR,
}

data class EpisodeProgressCounts(
    val watched: Int,
    val total: Int,
)

fun isAdultTitle(title: SavedTitle): Boolean =
    SearchUtils.isAdultContent(title.title)

fun isAdultEntry(entry: DownloadEntry): Boolean =
    SearchUtils.isAdultContent(entry.title, entry.media?.title)

fun isAdultHistoryItem(item: HistoryItem): Boolean =
    SearchUtils.isAdultContent(item.title, item.fileName)

fun DownloadEntry.downloadShelfState(): DownloadShelfState = when {
    error != null || status?.error != null || lifecycleState == EntryLifecycleState.ERROR ->
        DownloadShelfState.ERROR
    complete || lifecycleState == EntryLifecycleState.COMPLETED ->
        DownloadShelfState.COMPLETED
    paused ||
        isDeleting ||
        lifecycleState == EntryLifecycleState.PAUSED ||
        lifecycleState == EntryLifecycleState.STOPPED ||
        lifecycleState == EntryLifecycleState.PAUSING ||
        lifecycleState == EntryLifecycleState.STOPPING ||
        lifecycleState == EntryLifecycleState.DELETING ||
        (engineId == null && lifecycleState != EntryLifecycleState.PREPARING) ->
        DownloadShelfState.PAUSED
    else ->
        DownloadShelfState.ACTIVE
}

internal fun deriveTitleKey(entry: DownloadEntry): String =
    entry.media?.id?.takeIf { it.isNotBlank() } ?: "$SAVED_TITLE_BT_PREFIX${entry.key}"

internal fun List<SavedTitle>.deriveMyList(
    hideAdult: Boolean,
    limit: Int,
    kindFilter: SavedKind? = null,
): List<SavedTitle> {
    if (limit <= 0) return emptyList()
    val filtered = filter { item ->
        (!hideAdult || !isAdultTitle(item)) && (kindFilter == null || item.kind == kindFilter)
    }
    val sorted = filtered
        .sortedWith(compareByDescending<SavedTitle> { it.savedAt }.thenBy { it.key })
        .distinctBy { it.key }
    return if (limit == Int.MAX_VALUE) sorted else sorted.take(limit)
}

internal fun List<HistoryItem>.deriveHistoryItems(
    hideAdult: Boolean,
    limit: Int,
): List<HistoryItem> {
    if (limit <= 0) return emptyList()
    val filtered = if (hideAdult) filterNot(::isAdultHistoryItem) else this
    val sorted = filtered.sortedWith(
        compareByDescending<HistoryItem> { it.watchedAt }.thenBy { it.id },
    )
    return if (limit == Int.MAX_VALUE) sorted else sorted.take(limit)
}

internal fun List<DownloadEntry>.deriveHistoryRows(
    hideAdult: Boolean,
    limit: Int,
): List<DownloadEntry> {
    if (limit <= 0) return emptyList()
    val qualified = filter { entry ->
        entry.lastPlayedAt != null && (!hideAdult || !isAdultEntry(entry))
    }
    val sorted = qualified
        .sortedWith(
            compareByDescending<DownloadEntry> { it.lastPlayedAt ?: 0L }
                .thenByDescending { it.addedAt }
                .thenBy { it.key },
        )
        .distinctBy(::deriveTitleKey)
    return if (limit == Int.MAX_VALUE) sorted else sorted.take(limit)
}

internal fun List<DownloadEntry>.deriveDownloadRows(
    hideAdult: Boolean,
    limit: Int,
): List<DownloadEntry> {
    if (limit <= 0) return emptyList()
    val downloads = filter { entry ->
        !entry.directPlay && (!hideAdult || !isAdultEntry(entry))
    }
    val sorted = downloads.sortedWith(
        compareByDescending<DownloadEntry> { it.addedAt }.thenBy { it.key },
    )
    return if (limit == Int.MAX_VALUE) sorted else sorted.take(limit)
}

/**
 * «Descargas» (v2 §6): ONLY transfers that are not finished — active, paused or with error.
 * A finished download moves to «En este teléfono» ([deriveCompletedDownloadRows]).
 */
internal fun List<DownloadEntry>.deriveTransferRows(
    hideAdult: Boolean,
    limit: Int,
): List<DownloadEntry> =
    deriveDownloadRows(hideAdult, Int.MAX_VALUE)
        .filter { it.downloadShelfState() != DownloadShelfState.COMPLETED }
        .let { if (limit == Int.MAX_VALUE) it else it.take(limit.coerceAtLeast(0)) }

/** Verified downloads of the app (the torrent half of «En este teléfono»), newest first. */
internal fun List<DownloadEntry>.deriveCompletedDownloadRows(
    hideAdult: Boolean,
    limit: Int,
): List<DownloadEntry> =
    deriveDownloadRows(hideAdult, Int.MAX_VALUE)
        .filter { it.downloadShelfState() == DownloadShelfState.COMPLETED }
        .let { if (limit == Int.MAX_VALUE) it else it.take(limit.coerceAtLeast(0)) }

private val shelfResumeOrder = compareByDescending<ContinueWatchingTarget.Resume> {
    maxOf(it.file.bookmarkUpdatedAt, it.entry.lastPlayedAt ?: 0L, it.entry.addedAt)
}
    .thenByDescending { it.entry.addedAt }
    .thenByDescending { it.entry.key }
    .thenBy { it.file.index }

internal fun List<DownloadEntry>.deriveContinueRow(
    hideAdult: Boolean,
    limit: Int,
): List<ContinueWatchingTarget> {
    if (limit <= 0) return emptyList()
    val eligible = filter { entry ->
        !entry.controlsBusy() &&
            entry.metadataReady &&
            !(entry.directPlay && entry.lastPlayedAt == null) &&
            (!hideAdult || !isAdultEntry(entry))
    }
    val grouped = eligible.groupBy(::deriveTitleKey)
    val targets = grouped.values.mapNotNull { group ->
        val resume = group.flatMap { entry ->
            entry.files.mapNotNull { file ->
                if (file.isShelfContinueCandidate(entry)) ContinueWatchingTarget.Resume(entry, file) else null
            }
        }.sortedWith(shelfResumeOrder).firstOrNull()
        if (resume != null) {
            resume
        } else if (isSeriesGroup(group)) {
            try {
                upNextTarget(group)
            } catch (_: NotImplementedError) {
                null
            }
        } else {
            null
        }
    }
    val sorted = targets.sortedWith(
        compareByDescending<ContinueWatchingTarget> { it.recencyMs() }
            .thenByDescending { it.entry.addedAt }
            .thenBy { it.entry.key }
            .thenBy { it.file.index },
    )
    return if (limit == Int.MAX_VALUE) sorted else sorted.take(limit)
}

fun episodeProgressCounts(
    group: List<DownloadEntry>,
    hideAdult: Boolean = false,
): EpisodeProgressCounts {
    val visible = if (hideAdult) group.filterNot(::isAdultEntry) else group
    val totalPairs = HashSet<Pair<Int, Int>>()
    val watchedPairs = HashSet<Pair<Int, Int>>()
    var unparsedTotal = 0
    var unparsedWatched = 0

    for (entry in visible) {
        val videoFiles = entry.files.filter { it.name.isVideoName() || it.path.isVideoName() }
        val isAnime = entry.media?.type.equals("anime", ignoreCase = true)
        for (file in videoFiles) {
            val pair = parseEpisodePair(entry, file, videoFiles.size, isAnime)
            if (pair != null) {
                totalPairs += pair
                if (file.completedAt > 0L) watchedPairs += pair
            } else {
                unparsedTotal++
                if (file.completedAt > 0L) unparsedWatched++
            }
        }
    }

    return EpisodeProgressCounts(
        watched = watchedPairs.size + unparsedWatched,
        total = totalPairs.size + unparsedTotal,
    )
}

fun List<DownloadEntry>.episodeProgressCounts(
    titleKey: String,
    hideAdult: Boolean = false,
): EpisodeProgressCounts =
    episodeProgressCounts(filter { deriveTitleKey(it) == titleKey }, hideAdult = hideAdult)

fun List<DownloadEntry>.watchedEpisodeCount(
    titleKey: String,
    hideAdult: Boolean = false,
): Int = episodeProgressCounts(titleKey, hideAdult).watched

fun List<DownloadEntry>.totalEpisodeCount(
    titleKey: String,
    hideAdult: Boolean = false,
): Int = episodeProgressCounts(titleKey, hideAdult).total

fun List<DownloadEntry>.lastSource(
    titleKey: String,
    hideAdult: Boolean = false,
): String? = filter { entry ->
    deriveTitleKey(entry) == titleKey &&
        !(entry.directPlay && entry.lastPlayedAt == null) &&
        (!hideAdult || !isAdultEntry(entry)) &&
        entry.source.isNotBlank()
}.maxWithOrNull(
    compareBy<DownloadEntry> { it.lastPlayedAt ?: Long.MIN_VALUE }
        .thenBy { it.addedAt }
        .thenBy { it.key },
)?.source

private fun SavedFile.isShelfContinueCandidate(entry: DownloadEntry): Boolean {
    if (completedAt > 0L) return false
    if (!name.isVideoName() && !path.isVideoName()) return false
    if (playbackPositionMs <= 0L) return false
    if (index !in entry.selected && !isVerifiedComplete) return false
    if (!entry.directPlay && uri.isNullOrBlank()) return false
    if (playbackDurationMs > 0L && playbackPositionMs >= playbackDurationMs - 3000L) return false
    return true
}

private fun isSeriesGroup(group: List<DownloadEntry>): Boolean = group.any { entry ->
    val type = entry.media?.type
    if (type.equals("series", ignoreCase = true) || type.equals("anime", ignoreCase = true)) {
        return@any true
    }
    if (entry.hasMultipleVideos()) return@any true
    val parsed = MediaTitleParser.parse(entry.title, isAnimeHint = type.equals("anime", ignoreCase = true))
    parsed.kind == MediaKind.SERIES ||
        parsed.kind == MediaKind.ANIME ||
        parsed.season != null ||
        parsed.episode != null ||
        parsed.isSeasonPack
}

private fun parseEpisodePair(
    entry: DownloadEntry,
    file: SavedFile,
    videoCountInEntry: Int,
    isAnime: Boolean,
): Pair<Int, Int>? {
    val parsed = MediaTitleParser.parse(file.path.ifBlank { file.name }, isAnimeHint = isAnime)
    val season = parsed.season
    val episode = parsed.episode
    if (season != null && episode != null) return season to episode
    if (episode != null) return (entry.media?.season ?: 1) to episode
    if (videoCountInEntry == 1) {
        val mSeason = entry.media?.season
        val mEpisode = entry.media?.episode
        if (mSeason != null && mEpisode != null) return mSeason to mEpisode
    }
    return null
}

private fun ContinueWatchingTarget.recencyMs(): Long = when (this) {
    is ContinueWatchingTarget.Resume ->
        maxOf(file.bookmarkUpdatedAt, entry.lastPlayedAt ?: 0L, entry.addedAt)
    is ContinueWatchingTarget.Next ->
        maxOf(
            entry.lastPlayedAt ?: 0L,
            entry.files.maxOfOrNull { maxOf(it.completedAt, it.bookmarkUpdatedAt) } ?: 0L,
            entry.addedAt,
        )
}
