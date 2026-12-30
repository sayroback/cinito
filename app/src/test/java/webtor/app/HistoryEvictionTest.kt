package webtor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryEvictionTest {
    private fun hexKey(index: Int, length: Int = 40): String {
        val suffix = index.toString(16)
        return suffix.padStart(length, '0')
    }

    private fun entry(
        key: String = hexKey(1),
        lastPlayedAt: Long? = 1_000L,
        directPlay: Boolean = true,
        engineId: String? = null,
        isDeleting: Boolean = false,
        lifecycleState: EntryLifecycleState = EntryLifecycleState.STOPPED,
        addedAt: Long = 100L,
    ) = DownloadEntry(
        key = key,
        title = "Title $key",
        source = "magnet:?xt=urn:btih:$key",
        metadata = "metadata",
        engineId = engineId,
        destination = "Downloads",
        files = listOf(SavedFile(0, "video.mkv", "video.mkv", 1_000L)),
        selected = setOf(0),
        addedAt = addedAt,
        isDeleting = isDeleting,
        lifecycleState = lifecycleState,
        directPlay = directPlay,
        lastPlayedAt = lastPlayedAt,
    )

    @Test
    fun returnsEmptyWhenAtOrBelowCap() {
        val entries = (1..3).map { i -> entry(key = hexKey(i), lastPlayedAt = i * 1_000L) }
        assertTrue(historyEvictionKeys(entries, emptySet(), emptySet(), maxHistoryEntries = 3).isEmpty())
        assertTrue(historyEvictionKeys(entries, emptySet(), emptySet(), maxHistoryEntries = 5).isEmpty())
    }

    @Test
    fun defaultCapIs100() {
        val entries = (1..101).map { i -> entry(key = hexKey(i), lastPlayedAt = i * 1_000L) }
        val evicted = historyEvictionKeys(entries, emptySet(), emptySet())
        assertEquals(setOf(hexKey(1)), evicted)
    }

    @Test
    fun unqualifiedEntriesDoNotCountTowardCapAndAreNotEvicted() {
        val qualified = (1..2).map { i -> entry(key = hexKey(i), lastPlayedAt = i * 1_000L) }
        val unqualified = (3..5).map { i -> entry(key = hexKey(i), lastPlayedAt = null) }
        val evicted = historyEvictionKeys(qualified + unqualified, emptySet(), emptySet(), maxHistoryEntries = 2)
        assertTrue(evicted.isEmpty())
    }

    @Test
    fun evictsOldestByLastPlayedAtRegardlessOfInputOrder() {
        val entries = listOf(
            entry(key = hexKey(1), lastPlayedAt = 5_000L),
            entry(key = hexKey(2), lastPlayedAt = 1_000L),
            entry(key = hexKey(3), lastPlayedAt = 4_000L),
            entry(key = hexKey(4), lastPlayedAt = 2_000L),
            entry(key = hexKey(5), lastPlayedAt = 3_000L),
        )
        val evicted = historyEvictionKeys(entries, emptySet(), emptySet(), maxHistoryEntries = 3)
        assertEquals(setOf(hexKey(2), hexKey(4)), evicted)
    }

    @Test
    fun excludesNonDirectPlayEntries() {
        val entries = listOf(
            entry(key = hexKey(1), lastPlayedAt = 1_000L, directPlay = false),
            entry(key = hexKey(2), lastPlayedAt = 2_000L, directPlay = true),
            entry(key = hexKey(3), lastPlayedAt = 3_000L, directPlay = true),
        )
        val evicted = historyEvictionKeys(entries, emptySet(), emptySet(), maxHistoryEntries = 2)
        assertEquals(setOf(hexKey(2)), evicted)
    }

    @Test
    fun excludesEntriesWithActiveEngineId() {
        val entries = listOf(
            entry(key = hexKey(1), lastPlayedAt = 1_000L, engineId = "eng-1"),
            entry(key = hexKey(2), lastPlayedAt = 2_000L, engineId = null),
            entry(key = hexKey(3), lastPlayedAt = 3_000L, engineId = null),
        )
        val evicted = historyEvictionKeys(entries, emptySet(), emptySet(), maxHistoryEntries = 2)
        assertEquals(setOf(hexKey(2)), evicted)
    }

    @Test
    fun excludesControlsBusyEntries() {
        val entries = listOf(
            entry(key = hexKey(1), lastPlayedAt = 1_000L, lifecycleState = EntryLifecycleState.PREPARING),
            entry(key = hexKey(2), lastPlayedAt = 2_000L, lifecycleState = EntryLifecycleState.PAUSING),
            entry(key = hexKey(3), lastPlayedAt = 3_000L, lifecycleState = EntryLifecycleState.STOPPING),
            entry(key = hexKey(4), lastPlayedAt = 4_000L, lifecycleState = EntryLifecycleState.STOPPED),
            entry(key = hexKey(5), lastPlayedAt = 5_000L, lifecycleState = EntryLifecycleState.STOPPED),
        )
        val evicted = historyEvictionKeys(entries, emptySet(), emptySet(), maxHistoryEntries = 4)
        assertEquals(setOf(hexKey(4)), evicted)
    }

    @Test
    fun excludesDeletingEntries() {
        val entries = listOf(
            entry(key = hexKey(1), lastPlayedAt = 1_000L, isDeleting = true),
            entry(key = hexKey(2), lastPlayedAt = 2_000L, isDeleting = false),
            entry(key = hexKey(3), lastPlayedAt = 3_000L, isDeleting = false),
        )
        val evicted = historyEvictionKeys(entries, emptySet(), emptySet(), maxHistoryEntries = 2)
        assertEquals(setOf(hexKey(2)), evicted)
    }

    @Test
    fun excludesLeasedAndCastProtectedKeys() {
        val entries = listOf(
            entry(key = hexKey(1), lastPlayedAt = 1_000L),
            entry(key = hexKey(2), lastPlayedAt = 2_000L),
            entry(key = hexKey(3), lastPlayedAt = 3_000L),
            entry(key = hexKey(4), lastPlayedAt = 4_000L),
        )
        val evicted = historyEvictionKeys(
            entries = entries,
            leasedKeys = setOf(hexKey(1)),
            castProtectedKeys = setOf(hexKey(2)),
            maxHistoryEntries = 3,
        )
        assertEquals(setOf(hexKey(3)), evicted)
    }

    @Test
    fun neverEvictsNonHexKeysAndAcceptsValid40To64HexKeys() {
        val upper40 = "ABCDEF0123456789ABCDEF0123456789ABCDEF01"
        val hex64 = "a".repeat(64)
        val entries = listOf(
            entry(key = "fallback-engine-id", lastPlayedAt = 1_000L),
            entry(key = "a".repeat(39), lastPlayedAt = 2_000L),
            entry(key = "a".repeat(65), lastPlayedAt = 3_000L),
            entry(key = "g".repeat(40), lastPlayedAt = 4_000L),
            entry(key = upper40, lastPlayedAt = 5_000L),
            entry(key = hex64, lastPlayedAt = 6_000L),
            entry(key = hexKey(7), lastPlayedAt = 7_000L),
        )
        // 7 qualified entries, cap 5 -> excess 2 -> skips 4 non-hex keys, evicts upper40 and hex64.
        val evicted = historyEvictionKeys(entries, emptySet(), emptySet(), maxHistoryEntries = 5)
        assertEquals(setOf(upper40, hex64), evicted)
    }

    @Test
    fun evictsOnlyAvailableEligibleEntriesWhenFewerThanExcess() {
        val entries = listOf(
            entry(key = hexKey(1), lastPlayedAt = 1_000L, directPlay = false),
            entry(key = hexKey(2), lastPlayedAt = 2_000L, engineId = "eng-2"),
            entry(key = hexKey(3), lastPlayedAt = 3_000L, directPlay = true),
        )
        val evicted = historyEvictionKeys(entries, emptySet(), emptySet(), maxHistoryEntries = 1)
        assertEquals(setOf(hexKey(3)), evicted)
    }

    @Test
    fun protectedTorrentHashesAreNeverEvictedAndDoNotCountAgainstCap() {
        val saved1 = hexKey(1)
        val saved2 = hexKey(2)
        val entries = listOf(
            entry(key = saved1, lastPlayedAt = 1_000L),
            entry(key = saved2.uppercase(), lastPlayedAt = 2_000L),
            entry(key = hexKey(3), lastPlayedAt = 3_000L),
            entry(key = hexKey(4), lastPlayedAt = 4_000L),
        )
        // 4 qualified entries total, but 2 are protected saved torrents -> only 2 count toward cap=2 -> no eviction.
        val atCap = historyEvictionKeys(
            entries = entries,
            leasedKeys = emptySet(),
            castProtectedKeys = emptySet(),
            maxHistoryEntries = 2,
            protectedTorrentHashes = setOf(saved1.uppercase(), saved2),
        )
        assertTrue(atCap.isEmpty())

        // With cap=1, only unprotected oldest (hexKey(3)) is evicted; saved torrents remain untouched.
        val overCap = historyEvictionKeys(
            entries = entries,
            leasedKeys = emptySet(),
            castProtectedKeys = emptySet(),
            maxHistoryEntries = 1,
            protectedTorrentHashes = setOf(saved1.uppercase(), saved2),
        )
        assertEquals(setOf(hexKey(3)), overCap)
    }
}
