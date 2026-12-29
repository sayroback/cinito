package webtor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryIntentTest {
    private val hashA = "a".repeat(40)
    private val hashB = "b".repeat(40)

    private fun title(key: String, name: String = "Peli") =
        SavedTitle(key = key, mediaId = null, type = null, title = name, year = 2020, posterUrl = null, savedAt = 1)

    private fun pin(key: String, hash: String, season: Int? = null, episode: Int? = null) = PinnedSource(
        titleKey = key, season = season, episode = episode, infohash = hash,
        magnet = "magnet:?xt=urn:btih:$hash", name = "Peli.1080p", sizeBytes = 10L, quality = "1080p",
        languages = emptyList(), fileIndices = null, providerId = null, pinnedAt = 5,
    )

    @Test fun qualityExtraction() {
        assertEquals("1080p", extractQuality("Peli.2020.1080p.WEB-DL.mkv"))
        assertEquals("4K", extractQuality("Peli 4k HDR"))
        assertEquals("720p", extractQuality("Peli.720P.x264"))
        assertNull(extractQuality("Peli.2020.mkv"))
        assertNull(extractQuality("x21080py"))
    }

    @Test fun pinOfNewTitleAddsItToMyListWithVersionNotice() {
        val c = applyPinVersion(emptyList(), emptyList(), title("k"), pin("k", hashA))
        assertEquals(LibraryNotices.ADDED_WITH_VERSION, c.notice)
        assertEquals(listOf("k"), c.savedTitles.map { it.key })
        assertEquals(listOf(hashA), c.pins.map { it.infohash })
    }

    @Test fun pinOfExistingTitleUsesPlainNotice() {
        val c = applyPinVersion(listOf(title("k")), emptyList(), title("k"), pin("k", hashA))
        assertEquals(LibraryNotices.VERSION_PINNED, c.notice)
    }

    @Test fun undoOfPinOfNewTitleRemovesBoth() {
        val c = applyPinVersion(emptyList(), emptyList(), title("k"), pin("k", hashA))
        val (titles, pins) = revertIntent(c.savedTitles, c.pins, c)
        assertTrue(titles.isEmpty())
        assertTrue(pins.isEmpty())
    }

    @Test fun undoOfRepinRestoresThePreviousPin() {
        val first = applyPinVersion(emptyList(), emptyList(), title("k"), pin("k", hashA))
        val second = applyPinVersion(first.savedTitles, first.pins, title("k"), pin("k", hashB))
        assertEquals(listOf(hashB), second.pins.map { it.infohash })
        val (titles, pins) = revertIntent(second.savedTitles, second.pins, second)
        assertEquals(listOf(hashA), pins.map { it.infohash })
        assertEquals(1, titles.size)
    }

    @Test fun undoKeepsUnrelatedEditsMadeInBetween() {
        val c = applyPinVersion(emptyList(), emptyList(), title("k"), pin("k", hashA))
        val withOther = c.savedTitles + title("other")
        val pinsWithOther = c.pins + pin("other", hashB)
        val (titles, pins) = revertIntent(withOther, pinsWithOther, c)
        assertEquals(listOf("other"), titles.map { it.key })
        assertEquals(listOf("other"), pins.map { it.titleKey })
    }

    @Test fun unpinKeepsTitleAndUndoRestoresPin() {
        val pinned = applyPinVersion(emptyList(), emptyList(), title("k"), pin("k", hashA))
        val c = applyUnpinVersion(pinned.savedTitles, pinned.pins, PinScope("k"))
        assertEquals(LibraryNotices.VERSION_UNPINNED, c.notice)
        assertTrue(c.pins.isEmpty())
        assertEquals(1, c.savedTitles.size)
        val (_, pins) = revertIntent(c.savedTitles, c.pins, c)
        assertEquals(listOf(hashA), pins.map { it.infohash })
    }

    @Test fun unsaveRemovesPinsAndUndoBringsThemBack() {
        val pinned = applyPinVersion(emptyList(), emptyList(), title("k"), pin("k", hashA))
        val c = applyUnsaveTitle(pinned.savedTitles, pinned.pins, "k")
        assertTrue(c.savedTitles.isEmpty())
        assertTrue(c.pins.isEmpty())
        val (titles, pins) = revertIntent(c.savedTitles, c.pins, c)
        assertEquals(listOf("k"), titles.map { it.key })
        assertEquals(listOf(hashA), pins.map { it.infohash })
    }

    @Test fun stashReturnsPinsOnceAndExpires() {
        val stash = PinStash(ttlMs = 1_000)
        val p = pin("k", hashA)
        stash.hold("k", listOf(p), now = 0)
        assertEquals(listOf(p), stash.take("k", now = 500))
        assertTrue(stash.take("k", now = 600).isEmpty())
        stash.hold("k", listOf(p), now = 0)
        assertTrue(stash.take("k", now = 2_000).isEmpty())
    }

    @Test fun stashClearDropsEverything() {
        val stash = PinStash()
        stash.hold("k", listOf(pin("k", hashA)), now = 0)
        stash.clear()
        assertTrue(stash.take("k", now = 1).isEmpty())
    }

    @Test fun notices() {
        assertEquals("Agregado a Mi lista con esta versión", LibraryNotices.ADDED_WITH_VERSION)
        assertTrue(UNDO_ACCESSIBLE_DURATION_MS >= UNDO_MIN_DURATION_MS)
    }
}
