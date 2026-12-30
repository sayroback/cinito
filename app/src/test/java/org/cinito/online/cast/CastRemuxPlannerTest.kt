package org.cinito.online.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastRemuxPlannerTest {
    private val gen2 = CastDevice(
        id = "cc-gen2",
        name = "Chromecast Sala",
        model = "Chromecast",
        host = "192.168.1.44",
        port = 8009,
        protocol = CastProtocol.GoogleCast,
        vendor = CastVendor.Google,
    )

    private val sony = CastDevice(
        id = "sony-1",
        name = "BRAVIA 4K",
        model = "XR-55A80J",
        host = "192.168.1.30",
        port = 8009,
        protocol = CastProtocol.GoogleCast,
        vendor = CastVendor.Sony,
    )

    private fun media(
        complete: Boolean = true,
        tracks: List<CastAudioTrack> = listOf(
            CastAudioTrack(0, "Inglés", "en", codec = "aac"),
            CastAudioTrack(1, "Español", "es", codec = "aac"),
        ),
    ) = CastMediaSource(
        sourceUri = "content://media/video.mkv",
        mimeType = "video/x-matroska",
        title = "Mr. Robot S03E02.mkv",
        positionMs = 0L,
        durationMs = 2_800_000L,
        subtitles = emptyList(),
        bookmarkUri = "content://media/video.mkv",
        audioTracks = tracks,
        isSourceFileComplete = complete,
    )

    @Test
    fun chromecastGen2WithAc3OnlyTriggersAacTranscodeRemuxWhenComplete() {
        val ac3Only = media(
            complete = true,
            tracks = listOf(CastAudioTrack(0, "Español", "es", codec = "ac3")),
        )
        val advice = CastMediaCompatibilityService.evaluate(gen2, ac3Only, requestedAudioIndex = 0)
        val plan = CastRemuxPlanner.plan(gen2, ac3Only, requestedAudioIndex = 0, advice = advice)

        assertTrue(plan is CastDeliveryPlan.RemuxSelectedAudio)
        val remux = plan as CastDeliveryPlan.RemuxSelectedAudio
        assertEquals(0, remux.audioTrackIndex)
        assertTrue(remux.transcodeAudioToAac)
    }

    @Test
    fun nonDefaultAudioTrackOnMultiAudioMkvTriggersZeroCopyAudioSelectRemux() {
        val m = media(complete = true)
        val advice = CastMediaCompatibilityService.evaluate(sony, m, requestedAudioIndex = 1)
        val plan = CastRemuxPlanner.plan(sony, m, requestedAudioIndex = 1, advice = advice)

        assertTrue(plan is CastDeliveryPlan.RemuxSelectedAudio)
        val remux = plan as CastDeliveryPlan.RemuxSelectedAudio
        assertEquals(1, remux.audioTrackIndex)
        assertFalse(remux.transcodeAudioToAac)
    }

    @Test
    fun incompleteStreamingTorrentNeverBlocksWithFullFileRemux() {
        val streaming = media(
            complete = false,
            tracks = listOf(CastAudioTrack(0, "Español", "es", codec = "ac3")),
        )
        val advice = CastMediaCompatibilityService.evaluate(gen2, streaming, requestedAudioIndex = 0)
        val plan = CastRemuxPlanner.plan(gen2, streaming, requestedAudioIndex = 0, advice = advice)

        assertEquals(CastDeliveryPlan.DirectStream, plan)
    }
}
