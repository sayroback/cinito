package org.cinito.online.cast

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.cinito.online.player.TrackLanguageFormatter
import org.cinito.online.settings.AppPreferences
import webtor.app.PlaybackItem

internal data class PublishedCastPreparation(
    val published: CastPublishedMedia,
    val defaultSubtitleIndex: Int?,
)

/**
 * Prepares and publishes media + subtitles (including bounded MKV embedded subtitle extraction
 * strictly when `isSourceFileComplete == true`) onto [CastMediaServer].
 */
internal class CastMediaPublisher(
    private val context: Context?,
    private val mediaServer: CastMediaServer,
    private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun prepareAndPublish(
        device: CastDevice,
        media: CastMediaSource,
        prefs: AppPreferences,
        defaultAudioIndex: Int?,
        isStillCurrent: () -> Boolean,
    ): PublishedCastPreparation? {
        val textEmbeddedSpecs = media.embeddedSubtitles.filter { it.isTextBased }
        val extractedFiles = if (media.isSourceFileComplete && textEmbeddedSpecs.isNotEmpty()) {
            withContext(ioDispatcher) {
                withTimeoutOrNull(12_000L) {
                    try {
                        MkvSubtitleExtractor.extractFromSource(
                            context = context,
                            sourceUri = media.sourceUri,
                            targetTracks = textEmbeddedSpecs,
                            cacheDir = context?.cacheDir,
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (err: Throwable) {
                        CastLog.w("Manager", "Embedded MKV subtitle extraction failed", err)
                        emptyMap()
                    }
                } ?: emptyMap()
            }
        } else {
            emptyMap()
        }
        if (!isStillCurrent()) return null

        val extractedItems = textEmbeddedSpecs.mapNotNull { spec ->
            val file = extractedFiles[spec.trackNumber] ?: return@mapNotNull null
            val langSuffix = spec.language
                ?.takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }
                ?.let { " [$it]" }
                .orEmpty()
            PlaybackItem(
                uri = file.toURI().toString(),
                name = "${spec.label}$langSuffix.vtt",
            )
        }
        val combinedSubtitles = media.subtitles + extractedItems
        val subtitleKinds = buildMap {
            media.subtitles.indices.forEach { idx -> put(idx, CastSubtitleKind.ExternalSidecar) }
            extractedItems.indices.forEach { offset ->
                put(media.subtitles.size + offset, CastSubtitleKind.ExtractedEmbedded)
            }
        }

        val defaultSubIdx = when {
            media.preserveInitialSubtitle -> media.initialSubtitleIndex?.takeIf { it in combinedSubtitles.indices }
            media.initialSubtitleIndex != null -> media.initialSubtitleIndex.takeIf { it in combinedSubtitles.indices }
            !prefs.subtitlesEnabledByDefault || combinedSubtitles.isEmpty() -> null
            else -> {
                val matchedIdx = combinedSubtitles.indexOfFirst { item ->
                    val inferred = TrackLanguageFormatter.inferLanguageFromFilename(item.name)
                    inferred != null && TrackLanguageFormatter.matchesLanguage(prefs.preferredSubtitleLanguage, inferred)
                }
                if (matchedIdx >= 0) matchedIdx else 0
            }
        }

        val published = withContext(ioDispatcher) {
            mediaServer.publish(
                sourceUri = media.sourceUri,
                mimeType = media.mimeType,
                title = media.title,
                positionMs = media.positionMs,
                subtitles = combinedSubtitles,
                activeSubtitleIndex = defaultSubIdx,
                subtitleStyle = media.subtitleStyle,
                deviceName = device.name,
                audioTracks = media.audioTracks,
                activeAudioIndex = defaultAudioIndex,
                subtitleKinds = subtitleKinds,
                enableMkvAudioPatch = device.protocol == CastProtocol.GoogleCast,
            )
        } ?: return null

        // For Chromecast streaming MKVs where embedded subs were not extracted to sidecar files,
        // expose the MKV header's text subtitle tracks as live-pushed tracks (no extra torrent reads).
        val finalPublished: CastPublishedMedia
        val finalDefaultSubIdx: Int?
        if (device.protocol == CastProtocol.GoogleCast &&
            extractedItems.isEmpty() &&
            published.mkvSubtitleTracks.isNotEmpty()
        ) {
            val baseIdx = LIVE_MKV_SUBTITLE_INDEX_BASE
            val liveTracks = published.mkvSubtitleTracks.map { mkvSub ->
                val langLabel = mkvSub.language
                    ?.takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }
                    ?.let { TrackLanguageFormatter.formatLanguage(it) }
                val label = when {
                    !mkvSub.name.isNullOrBlank() && langLabel != null &&
                        !mkvSub.name.contains(langLabel, ignoreCase = true) -> "$langLabel · ${mkvSub.name}"
                    !mkvSub.name.isNullOrBlank() -> mkvSub.name
                    langLabel != null -> langLabel
                    else -> "Subtítulo ${mkvSub.subIndex + 1}"
                }
                CastSubtitleTrack(
                    index = baseIdx + mkvSub.subIndex,
                    name = label,
                    language = mkvSub.language,
                    vttUrl = "",
                    srtUrl = "",
                    kind = CastSubtitleKind.NativeEmbedded,
                    isTextBased = !mkvSub.isPgs,
                )
            }
            val mergedSubtitles = published.subtitles + liveTracks
            finalPublished = published.copy(subtitles = mergedSubtitles)
            finalDefaultSubIdx = when {
                media.preserveInitialSubtitle -> media.initialSubtitleIndex?.takeIf { idx ->
                    mergedSubtitles.any { it.index == idx }
                }
                defaultSubIdx != null -> defaultSubIdx
                !prefs.subtitlesEnabledByDefault -> null
                else -> {
                    val matched = liveTracks.firstOrNull { tr ->
                        tr.language != null &&
                            TrackLanguageFormatter.matchesLanguage(prefs.preferredSubtitleLanguage, tr.language)
                    }
                    matched?.index ?: liveTracks.firstOrNull()?.index
                }
            }
        } else {
            finalPublished = published
            finalDefaultSubIdx = defaultSubIdx
        }

        return PublishedCastPreparation(
            published = finalPublished,
            defaultSubtitleIndex = finalDefaultSubIdx,
        )
    }

    companion object {
        private const val LIVE_MKV_SUBTITLE_INDEX_BASE = 10_000
    }
}
