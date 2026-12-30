package webtor.app.local

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalPhase2Test {

    private val auth = "com.android.externalstorage.documents"
    private val mainTreeUri = "content://$auth/tree/primary%3AMovies"
    private val root = localRootFromTreeUri(mainTreeUri, volumeRootAcknowledged = true)!!

    private fun stateFor(
        docId: String = "primary:Movies/Matrix.1999.mkv",
        size: Long = 1_500_000_000L,
        name: String = "Matrix.1999.mkv",
        hidden: Boolean = false,
        staleSince: Long? = null,
        overrideKey: String? = null,
        fileUri: String? = null,
    ): LocalVideoState {
        val k = overrideKey ?: localKey(auth, docId, size)
        return LocalVideoState(
            key = k,
            rootId = if (fileUri != null) "" else root.id,
            authority = auth,
            docId = docId,
            size = size,
            name = name,
            hidden = hidden,
            staleSince = staleSince,
            fileUri = fileUri,
        )
    }

    @Test
    fun planLocalDeleteEnforcesAllSafetyAndInUseGuards() {
        val valid = stateFor()
        val visible = setOf(valid.key)

        val emptyClaims = LocalClaims()
        // Allowed when visible, valid, unclaimed and idle.
        val ok = planLocalDelete(
            key = valid.key,
            states = listOf(valid),
            roots = listOf(root),
            claims = emptyClaims,
            visibleKeys = visible,
            unreachableRoots = emptySet(),
            folderName = "Movies",
            use = LocalUse.None,
        )
        assertTrue(ok is LocalDeletePlan.Allowed)
        val dialog = LocalDeleteCopy.dialog((ok as LocalDeletePlan.Allowed).target)
        assertTrue(dialog.body.contains("Matrix.1999.mkv"))
        assertTrue(dialog.body.contains("Movies"))
        assertTrue(dialog.body.contains(LocalDeleteCopy.NOT_DOWNLOADED))
        assertTrue(dialog.body.contains(LocalDeleteCopy.IRREVERSIBLE))

        // Blocked while playing or casting.
        assertEquals(
            LocalDeletePlan.Blocked(LocalDeleteBlock.InUsePlayer),
            planLocalDelete(valid.key, listOf(valid), listOf(root), emptyClaims, visible, emptySet(), "Movies", LocalUse.Player),
        )
        assertEquals(
            LocalDeletePlan.Blocked(LocalDeleteBlock.InUseCast),
            planLocalDelete(valid.key, listOf(valid), listOf(root), emptyClaims, visible, emptySet(), "Movies", LocalUse.Cast),
        )

        // Blocked on non-local key, forged key, hidden, stale, unreachable root.
        assertEquals(
            LocalDeletePlan.Blocked(LocalDeleteBlock.NotFound),
            planLocalDelete("abcdef1234567890", listOf(valid), listOf(root), emptyClaims, visible, emptySet(), "Movies", LocalUse.None),
        )
        val forged = stateFor(overrideKey = "lf:0000000000000000")
        assertEquals(
            LocalDeletePlan.Blocked(LocalDeleteBlock.NotAllowed),
            planLocalDelete(forged.key, listOf(forged), listOf(root), emptyClaims, setOf(forged.key), emptySet(), "Movies", LocalUse.None),
        )
        val hidden = stateFor(hidden = true)
        assertEquals(
            LocalDeletePlan.Blocked(LocalDeleteBlock.NotVisible),
            planLocalDelete(hidden.key, listOf(hidden), listOf(root), emptyClaims, emptySet(), emptySet(), "Movies", LocalUse.None),
        )
        val stale = stateFor(staleSince = 1_000L)
        assertEquals(
            LocalDeletePlan.Blocked(LocalDeleteBlock.Stale),
            planLocalDelete(stale.key, listOf(stale), listOf(root), emptyClaims, setOf(stale.key), emptySet(), "Movies", LocalUse.None),
        )
        assertEquals(
            LocalDeletePlan.Blocked(LocalDeleteBlock.Unreachable),
            planLocalDelete(valid.key, listOf(valid), listOf(root), emptyClaims, visible, setOf(root.id), "Movies", LocalUse.None),
        )

        assertTrue(withoutDeleted(listOf(valid), valid.key).isEmpty())
    }

    @Test
    fun extraRootsRejectDuplicatesCloudProvidersAndCapAtMax() {
        val extra1 = "content://$auth/tree/primary%3AVideos"
        val r1 = addExtraRoot(mainTreeUri, emptyList(), extra1)
        assertTrue(r1 is AddRootResult.Added)
        val list1 = (r1 as AddRootResult.Added).uris

        assertEquals(AddRootResult.Duplicate, addExtraRoot(mainTreeUri, list1, mainTreeUri))
        assertEquals(AddRootResult.Duplicate, addExtraRoot(mainTreeUri, list1, extra1))
        assertEquals(
            AddRootResult.UnsupportedProvider,
            addExtraRoot(mainTreeUri, list1, "content://com.google.android.apps.docs.storage/tree/root"),
        )

        val full = (1..MAX_EXTRA_ROOTS).map { "content://$auth/tree/primary%3AF$it" }
        assertEquals(AddRootResult.TooMany, addExtraRoot(mainTreeUri, full, "content://$auth/tree/primary%3AExtra"))

        val removed = removeExtraRoot(list1, r1.root.id)
        assertTrue(removed.isEmpty())
    }

    @Test
    fun localLookupPlannerRespectsOptInAndRunnerDeduplicatesAndRethrowsCancellation() = runBlocking {
        val req1 = LocalLookupRequest(key = "lf:1111111111111111", title = "The Matrix", year = 1999, series = false)
        val req2 = LocalLookupRequest(key = "lf:2222222222222222", title = "The Matrix", year = 1999, series = false)
        assertEquals(req1.cacheKey, req2.cacheKey)
        assertTrue(LocalLookupPlanner.candidates(emptyList(), enabled = false, now = 1_000L).isEmpty())

        var calls = 0
        val applied = mutableListOf<String>()
        val runner = LocalLookupRunner(
            resolve = {
                calls++
                LocalLookupAnswer("The Matrix", 1999)
            },
            record = { key, _, _ -> applied += key },
        )
        val count = runner.run(listOf(req1, req2))
        assertEquals(1, calls)
        assertEquals(2, count)
        assertEquals(setOf(req1.key, req2.key), applied.toSet())

        val cancelling = LocalLookupRunner(
            resolve = { throw CancellationException("cancelled") },
            record = { _, _, _ -> },
        )
        var caughtCancel = false
        try {
            cancelling.run(listOf(req1))
        } catch (_: CancellationException) {
            caughtCancel = true
        }
        assertTrue(caughtCancel)
        assertFalse(LocalPickCopy.summary(emptyList()).isBlank())

        // Regression: Android ICU regex safe brackets + trailing '(' stripped in MediaTitleParser.
        val localParsed = LocalFilenameParser.parse("Prueba.Local.{2020}.[1080p].mp4")
        assertEquals("Prueba Local", localParsed.title)
        val castParsed = org.cinito.online.metadata.MediaTitleParser.parse(
            "Mr. Robot (2015) - S03E02 - eps3.1_undo.gz (1080p BluRay x265 RCVR).mkv",
        )
        assertEquals("Mr Robot", castParsed.cleanTitle)
        assertEquals(2015, castParsed.year)
        assertEquals(3, castParsed.season)
        assertEquals(2, castParsed.episode)
    }
}
