package org.cinito.online.ui.explore

import org.cinito.online.metadata.AudioLanguageTag
import org.cinito.online.search.PlayabilityAssessment
import org.cinito.online.search.PlayabilityVerdict
import org.cinito.online.search.SearchUtils
import org.cinito.online.search.TorrentSearchResult
import webtor.app.DownloadEntry
import webtor.app.PinnedSource
import webtor.app.SAVED_TITLE_BT_PREFIX
import webtor.app.extractQuality
import webtor.app.normalizePin
import webtor.app.normalizePinHash

/**
 * Biblioteca v2 §3/§6 — pure glue between a search release and the three commitment levels.
 * «Fijar versión» ≠ «Mi lista» ≠ «Descargar»: nothing here downloads.
 */

/** State of the «Fijar» toggle of one release row. */
enum class ReleasePinState { None, Pinned, Dead }

/** Lowercase infohash of [result], or null when it has none. */
fun releaseInfoHash(result: TorrentSearchResult): String? =
    normalizePinHash(result.infoHash ?: SearchUtils.extractInfoHash(result.magnetUri))

/** Title key a release is pinned under: the catalog id when known, else `bt:<infohash>`. */
fun releaseTitleKey(mediaId: String?, result: TorrentSearchResult): String? =
    mediaId?.takeIf { it.isNotBlank() }
        ?: releaseInfoHash(result)?.let { SAVED_TITLE_BT_PREFIX + it }

/** Exact release as a pin for [titleKey]/[season]/[episode]. Null when the release has no valid infohash. */
fun pinFromResult(
    result: TorrentSearchResult,
    titleKey: String,
    season: Int?,
    episode: Int?,
    now: Long,
): PinnedSource? {
    val hash = releaseInfoHash(result) ?: return null
    val language = result.languageTag.takeIf { it != AudioLanguageTag.Other && it != AudioLanguageTag.Unknown }
    return normalizePin(
        PinnedSource(
            titleKey = titleKey,
            season = season,
            episode = episode,
            infohash = hash,
            magnet = result.magnetUri,
            name = result.title,
            sizeBytes = result.sizeBytes,
            quality = extractQuality(result.title)
                ?: result.parsed.qualityBadges.firstNotNullOfOrNull { extractQuality(it) },
            languages = listOfNotNull(language?.name),
            fileIndices = null,
            providerId = result.providerId,
            pinnedAt = now,
        ),
    )
}

/**
 * «Fijar» state of [result]: pinned when the pin of its scope is exactly this release; [ReleasePinState.Dead]
 * when it is pinned and the swarm check found it dead (not measured as working).
 */
fun releasePinState(
    result: TorrentSearchResult,
    pin: PinnedSource?,
    assessment: PlayabilityAssessment?,
    isVerifiedWorking: Boolean = false,
): ReleasePinState {
    if (pin == null) return ReleasePinState.None
    val hash = releaseInfoHash(result) ?: return ReleasePinState.None
    if (hash != pin.infohash) return ReleasePinState.None
    return if (assessment?.verdict == PlayabilityVerdict.Dead && !isVerifiedWorking) {
        ReleasePinState.Dead
    } else {
        ReleasePinState.Pinned
    }
}

/** A pin whose release is in [results] and rated dead: «Esta versión ya no responde · Buscar otra». */
fun isPinDead(
    pin: PinnedSource?,
    results: List<TorrentSearchResult>,
    assessmentsById: Map<String, PlayabilityAssessment>,
): Boolean {
    if (pin == null) return false
    val match = results.firstOrNull { releaseInfoHash(it) == pin.infohash } ?: return false
    return assessmentsById[match.id]?.verdict == PlayabilityVerdict.Dead
}

/** A transfer of exactly this release is running, paused or failed (not a finished download, not a sample). */
fun isResultDownloading(result: TorrentSearchResult, library: List<DownloadEntry>): Boolean {
    val hash = result.infoHash ?: SearchUtils.extractInfoHash(result.magnetUri) ?: return false
    return library.any {
        it.key.equals(hash, ignoreCase = true) && !it.directPlay && !it.isDeleting && !it.complete
    }
}
