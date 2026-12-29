package webtor.app

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PinnedSourceStoreTest {
    private fun h(n: Int) = n.toString(16).padStart(40, '0')

    private fun pin(
        key: String = "tt1",
        season: Int? = null,
        episode: Int? = null,
        hash: String = h(1),
        quality: String? = "1080p",
        languages: List<String> = listOf("es-419"),
        size: Long? = 1_000L,
        at: Long = 10L,
    ) = PinnedSource(key, season, episode, hash, "magnet:?xt=urn:btih:$hash", "Rel.$hash", size, quality, languages, null, "yts", at)

    private fun cand(
        hash: String,
        quality: String? = "1080p",
        languages: List<String> = listOf("es-419"),
        seeders: Int? = 5,
        size: Long? = 1_000L,
    ) = PinCandidate(hash, "magnet:?xt=urn:btih:$hash", "c$hash", size, quality, languages, seeders, "yts")

    @Test fun roundtripKeepsFields() {
        val list = listOf(
            pin().copy(fileIndices = listOf(0, 2)),
            pin(key = "bt:x", season = 1, episode = 3, quality = null, languages = emptyList(), size = null),
        )
        assertEquals(list, parsePinnedSources(encodePinnedSources(list)))
    }

    @Test fun parseSkipsInvalidAndDuplicateScopes() {
        val raw = """{"v":1,"pins":[
            {"titleKey":"a","infohash":"zz"},
            {"titleKey":"","infohash":"${h(1)}"},
            {"titleKey":"a","infohash":"${h(1).uppercase()}","pinnedAt":1},
            {"titleKey":"a","infohash":"${h(2)}","pinnedAt":2}]}"""
        val out = parsePinnedSources(raw)
        assertEquals(1, out.size)
        assertEquals(h(1), out[0].infohash)
        assertEquals("magnet:?xt=urn:btih:${h(1)}", out[0].magnet)
    }

    @Test fun parseRejectsNewerSchemaAndGarbage() {
        try { parsePinnedSources("""{"v":2,"pins":[]}"""); fail() } catch (_: JSONException) {}
        try { parsePinnedSources("nope"); fail() } catch (_: JSONException) {}
        assertTrue(parsePinnedSources("").isEmpty())
    }

    @Test fun nameStripsControlAndBidi() {
        val p = normalizePin(pin().copy(name = "a\u202Eb\nc"))!!
        assertEquals("abc", p.name)
    }

    @Test fun pinReplacesSameScopeAndReturnsPrevious() {
        val first = pin(hash = h(1))
        val second = pin(hash = h(2), at = 20L)
        val a = pinSource(emptyList(), first)
        assertNull(a.previous)
        val b = pinSource(a.pins, second)
        assertEquals(first, b.previous)
        assertEquals(listOf(second), b.pins)
        assertEquals(listOf(first), undoPinChange(b.pins, second.scope, b.previous))
    }

    @Test fun pinsOfDifferentScopesCoexistAndUndoOfFirstPinClears() {
        val ep = pin(season = 1, episode = 1)
        val ep2 = pin(season = 1, episode = 2, hash = h(2))
        val l = pinSource(pinSource(emptyList(), ep).pins, ep2)
        assertEquals(2, l.pins.size)
        assertEquals(listOf(ep), undoPinChange(l.pins, ep2.scope, null))
    }

    @Test fun invalidPinLeavesListUntouched() {
        val base = listOf(pin())
        assertEquals(base, pinSource(base, pin(hash = "bad")).pins)
    }

    @Test fun unpinReturnsRemoved() {
        val p = pin()
        val r = unpinSource(listOf(p), p.scope)
        assertTrue(r.pins.isEmpty()); assertEquals(p, r.previous)
        assertNull(unpinSource(r.pins, p.scope).previous)
    }

    @Test fun effectivePinsIntersectSavedTitles() {
        val l = listOf(pin(key = "a"), pin(key = "b", hash = h(2)))
        assertEquals(listOf("a"), effectivePins(l, setOf("a", "zzz")).map { it.titleKey })
        assertTrue(effectivePins(l, emptySet()).isEmpty())
    }

    @Test fun removeTitleAndRestoreRoundtrip() {
        val l = listOf(pin(key = "a"), pin(key = "a", season = 1, hash = h(2)), pin(key = "b", hash = h(3)))
        val (kept, removed) = removePinsForTitle(l, "a")
        assertEquals(listOf("b"), kept.map { it.titleKey })
        assertEquals(2, removed.size)
        assertEquals(l.toSet(), restorePins(kept, removed).toSet())
    }

    @Test fun pinForPrefersMostSpecificScope() {
        val whole = pin(hash = h(1)); val season = pin(season = 2, hash = h(2)); val ep = pin(season = 2, episode = 5, hash = h(3))
        val l = listOf(whole, season, ep)
        assertEquals(ep, pinFor(l, "tt1", 2, 5))
        assertEquals(season, pinFor(l, "tt1", 2, 6))
        assertEquals(whole, pinFor(l, "tt1", 3, 1))
        assertEquals(whole, pinFor(l, "tt1", null, null))
        assertNull(pinFor(l, "other", null, null))
    }

    @Test fun rekeyMovesAndDeletesOld() {
        val l = listOf(pin(key = "bt:x"), pin(key = "z", hash = h(9)))
        val r = rekeyPins(l, "bt:x", "tt9")
        assertEquals(setOf("tt9", "z"), r.map { it.titleKey }.toSet())
        assertTrue(r.none { it.titleKey == "bt:x" })
        assertEquals(l, rekeyPins(l, "missing", "tt9"))
        assertEquals(l, rekeyPins(l, "z", "z"))
    }

    @Test fun rekeyCollisionKeepsNewerPinOfSameScope() {
        val old = pin(key = "bt:x", hash = h(1), at = 50L)
        val existing = pin(key = "tt9", hash = h(2), at = 10L)
        assertEquals(listOf(old.copy(titleKey = "tt9")), rekeyPins(listOf(old, existing), "bt:x", "tt9"))
        val older = old.copy(pinnedAt = 5L)
        assertEquals(listOf(existing), rekeyPins(listOf(older, existing), "bt:x", "tt9"))
    }

    @Test fun resolveExactWins() {
        val p = pin()
        val r = resolvePinned(p, listOf(cand(h(2), seeders = 99), cand(h(1).uppercase(), seeders = 1)))
        assertTrue(r is PinResolution.Exact)
    }

    @Test fun resolveSimilarSameQualityAndLanguageBestSeeders() {
        val p = pin()
        val r = resolvePinned(
            p,
            listOf(
                cand(h(2), quality = "720p", seeders = 500),
                cand(h(3), languages = listOf("en"), seeders = 400),
                cand(h(4), seeders = 3),
                cand(h(5), seeders = 30),
            ),
        )
        assertEquals(h(5), (r as PinResolution.Similar).candidate.infohash)
    }

    @Test fun resolveSimilarTieBreaksBySizeAndNoneWhenNoMatch() {
        val p = pin(size = 1_000L)
        val r = resolvePinned(p, listOf(cand(h(2), size = 5_000L), cand(h(3), size = 1_100L)))
        assertEquals(h(3), (r as PinResolution.Similar).candidate.infohash)
        assertEquals(PinResolution.None, resolvePinned(p, listOf(cand(h(2), quality = "4k"))))
        assertEquals(PinResolution.None, resolvePinned(pin(quality = null), listOf(cand(h(2)))))
        assertEquals(PinResolution.None, resolvePinned(p, emptyList()))
    }
}
