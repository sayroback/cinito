package org.cinito.online.search

import org.cinito.online.search.core.ReleaseFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayabilityVerdictRulesTest {

    private val hash = "7777777777777777777777777777777777777777"

    private fun result(
        title: String = "Movie.2025.1080p.WEB-DL",
        seeders: Int = 0,
        peers: Int = 0,
    ) = SearchUtils.makeResult(
        providerId = "knaben",
        providerName = "Knaben",
        title = title,
        magnetUri = "magnet:?xt=urn:btih:$hash",
        sizeBytes = 2L * 1024L * 1024L * 1024L,
        seeders = seeders,
        peers = peers,
        category = SearchCategory.Movies,
    )

    /** Sondeo con peers activos y sin flujo, como lo produce SwarmDiagnosticsCoordinator. */
    private fun peersWithoutFlowProbe(
        activePeers: Int = 6,
        error: String? = "Peers sin datos: 6 peers, 0 B recibidos",
    ) = SwarmProbeResult(
        infoHash = hash,
        ttfmMs = 4_000L,
        measuredDownloadBps = 0L,
        activePeers = activePeers,
        errorMessage = error,
    )

    @Test
    fun peersWithoutFlowAreRiskyNotDeadEvenWithoutIndexerSeeders() {
        val eval = PlayabilityScorer.evaluate(
            result(seeders = 0, peers = 0),
            PlayabilityContext(),
            probe = peersWithoutFlowProbe(),
        )

        assertNotEquals(PlayabilityVerdict.Dead, eval.verdict)
        assertEquals(PlayabilityVerdict.Risky, eval.verdict)
        assertTrue(eval.reasons.first().contains("peers sin datos de flujo", ignoreCase = true))
    }

    @Test
    fun peersWithoutFlowAreRiskyWithIndexerSeedersAndNoEngineError() {
        val eval = PlayabilityScorer.evaluate(
            result(seeders = 40, peers = 4),
            PlayabilityContext(),
            probe = peersWithoutFlowProbe(activePeers = 3, error = null),
        )

        assertEquals(PlayabilityVerdict.Risky, eval.verdict)
        assertTrue(eval.reasons.first().contains("peers sin datos de flujo", ignoreCase = true))
    }

    @Test
    fun peersWithoutFlowAreNotDeadWhenScrapeReportsZeroSeeders() {
        val eval = PlayabilityScorer.evaluate(
            result(seeders = 0, peers = 0),
            PlayabilityContext(),
            scrape = TrackerSwarmStats(seeders = 0, leechers = 2),
            probe = peersWithoutFlowProbe(activePeers = 2),
        )

        assertEquals(PlayabilityVerdict.Risky, eval.verdict)
    }

    @Test
    fun noSourceDataWithoutScrapeOrProbeIsDeadWithExplicitReason() {
        val eval = PlayabilityScorer.evaluate(result(seeders = 0, peers = 4), PlayabilityContext())

        assertEquals(PlayabilityVerdict.Dead, eval.verdict)
        assertTrue(eval.reasons.first().contains("sin datos de fuentes", ignoreCase = true))
        assertFalse(eval.reasons.any { it.contains("sin fuentes vivas", ignoreCase = true) })
    }

    @Test
    fun probeConfirmedNoPeersNoFlowStaysDeadWithProbeReason() {
        val probe = SwarmProbeResult(
            infoHash = hash,
            ttfmMs = 0L,
            measuredDownloadBps = 0L,
            activePeers = 0,
            connectedSeeders = 0,
        )
        val eval = PlayabilityScorer.evaluate(result(seeders = 20, peers = 4), PlayabilityContext(), probe = probe)

        assertEquals(PlayabilityVerdict.Dead, eval.verdict)
        assertTrue(eval.reasons.first().contains("Sondeo confirmó", ignoreCase = true))
    }

    @Test
    fun camDetectionInScorerComesFromReleaseFlags() {
        val titles = listOf(
            "Movie.2025.HDCAM.x264",
            "Movie.2025.TS.x264",
            "Movie.2025.1080p.WEB-DL.x264",
            "Movie.2025.Camping.1080p.WEB-DL",
        )

        for (title in titles) {
            val eval = PlayabilityScorer.evaluate(result(title = title, seeders = 50, peers = 2), PlayabilityContext())
            val isCam = ReleaseFlags.isCam(title)

            assertEquals(title, isCam, eval.reasons.any { it.contains("Calidad CAM", ignoreCase = true) })
            if (isCam) assertEquals(title, PlayabilityVerdict.Risky, eval.verdict)
        }
        assertTrue(ReleaseFlags.isCam("Movie.2025.HDCAM.x264"))
        assertFalse(ReleaseFlags.isCam("Movie.2025.Camping.1080p.WEB-DL"))
    }

    @Test
    fun verdictReasonComesFirstAndReasonsCapAtFour() {
        val probe = SwarmProbeResult(
            infoHash = hash,
            ttfmMs = 900L,
            measuredDownloadBps = 4_000_000L, // 32 Mbps, margen alto
            activePeers = 12,
            connectedSeeders = 8,
            swarmAvailability = 4.0,
            isFastStartMp4 = false,
            verifiedAudioSummary = "Latino AAC",
        )
        val eval = PlayabilityScorer.evaluate(
            result(title = "Movie.2025.HDCAM.XviD.Latino", seeders = 40, peers = 20),
            PlayabilityContext(),
            probe = probe,
        )

        assertEquals(PlayabilityVerdict.Risky, eval.verdict)
        assertEquals("Calidad CAM / grabada", eval.reasons.first())
        assertTrue(eval.reasons.size <= 4)
    }
}
