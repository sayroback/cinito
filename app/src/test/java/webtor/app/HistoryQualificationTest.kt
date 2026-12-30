package webtor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryQualificationTest {

    @Test fun firstReportInitializesPositionWithoutAddingTime() {
        val acc = accumulateWatch(prev = null, uri = "http://localhost/ep1", positionMs = 1_800_000L)
        assertEquals(0L, acc.watchedMs)
        assertEquals(mapOf("http://localhost/ep1" to 1_800_000L), acc.lastPositionByUri)
    }

    @Test fun positiveDeltasWithinMaxDeltaAccumulate() {
        var acc: WatchAccumulator? = accumulateWatch(null, "u1", 0L)
        acc = accumulateWatch(acc, "u1", 3_000L)
        acc = accumulateWatch(acc, "u1", 13_000L) // exact 10_000L boundary
        acc = accumulateWatch(acc, "u1", 13_001L) // exact 1L boundary

        assertEquals(13_001L, acc.watchedMs)
        assertEquals(13_001L, acc.lastPositionByUri["u1"])
    }

    @Test fun pausesForwardSeeksAndBackwardSeeksAddZeroAndRelocate() {
        var acc: WatchAccumulator? = accumulateWatch(null, "u1", 10_000L)
        acc = accumulateWatch(acc, "u1", 15_000L) // +5_000
        acc = accumulateWatch(acc, "u1", 15_000L) // pause (delta 0) -> +0
        acc = accumulateWatch(acc, "u1", 25_001L) // forward seek (> 10_000) -> +0, relocate to 25_001
        acc = accumulateWatch(acc, "u1", 28_001L) // +3_000 from 25_001
        acc = accumulateWatch(acc, "u1", 5_000L)  // backward seek (< 0) -> +0, relocate to 5_000
        acc = accumulateWatch(acc, "u1", 9_000L)  // +4_000 from 5_000

        assertEquals(12_000L, acc.watchedMs)
        assertEquals(9_000L, acc.lastPositionByUri["u1"])
    }

    @Test fun multiFilePackAccumulatesAcrossFilesForSameEntry() {
        var acc: WatchAccumulator? = accumulateWatch(null, "ep1", 0L)
        acc = accumulateWatch(acc, "ep1", 10_000L)
        acc = accumulateWatch(acc, "ep1", 20_000L) // 20s on ep1

        // Switching to ep3: first report relocates ep3 without adding delta
        acc = accumulateWatch(acc, "ep3", 50_000L)
        assertEquals(20_000L, acc.watchedMs)

        // Watch 40s on ep3 in 10s steps -> total 60s
        for (step in 1..4) {
            acc = accumulateWatch(acc, "ep3", 50_000L + step * 10_000L)
        }

        assertEquals(60_000L, acc.watchedMs)
        assertEquals(20_000L, acc.lastPositionByUri["ep1"])
        assertEquals(90_000L, acc.lastPositionByUri["ep3"])
        assertTrue(qualifiesForHistory(acc!!))
    }

    @Test fun negativePositionIsCoercedToZero() {
        var acc: WatchAccumulator? = accumulateWatch(null, "u1", -500L)
        assertEquals(0L, acc!!.lastPositionByUri["u1"])
        acc = accumulateWatch(acc, "u1", 3_000L)
        assertEquals(3_000L, acc.watchedMs)
    }

    @Test fun qualifiesForHistoryRespectsThreshold() {
        val below = WatchAccumulator(mapOf("u1" to 59_999L), watchedMs = 59_999L)
        val exact = WatchAccumulator(mapOf("u1" to 60_000L), watchedMs = 60_000L)
        val above = WatchAccumulator(mapOf("u1" to 90_000L), watchedMs = 90_000L)

        assertFalse(qualifiesForHistory(below))
        assertTrue(qualifiesForHistory(exact))
        assertTrue(qualifiesForHistory(above))
        assertTrue(qualifiesForHistory(below, thresholdMs = 30_000L))
    }

    @Test fun externalPlaybackQualifiesRequiresBothElapsedTimeAndPosition() {
        assertTrue(externalPlaybackQualifies(launchedAtMs = 1_000L, returnedAtMs = 61_000L, positionMs = 60_000L))
        assertFalse(externalPlaybackQualifies(launchedAtMs = 1_000L, returnedAtMs = 60_999L, positionMs = 120_000L))
        assertFalse(externalPlaybackQualifies(launchedAtMs = 1_000L, returnedAtMs = 120_000L, positionMs = 59_999L))
        assertFalse(externalPlaybackQualifies(launchedAtMs = 10_000L, returnedAtMs = 5_000L, positionMs = 90_000L))
    }

    @Test fun legacyQualifiedAtPicksLatestQualifyingBookmark() {
        val files = listOf(
            SavedFile(0, "ep1.mkv", "ep1.mkv", 1_000L, playbackPositionMs = 70_000L, playbackDurationMs = 1_000_000L, bookmarkUpdatedAt = 5_000L),
            // Under 60s with non-zero position: does not qualify
            SavedFile(1, "ep2.mkv", "ep2.mkv", 1_000L, playbackPositionMs = 59_999L, playbackDurationMs = 1_000_000L, bookmarkUpdatedAt = 9_000L),
            // Finished file (position reset to 0 with known duration): qualifies
            SavedFile(2, "ep3.mkv", "ep3.mkv", 1_000L, playbackPositionMs = 0L, playbackDurationMs = 1_000_000L, bookmarkUpdatedAt = 8_000L),
        )
        val entry = DownloadEntry(
            key = "0123456789012345678901234567890123456789",
            title = "Show",
            source = "magnet:x",
            metadata = "meta",
            engineId = null,
            destination = "Downloads",
            files = files,
            selected = setOf(0, 1, 2),
            directPlay = true,
        )

        assertEquals(8_000L, legacyQualifiedAt(entry))
    }

    @Test fun legacyQualifiedAtReturnsNullWhenNoFileQualifies() {
        val files = listOf(
            SavedFile(0, "a.mkv", "a.mkv", 1_000L, playbackPositionMs = 30_000L, playbackDurationMs = 1_000_000L, bookmarkUpdatedAt = 5_000L),
            SavedFile(1, "b.mkv", "b.mkv", 1_000L, playbackPositionMs = 120_000L, playbackDurationMs = 1_000_000L, bookmarkUpdatedAt = 0L),
        )
        val entry = DownloadEntry(
            key = "0123456789012345678901234567890123456789",
            title = "Movie",
            source = "magnet:x",
            metadata = "meta",
            engineId = null,
            destination = "Downloads",
            files = files,
            selected = setOf(0, 1),
            directPlay = true,
        )

        assertNull(legacyQualifiedAt(entry))
    }

    @Test fun shouldDiscardOnExitProtectsSavedStreamingTorrents() {
        val sample = DownloadEntry(
            key = "0123456789012345678901234567890123456789",
            title = "Saved Stream",
            source = "magnet:?xt=urn:btih:0123456789012345678901234567890123456789",
            metadata = "",
            engineId = null,
            destination = "En vivo · 0 GB",
            files = emptyList(),
            selected = emptySet(),
            directPlay = true,
            lastPlayedAt = null,
        )

        assertTrue(shouldDiscardOnExit(sample, leased = false, protectedByCast = false, isSavedTorrent = false))
        assertFalse(shouldDiscardOnExit(sample, leased = false, protectedByCast = false, isSavedTorrent = true))
    }

    @Test fun startupSweepKeysSkipsSavedTorrentsCaseInsensitively() {
        val savedKey = "abcdef0123456789abcdef0123456789abcdef01"
        val unsavedKey = "1111111111111111111111111111111111111111"
        val entries = listOf(
            DownloadEntry(
                key = savedKey,
                title = "Saved Stream",
                source = "magnet:?xt=urn:btih:$savedKey",
                metadata = "",
                engineId = null,
                destination = "En vivo · 0 GB",
                files = emptyList(),
                selected = emptySet(),
                directPlay = true,
                lastPlayedAt = null,
            ),
            DownloadEntry(
                key = unsavedKey,
                title = "Ephemeral Sample",
                source = "magnet:?xt=urn:btih:$unsavedKey",
                metadata = "",
                engineId = null,
                destination = "En vivo · 0 GB",
                files = emptyList(),
                selected = emptySet(),
                directPlay = true,
                lastPlayedAt = null,
            ),
        )

        val swept = startupSweepKeys(entries, protectedTorrentHashes = setOf(savedKey.uppercase()))
        assertEquals(setOf(unsavedKey), swept)
    }

    @Test fun isHiddenSampleReturnsFalseForSavedTorrents() {
        val sample = DownloadEntry(
            key = "0123456789012345678901234567890123456789",
            title = "Saved Stream",
            source = "magnet:?xt=urn:btih:0123456789012345678901234567890123456789",
            metadata = "",
            engineId = null,
            destination = "En vivo · 0 GB",
            files = emptyList(),
            selected = emptySet(),
            directPlay = true,
            lastPlayedAt = null,
        )

        assertTrue(isHiddenSample(sample, isSavedTorrent = false))
        assertFalse(isHiddenSample(sample, isSavedTorrent = true))
    }
}
