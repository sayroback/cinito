package webtor.app

import org.cinito.online.metadata.MediaTitleParser

// L3 · Up Next (docs/LIBRARY_REDESIGN.md §2.2.3). Signature frozen by C5 in wave 1.

/**
 * [group] holds every entry sharing one [titleKey]. Returns the episode after the highest completed
 * `(season, episode)` across all releases, preferring the entry with the newest `lastPlayedAt`.
 */
fun upNextTarget(group: List<DownloadEntry>): ContinueWatchingTarget.Next? {
    if (group.isEmpty()) return null

    val candidates = group
        .asSequence()
        .filter { !it.controlsBusy() && it.metadataReady }
        .flatMap { entry ->
            val singleVideo = !entry.hasMultipleVideos()
            entry.files.asSequence()
                .filter { it.isUpNextPlayableVideo(entry) }
                .mapNotNull { file ->
                    val (season, episode) = resolveSeasonEpisode(entry, file, singleVideo) ?: return@mapNotNull null
                    EpisodeCandidate(entry, file, season, episode)
                }
        }
        .toList()

    val maxCompleted = candidates
        .filter { it.file.completedAt > 0L }
        .maxWithOrNull(episodeOrder)
        ?: return null

    return candidates
        .asSequence()
        .filter { candidate ->
            candidate.file.completedAt <= 0L && episodeOrder.compare(candidate, maxCompleted) > 0
        }
        .minWithOrNull(nextCandidateOrder)
        ?.let { ContinueWatchingTarget.Next(it.entry, it.file) }
}

private data class EpisodeCandidate(
    val entry: DownloadEntry,
    val file: SavedFile,
    val season: Int,
    val episode: Int,
)

private val episodeOrder = compareBy<EpisodeCandidate> { it.season }.thenBy { it.episode }

private val nextCandidateOrder = episodeOrder
    .thenByDescending { it.entry.lastPlayedAt ?: Long.MIN_VALUE }
    .thenByDescending { it.entry.addedAt }
    .thenByDescending { it.entry.key }
    .thenBy { it.file.index }

private fun SavedFile.isUpNextPlayableVideo(entry: DownloadEntry): Boolean {
    if (!name.isVideoName() && !path.isVideoName()) return false
    if (index !in entry.selected && !(!entry.directPlay && isVerifiedComplete)) return false
    if (!entry.directPlay && uri.isNullOrBlank()) return false
    return true
}

private fun resolveSeasonEpisode(
    entry: DownloadEntry,
    file: SavedFile,
    singleVideo: Boolean,
): Pair<Int, Int>? {
    val fileSource = file.path.ifBlank { file.name }
    val parsedFile = MediaTitleParser.parse(fileSource)
    var season = parsedFile.season
    var episode = parsedFile.episode

    if (episode == null && singleVideo) {
        val mediaEpisode = entry.media?.episode
        if (mediaEpisode != null) {
            episode = mediaEpisode
            season = season ?: entry.media.season
        } else {
            val parsedTitle = MediaTitleParser.parse(entry.title)
            if (parsedTitle.episode != null) {
                episode = parsedTitle.episode
                season = season ?: parsedTitle.season
            }
        }
    }

    if (episode != null && season == null) {
        season = entry.media?.season ?: MediaTitleParser.parse(entry.title).season ?: 1
    }

    return if (season != null && episode != null) season to episode else null
}
