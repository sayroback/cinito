package org.cinito.online.cast

import kotlinx.coroutines.test.runTest
import org.cinito.online.metadata.AudioLanguageTag
import org.cinito.online.metadata.AudioTrackProbeRepository
import org.cinito.online.metadata.ContainerProbeResult
import org.cinito.online.metadata.ProbeByteSource
import org.cinito.online.metadata.ProbeTrackKind
import org.cinito.online.metadata.ProbedTrack
import org.cinito.online.player.CinemaPlayerState
import org.cinito.online.player.SubtitleSource
import org.cinito.online.player.SubtitleTrackOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import webtor.app.DownloadEntry
import webtor.app.PlaybackItem
import webtor.app.SavedFile

class CastRoutingHelperTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun buildCastAudioTracksMapsOrderedAudioOnly() {
        val probe = ContainerProbeResult(
            containerFormat = "matroska",
            tracks = listOf(
                ProbedTrack(ProbeTrackKind.Video, "und", null, "HEVC", "H.265", AudioLanguageTag.Other),
                ProbedTrack(ProbeTrackKind.Audio, "eng", "en", "English 5.1", "AC3", AudioLanguageTag.Other),
                ProbedTrack(ProbeTrackKind.Audio, "spa", "es-419", "Latino", "EAC3", AudioLanguageTag.Latino),
                ProbedTrack(ProbeTrackKind.Subtitle, "spa", "es-419", "Latino", "SRT", AudioLanguageTag.SubSpanish),
            ),
        )

        val result = CastRoutingHelper.buildCastAudioTracks(probe)
        assertEquals(2, result.size)
        assertEquals(0, result[0].index)
        assertEquals("en", result[0].language)
        assertEquals("AC3", result[0].codec)
        assertEquals(1, result[1].index)
        assertEquals("es-419", result[1].language)
        assertEquals(AudioLanguageTag.Latino, result[1].regionTag)
    }

    @Test
    fun pickPreferredAudioIndexPrefersLatinoForSpanishWhenPrioritized() {
        val tracks = listOf(
            CastAudioTrack(index = 0, name = "English", language = "en", regionTag = AudioLanguageTag.Other),
            CastAudioTrack(index = 1, name = "Castellano", language = "es-ES", regionTag = AudioLanguageTag.Castellano),
            CastAudioTrack(index = 2, name = "Español Latino", language = "es-419", regionTag = AudioLanguageTag.Latino),
        )

        val picked = CastRoutingHelper.pickPreferredAudioIndex(
            tracks = tracks,
            preferredLanguage = "es",
            prioritizeLatino = true,
        )
        assertEquals(2, picked)
    }

    @Test
    fun pickPreferredAudioIndexMatchesIsoThreeAndTwoLetterCodes() {
        val tracks = listOf(
            CastAudioTrack(index = 0, name = "English", language = "eng"),
            CastAudioTrack(index = 1, name = "Japanese", language = "jpn"),
        )

        assertEquals(1, CastRoutingHelper.pickPreferredAudioIndex(tracks, preferredLanguage = "ja"))
        assertEquals(0, CastRoutingHelper.pickPreferredAudioIndex(tracks, preferredLanguage = "en"))
        assertNull(CastRoutingHelper.pickPreferredAudioIndex(tracks, preferredLanguage = "fr"))
    }

    @Test
    fun extractFileIndexFromStreamUriParsesEngineStreamPath() {
        assertEquals(
            3,
            CastRoutingHelper.extractFileIndexFromStreamUri("http://127.0.0.1:41234/stream/abcd1234/3"),
        )
        assertEquals(
            12,
            CastRoutingHelper.extractFileIndexFromStreamUri("http://127.0.0.1:41234/stream/abcd/12?foo=1"),
        )
        assertNull(CastRoutingHelper.extractFileIndexFromStreamUri("content://media/external/video/42"))
    }

    @Test
    fun extractFileIndexFromStreamUriParsesTorrentFilePath() {
        assertEquals(
            4,
            CastRoutingHelper.extractFileIndexFromStreamUri("http://127.0.0.1:41234/torrent/abcd1234/file/4"),
        )
        assertEquals(
            7,
            CastRoutingHelper.extractFileIndexFromStreamUri("http://127.0.0.1:41234/torrent/abcd/file/7?token=1"),
        )
    }

    @Test
    fun resolveProbeReturnsNullForUnrecognizedSourceUriWithoutHashPrimaryFallback() {
        val probe = ContainerProbeResult(
            containerFormat = "matroska",
            tracks = listOf(ProbedTrack(ProbeTrackKind.Audio, "eng", "en", "English", "AC3", AudioLanguageTag.Other)),
        )
        val hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val map = mapOf(AudioTrackProbeRepository.hashPrimaryKey(hash) to probe)

        assertNull(
            CastRoutingHelper.resolveProbe(
                probes = map,
                entry = null,
                sourceUri = "content://media/unknown",
                infoHashHint = hash,
            ),
        )
    }

    @Test
    fun resolveEmbeddedSubtitleLabelsReadsProbedSubtitlesByHashAndFileIndex() = runTest {
        val probe = ContainerProbeResult(
            containerFormat = "matroska",
            tracks = listOf(
                ProbedTrack(ProbeTrackKind.Video, "und", null, null, "H.265", AudioLanguageTag.Other),
                ProbedTrack(ProbeTrackKind.Audio, "eng", "en", "English", "AC3", AudioLanguageTag.Other),
                ProbedTrack(ProbeTrackKind.Subtitle, "spa", "es-419", "Latino", "SRT", AudioLanguageTag.SubSpanish),
                ProbedTrack(ProbeTrackKind.Subtitle, "eng", "en", null, "ASS", AudioLanguageTag.Other),
            ),
        )
        val dummySource = object : ProbeByteSource {
            override val length: Long = 1024L
            override fun readAt(offset: Long, buffer: ByteArray, size: Int): Int = -1
            override fun close() = Unit
        }
        val repo = AudioTrackProbeRepository(
            cacheDir = tempFolder.newFolder("cast_routing_probes"),
            sourceOpener = { _, _, _, _ -> dummySource },
            probeRunner = { probe },
            magnetDriver = null,
        )
        val hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        repo.probeFile(
            entryKey = null,
            infoHash = hash,
            fileIndex = 2,
            fileName = "Movie.2025.mkv",
            fileLength = 1024L,
            engineId = null,
            contentUri = "content://media/2",
        )

        val labels = CastRoutingHelper.resolveEmbeddedSubtitleLabels(repo, hash.uppercase(), 2)
        assertEquals(2, labels.size)
        assertEquals("Español Latino · Latino · SRT", labels[0])
        assertEquals("Inglés · ASS", labels[1])
        assertEquals(
            emptyList<String>(),
            CastRoutingHelper.resolveEmbeddedSubtitleLabels(repo, "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", 0),
        )
    }

    @Test
    fun resolveInitialSubtitleSelectionPreservesActiveCastSubtitleOnSameCastMedia() {
        val (idx, preserve) = CastRoutingHelper.resolveInitialSubtitleSelection(
            sameCastMedia = true,
            castActiveSubtitleIndex = null,
            samePlayerMedia = true,
            playerState = CinemaPlayerState(),
            sidecarSubtitles = emptyList(),
            localSubtitles = emptyList(),
            combinedSubtitles = emptyList(),
        )
        assertNull(idx)
        assertTrue(preserve)
    }

    @Test
    fun resolveInitialSubtitleSelectionPreservesDisabledSubtitlesFromPhonePlayer() {
        val sidecar = PlaybackItem("http://127.0.0.1/es.srt", "es.srt")
        val state = CinemaPlayerState(
            mediaUri = "http://127.0.0.1/video.mkv",
            subtitleTracks = listOf(
                SubtitleTrackOption(
                    id = "s0",
                    source = SubtitleSource.TorrentSidecar,
                    languageCode = "es",
                    displayLabel = "Español",
                    formatLabel = "SRT",
                    isSelected = false,
                ),
            ),
            subtitlesDisabled = true,
        )
        val (idx, preserve) = CastRoutingHelper.resolveInitialSubtitleSelection(
            sameCastMedia = false,
            castActiveSubtitleIndex = 0,
            samePlayerMedia = true,
            playerState = state,
            sidecarSubtitles = listOf(sidecar),
            localSubtitles = emptyList(),
            combinedSubtitles = listOf(sidecar),
        )
        assertNull(idx)
        assertTrue(preserve)
    }

    @Test
    fun resolveInitialSubtitleSelectionMapsActiveSidecarLocalAndEmbeddedTracks() {
        val sidecar = PlaybackItem("http://127.0.0.1/es.srt", "es.srt")
        val local = PlaybackItem("content://docs/custom.srt", "custom.srt")
        val combined = listOf(sidecar, local)

        val localActiveState = CinemaPlayerState(
            mediaUri = "http://127.0.0.1/video.mkv",
            subtitleTracks = listOf(
                SubtitleTrackOption(
                    id = "s0",
                    source = SubtitleSource.TorrentSidecar,
                    languageCode = "es",
                    displayLabel = "Español",
                    formatLabel = "SRT",
                    isSelected = false,
                ),
                SubtitleTrackOption(
                    id = "l0",
                    source = SubtitleSource.LocalFile,
                    languageCode = "es",
                    displayLabel = "Custom",
                    formatLabel = "SRT",
                    isSelected = true,
                ),
            ),
            subtitlesDisabled = false,
        )
        val (localIdx, localPreserve) = CastRoutingHelper.resolveInitialSubtitleSelection(
            sameCastMedia = false,
            castActiveSubtitleIndex = null,
            samePlayerMedia = true,
            playerState = localActiveState,
            sidecarSubtitles = listOf(sidecar),
            localSubtitles = listOf(local),
            combinedSubtitles = combined,
        )
        assertEquals(1, localIdx)
        assertTrue(localPreserve)

        val embeddedActiveState = CinemaPlayerState(
            mediaUri = "http://127.0.0.1/video.mkv",
            subtitleTracks = listOf(
                SubtitleTrackOption(
                    id = "e0",
                    source = SubtitleSource.Embedded,
                    languageCode = "es",
                    displayLabel = "MKV Embedded",
                    formatLabel = "SRT",
                    isSelected = true,
                ),
            ),
            subtitlesDisabled = false,
        )
        val (embIdx, embPreserve) = CastRoutingHelper.resolveInitialSubtitleSelection(
            sameCastMedia = false,
            castActiveSubtitleIndex = null,
            samePlayerMedia = true,
            playerState = embeddedActiveState,
            sidecarSubtitles = listOf(sidecar),
            localSubtitles = emptyList(),
            combinedSubtitles = listOf(sidecar),
        )
        assertNull(embIdx)
        assertFalse(embPreserve)
    }

    @Test
    fun isSourceFileCompleteEnforcesMkvExtractionSafetyInvariant() {
        val verifiedFile = SavedFile(
            index = 0,
            name = "movie.mkv",
            path = "movie.mkv",
            length = 1_000L,
            uri = "content://tree/movie.mkv",
            verifiedBytes = 1_000L,
        )
        val partialFile = verifiedFile.copy(verifiedBytes = 500L)
        val savedEntry = DownloadEntry(
            key = "k1",
            title = "Movie",
            source = "magnet:?xt=urn:btih:k1",
            metadata = "",
            engineId = null,
            destination = "",
            files = listOf(verifiedFile),
            selected = setOf(0),
            directPlay = false,
        )
        val directPlayEntry = savedEntry.copy(directPlay = true)

        assertTrue(CastRoutingHelper.isSourceFileComplete(null, "http://127.0.0.1/x.mkv", null, false))
        assertTrue(CastRoutingHelper.isSourceFileComplete(directPlayEntry, "file:///sdcard/movie.mkv", partialFile, false))
        assertTrue(CastRoutingHelper.isSourceFileComplete(savedEntry, "http://127.0.0.1/stream", verifiedFile, false))
        assertFalse(CastRoutingHelper.isSourceFileComplete(savedEntry, "http://127.0.0.1/stream", partialFile, false))
        assertFalse(CastRoutingHelper.isSourceFileComplete(directPlayEntry, "content://org.cinito.online.playback/k1/0", verifiedFile, true))
        assertTrue(CastRoutingHelper.isSourceFileComplete(directPlayEntry, "content://com.android.externalstorage/doc/1", partialFile, false))
    }

    @Test
    fun preferredWebOsModeForKeepsModeOnSameDeviceAndResetsOnDifferentDevice() {
        assertEquals(WebOsCastMode.Dlna, CastRoutingHelper.preferredWebOsModeFor(true, WebOsCastMode.Dlna))
        assertEquals(WebOsCastMode.Auto, CastRoutingHelper.preferredWebOsModeFor(false, WebOsCastMode.Dlna))
    }
}
