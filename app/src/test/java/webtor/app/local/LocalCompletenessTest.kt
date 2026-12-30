package webtor.app.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalCompletenessTest {
    private val none = LocalClaims()
    private fun run(
        v: LocalVideo,
        claims: LocalClaims = none,
        sampler: ByteSampler? = GOOD_SAMPLER,
        confirmed: Boolean = false,
    ) = LocalCompleteness.classify(v, claims, NOW, sampler, confirmed)

    private fun skip(r: Completeness) = (r as Completeness.Skip).reason

    @Test fun cleanOldVideoIsComplete() {
        assertEquals(Completeness.Complete, run(video("a")))
    }

    @Test fun nonVideoIsNotVideo() {
        assertEquals(SkipReason.NotVideo, skip(run(video("a", "notes.txt"))))
        assertEquals(SkipReason.NotVideo, skip(run(video("a", "song.mp3"))))
        assertEquals(SkipReason.NotVideo, skip(run(video("a", "x.part"))))
    }

    @Test fun extensionsAreCaseInsensitive() {
        for (n in listOf("a.MP4", "a.MKV", "a.webm", "a.mov", "a.avi", "a.m4v")) {
            assertEquals(n, Completeness.Complete, run(video("d$n", n)))
        }
    }

    @Test fun partialSuffixesNeverComplete() {
        for (s in listOf(".part", ".crdownload", ".!ut", ".aria2", ".tmp", ".PART")) {
            assertEquals(s, SkipReason.PartialSuffix, skip(run(video("a$s", "Movie.mkv$s"))))
        }
    }

    @Test fun temporaryNames() {
        assertEquals(SkipReason.TemporaryName, skip(run(video("a", ".pending-123-Movie.mkv"))))
        assertEquals(SkipReason.TemporaryName, skip(run(video("b", ".trashed-123-Movie.mkv"))))
        assertEquals(SkipReason.TemporaryName, skip(run(video("c", ".hidden.mp4"))))
    }

    @Test fun emptyFile() {
        assertEquals(SkipReason.EmptyFile, skip(run(video("a", size = 0))))
    }

    @Test fun ageBoundaryIs120Seconds() {
        assertEquals(SkipReason.TooRecent, skip(run(video("a", lastModified = NOW - 119_999))))
        assertEquals(Completeness.Complete, run(video("b", lastModified = NOW - 120_000)))
        assertEquals(SkipReason.TooRecent, skip(run(video("c", lastModified = 0))))
        assertEquals(SkipReason.TooRecent, skip(run(video("d", lastModified = NOW + 5_000))))
    }

    @Test fun claimedByFileGroupOrMediaStore() {
        val v = video("primary:Download/Show-12345678-abc/e1.mkv", ancestorDocIds = listOf("primary:Download/Show-12345678-abc"), ancestorNames = listOf("Show-12345678-abc"))
        assertEquals(SkipReason.Claimed, skip(run(v, LocalClaims(fileDocs = setOf(DocRef(AUTH, v.docId))))))
        assertEquals(SkipReason.Claimed, skip(run(v, LocalClaims(groupDocs = setOf(DocRef(AUTH, "primary:Download/Show-12345678-abc"))))))
        val m = video("video:42", authority = LocalClaims.MEDIA_AUTHORITY)
        assertEquals(SkipReason.Claimed, skip(run(m, LocalClaims(mediaStoreIds = setOf(42L)))))
        assertEquals(Completeness.Complete, run(m, LocalClaims(mediaStoreIds = setOf(43L))))
    }

    @Test fun claimsFromUris() {
        val c = LocalClaims.fromUris(
            listOf("content://$AUTH/tree/primary%3AD/document/primary%3AD%2Fa.mkv", "content://media/external/video/media/9"),
            listOf("content://$AUTH/tree/primary%3AD/document/primary%3AD%2Fg"),
        )
        assertTrue(c.isClaimed(video("primary:D/a.mkv")))
        assertTrue(c.isClaimed(video("primary:D/g/x.mkv", ancestorDocIds = listOf("primary:D/g"))))
        assertTrue(c.isClaimed(video("video:9", authority = LocalClaims.MEDIA_AUTHORITY)))
        assertTrue(!c.isClaimed(video("primary:D/other.mkv")))
    }

    @Test fun ownFolderWithoutEntryNeverAutoAdopts() {
        val v = video("a", ancestorNames = listOf("Great Movie-1a2b3c4d-5e6"))
        assertEquals(SkipReason.OwnFolderUnclaimed, skip(run(v)))
        val nested = video("b", ancestorNames = listOf("Show-1a2b3c4d-5e6f", "Season 1"))
        assertEquals(SkipReason.OwnFolderUnclaimed, skip(run(nested)))
        assertEquals(Completeness.Complete, run(video("c", ancestorNames = listOf("Peliculas", "Vacaciones-2020"))))
    }

    @Test fun samplesAtThirdsAndEnd() {
        val offsets = mutableListOf<Long>()
        val s = ByteSampler { _, o, len -> offsets += o; ByteArray(len) { 1 } }
        run(video("a", size = 1_000_000), sampler = s)
        assertEquals(listOf(330_000L, 660_000L, 1_000_000L - 4096), offsets)
    }

    @Test fun tinyFileSamplesClampToSize() {
        val lens = mutableListOf<Int>()
        val s = ByteSampler { _, _, len -> lens += len; ByteArray(len) { 1 } }
        assertEquals(Completeness.Complete, run(video("a", size = 100), sampler = s))
        assertTrue(lens.all { it in 1..100 })
    }

    @Test fun anyAllZeroSampleSkips() {
        for (zeroAt in 0..2) {
            var n = 0
            val s = ByteSampler { _, _, len -> val i = n++; ByteArray(len) { if (i == zeroAt) 0 else 5 } }
            assertEquals("sample $zeroAt", SkipReason.SamplesZero, skip(run(video("z$zeroAt"), sampler = s)))
        }
    }

    @Test fun oneNonZeroByteIsEnough() {
        val s = ByteSampler { _, _, len -> ByteArray(len).also { it[len - 1] = 1 } }
        assertEquals(Completeness.Complete, run(video("a"), sampler = s))
    }

    @Test fun unreadableOrMissingSamplerIsNotConfirmed() {
        assertEquals(SkipReason.SampleUnreadable, skip(run(video("a"), sampler = ByteSampler { _, _, _ -> null })))
        assertEquals(SkipReason.SampleUnreadable, skip(run(video("a"), sampler = ByteSampler { _, _, _ -> ByteArray(0) })))
        assertEquals(SkipReason.SampleUnreadable, skip(run(video("a"), sampler = null)))
    }

    @Test fun confirmLiftsSoftChecksOnly() {
        val soft = video("a", lastModified = NOW, ancestorNames = listOf("T-1a2b3c4d-5e6"))
        assertEquals(Completeness.Complete, run(soft, sampler = null, confirmed = true))
        assertEquals(SkipReason.PartialSuffix, skip(run(video("b", "x.mkv.part"), confirmed = true)))
        assertEquals(SkipReason.TemporaryName, skip(run(video("c", ".pending-1-x.mkv"), confirmed = true)))
        assertEquals(SkipReason.EmptyFile, skip(run(video("d", size = 0), confirmed = true)))
        assertEquals(SkipReason.NotVideo, skip(run(video("e", "a.txt"), confirmed = true)))
        assertEquals(SkipReason.Claimed, skip(run(video("f"), LocalClaims(fileDocs = setOf(DocRef(AUTH, "f"))), confirmed = true)))
    }

    @Test fun userVisibleFlags() {
        assertTrue(SkipReason.SamplesZero.userVisible && SkipReason.TooRecent.userVisible && SkipReason.OwnFolderUnclaimed.userVisible)
        assertTrue(!SkipReason.NotVideo.userVisible && !SkipReason.Claimed.userVisible && !SkipReason.EmptyFile.userVisible)
    }
}
