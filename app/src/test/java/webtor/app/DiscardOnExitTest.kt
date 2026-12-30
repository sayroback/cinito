package webtor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscardOnExitTest {

    private fun sampleEntry(
        key: String = "0123456789012345678901234567890123456789",
        directPlay: Boolean = true,
        lastPlayedAt: Long? = null,
        isDeleting: Boolean = false,
    ) = DownloadEntry(
        key = key,
        title = "Sample",
        source = "magnet:x",
        metadata = "meta",
        engineId = "e1",
        destination = "Downloads",
        files = listOf(SavedFile(0, "movie.mkv", "movie.mkv", 1_000L)),
        selected = setOf(0),
        directPlay = directPlay,
        lastPlayedAt = lastPlayedAt,
        isDeleting = isDeleting,
    )

    @Test fun shouldDiscardOnExitTrueOnlyForUnqualifiedUnprotectedDirectPlay() {
        val entry = sampleEntry()
        assertTrue(shouldDiscardOnExit(entry, leased = false, protectedByCast = false))
    }

    @Test fun shouldDiscardOnExitRespectsAllExceptions() {
        // !directPlay (download)
        assertFalse(shouldDiscardOnExit(sampleEntry(directPlay = false), leased = false, protectedByCast = false))
        // lastPlayedAt != null (qualified)
        assertFalse(shouldDiscardOnExit(sampleEntry(lastPlayedAt = 123_456L), leased = false, protectedByCast = false))
        // isDeleting
        assertFalse(shouldDiscardOnExit(sampleEntry(isDeleting = true), leased = false, protectedByCast = false))
        // active lease
        assertFalse(shouldDiscardOnExit(sampleEntry(), leased = true, protectedByCast = false))
        // protected by Cast
        assertFalse(shouldDiscardOnExit(sampleEntry(), leased = false, protectedByCast = true))
    }

    @Test fun startupSweepKeysTargetsOnlyUnqualifiedDirectPlayEntries() {
        val entries = listOf(
            sampleEntry(key = "sample1", directPlay = true, lastPlayedAt = null),
            sampleEntry(key = "qualified", directPlay = true, lastPlayedAt = 5_000L),
            sampleEntry(key = "download", directPlay = false, lastPlayedAt = null),
            sampleEntry(key = "sample2", directPlay = true, lastPlayedAt = null),
        )

        assertEquals(setOf("sample1", "sample2"), startupSweepKeys(entries))
        assertEquals(emptySet<String>(), startupSweepKeys(emptyList()))
    }

    @Test fun keysReleasedReturnsKeysDroppedFromBeforeToAfter() {
        val before = setOf("a", "b", "c")
        val after = setOf("b", "d")

        assertEquals(setOf("a", "c"), keysReleased(before, after))
        assertEquals(emptySet<String>(), keysReleased(before, before))
        assertEquals(emptySet<String>(), keysReleased(emptySet(), after))
    }

    @Test fun exitGraceMsUses30sForTouchExplorationAnd8sOtherwise() {
        assertEquals(8_000L, exitGraceMs(touchExploration = false))
        assertEquals(30_000L, exitGraceMs(touchExploration = true))
    }
}
