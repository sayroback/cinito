package org.cinito.online.search.core

import org.cinito.online.search.PlayabilityContext
import org.cinito.online.search.SearchLanguageFilter
import org.cinito.online.search.SearchSortOrder
import org.cinito.online.search.SearchUtils
import org.cinito.online.search.SwarmProbeResult
import org.cinito.online.search.SearchCategory
import org.cinito.online.search.TorrentSearchResult
import org.junit.Assert.assertEquals
import org.junit.Test

/** Latino confirmado por probe primero; Latino por título después; español genérico al final. */
class LatinoConfirmedRankingTest {
    private val hashA = "a".repeat(40)
    private val hashB = "b".repeat(40)
    private val hashC = "c".repeat(40)

    private fun r(id: String, title: String, hash: String, seeders: Int) = SearchUtils.makeResult(
        providerId = "test",
        providerName = "Test",
        title = title,
        magnetUri = "magnet:?xt=urn:btih:$hash",
        sizeBytes = 1L * 1024L * 1024L * 1024L,
        seeders = seeders,
        peers = 0,
        category = SearchCategory.Movies,
    ).copy(id = id)

    /** Mismo orden de origen: español genérico con más seeders, latino por título, latino confirmado con menos seeders. */
    private val generic = r("generic", "Movie.2024.1080p.ESP", hashA, seeders = 500)
    private val titleLatino = r("titleLatino", "Movie.2024.1080p.LATINO", hashB, seeders = 50)
    private val verifiedLatino = r("verifiedLatino", "Movie.2024.1080p.WEB", hashC, seeders = 5)

    private val probes = mapOf(
        hashC to SwarmProbeResult(
            infoHash = hashC,
            ttfmMs = 1_000L,
            measuredDownloadBps = 100_000L,
            activePeers = 4,
            errorMessage = null,
            hasVerifiedLatinoAudio = true,
        ),
    )

    private fun orderOf(filter: SearchLanguageFilter, sort: SearchSortOrder): List<String> =
        SearchRanker.evaluate(
            results = listOf(generic, titleLatino, verifiedLatino),
            sortOrder = sort,
            languageFilter = filter,
            playabilityContext = PlayabilityContext(),
            probeResultsByHash = probes,
        ).first.map { it.id }

    @Test
    fun onlyLatinoPutsVerifiedLatinoFirstThenTitleLatinoThenGenericForEverySort() {
        for (sort in listOf(SearchSortOrder.BestPlayability, SearchSortOrder.SeedersDesc, SearchSortOrder.SizeDesc)) {
            assertEquals("sort=$sort", listOf("verifiedLatino", "titleLatino", "generic"), orderOf(SearchLanguageFilter.OnlyLatino, sort))
        }
    }

    @Test
    fun prioritizeLatinoPutsVerifiedLatinoBeforeTitleLatino() {
        assertEquals(
            listOf("verifiedLatino", "titleLatino", "generic"),
            orderOf(SearchLanguageFilter.PrioritizeLatino, SearchSortOrder.BestPlayability),
        )
    }

    @Test
    fun allLanguagesKeepsSourceOrderNotLatinoGrouping() {
        // Sin filtro de idioma el orden es solo por la clave elegida (no se agrupa por rank).
        assertEquals(
            listOf("generic", "titleLatino", "verifiedLatino"),
            orderOf(SearchLanguageFilter.AllLanguages, SearchSortOrder.SeedersDesc),
        )
    }
}
