package org.cinito.online.ui.explore

import org.cinito.online.metadata.AudioLanguageTag
import org.cinito.online.metadata.MediaTitleParser
import org.cinito.online.search.PlayabilityAssessment
import org.cinito.online.search.PlayabilityVerdict
import org.cinito.online.search.TorrentSearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseIntentTest {
    private val hash = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2"

    private fun result(h: String = hash, id: String = "r1") = TorrentSearchResult(
        id = id,
        title = "Movie 2024 1080p WEB-DL Latino",
        parsed = MediaTitleParser.parse("Movie 2024 1080p WEB-DL Latino"),
        sizeText = "1.5 GB",
        sizeBytes = 1_500_000_000L,
        seeders = 20,
        peers = 30,
        providerId = "torrentio",
        providerName = "Torrentio",
        magnetUri = "magnet:?xt=urn:btih:$h&dn=Movie",
        infoHash = h,
        languageTag = AudioLanguageTag.Latino,
    )

    private fun assessment(verdict: PlayabilityVerdict) = PlayabilityAssessment(
        score = 10,
        verdict = verdict,
        estimatedBitrateMbps = null,
        effectiveSeeders = 0,
        effectivePeers = 0,
    )

    @Test fun pinKeepsExactReleaseAndScope() {
        val pin = pinFromResult(result(), "tt1", season = 1, episode = 2, now = 5L)!!
        assertEquals(hash, pin.infohash)
        assertEquals("tt1", pin.titleKey)
        assertEquals(1, pin.season)
        assertEquals(2, pin.episode)
        assertEquals("1080p", pin.quality)
        assertEquals(listOf("Latino"), pin.languages)
        assertEquals("torrentio", pin.providerId)
    }

    @Test fun resultWithoutValidHashHasNoPin() {
        val bad = result().copy(infoHash = null, magnetUri = "magnet:?dn=x")
        assertNull(pinFromResult(bad, "tt1", null, null, 0L))
        assertNull(releaseTitleKey(null, bad))
    }

    @Test fun titleKeyPrefersCatalogIdThenBtHash() {
        assertEquals("tt9", releaseTitleKey("tt9", result()))
        assertEquals("bt:$hash", releaseTitleKey(" ", result()))
    }

    @Test fun pinStateIsPerExactRelease() {
        val pin = pinFromResult(result(), "tt1", null, null, 0L)
        assertEquals(ReleasePinState.Pinned, releasePinState(result(), pin, null))
        val other = result("b".repeat(40), id = "r2")
        assertEquals(ReleasePinState.None, releasePinState(other, pin, null))
        assertEquals(ReleasePinState.None, releasePinState(result(), null, null))
    }

    @Test fun deadPinNeedsADeadVerdictAndNoMeasuredFlow() {
        val pin = pinFromResult(result(), "tt1", null, null, 0L)
        val dead = assessment(PlayabilityVerdict.Dead)
        assertEquals(ReleasePinState.Dead, releasePinState(result(), pin, dead))
        assertEquals(ReleasePinState.Pinned, releasePinState(result(), pin, dead, isVerifiedWorking = true))
        assertTrue(isPinDead(pin, listOf(result()), mapOf("r1" to dead)))
        assertFalse(isPinDead(pin, listOf(result()), emptyMap()))
        assertFalse(isPinDead(pin, emptyList(), mapOf("r1" to dead)))
    }
}
