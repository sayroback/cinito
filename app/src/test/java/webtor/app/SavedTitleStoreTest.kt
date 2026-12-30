package webtor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedTitleStoreTest {
    private fun title(
        key: String,
        title: String = "Title $key",
        savedAt: Long = 100L,
        mediaId: String? = null,
        type: String? = null,
        year: Int? = null,
        posterUrl: String? = null,
    ) = SavedTitle(key, mediaId, type, title, year, posterUrl, savedAt)

    @Test fun encodeParseRoundtripKeepsNullsAndValues() {
        val list = listOf(
            title("tt0133093", "The Matrix", 10L, mediaId = "tt0133093", type = "movie", year = 1999, posterUrl = "https://img/p.jpg"),
            title("bt:abc123", "Some.Release.1080p", 20L),
        )
        val restored = parseSavedTitles(encodeSavedTitles(list))
        assertEquals(list, restored)
        assertNull(restored[1].mediaId)
        assertNull(restored[1].year)
        assertNull(restored[1].posterUrl)
    }

    @Test fun parseEmptyAndSkipsInvalidItems() {
        assertEquals(emptyList<SavedTitle>(), parseSavedTitles(""))
        assertEquals(emptyList<SavedTitle>(), parseSavedTitles("[]"))
        val parsed = parseSavedTitles("""[{"title":"no key"},{"key":"bt:x"},{"key":"bt:y","title":"Y","savedAt":5},{"key":"bt:y","title":"dup"}]""")
        assertEquals(listOf(title("bt:y", "Y", 5L)), parsed)
    }

    @Test fun upsertKeepsOriginalSavedAtAndFillsNonNullFields() {
        val original = title("tt1", "Old", 100L, mediaId = "tt1", type = "movie", year = 2000, posterUrl = "p1")
        val updated = upsertSavedTitle(listOf(original), title("tt1", "New", 999L, mediaId = null, type = null, year = null, posterUrl = "p2"))
        assertEquals(1, updated.size)
        val t = updated.single()
        assertEquals(100L, t.savedAt)
        assertEquals("New", t.title)
        assertEquals("p2", t.posterUrl)
        assertEquals("tt1", t.mediaId)
        assertEquals("movie", t.type)
        assertEquals(2000, t.year)
    }

    @Test fun upsertAppendsNewKey() {
        val list = upsertSavedTitle(listOf(title("a")), title("b", savedAt = 5L))
        assertEquals(listOf("a", "b"), list.map { it.key })
        assertEquals(5L, list[1].savedAt)
    }

    @Test fun rekeyRenamesWhenTargetAbsent() {
        val list = rekeySavedTitle(listOf(title("bt:h1", "Release", 50L, posterUrl = "p")), "bt:h1", "tt9", "tt9")
        assertEquals(listOf(title("tt9", "Release", 50L, mediaId = "tt9", posterUrl = "p")), list)
    }

    @Test fun rekeyMergesWithMinSavedAtAndNonNullPoster() {
        val bt = title("bt:h1", "Release", 50L, posterUrl = "bt-poster", year = 2010)
        val other = title("x", savedAt = 1L)
        val meta = title("tt9", "Proper Title", 80L, mediaId = "tt9", type = "series", posterUrl = null)
        val merged = rekeySavedTitle(listOf(bt, other, meta), "bt:h1", "tt9", "tt9")
        assertEquals(listOf("x", "tt9"), merged.map { it.key })
        val t = merged.last()
        assertEquals(50L, t.savedAt)
        assertEquals("bt-poster", t.posterUrl)
        assertEquals("Proper Title", t.title)
        assertEquals("series", t.type)
        assertEquals(2010, t.year)
        assertEquals("tt9", t.mediaId)
    }

    @Test fun rekeyMissingOldKeyIsNoOp() {
        val list = listOf(title("tt9"))
        assertEquals(list, rekeySavedTitle(list, "bt:none", "tt9", "tt9"))
    }

    @Test fun migrationIsIdempotentAndUsesNowWhenAddedAtIsZero() {
        val existing = title("bt:h1", "User saved", 7L, posterUrl = "p")
        val downloads = listOf(
            Triple("bt:h1", "Legacy name", 3L),
            Triple("tt5", "Movie", 0L),
            Triple("bt:h2", "Other", 40L),
            Triple("bt:h2", "Other dup", 30L),
        )
        val once = migrateLegacyDownloads(listOf(existing), downloads, now = 1_000L)
        val twice = migrateLegacyDownloads(once, downloads, now = 2_000L)
        assertEquals(once, twice)
        assertEquals(listOf("bt:h1", "tt5", "bt:h2"), once.map { it.key })
        assertEquals(existing, once[0])
        assertEquals(1_000L, once[1].savedAt)
        assertEquals("tt5", once[1].mediaId)
        assertEquals(40L, once[2].savedAt)
        assertNull(once[2].mediaId)
        assertTrue(once.map { it.key }.toSet().size == once.size)
    }

    @Test fun removeDropsOnlyMatchingKey() {
        val list = listOf(title("a"), title("b"), title("c"))
        assertEquals(listOf("a", "c"), removeSavedTitle(list, "b").map { it.key })
        assertEquals(list, removeSavedTitle(list, "missing"))
    }

    @Test fun savedTitleKeyPrefersMediaId() {
        assertEquals("tt1", savedTitleKey("tt1", "abc"))
        assertEquals("bt:abc", savedTitleKey(null, "abc"))
        assertEquals("bt:abc", savedTitleKey(" ", "abc"))
    }
}
