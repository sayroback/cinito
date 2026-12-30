package webtor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdultFilterTest {
    private fun videoFile(index: Int, name: String, completedAt: Long = 0L) = SavedFile(
        index = index,
        name = name,
        path = name,
        length = 1000L,
        uri = "content://media/$index",
        verifiedBytes = 1000L,
        playbackPositionMs = 60_000L,
        playbackDurationMs = 1_200_000L,
        bookmarkUpdatedAt = 5_000L,
        completedAt = completedAt,
    )

    private fun entry(
        key: String,
        title: String,
        mediaTitle: String? = null,
        mediaId: String = "tt-$key",
        directPlay: Boolean = true,
        lastPlayedAt: Long? = 1_000L,
        files: List<SavedFile> = listOf(videoFile(0, "video.mkv")),
    ) = DownloadEntry(
        key = key,
        title = title,
        source = "magnet:?xt=urn:btih:$key",
        metadata = "meta",
        engineId = "eng-$key",
        destination = "Downloads",
        files = files,
        selected = files.indices.toSet(),
        addedAt = 1_000L,
        directPlay = directPlay,
        lastPlayedAt = lastPlayedAt,
        media = LibraryMediaRef(mediaId, "series", mediaTitle ?: title, 2024, null, null, null),
    )

    @Test fun hideAdultFiltersMyListHistoryDownloadsAndContinueRow() {
        val saved = listOf(
            SavedTitle("tt-clean", "tt-clean", "movie", "Dune Part Two", 2024, null, 100L),
            SavedTitle("tt-adult", "tt-adult", "movie", "Adult XXX Movie", 2024, null, 200L),
        )
        assertEquals(listOf("tt-clean"), saved.myList(hideAdult = true).map { it.key })
        assertEquals(listOf("tt-adult", "tt-clean"), saved.myList(hideAdult = false).map { it.key })

        val clean = entry("clean", title = "Interstellar", directPlay = false, lastPlayedAt = 100L)
        val adultByEntryTitle = entry("a1", title = "Hentai OVA 1080p", mediaTitle = "OVA", directPlay = false, lastPlayedAt = 200L)
        val adultByMediaTitle = entry("a2", title = "Release.2024.1080p", mediaTitle = "Brazzers Special", directPlay = true, lastPlayedAt = 300L)
        val all = listOf(clean, adultByEntryTitle, adultByMediaTitle)

        assertEquals(listOf("clean"), all.historyRows(hideAdult = true).map { it.key })
        assertEquals(listOf("a2", "a1", "clean"), all.historyRows(hideAdult = false).map { it.key })

        assertEquals(listOf("clean"), all.downloadRows(hideAdult = true).map { it.key })
        assertEquals(listOf("a1", "clean"), all.downloadRows(hideAdult = false).map { it.key })

        assertEquals(listOf("clean"), all.continueRow(hideAdult = true).map { it.entry.key })
        assertEquals(3, all.continueRow(hideAdult = false).size)
    }

    @Test fun hideAdultAppliesToEpisodeCountersAndLastSource() {
        val adultSeries = entry(
            key = "adult-s",
            title = "Clean.Filename.S01E01",
            mediaTitle = "NSFW Anthology",
            mediaId = "tt-nsfw",
            files = listOf(
                videoFile(0, "Show.S01E01.mkv", completedAt = 500L),
                videoFile(1, "Show.S01E02.mkv", completedAt = 0L),
            ),
        )
        val list = listOf(adultSeries)

        assertEquals(EpisodeProgressCounts(0, 0), list.episodeProgressCounts("tt-nsfw", hideAdult = true))
        assertEquals(0, list.watchedEpisodeCount("tt-nsfw", hideAdult = true))
        assertEquals(0, list.totalEpisodeCount("tt-nsfw", hideAdult = true))
        assertNull(list.lastSource("tt-nsfw", hideAdult = true))

        assertEquals(EpisodeProgressCounts(1, 2), list.episodeProgressCounts("tt-nsfw", hideAdult = false))
        assertEquals("magnet:?xt=urn:btih:adult-s", list.lastSource("tt-nsfw", hideAdult = false))
    }
}
