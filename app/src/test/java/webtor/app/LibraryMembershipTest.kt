package webtor.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LibraryMembershipTest {
    private fun entry(
        files: List<SavedFile> = listOf(SavedFile(0, "movie.mkv", "movie.mkv", 1000L)),
        direct: Boolean = true,
        addedAt: Long = 1_000L,
    ) = DownloadEntry(
        "0123456789012345678901234567890123456789", "Movie", "magnet:x", "metadata", "native", "Downloads",
        files, files.indices.toSet(), directPlay = direct, addedAt = addedAt,
    )

    private fun encoded(entry: DownloadEntry): JSONObject =
        JSONArray(DownloadStorage.encodeLibrary(listOf(entry))).getJSONObject(0)

    private fun roundtrip(entry: DownloadEntry): DownloadEntry = DownloadStorage.parseEntry(encoded(entry))

    /** Shape of an entry saved before schema 2: no `schema`, no library fields. */
    private fun legacy(entry: DownloadEntry): JSONObject = encoded(entry).apply {
        remove("schema"); remove("lastPlayedAt"); remove("media")
    }

    @Test fun lastPlayedAtMediaAndCompletedAtSurviveRoundtrip() {
        val media = LibraryMediaRef("tt0133093", "series", "The Show", 1999, "https://img.example/p.jpg", 2, 5)
        val files = listOf(
            SavedFile(0, "ep5.mkv", "show/ep5.mkv", 1000L, completedAt = 7_000L),
            SavedFile(1, "ep6.mkv", "show/ep6.mkv", 1000L),
        )
        val original = entry(files).copy(lastPlayedAt = 42_000L, media = media)

        val json = encoded(original)
        assertEquals(DownloadStorage.LIBRARY_SCHEMA, json.getInt("schema"))
        assertEquals(2, json.getInt("schema"))

        val restored = DownloadStorage.parseEntry(json)
        assertEquals(42_000L, restored.lastPlayedAt)
        assertEquals(media, restored.media)
        assertEquals(7_000L, restored.files[0].completedAt)
        assertEquals(0L, restored.files[1].completedAt)
    }

    @Test fun mediaWithNullFieldsRoundtripsAsNulls() {
        val media = LibraryMediaRef(null, null, "Untitled", null, null, null, null)
        assertEquals(media, roundtrip(entry().copy(lastPlayedAt = 1L, media = media)).media)
    }

    @Test fun absentLibraryFieldsReadAsDefaults() {
        val restored = roundtrip(entry())
        assertNull(restored.lastPlayedAt)
        assertNull(restored.media)
        assertEquals(0L, restored.files.single().completedAt)
    }

    @Test fun damagedMediaIsDroppedWithoutDamagingTheEntry() {
        val json = encoded(entry().copy(lastPlayedAt = 5L)).put("media", JSONObject().put("year", 2001))
        val restored = DownloadStorage.parseEntry(json)
        assertNull(restored.media)
        assertEquals(5L, restored.lastPlayedAt)
    }

    @Test fun schemaTwoWithoutLastPlayedAtIsAnUnqualifiedSample() {
        val json = encoded(entry().copy(lastPlayedAt = null))
        assertTrue(json.has("schema"))
        assertFalse(json.has("lastPlayedAt"))
        assertNull(DownloadStorage.parseEntry(json).lastPlayedAt)
    }

    @Test fun legacyDirectPlayWithSixtySecondBookmarkIsQualifiedAtItsBookmark() {
        val files = listOf(
            SavedFile(0, "ep1.mkv", "s/ep1.mkv", 1000L,
                playbackPositionMs = 90_000L, playbackDurationMs = 1_200_000L, bookmarkUpdatedAt = 5_000L),
            // Newer but under 60 s: does not move the qualification date.
            SavedFile(1, "ep2.mkv", "s/ep2.mkv", 1000L,
                playbackPositionMs = 10_000L, playbackDurationMs = 1_200_000L, bookmarkUpdatedAt = 9_000L),
        )
        val restored = DownloadStorage.parseEntry(legacy(entry(files, addedAt = 1_000L)))
        assertTrue(restored.directPlay)
        assertEquals(5_000L, restored.lastPlayedAt)
    }

    @Test fun legacyFinishedFileQualifiesThroughItsResetBookmark() {
        // Finishing resets the position to 0 but keeps the duration.
        val files = listOf(SavedFile(0, "movie.mkv", "movie.mkv", 1000L,
            playbackPositionMs = 0L, playbackDurationMs = 6_000_000L, bookmarkUpdatedAt = 8_000L))
        assertEquals(8_000L, DownloadStorage.parseEntry(legacy(entry(files, addedAt = 1_000L))).lastPlayedAt)
    }

    @Test fun legacyEntryWithoutBookmarkFallsBackToAddedAt() {
        val restored = DownloadStorage.parseEntry(legacy(entry(addedAt = 3_000L)))
        assertEquals(3_000L, restored.lastPlayedAt)

        val shortSample = listOf(SavedFile(0, "movie.mkv", "movie.mkv", 1000L,
            playbackPositionMs = 20_000L, playbackDurationMs = 6_000_000L, bookmarkUpdatedAt = 8_000L))
        assertEquals(3_000L, DownloadStorage.parseEntry(legacy(entry(shortSample, addedAt = 3_000L))).lastPlayedAt)
    }

    @Test fun legacyDirectPlayWithoutDatesIsQualifiedNowSoTheSweepKeepsIt() {
        val restored = DownloadStorage.parseEntry(legacy(entry(addedAt = 0L)), nowMs = 77_000L)
        assertEquals(77_000L, restored.lastPlayedAt)
    }

    @Test fun legacyDownloadWithoutBookmarkStaysOutOfHistory() {
        val restored = DownloadStorage.parseEntry(legacy(entry(direct = false, addedAt = 4_000L)), nowMs = 77_000L)
        assertFalse(restored.directPlay)
        assertNull(restored.lastPlayedAt)
    }

    @Test fun legacyDownloadWithSixtySecondBookmarkIsQualifiedAtItsBookmark() {
        val files = listOf(SavedFile(0, "movie.mkv", "movie.mkv", 1000L, uri = "content://saved/0",
            playbackPositionMs = 90_000L, playbackDurationMs = 6_000_000L, bookmarkUpdatedAt = 6_000L))
        val restored = DownloadStorage.parseEntry(legacy(entry(files, direct = false, addedAt = 4_000L)))
        assertFalse(restored.directPlay)
        assertEquals(6_000L, restored.lastPlayedAt)
    }

    @Test fun migratedEntryIsWrittenBackAsSchemaTwo() {
        val migrated = DownloadStorage.parseEntry(legacy(entry(addedAt = 3_000L)))
        val json = encoded(migrated)
        assertEquals(2, json.getInt("schema"))
        assertEquals(3_000L, DownloadStorage.parseEntry(json).lastPlayedAt)
    }
}
