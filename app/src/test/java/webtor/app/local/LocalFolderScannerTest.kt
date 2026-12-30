package webtor.app.local

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CancellationException

class LocalFolderScannerTest {
    private fun dir(id: String, name: String = id) = TreeNode(id, name, TreeNode.DIR_MIME, 0, 0, 0)
    private fun file(id: String, name: String = "$id.mkv", size: Long = 100) = TreeNode(id, name, "video/x-matroska", size, 5, 0)

    private class FakeTree(val children: Map<String, ListOutcome>) : TreeLister {
        val calls = mutableListOf<String>()
        override fun list(root: LocalRoot, parentDocId: String): ListOutcome {
            calls += parentDocId
            return children[parentDocId] ?: ListOutcome.Ok(emptyList())
        }
    }

    private fun ok(vararg n: TreeNode) = ListOutcome.Ok(n.toList())
    private fun scan(
        lister: TreeLister, roots: List<LocalRoot> = listOf(ROOT), clock: () -> Long = { 0L },
    ) = runBlocking { LocalFolderScanner(lister, Dispatchers.Unconfined, clock).scan(roots) }

    @Test fun walksTreeWithOneQueryPerFolderAndTracksAncestors() {
        val t = FakeTree(mapOf(
            "primary:Download" to ok(file("f1"), dir("d1", "Show-1a2b3c4d-5e6")),
            "d1" to ok(file("f2"), dir("d2", "S1")),
            "d2" to ok(file("f3")),
        ))
        val r = scan(t)
        assertEquals(ScanStatus.Complete, r.rootStatus["r1"])
        assertEquals(3, r.files.size)
        assertEquals(3, t.calls.size)
        val f3 = r.files.first { it.docId == "f3" }
        assertEquals(listOf("d1", "d2"), f3.ancestorDocIds)
        assertEquals(listOf("Show-1a2b3c4d-5e6", "S1"), f3.ancestorNames)
        assertTrue(r.files.first { it.docId == "f1" }.ancestorDocIds.isEmpty())
        assertEquals(localKey(AUTH, "f1", 100), r.files.first { it.docId == "f1" }.key)
    }

    @Test fun namesAreSanitized() {
        val t = FakeTree(mapOf("primary:Download" to ok(file("f", "a\u202Eb/../c.mkv"))))
        assertEquals("ab_.._c.mkv", scan(t).files.single().name)
    }

    @Test fun depthLimitIsPartial() {
        val m = HashMap<String, ListOutcome>()
        m["primary:Download"] = ok(dir("l1"))
        for (i in 1..8) m["l$i"] = ok(dir("l${i + 1}"), file("f$i"))
        val t = FakeTree(m)
        val r = scan(t)
        assertEquals(ScanStatus.Partial(PartialReason.DepthLimit), r.rootStatus["r1"])
        assertEquals(LocalFolderScanner.MAX_DEPTH, t.calls.size) // root + l1..l5
        assertTrue(r.files.none { it.docId == "f6" })
    }

    @Test fun nodeLimitIsPartialAndStopsListing() {
        val many = (1..LocalFolderScanner.MAX_NODES + 50).map { file("f$it") }
        val t = FakeTree(mapOf("primary:Download" to ListOutcome.Ok(many + dir("d")), "d" to ok(file("x"))))
        val r = scan(t)
        assertEquals(ScanStatus.Partial(PartialReason.NodeLimit), r.rootStatus["r1"])
        assertEquals(LocalFolderScanner.MAX_NODES, r.files.size)
        assertEquals(1, t.calls.size)
    }

    @Test fun timeoutIsPartial() {
        var now = 0L
        val t = FakeTree(mapOf("primary:Download" to ok(dir("a"), dir("b"))))
        val lister = TreeLister { root, id -> now += 40_000; t.list(root, id) }
        val r = scan(lister, clock = { now })
        assertEquals(ScanStatus.Partial(PartialReason.Timeout), r.rootStatus["r1"])
    }

    @Test fun cyclesAreBrokenByVisitedSet() {
        val t = FakeTree(mapOf(
            "primary:Download" to ok(dir("a")),
            "a" to ok(dir("a"), dir("primary:Download"), file("f")),
        ))
        val r = scan(t)
        assertEquals(ScanStatus.Complete, r.rootStatus["r1"])
        assertEquals(2, t.calls.size)
    }

    @Test fun virtualDocumentsAreSkipped() {
        val virt = TreeNode("v", "doc.mkv", "application/vnd.google-apps.document", 10, 0, TreeNode.FLAG_VIRTUAL_DOCUMENT)
        val r = scan(FakeTree(mapOf("primary:Download" to ok(virt, file("f")))))
        assertEquals(listOf("f"), r.files.map { it.docId })
        assertEquals(ScanStatus.Complete, r.rootStatus["r1"])
    }

    @Test fun rootFailuresMapToStatus() {
        assertEquals(ScanStatus.PermissionLost, scan(FakeTree(mapOf("primary:Download" to ListOutcome.PermissionLost))).rootStatus["r1"])
        assertEquals(ScanStatus.Unavailable, scan(FakeTree(mapOf("primary:Download" to ListOutcome.Unavailable))).rootStatus["r1"])
    }

    @Test fun unreadableSubfolderIsPartialNotFailure() {
        val t = FakeTree(mapOf("primary:Download" to ok(dir("d"), file("f")), "d" to ListOutcome.PermissionLost))
        val r = scan(t)
        assertEquals(ScanStatus.Partial(PartialReason.FolderUnreadable), r.rootStatus["r1"])
        assertEquals(1, r.files.size)
    }

    @Test fun unsupportedAuthorityAndUnacknowledgedVolumeRootAreNotListed() {
        val t = FakeTree(emptyMap())
        val cloud = LocalRoot("c", "com.google.android.apps.docs.storage", "x")
        val vol = LocalRoot("v", AUTH, "primary:")
        val ack = LocalRoot("w", AUTH, "primary:", volumeRootAcknowledged = true)
        val r = scan(t, listOf(cloud, vol, ack))
        assertEquals(ScanStatus.Unavailable, r.rootStatus["c"])
        assertEquals(ScanStatus.Unavailable, r.rootStatus["v"])
        assertEquals(ScanStatus.Complete, r.rootStatus["w"])
        assertEquals(listOf("primary:"), t.calls)
    }

    @Test fun multipleRootsKeepSeparateStatuses() {
        val r2 = LocalRoot("r2", AUTH, "primary:Movies")
        val t = FakeTree(mapOf("primary:Download" to ok(file("a")), "primary:Movies" to ListOutcome.Unavailable))
        val r = scan(t, listOf(ROOT, r2))
        assertEquals(ScanStatus.Complete, r.rootStatus["r1"])
        assertEquals(ScanStatus.Unavailable, r.rootStatus["r2"])
        assertEquals(1, r.files.size)
    }

    @Test fun cancellationIsNotSwallowed() {
        var calls = 0
        runBlocking {
            var job: Deferred<*>? = null
            val lister = TreeLister { _, _ ->
                calls++
                job?.cancel()
                ok(dir("a"), dir("b"))
            }
            job = async(Dispatchers.Unconfined, start = CoroutineStart.LAZY) {
                LocalFolderScanner(lister, Dispatchers.Unconfined).scan(listOf(ROOT))
            }
            job.start()
            try {
                job.await()
                fail("expected cancellation")
            } catch (_: CancellationException) {
            }
        }
        assertEquals(1, calls)
    }

    @Test fun listerCancellationExceptionPropagates() {
        val lister = TreeLister { _, _ -> throw CancellationException("stop") }
        runBlocking {
            try {
                LocalFolderScanner(lister, Dispatchers.Unconfined).scan(listOf(ROOT))
                fail("expected cancellation")
            } catch (_: CancellationException) {
            }
        }
    }
}
