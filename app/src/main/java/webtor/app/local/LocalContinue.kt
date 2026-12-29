package webtor.app.local

import webtor.app.ContinueWatchingTarget
import webtor.app.DownloadEntry
import webtor.app.continueRow

/**
 * «Seguir viendo» with «En este teléfono» (R-ID-17): the torrent targets of [continueRow] plus
 *  - folder videos with a saved position ([LocalItem.isContinueCandidate]) as [ContinueWatchingTarget.Resume];
 *  - the next folder episode ([nextLocalEpisode]) of the last finished one, as [ContinueWatchingTarget.Next],
 *    unless that folder already has a video in progress.
 * One target per folder, newest first, at most [limit]. Pure: no I/O.
 */
fun continueTargetsWithLocals(
    entries: List<DownloadEntry>,
    locals: List<LocalItem>,
    hideAdult: Boolean,
    limit: Int,
): List<ContinueWatchingTarget> {
    if (limit <= 0) return emptyList()
    val torrentTargets = entries.continueRow(hideAdult = hideAdult, limit = limit)
    val visible = locals.filter { !it.hidden }

    val resumes = visible.filter { it.isContinueCandidate }
        .groupBy { it.folderName }
        .values
        .map { group -> group.maxWith(compareBy<LocalItem> { it.lastWatchedAt }.thenBy { it.key }) }
    val foldersWithResume = resumes.mapTo(HashSet()) { it.folderName }

    val nexts = visible.filter { it.watched && it.episode != null && it.folderName !in foldersWithResume }
        .groupBy { it.folderName }
        .values
        .mapNotNull { group ->
            val last = group.maxWith(compareBy<LocalItem> { it.lastWatchedAt }.thenBy { it.key })
            nextLocalEpisode(last, visible)?.takeIf { !it.watched }?.let { next -> last to next }
        }

    val scored = ArrayList<Pair<ContinueWatchingTarget, Long>>()
    torrentTargets.forEach { scored += it to it.recency() }
    resumes.forEach { item ->
        val file = item.entry.files.firstOrNull() ?: return@forEach
        scored += ContinueWatchingTarget.Resume(item.entry, file) to item.lastWatchedAt
    }
    nexts.forEach { (last, next) ->
        val file = next.entry.files.firstOrNull() ?: return@forEach
        scored += ContinueWatchingTarget.Next(next.entry, file) to last.lastWatchedAt
    }
    return scored
        .sortedWith(compareByDescending<Pair<ContinueWatchingTarget, Long>> { it.second }.thenBy { it.first.entry.key })
        .map { it.first }
        .take(limit)
}

private fun ContinueWatchingTarget.recency(): Long = when (this) {
    is ContinueWatchingTarget.Resume -> maxOf(file.bookmarkUpdatedAt, entry.lastPlayedAt ?: 0L, entry.addedAt)
    is ContinueWatchingTarget.Next -> maxOf(entry.lastPlayedAt ?: 0L, entry.addedAt)
}
