package webtor.app.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import webtor.app.ContinueWatchingTarget

class LocalContinueTest {
    private val auth = "com.android.externalstorage.documents"
    private val root = LocalRoot(LOCAL_ROOT_ID, auth, "primary:Download")

    private fun item(name: String, folder: String? = "Show", extra: LocalVideoState.() -> LocalVideoState = { this }): LocalItem {
        val st = LocalVideoState(name, LOCAL_ROOT_ID, auth, name, 1_000L, name, firstSeenAt = 100).extra()
        val (visible, hidden) = buildLocalItems(listOf(st), root, null, mapOf(name to folder), emptySet())
        return (visible + hidden).single()
    }

    @Test fun localWithProgressIsAResumeTarget() {
        val inProgress = item("Movie.2020.mkv", null) { copy(positionMs = 30_000, durationMs = 100_000, lastWatchedAt = 50) }
        val untouched = item("Other.2019.mkv", null)
        val rows = continueTargetsWithLocals(emptyList(), listOf(inProgress, untouched), hideAdult = false, limit = 10)
        assertEquals(1, rows.size)
        assertTrue(rows.single() is ContinueWatchingTarget.Resume)
        assertEquals(inProgress.key, rows.single().entry.key)
    }

    @Test fun finishedEpisodeOffersTheNextOneInItsFolder() {
        val e1 = item("Show.S01E01.mkv") { copy(watched = true, lastWatchedAt = 90) }
        val e2 = item("Show.S01E02.mkv")
        val rows = continueTargetsWithLocals(emptyList(), listOf(e1, e2), hideAdult = false, limit = 10)
        assertEquals(1, rows.size)
        assertTrue(rows.single() is ContinueWatchingTarget.Next)
        assertEquals(e2.key, rows.single().entry.key)
    }

    @Test fun folderWithAnEpisodeInProgressDoesNotAlsoOfferNext() {
        val e1 = item("Show.S01E01.mkv") { copy(watched = true, lastWatchedAt = 90) }
        val e2 = item("Show.S01E02.mkv") { copy(positionMs = 10_000, durationMs = 100_000, lastWatchedAt = 95) }
        val e3 = item("Show.S01E03.mkv")
        val rows = continueTargetsWithLocals(emptyList(), listOf(e1, e2, e3), hideAdult = false, limit = 10)
        assertEquals(listOf(e2.key), rows.map { it.entry.key })
    }

    @Test fun hiddenAndLimitedLocalsAreSkipped() {
        val hidden = item("Movie.2020.mkv", null) { copy(positionMs = 5, durationMs = 100, lastWatchedAt = 5, hidden = true) }
        assertTrue(continueTargetsWithLocals(emptyList(), listOf(hidden), false, 10).isEmpty())
        assertTrue(continueTargetsWithLocals(emptyList(), emptyList(), false, 0).isEmpty())
    }
}
