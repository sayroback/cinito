package org.cinito.online.cast

import org.cinito.online.metadata.AudioLanguageTag
import org.cinito.online.metadata.AudioTrackProbeRepository
import org.cinito.online.metadata.ContainerProbeResult
import org.cinito.online.player.TrackLabels
import org.cinito.online.player.TrackLanguageFormatter
import org.cinito.online.settings.SubtitleStyleConfig
import webtor.app.DownloadEntry
import webtor.app.PlaybackItem

/**
 * Pure helpers for resolving container audio tracks and constructing [CastMediaSource] objects
 * cleanly without duplicating language-matching logic across playback entry points.
 */
object CastRoutingHelper {

    private val STREAM_FILE_INDEX_REGEX = Regex("""/stream/[^/]+/(\d+)(?:\?.*)?$""")
    private val TORRENT_FILE_INDEX_REGEX = Regex("""/torrent/[^/]+/file/(\d+)(?:\?.*)?$""")

    fun extractFileIndexFromStreamUri(sourceUri: String): Int? =
        (STREAM_FILE_INDEX_REGEX.find(sourceUri) ?: TORRENT_FILE_INDEX_REGEX.find(sourceUri))
            ?.groupValues?.getOrNull(1)?.toIntOrNull()

    fun buildCastAudioTracks(probe: ContainerProbeResult?): List<CastAudioTrack> {
        if (probe == null) return emptyList()
        return probe.audioTracks.mapIndexed { idx, track ->
            CastAudioTrack(
                index = idx,
                name = track.displayLabel,
                language = track.bcp47 ?: track.languageCode,
                codec = track.codec,
                regionTag = track.regionTag,
            )
        }
    }

    fun pickPreferredAudioIndex(
        tracks: List<CastAudioTrack>,
        preferredLanguage: String?,
        prioritizeLatino: Boolean = true,
    ): Int? {
        if (tracks.isEmpty()) return null
        val normalizedPref = TrackLanguageFormatter.canonicalPrimaryLanguage(preferredLanguage) ?: return null
        if (normalizedPref == "es") {
            val priorityOrder = if (prioritizeLatino) {
                listOf(AudioLanguageTag.Latino, AudioLanguageTag.SpanishGeneric, AudioLanguageTag.Castellano)
            } else {
                listOf(AudioLanguageTag.Castellano, AudioLanguageTag.SpanishGeneric, AudioLanguageTag.Latino)
            }
            for (tag in priorityOrder) {
                tracks.firstOrNull { it.regionTag == tag }?.let { return it.index }
            }
        }
        return tracks.firstOrNull { track ->
            TrackLanguageFormatter.canonicalPrimaryLanguage(track.language) == normalizedPref
        }?.index
    }

    fun resolveAudioTracks(
        probeRepo: AudioTrackProbeRepository,
        entry: DownloadEntry?,
        sourceUri: String,
        infoHashHint: String? = null,
        fileIndexHint: Int? = null,
    ): List<CastAudioTrack> {
        val probe = resolveProbe(
            probes = probeRepo.probes.value,
            entry = entry,
            sourceUri = sourceUri,
            infoHashHint = infoHashHint,
            fileIndexHint = fileIndexHint,
        )
        return buildCastAudioTracks(probe)
    }

    fun resolveEmbeddedSubtitleLabels(
        probeRepo: AudioTrackProbeRepository,
        entry: DownloadEntry?,
        sourceUri: String,
        infoHashHint: String? = null,
        fileIndexHint: Int? = null,
    ): List<String> {
        val probe = resolveProbe(
            probes = probeRepo.probes.value,
            entry = entry,
            sourceUri = sourceUri,
            infoHashHint = infoHashHint,
            fileIndexHint = fileIndexHint,
        ) ?: return emptyList()
        return probe.subtitleTracks.mapIndexed { idx, track ->
            TrackLabels.probeSubtitleLabel(track.displayLabel, idx)
        }
    }

    fun resolveEmbeddedSubtitleLabels(
        probeRepo: AudioTrackProbeRepository,
        hash: String?,
        fileIndex: Int?,
    ): List<String> {
        val probe = AudioTrackProbeRepository.lookupFromMap(
            map = probeRepo.probes.value,
            entryKey = null,
            infoHash = hash,
            fileIndex = fileIndex,
        ) ?: return emptyList()
        return probe.subtitleTracks.mapIndexed { idx, track ->
            TrackLabels.probeSubtitleLabel(track.displayLabel, idx)
        }
    }

    fun resolveEmbeddedSubtitles(
        probeRepo: AudioTrackProbeRepository,
        entry: DownloadEntry?,
        sourceUri: String,
        infoHashHint: String? = null,
        fileIndexHint: Int? = null,
    ): List<EmbeddedSubtitleSpec> {
        val probe = resolveProbe(
            probes = probeRepo.probes.value,
            entry = entry,
            sourceUri = sourceUri,
            infoHashHint = infoHashHint,
            fileIndexHint = fileIndexHint,
        ) ?: return emptyList()
        return probe.subtitleTracks.mapIndexed { idx, track ->
            EmbeddedSubtitleSpec(
                trackNumber = track.trackNumber ?: (idx + 1),
                label = TrackLabels.probeSubtitleLabel(track.displayLabel, idx),
                language = track.bcp47 ?: track.languageCode,
                rawCodecId = track.rawCodecId,
                isTextBased = track.isTextSubtitle,
            )
        }
    }

    fun resolveProbe(
        probes: Map<String, ContainerProbeResult>,
        entry: DownloadEntry?,
        sourceUri: String,
        infoHashHint: String? = null,
        fileIndexHint: Int? = null,
    ): ContainerProbeResult? {
        val resolvedHash = infoHashHint?.takeIf { it.isNotBlank() }
            ?: entry?.let { AudioTrackProbeRepository.extractEntryInfoHash(it) }
        // Sin índice de archivo no se cae a la clave primaria del hash: sería otro episodio del torrent.
        val resolvedFileIdx = fileIndexHint
            ?: entry?.files?.firstOrNull { it.uri == sourceUri }?.index
            ?: extractFileIndexFromStreamUri(sourceUri)
            ?: return null
        return AudioTrackProbeRepository.lookupFromMap(
            map = probes,
            entryKey = entry?.key,
            infoHash = resolvedHash,
            fileIndex = resolvedFileIdx,
        )
    }

    fun buildMediaSource(
        title: String,
        sourceUri: String,
        mimeType: String,
        positionMs: Long,
        durationMs: Long,
        subtitles: List<PlaybackItem>,
        audioTracks: List<CastAudioTrack>,
        preferredAudioLanguage: String?,
        prioritizeLatino: Boolean,
        explicitAudioIndex: Int? = null,
        playlist: List<PlaybackItem> = emptyList(),
        currentPlaylistIndex: Int = 0,
        preferredWebOsMode: WebOsCastMode = WebOsCastMode.Auto,
        subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
        initialSubtitleIndex: Int? = null,
        preserveInitialSubtitle: Boolean = false,
        embeddedSubtitleLabels: List<String> = emptyList(),
        leaseKey: String? = null,
        bookmarkUri: String = sourceUri,
        embeddedSubtitles: List<EmbeddedSubtitleSpec> = emptyList(),
        isSourceFileComplete: Boolean = false,
    ): CastMediaSource {
        val resolvedAudioIndex = explicitAudioIndex?.takeIf { idx -> audioTracks.any { it.index == idx } }
            ?: pickPreferredAudioIndex(
                tracks = audioTracks,
                preferredLanguage = preferredAudioLanguage,
                prioritizeLatino = prioritizeLatino,
            )
        return CastMediaSource(
            title = title,
            sourceUri = sourceUri,
            mimeType = mimeType,
            positionMs = positionMs,
            durationMs = durationMs,
            subtitles = subtitles,
            audioTracks = audioTracks,
            initialAudioIndex = resolvedAudioIndex,
            leaseKey = leaseKey,
            bookmarkUri = bookmarkUri,
            playlist = playlist,
            currentPlaylistIndex = currentPlaylistIndex,
            preferredWebOsMode = preferredWebOsMode,
            subtitleStyle = subtitleStyle,
            initialSubtitleIndex = initialSubtitleIndex,
            preserveInitialSubtitle = preserveInitialSubtitle,
            embeddedSubtitleLabels = embeddedSubtitleLabels,
            embeddedSubtitles = embeddedSubtitles,
            isSourceFileComplete = isSourceFileComplete,
        )
    }

}
