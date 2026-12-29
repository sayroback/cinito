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
            )
        } ?: return null

        return PublishedCastPreparation(
            published = published,
            defaultSubtitleIndex = defaultSubIdx,
        )
    }
}
