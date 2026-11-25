package org.cinito.online.search

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.cinito.online.search.core.SearchEmptyReason
import org.cinito.online.search.core.SearchRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchOrchestrationTest {

    /** Proveedor de prueba: [onQuery] decide la respuesta de cada query. */
    private class ScriptedProvider(
        override val info: SearchProviderInfo,
        private val onQuery: suspend (String) -> List<TorrentSearchResult>,
    ) : TorrentSearchProvider {
        override suspend fun search(query: String, category: SearchCategory): List<TorrentSearchResult> =
            onQuery(query)
    }

    private fun info(
        id: String,
        vararg categories: SearchCategory,
        reportsCategory: Boolean = true,
        supportsNonEnglishQueries: Boolean = true,
        requiresImdbSearch: Boolean = false,
    ) = SearchProviderInfo(
        id = id,
        name = id,
        url = "https://$id.invalid",
        categories = categories.toSet(),
        supportsNonEnglishQueries = supportsNonEnglishQueries,
        supportsImdbSearch = requiresImdbSearch,
        requiresImdbSearch = requiresImdbSearch,
        reportsCategory = reportsCategory,
    )

    private fun hit(providerId: String, hash: Char, title: String, seeders: Int = 10): TorrentSearchResult =
        SearchUtils.makeResult(
            providerId = providerId,
            providerName = providerId,
            title = title,
            magnetUri = SearchUtils.buildMagnet(hash.toString().repeat(40), title),
            seeders = seeders,
        )

    private suspend fun lastBatch(
        service: SearchService,
        request: SearchRequest,
        enabled: Set<String>,
    ): SearchBatchUpdate = service.searchStreaming(
        request = request,
        enabledProviderIds = enabled,
        torznabConfigs = emptyList(),
    ).toList().last()

    @Test
    fun partialResultsSurviveProviderTimeout() = runTest {
        // "Dune Latino" responde al instante; "Dune" se cuelga más allá del timeout de 1 s.
        val provider = ScriptedProvider(info("slow", SearchCategory.Movies)) { query ->
            if (query.endsWith("Latino")) {
                listOf(hit("slow", 'a', "Dune.2021.1080p.Latino"))
            } else {
                delay(60_000L)
                emptyList()
            }
        }
        val service = SearchService(listOf(provider), perProviderTimeoutMs = 1_000L)

        val batch = lastBatch(
            service,
            SearchRequest(query = "Dune", category = SearchCategory.Movies),
            setOf("slow"),
        )

        assertTrue(batch.isFinished)
        assertEquals(1, batch.results.size)
        assertEquals("Timeout (1s) en fase text; 1 resultados parciales", batch.failures.single().message)
        assertNull(batch.emptyReason)
    }

    @Test
    fun failingQueryDoesNotCancelSiblingQueries() = runTest {
        // La query "Dune Latino" falla; "Dune" debe completarse y aportar su resultado.
        val provider = ScriptedProvider(info("flaky", SearchCategory.Movies)) { query ->
            if (query.endsWith("Latino")) error("HTTP 503") else listOf(hit("flaky", 'b', "Dune.2021.1080p"))
        }

        val batch = lastBatch(
            SearchService(listOf(provider)),
            SearchRequest(query = "Dune", category = SearchCategory.Movies),
            setOf("flaky"),
        )

        assertEquals(1, batch.results.size)
        assertTrue(batch.failures.isEmpty())
    }

    @Test
    fun emptyReasonNamesTheCauseOfAnEmptyResult() = runTest {
        val movies = ScriptedProvider(info("movies", SearchCategory.Movies)) { emptyList() }
        val english = ScriptedProvider(
            info("english", SearchCategory.Movies, supportsNonEnglishQueries = false),
        ) { emptyList() }
        val imdb = ScriptedProvider(
            info("imdb", SearchCategory.Movies, requiresImdbSearch = true),
        ) { emptyList() }
        val broken = ScriptedProvider(info("broken", SearchCategory.Movies)) { error("HTTP 503") }
        val service = SearchService(listOf(movies, english, imdb, broken))
        val movieRequest = SearchRequest(query = "Dune", category = SearchCategory.Movies)

        assertEquals(
            SearchEmptyReason.NoProviderEnabled,
            lastBatch(service, movieRequest, emptySet()).emptyReason,
        )
        assertEquals(
            SearchEmptyReason.NoProviderForCategory,
            lastBatch(
                service,
                SearchRequest(query = "Dune", category = SearchCategory.Anime),
                setOf("movies"),
            ).emptyReason,
        )
        assertEquals(
            SearchEmptyReason.NoProviderForLanguage,
            lastBatch(
                service,
                movieRequest.copy(languageFilter = SearchLanguageFilter.OnlyLatino),
                setOf("english"),
            ).emptyReason,
        )
        assertEquals(
            SearchEmptyReason.NoProviderForImdb,
            lastBatch(service, movieRequest, setOf("imdb")).emptyReason,
        )
        assertEquals(
            SearchEmptyReason.AllProvidersFailed,
            lastBatch(service, movieRequest, setOf("broken")).emptyReason,
        )
        assertEquals(
            SearchEmptyReason.NoHits,
            lastBatch(service, movieRequest, setOf("movies")).emptyReason,
        )
    }

    @Test
    fun categoryIsFilteredByTitleWhenProviderDoesNotReportCategory() = runTest {
        val titles = listOf("Dune.2021.1080p.WEB-DL", "Show.S01E02.1080p.WEB-DL", "Random.Clip.1080p")

        fun provider(id: String, reportsCategory: Boolean) = ScriptedProvider(
            info(id, SearchCategory.Movies, SearchCategory.Series, reportsCategory = reportsCategory),
        ) {
            listOf(
                hit(id, 'c', titles[0]),
                hit(id, 'd', titles[1]),
                hit(id, 'e', titles[2]),
            )
        }

        val untagged = SearchService(listOf(provider("untagged", reportsCategory = false)))
        val series = lastBatch(
            untagged,
            SearchRequest(query = "Show", category = SearchCategory.Series),
            setOf("untagged"),
        )
        assertEquals(listOf(titles[1]), series.results.map { it.title })

        val movies = lastBatch(
            untagged,
            SearchRequest(query = "Dune", category = SearchCategory.Movies),
            setOf("untagged"),
        )
        assertEquals(setOf(titles[0], titles[2]), movies.results.map { it.title }.toSet())

        // Control: un proveedor que sí reporta categoría no se filtra por título.
        val tagged = SearchService(listOf(provider("tagged", reportsCategory = true)))
        val allSeries = lastBatch(
            tagged,
            SearchRequest(query = "Show", category = SearchCategory.Series),
            setOf("tagged"),
        )
        assertEquals(3, allSeries.results.size)
    }

    @Test
    fun legacySignatureAndRequestSignatureProduceSameBatches() = runTest {
        val provider = ScriptedProvider(info("p", SearchCategory.Movies)) {
            listOf(
                hit("p", 'a', "Dune.2021.1080p.Latino", seeders = 40),
                hit("p", 'b', "Dune.2021.1080p.WEB-DL", seeders = 90),
            )
        }
        val service = SearchService(listOf(provider))

        // La firma antigua no recibe sortOrder: su default es SeedersDesc.
        val legacy = service.searchStreaming(
            query = "Dune",
            category = SearchCategory.Movies,
            enabledProviderIds = setOf("p"),
            torznabConfigs = emptyList(),
        ).toList()
        val viaRequest = service.searchStreaming(
            request = SearchRequest(
                query = "Dune",
                category = SearchCategory.Movies,
                sortOrder = SearchSortOrder.SeedersDesc,
            ),
            enabledProviderIds = setOf("p"),
            torznabConfigs = emptyList(),
        ).toList()

        assertEquals(legacy, viaRequest)
        // PrioritizeLatino (por defecto): el Latino va primero aunque tenga menos seeders.
        assertEquals(listOf(40, 90), legacy.last().results.map { it.seeders })
    }
}
