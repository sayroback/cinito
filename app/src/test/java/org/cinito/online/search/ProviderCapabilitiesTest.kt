package org.cinito.online.search

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.cinito.online.network.DohProvider
import org.cinito.online.network.HardenedNetworkClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderCapabilitiesTest {
    private fun client() = HardenedNetworkClient(DohProvider.System)

    @Test
    fun torrentioSendsLanguageLatinoOnlyForOnlyLatinoFilter() = runBlocking {
        val server = MockWebServer()
        repeat(3) { server.enqueue(MockResponse().setBody("""{"streams":[]}""")) }
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val provider = TorrentioProvider(client(), baseUrl = base)
            val imdb = "tt2056785"

            provider.search(
                imdb,
                SearchCategory.Movies,
                SearchRequestOptions(languageFilter = SearchLanguageFilter.AllLanguages),
            )
            val plain = server.takeRequest().path.orEmpty()
            assertFalse("Sin OnlyLatino no debe ir language=latino: $plain", plain.contains("language=latino"))

            provider.search(
                imdb,
                SearchCategory.Movies,
                SearchRequestOptions(languageFilter = SearchLanguageFilter.OnlyLatino),
            )
            val latino = server.takeRequest().path.orEmpty()
            assertTrue("Con OnlyLatino debe ir language=latino: $latino", latino.contains("language=latino"))

            // searchByImdb no recibe opciones: nunca añade el filtro de idioma.
            provider.searchByImdb(imdb, SearchCategory.Movies, mediaTypeHint = "movie")
            val viaImdb = server.takeRequest().path.orEmpty()
            assertFalse("searchByImdb no debe ir language=latino: $viaImdb", viaImdb.contains("language=latino"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun internetArchiveDoesNotFabricateSourceCounts() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """
                {"response":{"docs":[{"title":"Night of the Living Dead 1968","btih":"0123456789abcdef0123456789abcdef01234567","identifier":"night_of_the_dead","item_size":734003200,"publicdate":"2008-01-01T00:00:00Z"}]}}
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val provider = InternetArchiveProvider(client(), baseUrl = base)
            val hits = provider.search("night of the living dead", SearchCategory.Movies)
            assertEquals(1, hits.size)
            assertEquals(0, hits.first().seeders)
            assertEquals(0, hits.first().peers)
            assertFalse(provider.info.reportsPeers)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun reportsCategoryIsFalseWhenSiteDoesNotInformCategory() {
        val n = client()
        listOf(
            TorrentsCsvProvider(n).info,
            LimeTorrentsProvider(n).info,
            BitSearchProvider(n).info,
            SolidTorrentsProvider(n).info,
        ).forEach { assertFalse(it.id, it.reportsCategory) }
    }

    @Test
    fun reportsPeersIsFalseWhenPeersAreNotReal() {
        val n = client()
        listOf(
            TorrentioProvider(n).info,
            SubsPleaseProvider(n).info,
            InternetArchiveProvider(n).info,
        ).forEach { assertFalse(it.id, it.reportsPeers) }
    }

    @Test
    fun declaredLimitsMatchProviderRequests() {
        val n = client()
        assertEquals(35, YtsProvider(n).info.maxResults)
        assertEquals(100, KnabenProvider(n).info.maxResults)
        assertEquals(60, TorrentioProvider(n).info.maxResults)
        assertEquals(2, BitSearchProvider(n).info.maxQueriesPerSearch)
        assertNull(TorrentsCsvProvider(n).info.maxResults)
    }
}
