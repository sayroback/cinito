package org.cinito.online.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class CastSessionReducerTest {
    private val playing = CastSessionState(
        activeSourceUri = "http://127.0.0.1/movie.mkv",
        status = CastPlaybackStatus.Playing,
        positionMs = 10_000L,
        durationMs = 100_000L,
        volume = 0.5f,
        isMuted = false,
    )

    @Test
    fun adoptsPositionDurationVolumeAndMuteFromTv() {
        val next = CastSessionReducer.applyRemoteUpdate(
            playing,
            CastRemoteUpdate(
                status = CastPlaybackStatus.Paused,
                positionMs = 20_000L,
                durationMs = 120_000L,
                volume = 0.8f,
                isMuted = true,
            ),
        )
        assertEquals(CastPlaybackStatus.Paused, next.status)
        assertEquals(20_000L, next.positionMs)
        assertEquals(120_000L, next.durationMs)
        assertEquals(0.8f, next.volume, 0.0001f)
        assertEquals(true, next.isMuted)
    }

    @Test
    fun ignoresMediaFieldsWhenNoMediaIsActive() {
        val idle = playing.copy(activeSourceUri = null, status = CastPlaybackStatus.Idle, positionMs = 0L)
        val next = CastSessionReducer.applyRemoteUpdate(
            idle,
            CastRemoteUpdate(status = CastPlaybackStatus.Playing, positionMs = 30_000L, durationMs = 90_000L),
        )
        assertEquals(CastPlaybackStatus.Idle, next.status)
        assertEquals(0L, next.positionMs)
        assertEquals(playing.durationMs, next.durationMs)
    }

    @Test
    fun errorStatusKeepsPositionAdoptsTvErrorAndPlayingClearsIt() {
        val withError = playing.copy(errorMessage = "boom")
        val errored = CastSessionReducer.applyRemoteUpdate(
            withError,
            CastRemoteUpdate(status = CastPlaybackStatus.Error, positionMs = 0L, errorMessage = "tv error"),
        )
        assertEquals(10_000L, errored.positionMs)
        assertEquals("tv error", errored.errorMessage)

        val recovered = CastSessionReducer.applyRemoteUpdate(
            withError,
            CastRemoteUpdate(status = CastPlaybackStatus.Playing, positionMs = 11_000L),
        )
        assertNull(recovered.errorMessage)
    }

    @Test
    fun positionGuardIgnoresFarPollsButAcceptsNearOnes() {
        val guards = OptimisticGuards(position = true, positionTargetMs = 60_000L)
        val stale = CastSessionReducer.applyRemoteUpdate(
            playing.copy(positionMs = 60_000L),
            CastRemoteUpdate(status = CastPlaybackStatus.Playing, positionMs = 5_000L),
            guards,
        )
        assertEquals(60_000L, stale.positionMs)

        val near = CastSessionReducer.applyRemoteUpdate(
            playing.copy(positionMs = 60_000L),
            CastRemoteUpdate(status = CastPlaybackStatus.Playing, positionMs = 61_500L),
            guards,
        )
        assertEquals(61_500L, near.positionMs)
    }

    @Test
    fun volumeGuardKeepsPhoneVolumeAndMute() {
        val next = CastSessionReducer.applyRemoteUpdate(
            playing.copy(volume = 0.3f, isMuted = true),
            CastRemoteUpdate(volume = 0.9f, isMuted = false),
            OptimisticGuards(volume = true),
        )
        assertEquals(0.3f, next.volume, 0.0001f)
        assertEquals(true, next.isMuted)

        val unguarded = CastSessionReducer.applyRemoteUpdate(
            playing.copy(volume = 0.3f, isMuted = true),
            CastRemoteUpdate(volume = 0.9f, isMuted = false),
        )
        assertEquals(0.9f, unguarded.volume, 0.0001f)
        assertFalse(unguarded.isMuted)
    }

    @Test
    fun shorterAudioTrackListDoesNotReplaceRichList() {
        val tracks = listOf(
            CastAudioTrack(0, "Español", "es", "EAC3"),
            CastAudioTrack(1, "English", "en", "TRUEHD"),
        )
        val withTracks = playing.copy(audioTracks = tracks)
        val next = CastSessionReducer.applyRemoteUpdate(
            withTracks,
            CastRemoteUpdate(audioTracksUpdate = listOf(tracks[0])),
        )
        assertEquals(tracks, next.audioTracks)
    }

    private val catalogDevice = CastDevice(
        id = "gcast:192.168.1.60",
        name = "Chromecast Sala",
        model = "Chromecast",
        host = "192.168.1.60",
        port = 8009,
        protocol = CastProtocol.GoogleCast,
        vendor = CastVendor.Google,
    )
    private val phoneTracks = listOf(
        CastAudioTrack(0, "English", "en", "AC3"),
        CastAudioTrack(1, "Español", "es", "EAC3"),
    )

    @Test
    fun trackCatalogFillsEmptyAudioListAndPreferredIndex() {
        val cast = playing.copy(connectedDevice = catalogDevice, audioTracks = emptyList(), activeAudioIndex = null)
        val next = CastSessionReducer.applyTrackCatalog(
            current = cast,
            sourceUri = cast.activeSourceUri!!,
            audioTracks = phoneTracks,
            preferredAudioIndex = 1,
            embeddedSubtitleLabels = listOf("Embedded ES"),
        )
        assertEquals(phoneTracks, next.audioTracks)
        assertEquals(1, next.activeAudioIndex)
        assertEquals(listOf("Embedded ES"), next.embeddedSubtitleLabels)
        assertEquals(cast.status, next.status)
        assertEquals(cast.positionMs, next.positionMs)
    }

    @Test
    fun trackCatalogNeverReplacesReportedAudioList() {
        val reported = listOf(CastAudioTrack(0, "TV only", "fr", null))
        val cast = playing.copy(connectedDevice = catalogDevice, audioTracks = reported)
        val next = CastSessionReducer.applyTrackCatalog(
            current = cast,
            sourceUri = cast.activeSourceUri!!,
            audioTracks = phoneTracks,
            preferredAudioIndex = 1,
            embeddedSubtitleLabels = emptyList(),
        )
        assertEquals(reported, next.audioTracks)
        assertEquals(cast, next)
    }

    @Test
    fun trackCatalogIgnoresOtherMedia() {
        val cast = playing.copy(connectedDevice = catalogDevice, audioTracks = emptyList())
        val next = CastSessionReducer.applyTrackCatalog(
            current = cast,
            sourceUri = "http://127.0.0.1/other.mkv",
            audioTracks = phoneTracks,
            preferredAudioIndex = null,
            embeddedSubtitleLabels = emptyList(),
        )
        assertEquals(cast, next)
    }

    @Test
    fun trackCatalogKeepsActiveSubtitleIndexValidAgainstSubtitles() {
        val cast = playing.copy(connectedDevice = catalogDevice, subtitles = emptyList(), activeSubtitleIndex = 3)
        val next = CastSessionReducer.applyTrackCatalog(
            current = cast,
            sourceUri = cast.activeSourceUri!!,
            audioTracks = phoneTracks,
            preferredAudioIndex = null,
            embeddedSubtitleLabels = emptyList(),
        )
        assertNull(next.activeSubtitleIndex)
        assertEquals(phoneTracks, next.audioTracks)
    }
}
