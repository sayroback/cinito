package webtor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackLaunchTest {
    private fun file(
        playbackPositionMs: Long = 0L,
        playbackDurationMs: Long = 0L,
        completedAt: Long = 0L,
    ) = SavedFile(
        index = 0,
        name = "movie.mkv",
        path = "movie.mkv",
        length = 1_000_000L,
        playbackPositionMs = playbackPositionMs,
        playbackDurationMs = playbackDurationMs,
        completedAt = completedAt,
    )

    @Test
    fun belowNinetyPercentDoesNotMarkCompletedAt() {
        val updated = file().withPlaybackPosition(
            positionMs = 89_999L,
            durationMs = 100_000L,
            updatedAt = 5_000L,
        )

        assertEquals(89_999L, updated.playbackPositionMs)
        assertEquals(100_000L, updated.playbackDurationMs)
        assertEquals(5_000L, updated.bookmarkUpdatedAt)
        assertEquals(0L, updated.completedAt)
    }

    @Test
    fun atOrAboveNinetyPercentSetsCompletedAt() {
        val atNinety = file().withPlaybackPosition(
            positionMs = 90_000L,
            durationMs = 100_000L,
            updatedAt = 7_000L,
        )
        assertEquals(90_000L, atNinety.playbackPositionMs)
        assertEquals(7_000L, atNinety.completedAt)

        val aboveNinety = file().withPlaybackPosition(
            positionMs = 95_000L,
            durationMs = 100_000L,
            updatedAt = 8_000L,
        )
        assertEquals(95_000L, aboveNinety.playbackPositionMs)
        assertEquals(8_000L, aboveNinety.completedAt)
    }

    @Test
    fun withinLastThreeSecondsResetsPositionAndSetsCompletedAt() {
        val updated = file().withPlaybackPosition(
            positionMs = 98_000L,
            durationMs = 100_000L,
            updatedAt = 12_000L,
        )

        assertEquals(0L, updated.playbackPositionMs)
        assertEquals(100_000L, updated.playbackDurationMs)
        assertEquals(12_000L, updated.bookmarkUpdatedAt)
        assertTrue(updated.completedAt > 0L)
        assertEquals(12_000L, updated.completedAt)
    }

    @Test
    fun replayingWatchedFilePreservesExistingCompletedAt() {
        val watched = file(completedAt = 4_000L)

        val replayedEarly = watched.withPlaybackPosition(
            positionMs = 15_000L,
            durationMs = 100_000L,
            updatedAt = 20_000L,
        )
        assertEquals(15_000L, replayedEarly.playbackPositionMs)
        assertEquals(4_000L, replayedEarly.completedAt)

        val replayedToEnd = watched.withPlaybackPosition(
            positionMs = 99_000L,
            durationMs = 100_000L,
            updatedAt = 30_000L,
        )
        assertEquals(0L, replayedToEnd.playbackPositionMs)
        assertEquals(4_000L, replayedToEnd.completedAt)
    }

    @Test
    fun nonPositiveDurationDoesNotMarkCompletedAt() {
        val updated = file().withPlaybackPosition(
            positionMs = 10_000L,
            durationMs = 0L,
            updatedAt = 9_000L,
        )

        assertEquals(10_000L, updated.playbackPositionMs)
        assertEquals(0L, updated.playbackDurationMs)
        assertEquals(0L, updated.completedAt)
    }
}
