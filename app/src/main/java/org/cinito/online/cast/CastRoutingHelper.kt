package org.cinito.online.cast

import android.net.Uri
import org.cinito.online.BuildConfig
import org.cinito.online.metadata.AudioLanguageTag
import org.cinito.online.metadata.AudioTrackProbeRepository
import org.cinito.online.metadata.ContainerProbeResult
import org.cinito.online.player.CinemaPlayerState
import org.cinito.online.player.SubtitleSource
import org.cinito.online.player.TrackLabels
import org.cinito.online.player.TrackLanguageFormatter
import org.cinito.online.settings.SubtitleStyleConfig
import webtor.app.DownloadEntry
import webtor.app.PlaybackItem
import webtor.app.PlaybackProvider
import webtor.app.SavedFile

data class CastMediaBuildRequest(
    val probeRepo: AudioTrackProbeRepository,
    val entry: DownloadEntry?,
    val title: String,
    val sourceUri: String,
    val mimeType: String,
    val positionMs: Long,
    val durationMs: Long,
    val sidecarSubtitles: List<PlaybackItem>,
    val playerState: CinemaPlayerState,
    val castSnapshot: CastSessionState,
    val targetDevice: CastDevice,
    val preferredAudioLanguage: String?,
    val prioritizeLatino: Boolean,
    val playlist: List<PlaybackItem>,
    val currentPlaylistIndex: Int,
    val subtitleStyle: SubtitleStyleConfig,
    val leaseKey: String?,
    val bookmarkUri: String,
)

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

    /**
     * Resuelve el índice inicial de subtítulo y si debe preservarse explícitamente
     * (incluyendo `null` cuando el usuario desactivó subtítulos en el reproductor o en Cast).
     */
    fun resolveInitialSubtitleSelection(
        sameCastMedia: Boolean,
        castActiveSubtitleIndex: Int?,
        samePlayerMedia: Boolean,
        playerState: CinemaPlayerState,
        sidecarSubtitles: List<PlaybackItem>,
        localSubtitles: List<PlaybackItem>,
        combinedSubtitles: List<PlaybackItem>,
    ): Pair<Int?, Boolean> = when {
        sameCastMedia -> castActiveSubtitleIndex to true
        samePlayerMedia && (playerState.subtitleTracks.isNotEmpty() || localSubtitles.isNotEmpty()) -> {
            if (playerState.subtitlesDisabled) {
                null to true
            } else {
                val activeTrack = playerState.activeSubtitleTrack
                val mappedIdx = when (activeTrack?.source) {
                    SubtitleSource.TorrentSidecar -> {
                        val sidecarTracks = playerState.subtitleTracks.filter { it.source == SubtitleSource.TorrentSidecar }
                        val pos = sidecarTracks.indexOfFirst { it.id == activeTrack.id }
                        sidecarSubtitles.getOrNull(pos)?.let { item ->
                            combinedSubtitles.indexOfFirst { it.uri == item.uri }.takeIf { it >= 0 }
                        }
                    }
                    SubtitleSource.LocalFile -> {
                        val localTracks = playerState.subtitleTracks.filter { it.source == SubtitleSource.LocalFile }
                        val pos = localTracks.indexOfFirst { it.id == activeTrack.id }
                        localSubtitles.getOrNull(pos)?.let { item ->
                            combinedSubtitles.indexOfFirst { it.uri == item.uri }.takeIf { it >= 0 }
                        }
                    }
                    else -> null
                }
                if (mappedIdx != null) mappedIdx to true else null to false
            }
        }
        else -> null to false
    }

    /**
     * Determina si el archivo fuente está completo en disco (invariante AGENTS.md §3.4:
     * `MkvSubtitleExtractor` solo corre cuando `isSourceFileComplete == true`).
     */
    fun isSourceFileComplete(
        entry: DownloadEntry?,
        sourceUri: String,
        matchedFile: SavedFile?,
        isPlaybackProviderStream: Boolean,
    ): Boolean = when {
        entry == null -> true
        sourceUri.startsWith("file://") -> true
        !entry.directPlay && matchedFile != null -> matchedFile.isVerifiedComplete && matchedFile.uri != null
        sourceUri.startsWith("content://") && !isPlaybackProviderStream -> true
        else -> false
    }

    fun preferredWebOsModeFor(
        sameDevice: Boolean,
        activeWebOsMode: CastTransportMode,
    ): CastTransportMode = if (sameDevice) activeWebOsMode else CastTransportMode.Auto

    fun buildMediaSourceForPlayback(req: CastMediaBuildRequest): CastMediaSource {
        val sameDevice = req.castSnapshot.connectedDevice?.id == req.targetDevice.id
        val sameCastMedia = sameDevice &&
            req.castSnapshot.hasActiveMedia &&
            req.castSnapshot.activeSourceUri == req.sourceUri
        val samePlayerMedia = req.playerState.mediaUri == req.sourceUri

        val localSubs = if (samePlayerMedia) req.playerState.localSubtitles else emptyList()
        val combinedSubtitles = (req.sidecarSubtitles + localSubs).distinctBy { it.uri }

        val parsedSource = runCatching { Uri.parse(req.sourceUri) }.getOrNull()
        val isPlaybackProviderStream = parsedSource?.scheme == "content" &&
            parsedSource.authority == "${BuildConfig.APPLICATION_ID}.playback"
        val torrentFileIdx = extractFileIndexFromStreamUri(req.sourceUri)
        val castInfoHash = req.entry?.let { AudioTrackProbeRepository.extractEntryInfoHash(it) }

        val probedAudio = resolveAudioTracks(
            probeRepo = req.probeRepo,
            entry = req.entry,
            sourceUri = req.sourceUri,
            infoHashHint = castInfoHash,
            fileIndexHint = torrentFileIdx,
        )
        val probedEmbeddedLabels = resolveEmbeddedSubtitleLabels(
            probeRepo = req.probeRepo,
            entry = req.entry,
            sourceUri = req.sourceUri,
            infoHashHint = castInfoHash,
            fileIndexHint = torrentFileIdx,
        )
        val resolvedTracks = TrackCatalog.resolve(
            probeAudio = probedAudio,
            phoneAudio = TrackCatalog.phoneAudioTracks(req.playerState.audioTracks),
            phoneSelectedAudioIndex = TrackCatalog.phoneSelectedAudioIndex(req.playerState.audioTracks),
            probeEmbeddedSubtitleLabels = probedEmbeddedLabels,
            phoneEmbeddedSubtitleLabels = TrackCatalog.phoneEmbeddedSubtitleLabels(req.playerState.subtitleTracks),
            samePlayerMedia = samePlayerMedia,
        )

        val (initialSubtitleIndex, preserveInitialSubtitle) = resolveInitialSubtitleSelection(
            sameCastMedia = sameCastMedia,
            castActiveSubtitleIndex = req.castSnapshot.activeSubtitleIndex,
            samePlayerMedia = samePlayerMedia,
            playerState = req.playerState,
            sidecarSubtitles = req.sidecarSubtitles,
            localSubtitles = localSubs,
            combinedSubtitles = combinedSubtitles,
        )
        val embeddedSubtitles = resolveEmbeddedSubtitles(
            probeRepo = req.probeRepo,
            entry = req.entry,
            sourceUri = req.sourceUri,
            infoHashHint = castInfoHash,
            fileIndexHint = torrentFileIdx,
        )
        val matchedFile = req.entry?.files?.firstOrNull { file ->
            file.uri == req.sourceUri ||
                PlaybackProvider.uriFor(req.entry, file).toString() == req.bookmarkUri ||
                PlaybackProvider.uriFor(req.entry, file).toString() == req.sourceUri ||
                (torrentFileIdx != null && file.index == torrentFileIdx)
        }
        val sourceComplete = isSourceFileComplete(
            entry = req.entry,
            sourceUri = req.sourceUri,
            matchedFile = matchedFile,
            isPlaybackProviderStream = isPlaybackProviderStream,
        )

        return buildMediaSource(
            title = req.title,
            sourceUri = req.sourceUri,
            mimeType = req.mimeType,
            positionMs = req.positionMs,
            durationMs = req.durationMs,
            subtitles = combinedSubtitles,
            audioTracks = resolvedTracks.audioTracks,
            preferredAudioLanguage = req.preferredAudioLanguage,
            prioritizeLatino = req.prioritizeLatino,
            explicitAudioIndex = resolvedTracks.preferredAudioIndex,
            playlist = req.playlist,
            currentPlaylistIndex = req.currentPlaylistIndex,
            preferredWebOsMode = preferredWebOsModeFor(sameDevice, req.castSnapshot.activeWebOsMode),
            subtitleStyle = req.subtitleStyle,
            initialSubtitleIndex = initialSubtitleIndex,
            preserveInitialSubtitle = preserveInitialSubtitle,
            embeddedSubtitleLabels = resolvedTracks.embeddedSubtitleLabels,
            embeddedSubtitles = embeddedSubtitles,
            isSourceFileComplete = sourceComplete,
            leaseKey = req.leaseKey,
            bookmarkUri = req.bookmarkUri,
        )
    }

}
