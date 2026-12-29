package webtor.app.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalLibraryReconcileTest {
    private val none = LocalClaims()
    private fun rec(
        scan: LocalScanResult,
        states: List<LocalVideoState> = emptyList(),
        claims: LocalClaims = none,
        sampler: ByteSampler? = GOOD_SAMPLER,
        confirmed: Set<String> = emptySet(),
        now: Long = NOW,
    ) = LocalLibrary.reconcile(scan, claims, states, now, sampler, confirmed)

    @Test fun newCompleteFileIsAdopted() {
        val v = video("a")
        val r = rec(scanOf(v))
        assertEquals(listOf<LocalAction>(LocalAction.Adopt(v)), r.actions)
        assertEquals(listOf(v), r.videos)
        assertEquals(v.key, r.states.single().key)
        assertEquals(NOW, r.states.single().firstSeenAt)
    }

    @Test fun skipIsNeverPersisted() {
        val recent = video("a", lastModified = NOW)
        val zero = video("b", size = 5_000)
        val r = rec(scanOf(recent, zero), sampler = { _, _, len -> ByteArray(len) })
        assertTrue(r.states.isEmpty())
        assertTrue(r.videos.isEmpty())
        assertEquals(2, r.actions.filterIsInstance<LocalAction.Skip>().size)
        assertEquals(2, r.unconfirmed.size)
        assertFalse(r.actions.any { it is LocalAction.Adopt })
    }

    @Test fun nonVideosAndClaimedAreSilent() {
        val txt = video("a", "x.txt")
        val claimed = video("b")
        val r = rec(scanOf(txt, claimed), claims = LocalClaims(fileDocs = setOf(DocRef(AUTH, "b"))))
        assertTrue(r.actions.isEmpty())
        assertTrue(r.unconfirmed.isEmpty())
        assertTrue(r.states.isEmpty())
    }

    @Test fun partialSuffixShowsInUnconfirmedButNeverPersists() {
        val r = rec(scanOf(video("a", "m.mkv.part")))
        assertEquals(1, r.unconfirmed.size)
        assertTrue(r.states.isEmpty())
    }

    @Test fun ownFolderWithoutEntryIsOfferedNotAdopted() {
        val v = video("a", ancestorNames = listOf("Movie-1a2b3c4d-5e6"))
        val r = rec(scanOf(v))
        assertEquals(SkipReason.OwnFolderUnclaimed, r.unconfirmed.single().reason)
        assertTrue(r.states.isEmpty())
        val ack = rec(scanOf(v), confirmed = setOf(v.key))
        assertEquals(listOf<LocalAction>(LocalAction.Adopt(v)), ack.actions)
    }

    @Test fun knownFileKeepsUserStateAndIsNotReclassified() {
        val v = video("a", lastModified = NOW)
        val s = stateOf(v, positionMs = 777)
        val r = rec(scanOf(v), listOf(s), sampler = null)
        assertTrue(r.actions.isEmpty())
        assertEquals(777, r.states.single().positionMs)
        assertEquals(listOf(v), r.videos)
    }

    @Test fun staleStateRecoversWhenFileReturns() {
        val v = video("a")
        val r = rec(scanOf(v), listOf(stateOf(v, staleSince = NOW - 1000)))
        assertNull(r.states.single().staleSince)
        assertTrue(r.actions.isEmpty())
    }

    @Test fun claimedKnownFileLeavesVideosButKeepsState() {
        val v = video("a")
        val r = rec(scanOf(v), listOf(stateOf(v)), claims = LocalClaims(fileDocs = setOf(DocRef(AUTH, "a"))))
        assertTrue(r.videos.isEmpty())
        assertEquals(1, r.states.size)
        assertNull(r.states.single().staleSince)
    }

    @Test fun missingFileOnCompleteScanBecomesStale() {
        val gone = video("a")
        val r = rec(scanOf(video("b", "Other.mkv")), listOf(stateOf(gone, positionMs = 5)))
        assertTrue(r.actions.contains(LocalAction.MarkStale(gone.key)))
        val kept = r.states.first { it.key == gone.key }
        assertEquals(NOW, kept.staleSince)
        assertEquals(5, kept.positionMs)
    }

    @Test fun partialScanNeverPrunesOrStales() {
        val gone = video("a")
        val r = rec(scanOf(video("b", "Other.mkv"), status = ScanStatus.Partial(PartialReason.NodeLimit)), listOf(stateOf(gone)))
        assertTrue(r.actions.none { it is LocalAction.MarkStale })
        assertNull(r.states.first { it.key == gone.key }.staleSince)
        assertTrue(r.purged.isEmpty())
    }

    @Test fun unavailableAndPermissionLostMarkStaleAndKeepState() {
        val s = video("a")
        for (st in listOf(ScanStatus.Unavailable, ScanStatus.PermissionLost)) {
            val r = rec(LocalScanResult(emptyList(), mapOf("r1" to st), 0), listOf(stateOf(s)))
            assertEquals(listOf<LocalAction>(LocalAction.MarkStale(s.key)), r.actions)
            assertEquals(1, r.states.size)
        }
    }

    @Test fun unscannedRootCountsAsUnavailable() {
        val s = video("a", rootId = "gone")
        val r = rec(scanOf(), listOf(stateOf(s)))
        assertEquals(listOf<LocalAction>(LocalAction.MarkStale(s.key)), r.actions)
    }

    @Test fun staleMarkIsNotRepeatedAndKeepsOriginalTimestamp() {
        val s = video("a")
        val r = rec(scanOf(video("b", "Other.mkv")), listOf(stateOf(s, staleSince = NOW - 1000)))
        assertTrue(r.actions.none { it is LocalAction.MarkStale })
        assertEquals(NOW - 1000, r.states.first { it.key == s.key }.staleSince)
    }

    @Test fun staleExpiresAfter30Days() {
        val s = video("a")
        val edge = NOW - LOCAL_STALE_RETENTION_MS
        val purged = rec(scanOf(video("b", "Other.mkv")), listOf(stateOf(s, staleSince = edge)))
        assertEquals(listOf(s.key), purged.purged)
        assertTrue(purged.states.none { it.key == s.key })
        val kept = rec(scanOf(video("b", "Other.mkv")), listOf(stateOf(s, staleSince = edge + 1)))
        assertTrue(kept.purged.isEmpty())
        assertEquals(1, kept.states.count { it.key == s.key })
    }

    @Test fun expiredStalePurgedEvenOnPartialScan() {
        val s = video("a")
        val r = rec(scanOf(status = ScanStatus.Partial(PartialReason.Timeout)), listOf(stateOf(s, staleSince = NOW - LOCAL_STALE_RETENTION_MS - 1)))
        assertEquals(listOf(s.key), r.purged)
    }

    @Test fun relinkWithUniqueSizeAndName() {
        val old = video("old/Movie.mkv", "Movie.mkv", 5_000)
        val moved = video("new/Movie.mkv", "Movie.mkv", 5_000)
        val r = rec(scanOf(moved), listOf(stateOf(old, positionMs = 42)))
        assertEquals(listOf<LocalAction>(LocalAction.Relink(old.key, moved)), r.actions)
        val s = r.states.single()
        assertEquals(moved.key, s.key)
        assertEquals(42, s.positionMs)
        assertNull(s.staleSince)
        assertEquals("new/Movie.mkv", s.docId)
    }

    @Test fun relinkAlsoFromAlreadyStateUnderPartialScan() {
        val old = video("old/Movie.mkv", "Movie.mkv", 5_000)
        val moved = video("new/Movie.mkv", "Movie.mkv", 5_000)
        val scan = scanOf(moved, status = ScanStatus.Partial(PartialReason.Timeout))
        val fresh = rec(scan, listOf(stateOf(old)))
        assertTrue("non-stale state under Partial is not relinkable", fresh.actions.single() is LocalAction.Adopt)
        val stale = rec(scan, listOf(stateOf(old, staleSince = NOW - 10)))
        assertTrue(stale.actions.single() is LocalAction.Relink)
    }

    @Test fun ambiguousCandidatesNeverRelink() {
        val old = video("old/Movie.mkv", "Movie.mkv", 5_000)
        val c1 = video("n1/Movie.mkv", "Movie.mkv", 5_000)
        val c2 = video("n2/Movie.mkv", "Movie.mkv", 5_000)
        val r = rec(scanOf(c1, c2), listOf(stateOf(old, positionMs = 9)))
        assertTrue(r.actions.none { it is LocalAction.Relink })
        assertTrue(r.actions.contains(LocalAction.MarkStale(old.key)))
        assertEquals(2, r.actions.count { it is LocalAction.Adopt })
        assertEquals(9, r.states.first { it.key == old.key }.positionMs)
    }

    @Test fun twoStatesSameSizeNameNeverRelink() {
        val o1 = video("o1/Movie.mkv", "Movie.mkv", 5_000)
        val o2 = video("o2/Movie.mkv", "Movie.mkv", 5_000)
        val n = video("n/Movie.mkv", "Movie.mkv", 5_000)
        val r = rec(scanOf(n), listOf(stateOf(o1), stateOf(o2)))
        assertTrue(r.actions.none { it is LocalAction.Relink })
        assertEquals(2, r.actions.count { it is LocalAction.MarkStale })
    }

    @Test fun differentSizeOrNameNeverRelinks() {
        val old = video("o/Movie.mkv", "Movie.mkv", 5_000)
        val diffSize = video("n/Movie.mkv", "Movie.mkv", 5_001)
        val diffName = video("n/Other.mkv", "Other.mkv", 5_000)
        val r = rec(scanOf(diffSize, diffName), listOf(stateOf(old)))
        assertTrue(r.actions.none { it is LocalAction.Relink })
    }

    @Test fun relinkCandidateMustPassClassifier() {
        val old = video("o/Movie.mkv", "Movie.mkv", 5_000)
        val recent = video("n/Movie.mkv", "Movie.mkv", 5_000, lastModified = NOW)
        val r = rec(scanOf(recent), listOf(stateOf(old)))
        assertTrue(r.actions.none { it is LocalAction.Relink })
        assertTrue(r.actions.contains(LocalAction.MarkStale(old.key)))
    }

    @Test fun hiddenStatePersistsAndStillListed() {
        val v = video("a")
        val r = rec(scanOf(v), listOf(stateOf(v).copy(hidden = true)))
        assertTrue(r.states.single().hidden)
        assertEquals(listOf(v), r.videos)
        assertTrue(r.actions.isEmpty())
    }

    @Test fun duplicateScanEntriesAreCollapsed() {
        val v = video("a")
        val r = rec(scanOf(v, v))
        assertEquals(1, r.actions.count { it is LocalAction.Adopt })
    }

    @Test fun cancellationHookIsInvokedAndPropagates() {
        var calls = 0
        LocalLibrary.reconcile(scanOf(video("a"), video("b")), none, emptyList(), NOW, GOOD_SAMPLER, checkCancelled = { calls++ })
        assertEquals(2, calls)
        try {
            LocalLibrary.reconcile(scanOf(video("a")), none, emptyList(), NOW, GOOD_SAMPLER, checkCancelled = { throw java.util.concurrent.CancellationException("x") })
            org.junit.Assert.fail()
        } catch (_: java.util.concurrent.CancellationException) {
        }
    }

    @Test fun reconcileIsIdempotent() {
        val v = video("a")
        val first = rec(scanOf(v))
        val second = rec(scanOf(v), first.states)
        assertEquals(first.states, second.states)
        assertTrue(second.actions.isEmpty())
    }

    @Test fun existingStateOrderIsPreserved() {
        val a = video("a"); val b = video("b"); val c = video("c")
        val r = rec(scanOf(c, b, a), listOf(stateOf(a), stateOf(b)))
        assertEquals(listOf(a.key, b.key, c.key), r.states.map { it.key })
    }
}
