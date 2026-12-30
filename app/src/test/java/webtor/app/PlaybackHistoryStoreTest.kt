package webtor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackHistoryStoreTest {

    @Test
    fun encodeAndParseHistoryItems_roundTripsMultiEpisodeChronologicalOrder() {
        val ep1 = HistoryItem(
            id = historyItemId("hashA", 0),
            titleKey = "tt4158110",
            entryKey = "hashA",
            fileIndex = 0,
            fileName = "Mr.Robot.S03E01.1080p.mkv",
            filePath = "Mr.Robot.S03E01.1080p.mkv",
            title = "Mr. Robot",
            episodeTitle = "eps3.0_power-saver-mode.h",
            season = 3,
            episode = 1,
            year = 2015,
            type = "series",
            posterUrl = "https://img/mr.jpg",
            mediaId = "tt4158110",
            sourceMagnet = "magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            quality = "1080p",
            watchedAt = 1_000L,
            positionMs = 0L,
            durationMs = 2_900_000L,
            completed = true,
        )
        val ep2 = ep1.copy(
            id = historyItemId("hashA", 1),
            fileIndex = 1,
            fileName = "Mr.Robot.S03E02.1080p.mkv",
            episodeTitle = "eps3.1_undo.gz",
            episode = 2,
            watchedAt = 2_000L,
            positionMs = 600_000L,
            completed = false,
        )
        val raw = encodeHistoryItems(listOf(ep1, ep2))
        val parsed = parseHistoryItems(raw)

        assertEquals(2, parsed.size)
        // Newest first (ep2 before ep1), NEVER collapsed by titleKey
        assertEquals(ep2.id, parsed[0].id)
        assertEquals(ep1.id, parsed[1].id)
        assertEquals(2, parsed[0].episode)
        assertEquals(1, parsed[1].episode)
        assertTrue(parsed[1].completed)
        assertFalse(parsed[0].completed)
    }

    @Test
    fun upsertHistoryItem_preservesOtherEpisodes_andUpdatesSameEpisodeInPlace() {
        val ep1 = sampleHistory("hashA", 0, season = 3, episode = 1, watchedAt = 1_000L)
        val ep2 = sampleHistory("hashA", 1, season = 3, episode = 2, watchedAt = 2_000L)
        val ep1OtherTorrent = sampleHistory("hashB", 0, season = 3, episode = 1, watchedAt = 3_000L)

        var list = emptyList<HistoryItem>()
        list = upsertHistoryItem(list, ep1)
        list = upsertHistoryItem(list, ep2)
        list = upsertHistoryItem(list, ep1OtherTorrent)
        assertEquals(3, list.size)

        // Resuming ep1 updates it in place and bubbles it to top without erasing ep2 or hashB
        list = upsertHistoryItem(list, ep1.copy(watchedAt = 4_000L, positionMs = 900_000L))
        assertEquals(3, list.size)
        assertEquals(ep1.id, list[0].id)
        assertEquals(900_000L, list[0].positionMs)
        assertEquals(ep1OtherTorrent.id, list[1].id)
        assertEquals(ep2.id, list[2].id)

        // Removing only ep2 leaves ep1 and hashB intact
        val afterRemove = removeHistoryItemById(list, ep2.id)
        assertEquals(2, afterRemove.size)
        assertTrue(afterRemove.none { it.id == ep2.id })
    }

    @Test
    fun migrateLegacyHistory_emitsPerEpisodeItems_andIsIdempotent() {
        val f1 = SavedFile(
            index = 0,
            name = "Mr.Robot.S03E01.1080p.mkv",
            path = "Mr.Robot.S03E01.1080p.mkv",
            length = 1_000_000L,
            completedAt = 5_000L,
            playbackDurationMs = 2_800_000L,
        )
        val f2 = SavedFile(
            index = 1,
            name = "Mr.Robot.S03E02.1080p.mkv",
            path = "Mr.Robot.S03E02.1080p.mkv",
            length = 1_000_000L,
            bookmarkUpdatedAt = 6_000L,
            playbackPositionMs = 180_000L,
            playbackDurationMs = 2_800_000L,
        )
        val entry = DownloadEntry(
            key = "deadbeef",
            title = "Mr Robot S03 1080p",
            source = "magnet:?xt=urn:btih:deadbeefdeadbeefdeadbeefdeadbeefdeadbeef",
            metadata = "meta",
            engineId = null,
            destination = "Downloads/Webtor",
            files = listOf(f1, f2),
            selected = setOf(0, 1),
            directPlay = true,
            lastPlayedAt = 6_000L,
            media = LibraryMediaRef(
                id = "tt4158110",
                type = "series",
                title = "Mr. Robot",
                year = 2015,
                posterUrl = null,
                season = null,
                episode = null,
            ),
        )

        val migrated = migrateLegacyHistory(emptyList(), listOf(entry))
        assertEquals(2, migrated.size)
        assertEquals(historyItemId("deadbeef", 1), migrated[0].id)
        assertEquals(historyItemId("deadbeef", 0), migrated[1].id)
        assertEquals(2, migrated[0].episode)
        assertEquals(1, migrated[1].episode)

        // Running migration a second time produces identical list
        val migratedAgain = migrateLegacyHistory(migrated, listOf(entry))
        assertEquals(migrated, migratedAgain)
    }

    @Test
    fun savedTitle_catalogAndTorrentCoexistForSameMediaId_andRoundTripJson() {
        val catalogBookmark = SavedTitle(
            key = "tt4158110",
            mediaId = "tt4158110",
            type = "series",
            title = "Mr. Robot",
            year = 2015,
            posterUrl = "https://img/mr.jpg",
            savedAt = 1_000L,
            kind = SavedKind.CATALOG,
            torrent = null,
        )
        val specificTorrent = SavedTitle(
            key = savedTorrentKey("abcdef123456"),
            mediaId = "tt4158110",
            type = "series",
            title = "Mr. Robot",
            year = 2015,
            posterUrl = "https://img/mr.jpg",
            savedAt = 2_000L,
            kind = SavedKind.TORRENT,
            torrent = SavedTorrentMeta(
                infohash = "abcdef123456",
                magnet = "magnet:?xt=urn:btih:abcdef123456",
                releaseName = "Mr.Robot.S03.1080p.BluRay.x265",
                quality = "1080p",
                languages = listOf("ES", "EN"),
                sizeBytes = 15_000_000_000L,
                season = 3,
                fileCount = 10,
            ),
        )

        var list = emptyList<SavedTitle>()
        list = upsertSavedTitle(list, catalogBookmark)
        list = upsertSavedTitle(list, specificTorrent)
        assertEquals(2, list.size)

        val reparsed = parseSavedTitles(encodeSavedTitles(list))
        assertEquals(2, reparsed.size)
        val cat = reparsed.first { it.key == "tt4158110" }
        val tor = reparsed.first { it.key == "bt:abcdef123456" }
        assertEquals(SavedKind.CATALOG, cat.kind)
        assertNull(cat.torrent)
        assertEquals(SavedKind.TORRENT, tor.kind)
        assertNotNull(tor.torrent)
        assertEquals("1080p", tor.torrent?.quality)
        assertEquals(listOf("ES", "EN"), tor.torrent?.languages)
    }

    private fun sampleHistory(
        entryKey: String,
        fileIndex: Int,
        season: Int,
        episode: Int,
        watchedAt: Long,
    ): HistoryItem = HistoryItem(
        id = historyItemId(entryKey, fileIndex),
        titleKey = "tt4158110",
        entryKey = entryKey,
        fileIndex = fileIndex,
        fileName = "Mr.Robot.S0${season}E0${episode}.mkv",
        filePath = "Mr.Robot.S0${season}E0${episode}.mkv",
        title = "Mr. Robot",
        season = season,
        episode = episode,
        type = "series",
        mediaId = "tt4158110",
        watchedAt = watchedAt,
    )
}
