package webtor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpNextTest {

    private fun videoFile(
        index: Int,
        name: String,
        path: String = "Show/$name",
        uri: String? = null,
        completedAt: Long = 0L,
        verifiedBytes: Long = 0L,
        length: Long = 1_000_000L,
    ) = SavedFile(
        index = index,
        name = name,
        path = path,
        length = length,
        uri = uri,
        verifiedBytes = verifiedBytes,
        completedAt = completedAt,
    )

    private fun entry(
        key: String,
        files: List<SavedFile>,
        title: String = "Show",
        selected: Set<Int> = files.map { it.index }.toSet(),
        directPlay: Boolean = true,
        lastPlayedAt: Long? = 1_000L,
        addedAt: Long = 100L,
        metadataReady: Boolean = true,
        isDeleting: Boolean = false,
        lifecycleState: EntryLifecycleState = EntryLifecycleState.STOPPED,
        media: LibraryMediaRef? = LibraryMediaRef(
            id = "tt1234567",
            type = "series",
            title = "Show",
            year = 2024,
            posterUrl = null,
            season = null,
            episode = null,
        ),
    ) = DownloadEntry(
        key = key,
        title = title,
        source = "magnet:?xt=urn:btih:$key",
        metadata = if (metadataReady) "meta" else "",
        engineId = null,
        destination = if (directPlay) "Direct Play" else "Downloads",
        files = files,
        selected = selected,
        addedAt = addedAt,
        isDeleting = isDeleting,
        lifecycleState = lifecycleState,
        metadataReady = metadataReady,
        directPlay = directPlay,
        lastPlayedAt = lastPlayedAt,
        media = media,
    )

    @Test
    fun returnsNullWhenGroupIsEmptyOrHasNoCompletedEpisode() {
        assertNull(upNextTarget(emptyList()))

        val unwatched = entry(
            key = "k1",
            files = listOf(
                videoFile(0, "Show.S01E01.mkv", completedAt = 0L),
                videoFile(1, "Show.S01E02.mkv", completedAt = 0L),
            ),
        )
        assertNull(upNextTarget(listOf(unwatched)))
    }

    @Test
    fun jumpsToNextEpisodeAfterMaxCompletedAcrossMultiReleaseSeries() {
        val releaseA = entry(
            key = "relA",
            lastPlayedAt = 1_000L,
            files = listOf(
                videoFile(0, "Show.S01E01.720p.mkv", completedAt = 500L),
                videoFile(1, "Show.S01E02.720p.mkv", completedAt = 0L),
            ),
        )
        val releaseB = entry(
            key = "relB",
            lastPlayedAt = 2_000L,
            files = listOf(
                videoFile(0, "Show.S01E02.1080p.mkv", completedAt = 1_500L),
                videoFile(1, "Show.S01E03.1080p.mkv", completedAt = 0L),
            ),
        )

        val next = upNextTarget(listOf(releaseA, releaseB))
        assertEquals("relB", next?.entry?.key)
        assertEquals("Show.S01E03.1080p.mkv", next?.file?.name)
    }

    @Test
    fun jumpsAcrossSeasonBoundaryAfterMaxCompleted() {
        val season1 = entry(
            key = "s1",
            lastPlayedAt = 1_000L,
            files = listOf(
                videoFile(0, "Show.S01E09.mkv", completedAt = 0L),
                videoFile(1, "Show.S01E10.mkv", completedAt = 900L),
            ),
        )
        val season2 = entry(
            key = "s2",
            lastPlayedAt = 2_000L,
            files = listOf(
                videoFile(0, "Show.S02E01.mkv", completedAt = 0L),
                videoFile(1, "Show.S02E02.mkv", completedAt = 0L),
            ),
        )

        val next = upNextTarget(listOf(season1, season2))
        assertEquals("s2", next?.entry?.key)
        assertEquals("Show.S02E01.mkv", next?.file?.name)
    }

    @Test
    fun prefersEntryWithNewestLastPlayedAtWhenMultipleReleasesHaveNextEpisode() {
        val olderRelease = entry(
            key = "older",
            lastPlayedAt = 1_000L,
            files = listOf(
                videoFile(0, "Show.S01E01.720p.mkv", completedAt = 500L),
                videoFile(1, "Show.S01E02.720p.mkv", completedAt = 0L),
            ),
        )
        val newerRelease = entry(
            key = "newer",
            lastPlayedAt = 5_000L,
            files = listOf(
                videoFile(0, "Show.S01E02.1080p.mkv", completedAt = 0L),
                videoFile(1, "Show.S01E03.1080p.mkv", completedAt = 0L),
            ),
        )
        val unplayedRelease = entry(
            key = "unplayed",
            lastPlayedAt = null,
            addedAt = 9_999L,
            files = listOf(
                videoFile(0, "Show.S01E02.2160p.mkv", completedAt = 0L),
            ),
        )

        val next = upNextTarget(listOf(olderRelease, unplayedRelease, newerRelease))
        assertEquals("newer", next?.entry?.key)
        assertEquals("Show.S01E02.1080p.mkv", next?.file?.name)
    }

    @Test
    fun returnsNullWhenNoEpisodeFollowsMaxCompleted() {
        val completeSeries = entry(
            key = "done",
            files = listOf(
                videoFile(0, "Show.S01E01.mkv", completedAt = 100L),
                videoFile(1, "Show.S01E02.mkv", completedAt = 200L),
            ),
        )
        assertNull(upNextTarget(listOf(completeSeries)))
    }

    @Test
    fun ignoresBusyNotReadyNonVideoAndUnplayableFiles() {
        val completed = entry(
            key = "done",
            lastPlayedAt = 1_000L,
            files = listOf(videoFile(0, "Show.S01E01.mkv", completedAt = 500L)),
        )
        val busy = entry(
            key = "busy",
            lastPlayedAt = 9_000L,
            isDeleting = true,
            files = listOf(videoFile(0, "Show.S01E02.mkv")),
        )
        val notReady = entry(
            key = "notReady",
            lastPlayedAt = 9_000L,
            metadataReady = false,
            files = listOf(videoFile(0, "Show.S01E02.mkv")),
        )
        val downloadWithoutUri = entry(
            key = "noUri",
            lastPlayedAt = 9_000L,
            directPlay = false,
            files = listOf(videoFile(0, "Show.S01E02.mkv", uri = null)),
        )
        val nonVideoAndUnselected = entry(
            key = "filteredFiles",
            lastPlayedAt = 2_000L,
            selected = setOf(0),
            files = listOf(
                videoFile(0, "Show.S01E02.srt"),
                videoFile(1, "Show.S01E02.mkv"),
            ),
        )

        assertNull(upNextTarget(listOf(completed, busy, notReady, downloadWithoutUri, nonVideoAndUnselected)))

        val playableDownload = entry(
            key = "dlOk",
            lastPlayedAt = 3_000L,
            directPlay = false,
            files = listOf(videoFile(0, "Show.S01E02.mkv", uri = "content://media/2")),
        )
        val next = upNextTarget(listOf(completed, busy, notReady, downloadWithoutUri, nonVideoAndUnselected, playableDownload))
        assertEquals("dlOk", next?.entry?.key)
        assertEquals(0, next?.file?.index)
    }

    @Test
    fun resolvesSingleVideoEpisodeFromLibraryMediaRef() {
        val ep1 = entry(
            key = "ep1",
            title = "Generic Release 1",
            lastPlayedAt = 1_000L,
            files = listOf(videoFile(0, "video.mkv", path = "video.mkv", completedAt = 500L)),
            media = LibraryMediaRef("tt1234567", "series", "Show", 2024, null, season = 1, episode = 1),
        )
        val ep2 = entry(
            key = "ep2",
            title = "Generic Release 2",
            lastPlayedAt = 2_000L,
            files = listOf(videoFile(0, "video.mkv", path = "video.mkv", completedAt = 0L)),
            media = LibraryMediaRef("tt1234567", "series", "Show", 2024, null, season = 1, episode = 2),
        )

        val next = upNextTarget(listOf(ep1, ep2))
        assertEquals("ep2", next?.entry?.key)
        assertEquals(0, next?.file?.index)
    }
}
