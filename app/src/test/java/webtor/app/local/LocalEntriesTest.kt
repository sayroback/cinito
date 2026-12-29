package webtor.app.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import webtor.app.Availability
import webtor.app.DownloadEntry
import webtor.app.SavedFile

class LocalEntriesTest {
    private val root = LocalRoot(LOCAL_ROOT_ID, AUTH, "primary:Download")

    private fun state(docId: String, name: String = "Movie.2020.mkv", size: Long = 1_000L, extra: LocalVideoState.() -> LocalVideoState = { this }) =
        LocalVideoState(localKey(AUTH, docId, size), LOCAL_ROOT_ID, AUTH, docId, size, name, firstSeenAt = 100).extra()

    // ---- tree URI / playback URI

    @Test fun rootFromBareTreeUri() {
        val r = localRootFromTreeUri("content://$AUTH/tree/primary%3ADownload%2FWebtor", false)!!
        assertEquals(AUTH, r.authority)
        assertEquals("primary:Download/Webtor", r.treeDocId)
        assertEquals(LOCAL_ROOT_ID, r.id)
        assertFalse(r.isVolumeRoot)
    }

    @Test fun volumeRootNeedsAcknowledgement() {
        val r = localRootFromTreeUri("content://$AUTH/tree/primary%3A", false)!!
        assertTrue(r.isVolumeRoot)
        assertFalse(r.volumeRootAcknowledged)
        assertTrue(localRootFromTreeUri("content://$AUTH/tree/primary%3A", true)!!.volumeRootAcknowledged)
    }

    @Test fun rootRejectsGarbage() {
        assertNull(localRootFromTreeUri(null, false))
        assertNull(localRootFromTreeUri("", false))
        assertNull(localRootFromTreeUri("file:///sdcard/Download", false))
        assertNull(localRootFromTreeUri("content://$AUTH/document/x", false))
        assertNull(localRootFromTreeUri("content://$AUTH/tree/", false))
    }

    @Test fun localKeyFromPlaybackUri() {
        val key = localKey(AUTH, "d", 5)
        assertEquals(key, localKeyFromPlaybackUri("content://org.cinito.online.playback/$key/0/Movie.mkv"))
        assertEquals(key, localKeyFromPlaybackUri("content://org.cinito.online.playback/${key.replace(":", "%3A")}/0/Movie.mkv"))
        assertNull(localKeyFromPlaybackUri("content://org.cinito.online.playback/abcdef0123456789abcdef0123456789abcdef01/0/a.mkv"))
        assertNull(localKeyFromPlaybackUri("http://127.0.0.1:1/torrent/x/file/0"))
        assertNull(localKeyFromPlaybackUri(null))
    }

    // ---- claims / metadata gate

    @Test fun claimsComeFromTorrentEntriesOnly() {
        val torrent = DownloadEntry(
            key = "a".repeat(40), title = "T", source = "", metadata = "", engineId = null, destination = "",
            files = listOf(SavedFile(0, "a.mkv", "a.mkv", 10, uri = "content://$AUTH/tree/primary%3ADownload/document/primary%3ADownload%2FT%2Fa.mkv")),
            selected = setOf(0), downloadGroupUri = "content://$AUTH/tree/primary%3ADownload/document/primary%3ADownload%2FT",
        )
        val claims = localClaimsFromLibrary(listOf(torrent))
        assertTrue(DocRef(AUTH, "primary:Download/T/a.mkv") in claims.fileDocs)
        assertTrue(DocRef(AUTH, "primary:Download/T") in claims.groupDocs)
    }

    @Test fun metadataNeverReceivesLocals() {
        val s = state("d")
        val local = syntheticLocalEntry(s, root)!!
        val torrent = local.copy(key = "b".repeat(40))
        assertEquals(listOf(torrent), metadataEligibleEntries(listOf(local, torrent)))
    }

    // ---- synthetic entry

    @Test fun syntheticEntryIsAnIdleCompletedVerifiedFile() {
        val e = syntheticLocalEntry(state("d", "Mi.Pelicula.2019.1080p.mkv", 5_000L) { copy(positionMs = 7, durationMs = 70, lastWatchedAt = 9) }, root)!!
        assertEquals("Mi Pelicula", e.title)
        assertTrue(e.complete)
        assertFalse(e.directPlay)
        assertNull(e.engineId)
        val f = e.files.single()
        assertEquals(5_000L, f.length)
        assertEquals(5_000L, f.verifiedBytes)
        assertEquals(7L, f.playbackPositionMs)
        assertEquals("content://$AUTH/tree/primary%3ADownload/document/d", f.uri)
    }

    @Test fun userTitleBeatsParsedTitle() {
        val e = syntheticLocalEntry(state("d") { copy(title = "Mi título") }, root)!!
        assertEquals("Mi título", e.title)
    }

    @Test fun entryOfAnotherAuthorityIsRejected() {
        assertNull(syntheticLocalEntry(state("d"), root.copy(authority = "com.other")))
    }

    // ---- items

    @Test fun itemsSplitHiddenAndHonourVisibleKeys() {
        val a = state("a", "A.mkv")
        val b = state("b", "B.mkv") { copy(hidden = true) }
        val c = state("c", "C.mkv")
        val stale = state("s", "S.mkv") { copy(staleSince = 1) }
        val (visible, hidden) = buildLocalItems(listOf(a, b, c, stale), root, setOf(a.key, b.key), emptyMap(), setOf(a.key))
        assertEquals(listOf(a.key), visible.map { it.key })
        assertEquals(listOf(b.key), hidden.map { it.key })
        assertTrue(visible.single().isNew)
        assertFalse(visible.any { it.key == stale.key })
    }

    @Test fun beforeFirstScanEveryFreshStateShows() {
        val a = state("a")
        val stale = state("s", "S.mkv") { copy(staleSince = 1) }
        val (visible, _) = buildLocalItems(listOf(a, stale), root, null, emptyMap(), emptySet())
        assertEquals(listOf(a.key), visible.map { it.key })
    }

    @Test fun unreachableFolderKeepsItemsAsNoAccess() {
        val a = state("a")
        val (visible, _) = buildLocalItems(listOf(a), root, emptySet(), emptyMap(), emptySet(), unreachable = true)
        assertEquals(Availability.NoAccess, visible.single().availability)
        assertFalse(visible.single().isContinueCandidate)
    }

    @Test fun noRootNoItems() {
        val (v, h) = buildLocalItems(listOf(state("a")), null, null, emptyMap(), emptySet())
        assertTrue(v.isEmpty() && h.isEmpty())
    }

    // ---- playback bookkeeping

    @Test fun positionNearEndResetsAndMarksWatched() {
        val s = state("a").withPlayback(positionMs = 99_000, durationMs = 100_000, now = 50)
        assertEquals(0L, s.positionMs)
        assertTrue(s.watched)
        assertEquals(50L, s.lastWatchedAt)
    }

    @Test fun ninetyPercentMarksWatchedButKeepsPosition() {
        val s = state("a").withPlayback(91_000, 100_000, 5)
        assertTrue(s.watched)
        assertEquals(91_000L, s.positionMs)
    }

    @Test fun midPositionIsKeptAndWatchedStaysFalse() {
        val s = state("a").withPlayback(30_000, 100_000, 5)
        assertFalse(s.watched)
        assertEquals(30_000L, s.positionMs)
        assertEquals(100_000L, s.durationMs)
    }

    @Test fun watchedIsNeverUnsetByPlayback() {
        val s = state("a") { copy(watched = true) }.withPlayback(10, 100_000, 5)
        assertTrue(s.watched)
    }

    @Test fun debouncerWritesFirstThenWaits() {
        val d = LocalPositionDebouncer(5_000)
        assertTrue(d.shouldWrite("k", 1_000, 100_000, 0))
        assertFalse(d.shouldWrite("k", 2_000, 100_000, 1_000))
        assertFalse(d.shouldWrite("k", 3_000, 100_000, 4_999))
        assertTrue(d.shouldWrite("k", 8_000, 100_000, 5_000))
    }

    @Test fun debouncerAlwaysWritesAtEndAndOnFirstNinetyPercent() {
        val d = LocalPositionDebouncer(5_000)
        d.shouldWrite("k", 1, 100_000, 0)
        assertTrue(d.shouldWrite("k", 91_000, 100_000, 1))
        assertFalse(d.shouldWrite("k", 92_000, 100_000, 2))
        assertTrue(d.shouldWrite("k", 99_000, 100_000, 3))
    }

    @Test fun debouncerKeysAreIndependent() {
        val d = LocalPositionDebouncer(5_000)
        assertTrue(d.shouldWrite("a", 1, 10, 0))
        assertTrue(d.shouldWrite("b", 1, 10, 1))
    }

    @Test fun sizeCheckAcceptsUnknownAndEqualOnly() {
        assertTrue(localSizeMatches(-1, 10))
        assertTrue(localSizeMatches(10, 10))
        assertFalse(localSizeMatches(9, 10))
        assertFalse(localSizeMatches(11, 10))
    }

    // ---- next episode

    private fun item(name: String, folder: String? = "Show", key: String = name): LocalItem {
        val st = state(name, name)
        val (v, _) = buildLocalItems(listOf(st.copy(key = key)), root, null, mapOf(key to folder), emptySet())
        return v.single()
    }

    @Test fun nextEpisodeIsTheFollowingOneInTheSameFolder() {
        val e1 = item("Show.S01E01.mkv")
        val e2 = item("Show.S01E02.mkv")
        val e3 = item("Show.S01E03.mkv")
        assertEquals(e2.key, nextLocalEpisode(e1, listOf(e3, e1, e2))!!.key)
        assertNull(nextLocalEpisode(e3, listOf(e1, e2, e3)))
    }

    @Test fun nextEpisodeCrossesSeasonsButNotFolders() {
        val a = item("Show.S01E09.mkv")
        val b = item("Show.S02E01.mkv")
        val other = item("Other.S01E10.mkv", folder = "Other")
        assertEquals(b.key, nextLocalEpisode(a, listOf(a, b, other))!!.key)
    }

    @Test fun moviesNeverAutoPlayTheNextFile() {
        val m1 = item("Movie.2020.mkv")
        val m2 = item("Other.2021.mkv")
        assertNull(nextLocalEpisode(m1, listOf(m1, m2)))
    }

    @Test fun nextEpisodeKeyHelper() {
        assertNotNull(item("Show.S01E01.mkv").entry)
    }
}
