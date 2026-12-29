package org.cinito.online.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastMediaCompatibilityServiceTest {
    private val gen2Device = CastDevice(
        id = "cc-2",
        name = "Chromecast Sala",
        model = "Chromecast",
        host = "192.168.1.44",
        port = 8009,
        protocol = CastProtocol.GoogleCast,
        vendor = CastVendor.Google,
    )

    private val sonyDevice = CastDevice(
        id = "sony-1",
        name = "BRAVIA 4K",
        model = "XR-55A80J",
        host = "192.168.1.50",
        port = 8009,
        protocol = CastProtocol.GoogleCast,
        vendor = CastVendor.Sony,
    )

    @Test
    fun switchesToSameLanguageAacTrackOnChromecastGen2() {
        val media = CastMediaSource(
            sourceUri = "http://127.0.0.1:9000/video.mkv",
            title = "Movie.2024.1080p.x264.mkv",
            mimeType = "video/x-matroska",
            positionMs = 0L,
            durationMs = 0L,
            subtitles = emptyList(),
            bookmarkUri = "http://127.0.0.1:9000/video.mkv",
            audioTracks = listOf(
                CastAudioTrack(index = 0, name = "Español AC3", language = "es", codec = "ac3"),
                CastAudioTrack(index = 1, name = "English AAC", language = "en", codec = "aac"),
                CastAudioTrack(index = 2, name = "Español AAC", language = "es", codec = "aac"),
            ),
            initialAudioIndex = 0,
        )

        val advice = CastMediaCompatibilityService.evaluate(gen2Device, media, requestedAudioIndex = 0)

        assertEquals(2, advice.recommendedAudioIndex)
        assertTrue(advice.audioSwitchedToCompatibleTrack)
        assertFalse(advice.needsAudioTranscodeToAac)
        assertFalse(advice.videoUnsupportedHevc)
        assertNotNull(advice.warningNotice)
    }

    @Test
    fun flagsSurroundAudioAndHevcOnChromecastGen2WhenNoFallbackExists() {
        val media = CastMediaSource(
            sourceUri = "http://127.0.0.1:9000/video.mkv",
            title = "Movie.2024.2160p.HEVC.x265.mkv",
            mimeType = "video/x-matroska",
            positionMs = 0L,
            durationMs = 0L,
            subtitles = emptyList(),
            bookmarkUri = "http://127.0.0.1:9000/video.mkv",
            audioTracks = listOf(
                CastAudioTrack(index = 0, name = "Español EAC3", language = "es", codec = "eac3"),
            ),
            initialAudioIndex = 0,
        )

        val advice = CastMediaCompatibilityService.evaluate(gen2Device, media, requestedAudioIndex = 0)

        assertTrue(advice.videoUnsupportedHevc)
        assertTrue(advice.needsAudioTranscodeToAac)
        assertTrue(advice.warningNotice!!.contains("HEVC"))
    }

    @Test
    fun allowsHevcAndAc3OnSonyBraviaGoogleTvWithoutWarning() {
        val media = CastMediaSource(
            sourceUri = "http://127.0.0.1:9000/video.mkv",
            title = "Movie.2024.2160p.HEVC.x265.mkv",
            mimeType = "video/x-matroska",
            positionMs = 0L,
            durationMs = 0L,
            subtitles = emptyList(),
            bookmarkUri = "http://127.0.0.1:9000/video.mkv",
            audioTracks = listOf(
                CastAudioTrack(index = 0, name = "Español AC3", language = "es", codec = "ac3"),
            ),
            initialAudioIndex = 0,
        )

        val advice = CastMediaCompatibilityService.evaluate(sonyDevice, media, requestedAudioIndex = 0)

        assertFalse(advice.videoUnsupportedHevc)
        assertFalse(advice.needsAudioTranscodeToAac)
        assertEquals(0, advice.recommendedAudioIndex)
        assertNull(advice.warningNotice)
    }
}
