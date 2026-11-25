package org.cinito.online.search

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.cinito.online.metadata.AudioLanguageTag
import org.cinito.online.network.DohProvider
import org.cinito.online.network.HardenedNetworkClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchServiceTest {
    private class FakeProvider(
        override val info: SearchProviderInfo,
        private val action: suspend () -> List<TorrentSearchResult>,
    ) : TorrentSearchProvider {
        override suspend fun search(query: String, category: SearchCategory): List<TorrentSearchResult> = action()
    }

    @Test
    fun aggregatesDeduplicatesAndSurvivesSingleProviderFailure() = runTest {
        val sharedHash = "0123456789abcdef0123456789abcdef01234567"
        val r1 = SearchUtils.makeResult(
            providerId = "yts",
            providerName = "YTS",
            title = "Inception 2010 1080p BluRay",
            magnetUri = SearchUtils.buildMagnet(sharedHash, "Inception"),
            seeders = 40,
            posterUrl = "https://example.org/poster.jpg",
        )
        val r2 = SearchUtils.makeResult(
            providerId = "knaben",
            providerName = "Knaben",
            title = "Inception.2010.1080p.BluRay",
            magnetUri = SearchUtils.buildMagnet(sharedHash, "Inception"),
            seeders = 180,
            imdbId = "tt1375666",
        )
        val r3 = SearchUtils.makeResult(
            providerId = "knaben",
            providerName = "Knaben",
            title = "Inception 2010 2160p UHD",
            magnetUri = SearchUtils.buildMagnet("ffffffffffffffffffffffffffffffffffffffff", "Inception 4K"),
            seeders = 90,
        )

        val pFast = FakeProvider(
            SearchProviderInfo("yts", "YTS", "https://yts.bz", setOf(SearchCategory.Movies)),
        ) {
            delay(10)
            listOf(r1)
        }
        val pBroken = FakeProvider(
            SearchProviderInfo("broken", "Broken", "https://broken.invalid", setOf(SearchCategory.Movies)),
        ) {
            error("HTTP 503")
        }
        val pMore = FakeProvider(
            SearchProviderInfo("knaben", "Knaben", "https://knaben.org", setOf(SearchCategory.Movies)),
        ) {
            delay(30)
            listOf(r2, r3)
        }

        val service = SearchService(listOf(pFast, pBroken, pMore))
        val emissions = service.searchStreaming(
            query = "Inception",
            category = SearchCategory.Movies,
            enabledProviderIds = setOf("yts", "broken", "knaben"),
            torznabConfigs = emptyList(),
        ).toList()

        val finalBatch = emissions.last()
        assertTrue(finalBatch.isFinished)
        assertEquals(3, finalBatch.totalProviders)
        assertEquals(1, finalBatch.failures.size)
        assertEquals("broken", finalBatch.failures.first().providerId)
        assertEquals(2, finalBatch.results.size)
        // Higher seeders result merged and kept posterUrl from r1 + imdbId from r2
        val merged = finalBatch.results.first()
        assertEquals(180, merged.seeders)
        assertEquals("https://example.org/poster.jpg", merged.posterUrl)
        assertEquals("tt1375666", merged.imdbId)
    }

    @Test
    fun torznabConfigStorePersistsWithoutExposingInvalidInput() {
        val map = mutableMapOf<String, String>()
        val store = TorznabConfigStore(object : SecretStorage {
            override fun saveString(key: String, value: String) { map[key] = value }
            override fun readString(key: String): String? = map[key]
        })
        val added = store.addOrUpdate("Mi Prowlarr", "indexer.local:9696", "secret-key", setOf(SearchCategory.Movies))
        assertEquals("https://indexer.local:9696", added?.url)
        assertEquals(1, store.configs.value.size)

        val reloaded = TorznabConfigStore(object : SecretStorage {
            override fun saveString(key: String, value: String) { map[key] = value }
            override fun readString(key: String): String? = map[key]
        })
        assertEquals("secret-key", reloaded.configs.value.first().apiKey)
    }

    @Test
    fun buildsBilingualLatinoQueriesFiltersOnlyLatinoAndRanksLatinoFirst() = runTest {
        val prioQueries = SearchService.buildQueriesForProvider(
            primary = "Duna: Parte Dos",
            alternate = "Dune: Part Two",
            languageFilter = SearchLanguageFilter.PrioritizeLatino,
            supportsNonEnglish = true,
        )
        assertEquals(
            listOf("Dune: Part Two Latino", "Dune: Part Two", "Duna: Parte Dos Latino"),
            prioQueries,
        )

        val colonFallbackQueries = SearchService.buildQueriesForProvider(
            primary = "Wildwood: El bosque salvaje",
            alternate = null,
            languageFilter = SearchLanguageFilter.PrioritizeLatino,
            supportsNonEnglish = true,
        )
        assertEquals(
            listOf("Wildwood Latino", "Wildwood", "Wildwood: El bosque salvaje Latino"),
            colonFallbackQueries,
        )

        val onlyLatinoQueries = SearchService.buildQueriesForProvider(
            primary = "Duna",
            alternate = "Dune",
            languageFilter = SearchLanguageFilter.OnlyLatino,
            supportsNonEnglish = true,
        )
        assertEquals(listOf("Dune Latino", "Duna Latino", "Dune Dual"), onlyLatinoQueries)

        val englishOnlyProviderQueries = SearchService.buildQueriesForProvider(
            primary = "Duna",
            alternate = "Dune",
            languageFilter = SearchLanguageFilter.PrioritizeLatino,
            supportsNonEnglish = false,
        )
        assertEquals(listOf("Dune"), englishOnlyProviderQueries)

        val rEnglish = SearchUtils.makeResult(
            providerId = "yts",
            providerName = "YTS",
            title = "Dune Part Two 2024 1080p",
            magnetUri = SearchUtils.buildMagnet("1111111111111111111111111111111111111111", "Dune"),
            seeders = 900,
        )
        val rCastellano = SearchUtils.makeResult(
            providerId = "knaben",
            providerName = "Knaben",
            title = "Dune Parte Dos 2024 Castellano 1080p",
            magnetUri = SearchUtils.buildMagnet("2222222222222222222222222222222222222222", "Dune Cast"),
            seeders = 300,
        )
        val rLatino = SearchUtils.makeResult(
            providerId = "knaben",
            providerName = "Knaben",
            title = "Duna Parte Dos 2024 1080p Dual Audio Latino",
            magnetUri = SearchUtils.buildMagnet("3333333333333333333333333333333333333333", "Dune Lat"),
            seeders = 45,
        )

        val prioritized = SearchService.applyLanguageFilterAndSort(
            listOf(rEnglish, rCastellano, rLatino),
            SearchSortOrder.SeedersDesc,
            SearchLanguageFilter.PrioritizeLatino,
        )
        assertEquals(AudioLanguageTag.Latino, prioritized.first().languageTag)

        val onlyLatino = SearchService.applyLanguageFilterAndSort(
            listOf(rEnglish, rCastellano, rLatino),
            SearchSortOrder.SeedersDesc,
            SearchLanguageFilter.OnlyLatino,
        )
        assertEquals(1, onlyLatino.size)
        assertEquals(AudioLanguageTag.Latino, onlyLatino.first().languageTag)

        // When filtering OnlyLatino, providers with supportsNonEnglishQueries=false are not queried
        var ytsQueried = false
        val ytsProvider = FakeProvider(
            SearchProviderInfo(
                id = "yts",
                name = "YTS",
                url = "https://yts.bz",
                categories = setOf(SearchCategory.Movies),
                supportsNonEnglishQueries = false,
            ),
        ) {
            ytsQueried = true
            listOf(rEnglish)
        }
        val knabenProvider = FakeProvider(
            SearchProviderInfo(
                id = "knaben",
                name = "Knaben",
                url = "https://knaben.org",
                categories = setOf(SearchCategory.Movies),
                supportsNonEnglishQueries = true,
            ),
        ) {
            listOf(rLatino)
        }
        val service = SearchService(listOf(ytsProvider, knabenProvider))
        val batch = service.searchStreaming(
            query = "Duna",
            category = SearchCategory.Movies,
            enabledProviderIds = setOf("yts", "knaben"),
            torznabConfigs = emptyList(),
            languageFilter = SearchLanguageFilter.OnlyLatino,
        ).toList().last()
        assertFalse(ytsQueried)
        assertEquals(1, batch.results.size)
    }

    @Test
    fun thePirateBayParsesAndEnrichesAmbiguousDualViaNfo() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """
                [
                  {
                    "id": "777",
                    "name": "Duna Parte Dos 2024 1080p Dual Español",
                    "info_hash": "4444444444444444444444444444444444444444",
                    "leechers": "12",
                    "seeders": "64",
                    "size": "2147483648",
                    "category": "207",
                    "added": "1710000000",
                    "imdb": "tt15239678"
                  }
                ]
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "id": 777,
                  "name": "Duna Parte Dos 2024 1080p Dual Español",
                  "descr": "Audio 1: Español Latino AC3 5.1\nAudio 2: Inglés AAC",
                  "language": "Spanish",
                  "textlanguage": "Spanish",
                  "imdb": "tt15239678"
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val provider = ThePirateBayProvider(HardenedNetworkClient(DohProvider.System), apiBaseUrl = base)
            val hits = provider.search("Duna Latino", SearchCategory.Movies)
            assertEquals(1, hits.size)
            val initial = hits.first()
            // "Dual Español" sin región es ambiguo: confianza 0,90 < 0,95 → Unknown (diseño del plan §3.4).
            // Solo el enriquecimiento con descripción confirma Latino.
            assertEquals(AudioLanguageTag.Unknown, initial.languageTag)
            assertEquals("777", initial.sourceRecordId)
            assertEquals(64, initial.seeders)

            val enriched = provider.enrichResult(initial)
            assertEquals(AudioLanguageTag.Latino, enriched.languageTag)
            assertTrue(enriched.description?.contains("Español Latino") == true)
            assertEquals("tt15239678", enriched.imdbId)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun bitSearchParsesResultCardsAndLanguageTag() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """
                <html><body>
                  <div class="space-y-4">
                    <div class="torrent-result-card">
                      <div>
                        <div>
                          <h3><a href="/torrent/duna-latino">Duna Parte Dos 2024 1080p Audio Latino</a></h3>
                          <div class="torrent-result-meta">
                            <span><i></i><span>Movie</span></span>
                            <span><i class="fas fa-download"></i><span>3.2 GB</span></span>
                          </div>
                          <div class="torrent-result-meta">
                            <span class="text-green-600"><i class="fas fa-arrow-up"></i><span>58</span><span>seeders</span></span>
                            <span class="text-red-600"><i class="fas fa-arrow-down"></i><span>11</span><span>leechers</span></span>
                          </div>
                        </div>
                        <div>
                          <a href="magnet:?xt=urn:btih:5555555555555555555555555555555555555555&dn=Duna">Magnet</a>
                        </div>
                      </div>
                    </div>
                  </div>
                </body></html>
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val provider = BitSearchProvider(HardenedNetworkClient(DohProvider.System), baseUrl = base)
            val hits = provider.search("Duna Latino", SearchCategory.Movies)
            assertEquals(1, hits.size)
            val hit = hits.first()
            assertEquals("Duna Parte Dos 2024 1080p Audio Latino", hit.title)
            assertEquals(AudioLanguageTag.Latino, hit.languageTag)
            assertEquals(58, hit.seeders)
            assertEquals(11, hit.peers)
            assertEquals("3.2 GB", hit.sizeText)
            assertEquals("5555555555555555555555555555555555555555", hit.infoHash)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun torrentioProviderParsesCinecalidadLatinoAndCastellanoFlags() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "streams": [
                    {
                      "name": "Torrentio\nCAM",
                      "title": "Wildwood.2026.1080p.CAMRip.LAT.DUB.1XBET.mp4\n👤 5 💾 3.56 GB ⚙️ Cinecalidad\n🇲🇽",
                      "infoHash": "7d6090d46fb99f2db33f173bf7b4d2eddd843420"
                    },
                    {
                      "name": "Torrentio\n1080p",
                      "title": "Pelicula.2024.1080p.HDRip\n👤 14 💾 2.10 GB ⚙️ Wolfmax4K\n🇪🇸",
                      "infoHash": "6666666666666666666666666666666666666666",
                      "fileIdx": 0
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val provider = TorrentioProvider(HardenedNetworkClient(DohProvider.System), baseUrl = base)
            val hits = provider.searchByImdb("tt2056785", SearchCategory.Movies, mediaTypeHint = "movie")
            assertEquals(2, hits.size)

            val lat = hits[0]
            assertEquals("Torrentio · Cinecalidad", lat.providerName)
            assertEquals(AudioLanguageTag.Latino, lat.languageTag)
            assertEquals(5, lat.seeders)
            assertEquals("3.56 GB", lat.sizeText)
            assertEquals("tt2056785", lat.imdbId)
            assertEquals("7d6090d46fb99f2db33f173bf7b4d2eddd843420", lat.infoHash)

            val cast = hits[1]
            assertEquals("Torrentio · Wolfmax4K", cast.providerName)
            assertEquals(AudioLanguageTag.Castellano, cast.languageTag)

            val recorded = server.takeRequest()
            // searchByImdb no recibe opciones: sin language=latino (solo se añade con OnlyLatino en search).
            assertEquals("/sort=seeders%7Cqualityfilter=scr,cam/stream/movie/tt2056785.json", recorded.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun providersTreatSubtitleOnlyHintsAsSubSpanishNotAudioLatino() = runTest {
        val server = MockWebServer()
        // Response 1: TPB search hit
        server.enqueue(
            MockResponse().setBody(
                """
                [
                  {
                    "id": "888",
                    "name": "English.Movie.2025.1080p.WEBRip",
                    "info_hash": "8888888888888888888888888888888888888888",
                    "leechers": "5",
                    "seeders": "40",
                    "size": "1500000000",
                    "category": "207",
                    "added": "1710000000",
                    "imdb": "tt9999999"
                  }
                ]
                """.trimIndent(),
            ),
        )
        // Response 2: TPB NFO details with subtitle-only Spanish (`textlanguage`), no audio `language`
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "id": 888,
                  "name": "English.Movie.2025.1080p.WEBRip",
                  "descr": "Audio: English AAC 2.0",
                  "language": "",
                  "textlanguage": "Spanish",
                  "imdb": "tt9999999"
                }
                """.trimIndent(),
            ),
        )
        // Response 3: Torrentio stream marked Subbed with Mexico flag
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "streams": [
                    {
                      "name": "Torrentio\n1080p",
                      "title": "English.Movie.2025.1080p.WEB.Subbed.x264\n👤 22 💾 1.80 GB ⚙️ YTS\n🇲🇽",
                      "infoHash": "9999999999999999999999999999999999999999"
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val client = HardenedNetworkClient(DohProvider.System)
            val tpb = ThePirateBayProvider(client, apiBaseUrl = base)
            val hit = tpb.search("English Movie", SearchCategory.Movies).first()
            val enriched = tpb.enrichResult(hit)
            assertEquals(AudioLanguageTag.SubSpanish, enriched.languageTag)

            val torrentio = TorrentioProvider(client, baseUrl = base)
            val streams = torrentio.searchByImdb("tt9999999", SearchCategory.Movies, mediaTypeHint = "movie")
            assertEquals(1, streams.size)
            assertEquals(AudioLanguageTag.SubSpanish, streams.first().languageTag)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun solidTorrentsProviderParsesJsonAndFiltersExecutableSpam() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "success": true,
                  "results": [
                    {
                      "id": "1",
                      "infohash": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
                      "title": "Inside.Out.2.2024.1080p.WEB-DL.ENG.LATINO",
                      "size": 3221225472,
                      "category": 2,
                      "seeders": 202,
                      "leechers": 19
                    },
                    {
                      "id": "2",
                      "infohash": "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB",
                      "title": "coco latino - Downloader.exe",
                      "size": 1024000,
                      "category": 1,
                      "seeders": 0,
                      "leechers": 0
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val provider = SolidTorrentsProvider(HardenedNetworkClient(DohProvider.System), baseUrl = base)
            val hits = provider.search("Inside Out 2 Latino", SearchCategory.Movies)
            assertEquals(1, hits.size)
            val hit = hits.first()
            assertEquals(AudioLanguageTag.Latino, hit.languageTag)
            assertEquals(202, hit.seeders)
            assertEquals(19, hit.peers)
            assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", hit.infoHash)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun limeTorrentsProviderIgnoresSponsoredTableAndExtractsMagnetHash() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """
                <html><body>
                  <table>
                    <tr><th>Sponsored Links</th></tr>
                    <tr>
                      <td class="tdleft"><div class="tt-name"><a href="/leet2/?search=1">Sponsored Fast Download</a></div></td>
                    </tr>
                  </table>
                  <table class="table2">
                    <tr><th>Torrent Name</th><th>Added</th><th>Size</th><th>Seed</th><th>Leech</th></tr>
                    <tr>
                      <td class="tdleft">
                        <div class="tt-name">
                          <a href="http://itorrents.net/torrent/42021E6763DDA0C3883D148F3CA9E42A1A66ACF0.torrent?title=Coco"></a>
                          <a href="/Coco-2017-Latino-torrent-1.html">Coco 2017 DVDRip Latino</a>
                        </div>
                      </td>
                      <td class="tdnormal">1 Year+ - in Movies</td>
                      <td class="tdnormal">1.68 GB</td>
                      <td class="tdseed">22</td>
                      <td class="tdleech">3</td>
                    </tr>
                  </table>
                </body></html>
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val provider = LimeTorrentsProvider(HardenedNetworkClient(DohProvider.System), baseUrl = base)
            val hits = provider.search("Coco Latino", SearchCategory.Movies)
            assertEquals(1, hits.size)
            val hit = hits.first()
            assertEquals("Coco 2017 DVDRip Latino", hit.title)
            assertEquals(AudioLanguageTag.Latino, hit.languageTag)
            assertEquals(22, hit.seeders)
            assertEquals(3, hit.peers)
            assertEquals("1.68 GB", hit.sizeText)
            assertEquals("42021e6763dda0c3883d148f3ca9e42a1a66acf0", hit.infoHash)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun searchServiceResolvesBilingualImdbContextAndRespectsMaxQueriesPerProvider() = runTest {
        val capturedTextQueries = mutableListOf<String>()
        var capturedImdb: String? = null

        val imdbProvider = object : TorrentSearchProvider {
            override val info = SearchProviderInfo(
                id = "torrentio",
                name = "Torrentio · Cinecalidad+",
                url = "https://torrentio.strem.fun",
                categories = setOf(SearchCategory.Movies, SearchCategory.Series),
                supportsImdbSearch = true,
            )
            override suspend fun search(query: String, category: SearchCategory) = emptyList<TorrentSearchResult>()
            override suspend fun searchByImdb(
                imdbId: String,
                category: SearchCategory,
                season: Int?,
                episode: Int?,
                mediaTypeHint: String?,
            ): List<TorrentSearchResult> {
                capturedImdb = imdbId
                return listOf(
                    SearchUtils.makeResult(
                        providerId = info.id,
                        providerName = "Torrentio · Cinecalidad",
                        title = "Wildwood.2026.1080p.LAT.DUB.mp4",
                        magnetUri = SearchUtils.buildMagnet("7d6090d46fb99f2db33f173bf7b4d2eddd843420", "Wildwood"),
                        seeders = 5,
                        imdbId = imdbId,
                        description = "Fuente: Cinecalidad · 🇲🇽",
                    ),
                )
            }
        }

        val cappedProvider = object : TorrentSearchProvider {
            override val info = SearchProviderInfo(
                id = "bitsearch",
                name = "BitSearch",
                url = "https://bitsearch.to",
                categories = setOf(SearchCategory.Movies),
                maxQueriesPerSearch = 1,
            )
            override suspend fun search(query: String, category: SearchCategory): List<TorrentSearchResult> {
                capturedTextQueries += query
                return emptyList()
            }
        }

        val service = SearchService(
            builtinProviders = listOf(imdbProvider, cappedProvider),
            titleResolver = { _, _ ->
                SearchTitleResolution(
                    displayTitle = "Wildwood: El bosque salvaje",
                    originalTitle = "Wildwood",
                    year = 2026,
                    imdbId = "tt2056785",
                    mediaType = "movie",
                )
            },
        )

        val finalBatch = service.searchStreaming(
            query = "Wildwood: El bosque salvaje",
            category = SearchCategory.Movies,
            enabledProviderIds = setOf("torrentio", "bitsearch"),
            torznabConfigs = emptyList(),
            languageFilter = SearchLanguageFilter.PrioritizeLatino,
        ).toList().last()

        assertEquals("tt2056785", capturedImdb)
        assertEquals("Wildwood", finalBatch.resolvedContext?.originalTitle)
        assertEquals(listOf("Wildwood Latino"), capturedTextQueries)
        assertEquals(1, finalBatch.results.size)
        assertEquals(AudioLanguageTag.Latino, finalBatch.results.first().languageTag)
    }

    @Test
    fun searchStreamingHonorsExplicitSeasonEpisodeHintsAndSkipTitleResolution() = runTest {
        var resolverCalled = false
        var capturedSeason: Int? = null
        var capturedEpisode: Int? = null

        val imdbProvider = object : TorrentSearchProvider {
            override val info = SearchProviderInfo(
                id = "torrentio",
                name = "Torrentio",
                url = "https://torrentio.strem.fun",
                categories = setOf(SearchCategory.Series),
                supportsImdbSearch = true,
            )
            override suspend fun search(query: String, category: SearchCategory) = emptyList<TorrentSearchResult>()
            override suspend fun searchByImdb(
                imdbId: String,
                category: SearchCategory,
                season: Int?,
                episode: Int?,
                mediaTypeHint: String?,
            ): List<TorrentSearchResult> {
                capturedSeason = season
                capturedEpisode = episode
                return emptyList()
            }
        }

        val service = SearchService(
            builtinProviders = listOf(imdbProvider),
            titleResolver = { _, _ ->
                resolverCalled = true
                null
            },
        )

        service.searchStreaming(
            query = "Breaking Bad",
            category = SearchCategory.Series,
            enabledProviderIds = setOf("torrentio"),
            torznabConfigs = emptyList(),
            imdbId = "tt0903747",
            seasonHint = 3,
            episodeHint = 7,
            skipTitleResolution = true,
        ).toList()

        assertFalse(resolverCalled)
        assertEquals(3, capturedSeason)
        assertEquals(7, capturedEpisode)
    }

    @Test
    fun buildQueriesIncludesYearlessFallbackAndYtsSupportsImdbWithoutBlockingTextFallback() = kotlinx.coroutines.runBlocking {
        val catalogMovieQueries = SearchService.buildQueriesForProvider(
            primary = "Duna: Parte Dos 2024",
            alternate = "Dune: Part Two 2024",
            languageFilter = SearchLanguageFilter.PrioritizeLatino,
            supportsNonEnglish = true,
            maxQueries = 3,
        )
        assertTrue(
            "Expected yearless fallback without colon in $catalogMovieQueries",
            catalogMovieQueries.any { !it.contains("2024") && !it.contains(":") },
        )

        val localizedQueries = SearchService.buildQueriesForProvider(
            primary = "Intensamente 2 2024",
            alternate = "Inside Out 2 2024",
            languageFilter = SearchLanguageFilter.PrioritizeLatino,
            supportsNonEnglish = true,
            maxQueries = 3,
        )
        assertTrue(
            "Expected Spanish yearless Latino query within maxQueries=3: $localizedQueries",
            localizedQueries.contains("Intensamente 2 Latino"),
        )

        val colonOnlyQueries = SearchService.buildQueriesForProvider(
            primary = "Wildwood: El bosque salvaje 2026",
            alternate = null,
            languageFilter = SearchLanguageFilter.PrioritizeLatino,
            supportsNonEnglish = true,
            maxQueries = 3,
        )
        assertTrue(
            "Expected colon-stripped Latino query: $colonOnlyQueries",
            colonOnlyQueries.contains("Wildwood Latino"),
        )

        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "data": {
                    "movies": [
                      {
                        "title_long": "Dune: Part Two (2024)",
                        "imdb_code": "tt15239678",
                        "torrents": [
                          {
                            "hash": "1234567890abcdef1234567890abcdef12345678",
                            "quality": "1080p",
                            "type": "web",
                            "video_codec": "x264",
                            "size": "2.4 GB",
                            "size_bytes": 2576980377,
                            "seeds": 120,
                            "peers": 15
                          }
                        ]
                      }
                    ]
                  }
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val yts = YtsProvider(HardenedNetworkClient(DohProvider.System), apiBaseUrl = base)
            val service = SearchService(listOf(yts))
            val batch = service.searchStreaming(
                query = "Duna: Parte Dos 2024",
                category = SearchCategory.Movies,
                enabledProviderIds = setOf("yts"),
                torznabConfigs = emptyList(),
                imdbId = "tt15239678",
                skipTitleResolution = true,
            ).toList().last()

            assertEquals("Failures: ${batch.failures}", 1, batch.results.size)
            val req = server.takeRequest()
            assertTrue("Expected YTS IMDb query, got ${req.path}", req.path?.contains("query_term=tt15239678") == true)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun tpbSeriesUsesVideoCategoryToIncludeHdTvAndTorrentioSkipsPackWithNullEpisode() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """
                [
                  {
                    "id": "101",
                    "name": "Breaking Bad S01 1080p BluRay",
                    "info_hash": "1111111111111111111111111111111111111111",
                    "seeders": "80",
                    "leechers": "5",
                    "size": "15000000000",
                    "category": "208"
                  },
                  {
                    "id": "102",
                    "name": "Breaking Bad El Camino 2019 Movie",
                    "info_hash": "2222222222222222222222222222222222222222",
                    "seeders": "50",
                    "leechers": "3",
                    "size": "4000000000",
                    "category": "207"
                  }
                ]
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val tpb = ThePirateBayProvider(HardenedNetworkClient(DohProvider.System), apiBaseUrl = base)
            val seriesHits = tpb.search("Breaking Bad", SearchCategory.Series)
            val req = server.takeRequest()
            assertTrue("Expected cat=205,208 for TV, got ${req.path}", req.path?.contains("cat=205,208") == true)
            assertEquals(1, seriesHits.size)
            assertEquals("101", seriesHits.first().sourceRecordId)

            val torrentio = TorrentioProvider(HardenedNetworkClient(DohProvider.System), baseUrl = base)
            val packHits = torrentio.searchByImdb(
                imdbId = "tt0903747",
                category = SearchCategory.Series,
                season = 1,
                episode = null,
                mediaTypeHint = "series",
            )
            assertTrue("Pack search without episode must not falsely return S01E01", packHits.isEmpty())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun broadGeneralSearchAndAdultFilterControlTpbAndSearchServiceResults() = runBlocking {
        val server = MockWebServer()
        val body = """
            [
              {
                "id": "201",
                "name": "Blender Open Movie Big Buck Bunny 1080p",
                "info_hash": "3333333333333333333333333333333333333333",
                "seeders": "45",
                "leechers": "2",
                "size": "1200000000",
                "category": "299"
              },
              {
                "id": "202",
                "name": "Sample Adult XXX Pack 1080p",
                "info_hash": "4444444444444444444444444444444444444444",
                "seeders": "99",
                "leechers": "10",
                "size": "2500000000",
                "category": "501"
              }
            ]
        """.trimIndent()
        server.enqueue(MockResponse().setBody(body))
        server.enqueue(MockResponse().setBody(body))
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val tpb = ThePirateBayProvider(HardenedNetworkClient(DohProvider.System), apiBaseUrl = base)

            val restricted = tpb.search(
                query = "bunny",
                category = SearchCategory.All,
                options = SearchRequestOptions(broadGeneralSearch = false, hideAdultContent = true),
            )
            val reqRestricted = server.takeRequest()
            assertTrue(
                "Expected non-CAM video categories when broadGeneralSearch=false, got ${reqRestricted.path}",
                reqRestricted.path?.contains("cat=201,202,203,204,205,207,208,209,299") == true,
            )
            assertEquals(1, restricted.size)
            assertEquals("201", restricted.first().sourceRecordId)

            val broadNoFilter = tpb.search(
                query = "bunny",
                category = SearchCategory.All,
                options = SearchRequestOptions(broadGeneralSearch = true, hideAdultContent = false),
            )
            val reqBroad = server.takeRequest()
            assertTrue("Expected cat=0 when broadGeneralSearch=true, got ${reqBroad.path}", reqBroad.path?.contains("cat=0") == true)
            assertEquals(2, broadNoFilter.size)

            val fakeGeneral = FakeProvider(
                SearchProviderInfo("solidtorrents", "SolidTorrents", "https://solidtorrents.to", setOf(SearchCategory.Movies, SearchCategory.Other)),
            ) {
                listOf(
                    SearchUtils.makeResult(
                        providerId = "solidtorrents",
                        providerName = "SolidTorrents",
                        title = "Documentary Nature 4K",
                        magnetUri = SearchUtils.buildMagnet("5555555555555555555555555555555555555555", "Nature"),
                        seeders = 20,
                    ),
                    SearchUtils.makeResult(
                        providerId = "solidtorrents",
                        providerName = "SolidTorrents",
                        title = "Hentai OVA Uncensored 1080p",
                        magnetUri = SearchUtils.buildMagnet("6666666666666666666666666666666666666666", "Hentai"),
                        seeders = 30,
                    ),
                )
            }
            val service = SearchService(listOf(fakeGeneral))
            val safeOnly = service.searchStreaming(
                query = "nature",
                category = SearchCategory.All,
                enabledProviderIds = setOf("solidtorrents"),
                torznabConfigs = emptyList(),
                languageFilter = SearchLanguageFilter.AllLanguages,
                broadGeneralSearch = true,
                hideAdultContent = true,
            ).toList().last()
            assertEquals(1, safeOnly.results.size)
            assertEquals("Documentary Nature 4K", safeOnly.results.first().title)

            val unfiltered = service.searchStreaming(
                query = "nature",
                category = SearchCategory.All,
                enabledProviderIds = setOf("solidtorrents"),
                torznabConfigs = emptyList(),
                languageFilter = SearchLanguageFilter.AllLanguages,
                broadGeneralSearch = true,
                hideAdultContent = false,
            ).toList().last()
            assertEquals(2, unfiltered.results.size)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun adultOnlyModeExcludesMovieProvidersSkipsTitleResolverAndFiltersToAdultOnly() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """
                [
                  {
                    "id": "301",
                    "name": "Regular Action Movie 2024 1080p",
                    "info_hash": "7777777777777777777777777777777777777777",
                    "seeders": "80",
                    "leechers": "5",
                    "size": "2000000000",
                    "category": "207"
                  },
                  {
                    "id": "302",
                    "name": "Studio Release 2024 1080p",
                    "info_hash": "8888888888888888888888888888888888888888",
                    "seeders": "60",
                    "leechers": "4",
                    "size": "1500000000",
                    "category": "501"
                  }
                ]
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val tpb = ThePirateBayProvider(HardenedNetworkClient(DohProvider.System), apiBaseUrl = base)
            var movieProviderCalled = false
            val fakeMovies = FakeProvider(
                SearchProviderInfo("yts", "YTS", "https://yts.bz", setOf(SearchCategory.Movies), supportsAdultContent = false),
            ) {
                movieProviderCalled = true
                listOf(
                    SearchUtils.makeResult(
                        providerId = "yts",
                        providerName = "YTS",
                        title = "Movie From YTS 2024",
                        magnetUri = SearchUtils.buildMagnet("9999999999999999999999999999999999999999", "YTS"),
                        seeders = 100,
                    ),
                )
            }
            val fakeGeneral = FakeProvider(
                SearchProviderInfo("solidtorrents", "SolidTorrents", "https://solidtorrents.to", setOf(SearchCategory.Movies, SearchCategory.Adult), supportsAdultContent = true, hasStrictAdultCategory = false),
            ) {
                listOf(
                    SearchUtils.makeResult(
                        providerId = "solidtorrents",
                        providerName = "SolidTorrents",
                        title = "Normal Documentary 1080p",
                        magnetUri = SearchUtils.buildMagnet("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "Doc"),
                        seeders = 40,
                    ),
                    SearchUtils.makeResult(
                        providerId = "solidtorrents",
                        providerName = "SolidTorrents",
                        title = "Adult XXX Scene 1080p",
                        magnetUri = SearchUtils.buildMagnet("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "XXX"),
                        seeders = 50,
                    ),
                )
            }
            var resolverCalled = false
            val service = SearchService(
                builtinProviders = listOf(tpb, fakeMovies, fakeGeneral),
                titleResolver = { _, _ ->
                    resolverCalled = true
                    SearchTitleResolution("Resolved", "Resolved", 2024, "tt1234567")
                },
            )
            val batch = service.searchStreaming(
                query = "test",
                category = SearchCategory.All,
                enabledProviderIds = setOf("thepiratebay", "yts", "solidtorrents"),
                torznabConfigs = emptyList(),
                languageFilter = SearchLanguageFilter.AllLanguages,
                hideAdultContent = false,
                adultOnly = true,
            ).toList().last()

            assertFalse("Movie-only provider must not be called in adultOnly mode", movieProviderCalled)
            assertFalse("Title resolver must be skipped in adultOnly mode", resolverCalled)
            val tpbReq = server.takeRequest()
            assertTrue("Expected TPB cat=500 in adultOnly mode, got ${tpbReq.path}", tpbReq.path?.contains("cat=500") == true)
            assertEquals(
                "Results=${batch.results.map { "${it.providerId}:${it.title}" }}, failures=${batch.failures}",
                2,
                batch.results.size,
            )
            assertTrue(batch.results.any { it.sourceRecordId == "302" })
            assertTrue(batch.results.any { it.title == "Adult XXX Scene 1080p" })
            assertFalse(batch.results.any { it.title == "Normal Documentary 1080p" })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun adultOnlyModeBypassesOnlyLatinoLanguageFilter() = runTest {
        val provider = FakeProvider(
            SearchProviderInfo(
                id = "thepiratebay",
                name = "ThePirateBay",
                url = "https://thepiratebay.org",
                categories = setOf(SearchCategory.Adult),
                supportsAdultContent = true,
                hasStrictAdultCategory = true,
            ),
        ) {
            listOf(
                SearchUtils.makeResult(
                    providerId = "thepiratebay",
                    providerName = "ThePirateBay",
                    title = "Studio Release 2024 1080p",
                    magnetUri = SearchUtils.buildMagnet("cccccccccccccccccccccccccccccccccccccccc", "Studio"),
                    seeders = 75,
                    category = SearchCategory.Adult,
                ),
            )
        }
        val service = SearchService(listOf(provider))
        val batch = service.searchStreaming(
            query = "studio",
            category = SearchCategory.Adult,
            enabledProviderIds = setOf("thepiratebay"),
            torznabConfigs = emptyList(),
            languageFilter = SearchLanguageFilter.OnlyLatino,
            hideAdultContent = false,
            adultOnly = true,
        ).toList().last()

        assertEquals(1, batch.results.size)
        assertEquals(AudioLanguageTag.Other, batch.results.first().languageTag)
    }

    @Test
    fun adultOnlyModePreservesTorznabAdultCategoryResultsWithoutTitleKeywords() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0" xmlns:torznab="http://torznab.com/schemas/2015/feed">
                  <channel>
                    <item>
                      <title>Studio Release 2024 1080p</title>
                      <torznab:attr name="infohash" value="dddddddddddddddddddddddddddddddddddddddd"/>
                      <torznab:attr name="category" value="6000"/>
                      <torznab:attr name="seeders" value="42"/>
                      <torznab:attr name="peers" value="3"/>
                    </item>
                    <item>
                      <title>Regular Documentary 2024 1080p</title>
                      <torznab:attr name="infohash" value="eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"/>
                      <torznab:attr name="category" value="2000"/>
                      <torznab:attr name="seeders" value="99"/>
                    </item>
                  </channel>
                </rss>
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val client = HardenedNetworkClient(DohProvider.System)
            val service = SearchService(
                builtinProviders = emptyList(),
                torznabFactory = { cfg -> TorznabSearchProvider(cfg, client) },
            )
            val cfg = TorznabConfig(
                id = "torznab-1",
                name = "Mi Indexer",
                url = base,
                apiKey = "test-key",
                categories = setOf(SearchCategory.Movies, SearchCategory.Adult),
            )
            val batch = service.searchStreaming(
                query = "studio",
                category = SearchCategory.Adult,
                enabledProviderIds = emptySet(),
                torznabConfigs = listOf(cfg),
                languageFilter = SearchLanguageFilter.OnlyLatino,
                hideAdultContent = false,
                adultOnly = true,
            ).toList().last()

            val req = server.takeRequest()
            assertTrue("Expected Torznab cat=6000, got ${req.path}", req.path?.contains("cat=6000") == true)
            assertEquals(1, batch.results.size)
            assertEquals("Studio Release 2024 1080p", batch.results.first().title)
            assertEquals(SearchCategory.Adult, batch.results.first().category)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun adultOnlyModeExcludesNonStrictProvidersAndQueriesOnlyStrictAdultProviders() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "success": true,
                  "results": [
                    {
                      "id": "10",
                      "infohash": "1111111111111111111111111111111111111111",
                      "title": "Studio Release 2024 1080p",
                      "size": 1500000000,
                      "category": 10,
                      "seeders": 88,
                      "leechers": 7
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val client = HardenedNetworkClient(DohProvider.System)
            val lime = LimeTorrentsProvider(client, baseUrl = base)
            val bitSearch = BitSearchProvider(client, baseUrl = base)
            val csv = TorrentsCsvProvider(client)
            val solid = SolidTorrentsProvider(client, baseUrl = base)

            assertFalse(lime.info.supportsAdultContent)
            assertFalse(bitSearch.info.supportsAdultContent)
            assertFalse(csv.info.supportsAdultContent)
            assertTrue(solid.info.supportsAdultContent)
            assertTrue(solid.info.hasStrictAdultCategory)

            val service = SearchService(listOf(lime, bitSearch, csv, solid))
            val batch = service.searchStreaming(
                query = "studio",
                category = SearchCategory.All,
                enabledProviderIds = setOf("limetorrents", "bitsearch", "torrentscsv", "solidtorrents"),
                torznabConfigs = emptyList(),
                languageFilter = SearchLanguageFilter.AllLanguages,
                hideAdultContent = false,
                adultOnly = true,
            ).toList().last()

            assertEquals(1, server.requestCount)
            val req = server.takeRequest()
            assertTrue("Expected SolidTorrents category=10, got ${req.path}", req.path?.contains("category=10") == true)
            assertEquals(1, batch.results.size)
            assertEquals("solidtorrents", batch.results.first().providerId)
            assertEquals(SearchCategory.Adult, batch.results.first().category)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun solidTorrentsProviderUsesCategory10InAdultOnlyMode() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "success": true,
                  "results": [
                    {
                      "id": "10",
                      "infohash": "1111111111111111111111111111111111111111",
                      "title": "Studio Release 2024 1080p",
                      "size": 1500000000,
                      "category": 10,
                      "seeders": 88,
                      "leechers": 7
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val provider = SolidTorrentsProvider(HardenedNetworkClient(DohProvider.System), baseUrl = base)
            val adultOptions = SearchRequestOptions(hideAdultContent = false, adultOnly = true)
            val hits = provider.search("studio", SearchCategory.All, adultOptions)

            val req = server.takeRequest()
            assertTrue("Expected category=10 in path, got ${req.path}", req.path?.contains("category=10") == true)
            assertTrue("Expected no xxx appended, got ${req.path}", req.path?.contains("q=studio&") == true)
            assertEquals(1, hits.size)
            assertEquals(SearchCategory.Adult, hits.first().category)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun sukebeiProviderParsesAdultRssAndBlocksLeakWhenHideAdultContentEnabled() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0" xmlns:nyaa="https://sukebei.nyaa.si/xmlns/nyaa">
                  <channel>
                    <item>
                      <title>[Studio] Sample Release 1080p</title>
                      <guid>https://sukebei.nyaa.net/view/12345</guid>
                      <nyaa:infoHash>2222222222222222222222222222222222222222</nyaa:infoHash>
                      <nyaa:size>1.4 GiB</nyaa:size>
                      <nyaa:seeders>45</nyaa:seeders>
                      <nyaa:leechers>6</nyaa:leechers>
                    </item>
                  </channel>
                </rss>
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val provider = SukebeiProvider(HardenedNetworkClient(DohProvider.System), baseUrl = base)

            val blockedInAll = provider.search(
                "sample",
                SearchCategory.All,
                SearchRequestOptions(hideAdultContent = true, adultOnly = false),
            )
            assertTrue("Sukebei must not query or return results in All when hideAdultContent=true", blockedInAll.isEmpty())
            assertEquals(0, server.requestCount)

            val blockedInMovies = provider.search(
                "sample",
                SearchCategory.Movies,
                SearchRequestOptions(hideAdultContent = false, adultOnly = false),
            )
            assertTrue(blockedInMovies.isEmpty())
            assertEquals(0, server.requestCount)

            val adultHits = provider.search(
                "sample",
                SearchCategory.All,
                SearchRequestOptions(hideAdultContent = false, adultOnly = true),
            )
            val req = server.takeRequest()
            assertTrue("Expected Sukebei RSS query, got ${req.path}", req.path?.contains("page=rss") == true)
            assertEquals(1, adultHits.size)
            assertEquals(SearchCategory.Adult, adultHits.first().category)
            assertEquals(45, adultHits.first().seeders)
            assertEquals("2222222222222222222222222222222222222222", adultHits.first().infoHash)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun theRarBgProviderUsesCat6000InAdultModeAndFiltersHideAdultContent() = runBlocking {
        val server = MockWebServer()
        val torznabBody = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:torznab="http://torznab.com/schemas/2015/feed">
              <channel>
                <item>
                  <title>Adult Studio Release 1080p</title>
                  <torznab:attr name="infohash" value="3333333333333333333333333333333333333333"/>
                  <torznab:attr name="category" value="6000"/>
                  <torznab:attr name="seeders" value="30"/>
                  <torznab:attr name="peers" value="4"/>
                </item>
                <item>
                  <title>Regular Nature Movie 2024 1080p</title>
                  <torznab:attr name="infohash" value="4444444444444444444444444444444444444444"/>
                  <torznab:attr name="category" value="2000"/>
                  <torznab:attr name="seeders" value="90"/>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        server.enqueue(MockResponse().setBody(torznabBody))
        server.enqueue(MockResponse().setBody(torznabBody))
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val provider = TheRarBgProvider(HardenedNetworkClient(DohProvider.System), baseUrl = base)

            val adultHits = provider.search(
                "studio",
                SearchCategory.All,
                SearchRequestOptions(hideAdultContent = false, adultOnly = true),
            )
            val adultReq = server.takeRequest()
            assertTrue("Expected cat=6000 in adultOnly mode, got ${adultReq.path}", adultReq.path?.contains("cat=6000") == true)
            assertEquals(1, adultHits.size)
            assertEquals(SearchCategory.Adult, adultHits.first().category)

            val safeHits = provider.search(
                "nature",
                SearchCategory.Movies,
                SearchRequestOptions(hideAdultContent = true, adultOnly = false),
            )
            val safeReq = server.takeRequest()
            assertTrue("Expected cat=2000 in Movies mode, got ${safeReq.path}", safeReq.path?.contains("cat=2000") == true)
            assertEquals(1, safeHits.size)
            assertEquals(SearchCategory.Movies, safeHits.first().category)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun disabledAdultProviderIdsExcludesSelectedProviderOnlyInAdultMode() = runTest {
        var tpbCalls = 0
        var solidCalls = 0

        val tpb = object : TorrentSearchProvider {
            override val info = SearchProviderInfo(
                id = "thepiratebay",
                name = "ThePirateBay",
                url = "https://thepiratebay.org",
                categories = setOf(SearchCategory.Movies, SearchCategory.Adult),
                supportsAdultContent = true,
                hasStrictAdultCategory = true,
            )

            override suspend fun search(query: String, category: SearchCategory) = emptyList<TorrentSearchResult>()

            override suspend fun search(
                query: String,
                category: SearchCategory,
                options: SearchRequestOptions,
            ): List<TorrentSearchResult> {
                tpbCalls++
                return listOf(
                    SearchUtils.makeResult(
                        providerId = info.id,
                        providerName = info.name,
                        title = "TPB Release 2024 1080p",
                        magnetUri = SearchUtils.buildMagnet("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "TPB"),
                        seeders = 50,
                        category = if (options.adultOnly) SearchCategory.Adult else SearchCategory.Movies,
                    ),
                )
            }
        }

        val solid = object : TorrentSearchProvider {
            override val info = SearchProviderInfo(
                id = "solidtorrents",
                name = "SolidTorrents",
                url = "https://solidtorrents.to",
                categories = setOf(SearchCategory.Movies, SearchCategory.Adult),
                supportsAdultContent = true,
                hasStrictAdultCategory = true,
            )

            override suspend fun search(query: String, category: SearchCategory) = emptyList<TorrentSearchResult>()

            override suspend fun search(
                query: String,
                category: SearchCategory,
                options: SearchRequestOptions,
            ): List<TorrentSearchResult> {
                solidCalls++
                return listOf(
                    SearchUtils.makeResult(
                        providerId = info.id,
                        providerName = info.name,
                        title = "Solid Release 2024 1080p",
                        magnetUri = SearchUtils.buildMagnet("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "Solid"),
                        seeders = 60,
                        category = if (options.adultOnly) SearchCategory.Adult else SearchCategory.Movies,
                    ),
                )
            }
        }

        val service = SearchService(listOf(tpb, solid))

        val adultBatch = service.searchStreaming(
            query = "studio",
            category = SearchCategory.All,
            enabledProviderIds = setOf("thepiratebay", "solidtorrents"),
            torznabConfigs = emptyList(),
            languageFilter = SearchLanguageFilter.AllLanguages,
            hideAdultContent = false,
            adultOnly = true,
            disabledAdultProviderIds = setOf("thepiratebay"),
        ).toList().last()

        assertEquals(0, tpbCalls)
        assertEquals(1, solidCalls)
        assertEquals(listOf("solidtorrents"), adultBatch.results.map { it.providerId })

        tpbCalls = 0
        solidCalls = 0

        val moviesBatch = service.searchStreaming(
            query = "studio",
            category = SearchCategory.Movies,
            enabledProviderIds = setOf("thepiratebay", "solidtorrents"),
            torznabConfigs = emptyList(),
            languageFilter = SearchLanguageFilter.AllLanguages,
            hideAdultContent = false,
            adultOnly = false,
            disabledAdultProviderIds = setOf("thepiratebay"),
        ).toList().last()

        assertEquals(1, tpbCalls)
        assertEquals(1, solidCalls)
        assertEquals(setOf("thepiratebay", "solidtorrents"), moviesBatch.results.map { it.providerId }.toSet())
    }

    @Test
    fun explicitSortOrderIsHonoredWithinEachLanguageTierWhenPrioritizingLatino() {
        val latinoLow = SearchUtils.makeResult(
            providerId = "knaben",
            providerName = "Knaben",
            title = "Movie.2025.1080p.Latino",
            magnetUri = SearchUtils.buildMagnet("4444444444444444444444444444444444444444", "LatinoLow"),
            seeders = 10,
        )
        val latinoHigh = SearchUtils.makeResult(
            providerId = "knaben",
            providerName = "Knaben",
            title = "Movie.2025.1080p.Latino",
            magnetUri = SearchUtils.buildMagnet("5555555555555555555555555555555555555555", "LatinoHigh"),
            seeders = 50,
        )
        val otherHigh = SearchUtils.makeResult(
            providerId = "yts",
            providerName = "YTS",
            title = "Movie.2025.1080p.WEB-DL",
            magnetUri = SearchUtils.buildMagnet("6666666666666666666666666666666666666666", "OtherHigh"),
            seeders = 300,
        )
        val otherLow = SearchUtils.makeResult(
            providerId = "yts",
            providerName = "YTS",
            title = "Movie.2025.1080p.WEB-DL",
            magnetUri = SearchUtils.buildMagnet("7777777777777777777777777777777777777777", "OtherLow"),
            seeders = 100,
        )

        val sorted = SearchService.applyLanguageFilterAndSort(
            listOf(latinoLow, otherHigh, otherLow, latinoHigh),
            SearchSortOrder.SeedersDesc,
            SearchLanguageFilter.PrioritizeLatino,
        )

        assertEquals(
            listOf(latinoHigh.id, latinoLow.id, otherHigh.id, otherLow.id),
            sorted.map { it.id },
        )
    }

    @Test
    fun bestPlayabilityPrioritizeLatinoGroupsByLanguageTierThenRanksVerifiedFlowWithinTier() {
        val hashUntestedLatino = "1111111111111111111111111111111111111111"
        val hashVerifiedOther = "2222222222222222222222222222222222222222"
        val hashVerifiedLatino = "3333333333333333333333333333333333333333"

        val untestedLatino = SearchUtils.makeResult(
            providerId = "knaben",
            providerName = "Knaben",
            title = "Movie.2025.1080p.WEB-DL.Latino",
            magnetUri = SearchUtils.buildMagnet(hashUntestedLatino, "UntestedLatino"),
            sizeBytes = 2L * 1024L * 1024L * 1024L,
            seeders = 40,
            peers = 4,
            category = SearchCategory.Movies,
        )
        val verifiedOther = SearchUtils.makeResult(
            providerId = "yts",
            providerName = "YTS",
            title = "Movie.2025.1080p.WEB-DL",
            magnetUri = SearchUtils.buildMagnet(hashVerifiedOther, "VerifiedOther"),
            sizeBytes = 2L * 1024L * 1024L * 1024L,
            seeders = 25,
            peers = 4,
            category = SearchCategory.Movies,
        )
        val verifiedLatino = SearchUtils.makeResult(
            providerId = "knaben",
            providerName = "Knaben",
            title = "Movie.2025.1080p.WEB-DL.Latino",
            magnetUri = SearchUtils.buildMagnet(hashVerifiedLatino, "VerifiedLatino"),
            sizeBytes = 2L * 1024L * 1024L * 1024L,
            seeders = 20,
            peers = 4,
            category = SearchCategory.Movies,
        )

        val probes = mapOf(
            hashVerifiedOther to SwarmProbeResult(
                infoHash = hashVerifiedOther,
                ttfmMs = 600L,
                measuredDownloadBps = 2_500_000L,
                activePeers = 10,
                connectedSeeders = 8,
            ),
            hashVerifiedLatino to SwarmProbeResult(
                infoHash = hashVerifiedLatino,
                ttfmMs = 700L,
                measuredDownloadBps = 2_000_000L,
                activePeers = 8,
                connectedSeeders = 6,
            ),
        )

        val (sorted, _) = SearchService.evaluatePlayabilityAndSort(
            results = listOf(untestedLatino, verifiedOther, verifiedLatino),
            sortOrder = SearchSortOrder.BestPlayability,
            languageFilter = SearchLanguageFilter.PrioritizeLatino,
            probeResultsByHash = probes,
        )

        assertEquals(
            listOf(verifiedLatino.id, untestedLatino.id, verifiedOther.id),
            sorted.map { it.id },
        )
    }

    @Test
    fun languageRulesDelegatedToRankerKeepStrictFiltersAndTierOrder() {
        // Cambio de diseño: LanguageRules/SearchRanker son la fuente única de aceptación y tier.
        // OnlyLatino acepta Latino y SpanishGeneric (§8.1), y SpanishAll acepta Latino/Castellano/SpanishGeneric.
        // Ni uno ni otro aceptan SubSpanish/Unknown.
        fun item(hash: Char, tag: AudioLanguageTag, sizeBytes: Long? = null): TorrentSearchResult =
            SearchUtils.makeResult(
                providerId = "knaben",
                providerName = "Knaben",
                title = "Movie.2025.1080p.WEB-DL",
                magnetUri = SearchUtils.buildMagnet(hash.toString().repeat(40), "Movie"),
                seeders = 10,
                sizeBytes = sizeBytes,
            ).copy(languageTag = tag)

        val latino = item('1', AudioLanguageTag.Latino)
        val castellano = item('2', AudioLanguageTag.Castellano)
        val spanishGeneric = item('3', AudioLanguageTag.SpanishGeneric)
        val sub = item('4', AudioLanguageTag.SubSpanish)
        val unknown = item('5', AudioLanguageTag.Unknown)
        val all = listOf(unknown, sub, spanishGeneric, castellano, latino)

        assertEquals(
            setOf(latino.id, spanishGeneric.id),
            SearchService.applyLanguageFilterAndSort(all, SearchSortOrder.SeedersDesc, SearchLanguageFilter.OnlyLatino)
                .map { it.id }.toSet(),
        )
        assertEquals(
            setOf(latino.id, castellano.id, spanishGeneric.id),
            SearchService.applyLanguageFilterAndSort(all, SearchSortOrder.SeedersDesc, SearchLanguageFilter.SpanishAll)
                .map { it.id }.toSet(),
        )

        // Tiers: Latino > Castellano > Español genérico > SubSpanish, con PrioritizeLatino.
        val prioritized = SearchService.applyLanguageFilterAndSort(
            listOf(sub, castellano, latino),
            SearchSortOrder.NewestDesc,
            SearchLanguageFilter.PrioritizeLatino,
        )
        assertEquals(listOf(latino.id, castellano.id, sub.id), prioritized.map { it.id })

        // El orden elegido (tamaño) se respeta dentro de cada tier.
        val bigLatino = item('6', AudioLanguageTag.Latino, sizeBytes = 2_000_000_000L)
        val smallLatino = item('7', AudioLanguageTag.Latino, sizeBytes = 500_000_000L)
        val bySize = SearchService.applyLanguageFilterAndSort(
            listOf(castellano, smallLatino, bigLatino),
            SearchSortOrder.SizeDesc,
            SearchLanguageFilter.PrioritizeLatino,
        )
        assertEquals(listOf(bigLatino.id, smallLatino.id, castellano.id), bySize.map { it.id })

        // Deduplicación: gana la etiqueta de mejor tier y su confianza viaja con ella.
        val sameHash = "f".repeat(40)
        val weak = SearchUtils.makeResult(
            providerId = "knaben",
            providerName = "Knaben",
            title = "Movie.2025.1080p.WEB-DL",
            magnetUri = SearchUtils.buildMagnet(sameHash, "Movie"),
            seeders = 50,
        ).copy(languageTag = AudioLanguageTag.Unknown, languageConfidence = 0.4)
        val strong = SearchUtils.makeResult(
            providerId = "yts",
            providerName = "YTS",
            title = "Movie.2025.1080p.WEB-DL.Latino",
            magnetUri = SearchUtils.buildMagnet(sameHash, "Movie"),
            seeders = 10,
        ).copy(languageTag = AudioLanguageTag.Latino, languageConfidence = 0.97)
        val merged = SearchService.deduplicateResults(listOf(weak, strong)).single()
        assertEquals(AudioLanguageTag.Latino, merged.languageTag)
        assertEquals(0.97, merged.languageConfidence, 0.0)
    }
}
