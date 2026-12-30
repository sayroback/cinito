package webtor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import webtor.core.TorrentStatus

class LibraryShelfTest {
    private fun videoFile(
        index: Int,
        name: String,
        positionMs: Long = 0L,
        durationMs: Long = 3_600_000L,
        bookmarkUpdatedAt: Long = 0L,
        completedAt: Long = 0L,
        uri: String? = "content://media/$index",
        verifiedBytes: Long = 1000L,
    ) = SavedFile(
        index = index,
        name = name,
        path = name,
        length = 1000L,
        uri = uri,
        verifiedBytes = verifiedBytes,
        playbackPositionMs = positionMs,
        playbackDurationMs = durationMs,
        bookmarkUpdatedAt = bookmarkUpdatedAt,
        completedAt = completedAt,
    )

    private fun entry(
        key: String,
        title: String = "Title $key",
        directPlay: Boolean = true,
        lastPlayedAt: Long? = 1_000L,
        addedAt: Long = 1_000L,
        media: LibraryMediaRef? = null,
        files: List<SavedFile> = listOf(videoFile(0, "movie.mkv", positionMs = 120_000L, bookmarkUpdatedAt = 5_000L)),
        paused: Boolean = false,
        engineId: String? = "eng-$key",
        error: String? = null,
        lifecycleState: EntryLifecycleState = if (paused) EntryLifecycleState.PAUSED else EntryLifecycleState.DOWNLOADING,
        source: String = "magnet:?xt=urn:btih:$key",
    ) = DownloadEntry(
        key = key,
        title = title,
        source = source,
        metadata = "meta",
        engineId = engineId,
        destination = "Downloads",
        files = files,
        selected = files.indices.toSet(),
        paused = paused,
        error = error,
        addedAt = addedAt,
        lifecycleState = lifecycleState,
        directPlay = directPlay,
        lastPlayedAt = lastPlayedAt,
        media = media,
    )

    private fun media(id: String?, type: String = "movie", title: String = "Resolved") =
        LibraryMediaRef(id = id, type = type, title = title, year = 2024, posterUrl = null, season = null, episode = null)

    @Test fun titleKeyUsesMediaIdOrBtPrefix() {
        assertEquals("tt0133093", titleKey(entry("h1", media = media("tt0133093"))))
        assertEquals("bt:h1", titleKey(entry("h1", media = null)))
        assertEquals("bt:h1", titleKey(entry("h1", media = media("   "))))
    }

    @Test fun myListSortsNewestFirstDeduplicatesAndLimits() {
        val list = listOf(
            SavedTitle("tt1", "tt1", "movie", "Old", 2020, null, savedAt = 10L),
            SavedTitle("tt2", "tt2", "movie", "Newest", 2024, null, savedAt = 30L),
            SavedTitle("tt3", "tt3", "movie", "Middle", 2022, null, savedAt = 20L),
            SavedTitle("tt1", "tt1", "movie", "Old Dup", 2020, null, savedAt = 5L),
        )
        assertEquals(listOf("tt2", "tt3", "tt1"), list.myList(hideAdult = false).map { it.key })
        assertEquals(listOf("tt2", "tt3"), list.myList(hideAdult = false, limit = 2).map { it.key })
        assertTrue(list.myList(hideAdult = false, limit = 0).isEmpty())
    }

    @Test fun historyRowsExcludesUnqualifiedDeduplicatesAndSortsNewest() {
        val unqualified = entry("h0", directPlay = true, lastPlayedAt = null, media = media("tt0"))
        val olderRelease = entry("h1", directPlay = true, lastPlayedAt = 100L, media = media("tt1"))
        val newerRelease = entry("h2", directPlay = false, lastPlayedAt = 300L, media = media("tt1"))
        val other = entry("h3", directPlay = true, lastPlayedAt = 200L, media = media("tt2"))

        val rows = listOf(unqualified, olderRelease, newerRelease, other).historyRows(hideAdult = false)
        assertEquals(listOf("h2", "h3"), rows.map { it.key })
        assertEquals(listOf("h2"), listOf(olderRelease, newerRelease, other).historyRows(hideAdult = false, limit = 1).map { it.key })
    }

    @Test fun downloadRowsIncludesOnlyNonDirectPlayRegardlessOfMyListOrQualification() {
        val dp = entry("h1", directPlay = true, lastPlayedAt = 500L)
        val dlUnqualified = entry("h2", directPlay = false, lastPlayedAt = null, addedAt = 200L)
        val dlOlder = entry("h3", directPlay = false, lastPlayedAt = 100L, addedAt = 100L)

        val rows = listOf(dp, dlOlder, dlUnqualified).downloadRows(hideAdult = false)
        assertEquals(listOf("h2", "h3"), rows.map { it.key })
        assertEquals(listOf("h2"), rows.downloadRows(hideAdult = false, limit = 1).map { it.key })
    }

    @Test fun continueRowExcludesCompletedAndUnqualifiedSamplesAndDeduplicatesByTitle() {
        val unqualifiedSample = entry(
            "sample",
            directPlay = true,
            lastPlayedAt = null,
            media = media("tt10"),
            files = listOf(videoFile(0, "m.mkv", positionMs = 45_000L, bookmarkUpdatedAt = 9_999L)),
        )
        val watchedMovie = entry(
            "watched",
            directPlay = true,
            lastPlayedAt = 500L,
            media = media("tt11"),
            files = listOf(videoFile(0, "m.mkv", positionMs = 120_000L, bookmarkUpdatedAt = 8_000L, completedAt = 8_000L)),
        )
        val relA = entry(
            "relA",
            directPlay = true,
            lastPlayedAt = 200L,
            media = media("tt12"),
            files = listOf(videoFile(0, "a.mkv", positionMs = 60_000L, bookmarkUpdatedAt = 1_000L)),
        )
        val relB = entry(
            "relB",
            directPlay = true,
            lastPlayedAt = 400L,
            media = media("tt12"),
            files = listOf(videoFile(0, "b.mkv", positionMs = 90_000L, bookmarkUpdatedAt = 2_000L)),
        )
        val secondTitle = entry(
            "other",
            directPlay = false,
            lastPlayedAt = 300L,
            media = media("tt13"),
            files = listOf(videoFile(0, "c.mkv", positionMs = 30_000L, bookmarkUpdatedAt = 1_500L)),
        )

        val row = listOf(unqualifiedSample, watchedMovie, relA, relB, secondTitle).continueRow(hideAdult = false)
        assertEquals(listOf("relB", "other"), row.map { it.entry.key })
        assertEquals(listOf("relB"), listOf(relA, relB, secondTitle).continueRow(hideAdult = false, limit = 1).map { it.entry.key })
    }

    @Test fun continueWatchingTargetsInUiModelsExcludesUnqualifiedDirectPlaySamples() {
        val sample = entry("sample", directPlay = true, lastPlayedAt = null)
        val qualified = entry("qual", directPlay = true, lastPlayedAt = 100L)
        val download = entry("dl", directPlay = false, lastPlayedAt = null)

        val targets = listOf(sample, qualified, download).continueWatchingTargets(limit = 8)
        assertEquals(listOf("qual", "dl"), targets.map { it.entry.key })
    }

    @Test fun episodeProgressCountsDeduplicatesSeasonEpisodePairsAcrossReleases() {
        val release1 = entry(
            "r1",
            media = media("tt99", type = "series", title = "Show"),
            files = listOf(
                videoFile(0, "Show.S01E01.1080p.mkv", completedAt = 1_000L),
                videoFile(1, "Show.S01E02.1080p.mkv", completedAt = 0L),
                SavedFile(2, "Show.S01E01.srt", "Show.S01E01.srt", 100L),
            ),
        )
        val release2 = entry(
            "r2",
            media = media("tt99", type = "series", title = "Show"),
            files = listOf(
                videoFile(0, "Show.S01E01.720p.mkv", completedAt = 0L),
                videoFile(1, "Show.S01E02.720p.mkv", completedAt = 2_000L),
                videoFile(2, "Show.S01E03.720p.mkv", completedAt = 0L),
            ),
        )

        val counts = listOf(release1, release2).episodeProgressCounts("tt99")
        assertEquals(EpisodeProgressCounts(watched = 2, total = 3), counts)
        assertEquals(2, listOf(release1, release2).watchedEpisodeCount("tt99"))
        assertEquals(3, listOf(release1, release2).totalEpisodeCount("tt99"))
    }

    @Test fun episodeProgressCountsFallsBackToFileCountWhenUnparsed() {
        val unparsed = entry(
            "u1",
            media = media("tt77", type = "series", title = "Pack"),
            files = listOf(
                videoFile(0, "part_one.mkv", completedAt = 1_000L),
                videoFile(1, "part_two.mkv", completedAt = 0L),
            ),
        )
        assertEquals(EpisodeProgressCounts(watched = 1, total = 2), listOf(unparsed).episodeProgressCounts("tt77"))
    }

    @Test fun downloadShelfStateMapsLifecycleCompletePausedAndError() {
        val errored = entry("e1", directPlay = false, error = "Disk full", lifecycleState = EntryLifecycleState.ERROR)
        val completed = entry("e2", directPlay = false, files = listOf(videoFile(0, "m.mkv", verifiedBytes = 1000L)), lifecycleState = EntryLifecycleState.COMPLETED)
        val paused = entry("e3", directPlay = false, paused = true, files = listOf(videoFile(0, "m.mkv", verifiedBytes = 0L)))
        val active = entry("e4", directPlay = false, paused = false, files = listOf(videoFile(0, "m.mkv", verifiedBytes = 0L)), lifecycleState = EntryLifecycleState.DOWNLOADING)

        assertEquals(DownloadShelfState.ERROR, errored.downloadShelfState())
        assertEquals(DownloadShelfState.COMPLETED, completed.downloadShelfState())
        assertEquals(DownloadShelfState.PAUSED, paused.downloadShelfState())
        assertEquals(DownloadShelfState.ACTIVE, active.downloadShelfState())
    }

    @Test fun lastSourcePicksNewestQualifiedOrDownloadedEntryAndIgnoresSamples() {
        val sample = entry("s", directPlay = true, lastPlayedAt = null, addedAt = 9_999L, media = media("tt5"), source = "magnet:?xt=sample")
        val old = entry("o", directPlay = true, lastPlayedAt = 100L, addedAt = 100L, media = media("tt5"), source = "magnet:?xt=old")
        val newer = entry("n", directPlay = false, lastPlayedAt = 300L, addedAt = 200L, media = media("tt5"), source = "magnet:?xt=newer")

        assertEquals("magnet:?xt=newer", listOf(sample, old, newer).lastSource("tt5"))
        assertNull(listOf(sample).lastSource("tt5"))
    }
}
