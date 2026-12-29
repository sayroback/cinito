package webtor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryDeletionGuardTest {

    private fun file(index: Int, progress: Double = 0.0, verified: Long = 0L, uri: String? = "content://f/$index") =
        SavedFile(index, "f$index.mkv", "f$index.mkv", 1_000L, uri = uri, progress = progress, verifiedBytes = verified)

    private fun entry(
        key: String,
        files: List<SavedFile> = listOf(file(0)),
        lastPlayedAt: Long? = null,
        directPlay: Boolean = false,
    ) = DownloadEntry(
        key = key, title = key, source = "", metadata = "m", engineId = null, destination = "d",
        files = files, selected = files.map { it.index }.toSet(), paused = true,
        lastPlayedAt = lastPlayedAt, directPlay = directPlay,
    )

    @Test fun guardSplitsInUseFromDeletable() {
        val a = entry("a"); val b = entry("b"); val c = entry("c")
        val guard = guardDeletion(listOf(a, b, c)) { it.key == "b" }
        assertEquals(listOf("a", "c"), guard.allowed.map { it.key })
        assertEquals(listOf("b"), guard.blocked.map { it.key })
    }

    @Test fun inUseMessageIsPluralAwareAndNullWhenNothingBlocked() {
        assertNull(inUseNotDeletedMessage(0))
        assertEquals("1 en uso no se borró", inUseNotDeletedMessage(1))
        assertEquals("3 en uso no se borraron", inUseNotDeletedMessage(3))
    }

    @Test fun clearAllKeepsGhostOnlyWithProgressOrHistory() {
        val withBytes = entry("bytes", listOf(file(0, progress = 0.5)))
        val verifiedOnly = entry("verified", listOf(file(0, verified = 100L)))
        val inHistory = entry("history", lastPlayedAt = 5L)
        val untouched = entry("empty")
        val plan = planClearAll(listOf(withBytes, verifiedOnly, inHistory, untouched)) { false }
        assertEquals(setOf("bytes", "verified", "history"), plan.wipeKeepGhost.map { it.key }.toSet())
        assertEquals(listOf("empty"), plan.remove.map { it.key })
        assertTrue(plan.blocked.isEmpty())
    }

    @Test fun clearAllSkipsInUseSamplesAndEntriesBeingDeleted() {
        val playing = entry("playing", listOf(file(0, progress = 1.0)))
        val sample = entry("sample", directPlay = true)
        val removing = entry("removing", listOf(file(0, progress = 1.0))).copy(isDeleting = true)
        val plan = planClearAll(listOf(playing, sample, removing)) { it.key == "playing" }
        assertEquals(listOf("playing"), plan.blocked.map { it.key })
        assertTrue(plan.wipeKeepGhost.isEmpty())
        assertTrue(plan.remove.isEmpty())
    }

    @Test fun ghostIsNotCompleteNotErrorAndReadsSinArchivos() {
        val done = entry("done", listOf(file(0, progress = 1.0, verified = 1_000L)), lastPlayedAt = 9L)
            .copy(downloadGroupUri = "content://group", error = "boom")
        assertTrue(done.complete)
        val ghost = ghostAfterClearAll(done)
        assertFalse(ghost.complete)
        assertNull(ghost.error)
        assertNull(ghost.downloadGroupUri)
        assertTrue(ghost.filesRemoved)
        assertEquals("Sin archivos", ghost.stateLabel())
        assertEquals("Sin archivos", downloadSummaryLabel(ghost))
        // History keeps the row.
        assertEquals(9L, ghost.lastPlayedAt)
    }

    @Test fun regularPausedDownloadIsNotMistakenForAGhost() {
        val paused = entry("p", listOf(file(0, progress = 0.2)))
        assertFalse(paused.filesRemoved)
        assertEquals("En pausa", paused.stateLabel())
    }

    @Test fun hiddenSampleIsAnUnqualifiedDirectPlay() {
        assertTrue(isHiddenSample(entry("s", directPlay = true)))
        assertFalse(isHiddenSample(entry("s", directPlay = true, lastPlayedAt = 1L)))
        assertFalse(isHiddenSample(entry("d")))
        assertFalse(isHiddenSample(entry("s", directPlay = true).copy(isDeleting = true)))
    }
}
