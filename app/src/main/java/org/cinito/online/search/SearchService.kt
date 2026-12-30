package org.cinito.online.search

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.cinito.online.metadata.MediaKind
import org.cinito.online.metadata.MediaTitleParser
import org.cinito.online.network.HardenedNetworkClient
import org.cinito.online.network.NetworkSafety
import org.cinito.online.search.core.LanguageRules
import org.cinito.online.search.core.ProviderLanguageProfiles
import org.cinito.online.search.core.SearchEmptyReason
import org.cinito.online.search.core.SearchRanker
import org.cinito.online.search.core.SearchRequest
import java.util.concurrent.ConcurrentHashMap

enum class SearchSortOrder(val label: String) {
    BestPlayability("Mejor para reproducir"),
    SeedersDesc("Más seeders"),
    NewestDesc("Más recientes"),
    SizeDesc("Mayor tamaño"),
    SizeAsc("Menor tamaño"),
    TitleAsc("Título A-Z"),
}

/** Timeout de proveedor; su mensaje es el texto visible para el usuario. */
class ProviderTimeoutException(message: String) : RuntimeException(message)

/** Respuesta de proveedor que no pudo interpretarse. */
class ProviderParseException(message: String, cause: Throwable?) : RuntimeException(message, cause)

/** Resumen visible de un fallo de proveedor: clase y mensaje reales, con URLs redactadas. */
internal fun failureSummary(e: Throwable): String =
    if (e is ProviderTimeoutException) {
        e.message.orEmpty()
    } else {
        NetworkSafety.redactUrl("${e::class.simpleName}: ${e.message}")
    }

/** Clase, mensaje y cadena de causas (hasta [maxLevels] niveles) para logs. */
internal fun describeThrowable(e: Throwable, maxLevels: Int = 3): String {
    val parts = ArrayList<String>(maxLevels)
    var cur: Throwable? = e
    while (cur != null && parts.size < maxLevels) {
        val t: Throwable = cur
        parts += "${t::class.simpleName}: ${NetworkSafety.redactUrl(t.message.toString())}"
        cur = t.cause
    }
    return parts.joinToString(" <- causa: ")
}

data class ProviderFailure(
    val providerId: String,
    val providerName: String,
    val message: String,
)

data class SearchBatchUpdate(
    val results: List<TorrentSearchResult>,
    val completedProviders: Int,
    val totalProviders: Int,
    val failures: List<ProviderFailure>,
    val isFinished: Boolean,
    val resolvedContext: SearchTitleResolution? = null,
    /** Causa visible cuando [results] está vacío y la búsqueda terminó. */
    val emptyReason: SearchEmptyReason? = null,
)

class SearchService(
    private val builtinProviders: List<TorrentSearchProvider>,
    private val torznabFactory: (TorznabConfig) -> TorrentSearchProvider = {
        throw IllegalStateException("Torznab factory not provided")
    },
    private val titleResolver: (suspend (String, SearchCategory) -> SearchTitleResolution?)? = null,
    private val perProviderTimeoutMs: Long = 12_000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private data class ProviderHealth(
        val consecutiveFailures: Int = 0,
        val openUntilMs: Long = 0L,
        val ewmaLatencyMs: Double = 0.0,
    )

    private val providerHealth = ConcurrentHashMap<String, ProviderHealth>()

    private fun isCircuitOpen(providerId: String): Boolean {
        val h = providerHealth[providerId] ?: return false
        return h.consecutiveFailures >= CIRCUIT_FAILURE_THRESHOLD && clockMs() < h.openUntilMs
    }

    private fun adaptiveTimeoutMs(providerId: String): Long {
        val ewma = providerHealth[providerId]?.ewmaLatencyMs ?: 0.0
        if (ewma <= 0.0) return perProviderTimeoutMs
        return (ewma * 2.5).toLong().coerceIn(MIN_ADAPTIVE_TIMEOUT_MS, perProviderTimeoutMs)
    }

    private fun recordProviderOutcome(providerId: String, success: Boolean, elapsedMs: Long) {
        var transition: String? = null
        providerHealth.compute(providerId) { _, prev ->
            val cur = prev ?: ProviderHealth()
            if (success) {
                if (cur.consecutiveFailures >= CIRCUIT_FAILURE_THRESHOLD) {
                    transition = "circuit CLOSED provider=$providerId tras failures=${cur.consecutiveFailures}"
                }
                val nextEwma = if (cur.ewmaLatencyMs <= 0.0) {
                    elapsedMs.toDouble()
                } else {
                    0.35 * elapsedMs + 0.65 * cur.ewmaLatencyMs
                }
                ProviderHealth(consecutiveFailures = 0, openUntilMs = 0L, ewmaLatencyMs = nextEwma)
            } else {
                val failures = cur.consecutiveFailures + 1
                val openUntil = if (failures >= CIRCUIT_FAILURE_THRESHOLD) {
                    transition = "circuit OPEN provider=$providerId failures=$failures cooldownMs=$CIRCUIT_COOLDOWN_MS"
                    clockMs() + CIRCUIT_COOLDOWN_MS
                } else {
                    0L
                }
                cur.copy(consecutiveFailures = failures, openUntilMs = openUntil)
            }
        }
        transition?.let { msg ->
            if (msg.startsWith("circuit OPEN")) Log.w(TAG, msg) else Log.d(TAG, msg)
        }
    }
    constructor(
        network: HardenedNetworkClient,
        titleResolver: (suspend (String, SearchCategory) -> SearchTitleResolution?)? = null,
    ) : this(
        builtinProviders = listOf(
            TorrentioProvider(network),
            KnabenProvider(network),
            ThePirateBayProvider(network),
            SolidTorrentsProvider(network),
            LimeTorrentsProvider(network),
            BitSearchProvider(network),
            TorrentsCsvProvider(network),
            YtsProvider(network),
            NyaaProvider(network),
            SukebeiProvider(network),
            TheRarBgProvider(network),
            InternetArchiveProvider(network),
            SubsPleaseProvider(network),
        ),
        torznabFactory = { cfg -> TorznabSearchProvider(cfg, network) },
        titleResolver = titleResolver,
    )

    /** Resultados por índice de query. Lo ya escrito sobrevive a la cancelación por timeout. */
    private class QuerySlots(size: Int) {
        private val lock = Any()
        private val slots = arrayOfNulls<List<TorrentSearchResult>>(size)

        fun put(index: Int, hits: List<TorrentSearchResult>) = synchronized(lock) { slots[index] = hits }

        fun snapshot(): List<TorrentSearchResult> = synchronized(lock) { slots.filterNotNull().flatten() }
    }

    /** Resultado de un proveedor: lo recuperado (parcial o completo) y el fallo si lo hubo. */
    private class ProviderRun(val results: List<TorrentSearchResult>, val error: Throwable?)

    /**
     * Ejecuta las queries de un proveedor. Un fallo de una query no cancela las demás.
     * Solo falla si todas fallan; en ese caso relanza el primer error.
     */
    private suspend fun searchQueries(
        provider: TorrentSearchProvider,
        queries: List<String>,
        category: SearchCategory,
        options: SearchRequestOptions,
        slots: QuerySlots,
    ): List<TorrentSearchResult> = supervisorScope {
        val outcomes = queries.mapIndexed { index, q ->
            async {
                try {
                    val hits = provider.search(q, category, options)
                    slots.put(index, hits)
                    Result.success(hits)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "query fallo provider=${provider.info.id} ${describeThrowable(e)}", e)
                    Result.failure(e)
                }
            }
        }.awaitAll()
        if (outcomes.isNotEmpty() && outcomes.all { it.isFailure }) {
            throw outcomes.first { it.isFailure }.exceptionOrNull()!!
        }
        outcomes.flatMap { it.getOrNull().orEmpty() }
    }

    /**
     * Sin categoría garantizada por el proveedor, la categoría se infiere del título.
     * Adult y All no filtran; Other tampoco (no hay regla definida para ella).
     */
    private fun matchesCategoryByTitle(category: SearchCategory, title: String): Boolean {
        val parsed = MediaTitleParser.parse(title)
        return when (category) {
            SearchCategory.Movies -> parsed.kind == MediaKind.MOVIE || parsed.kind == MediaKind.OTHER
            SearchCategory.Series -> parsed.kind == MediaKind.SERIES || parsed.season != null || parsed.episode != null
            SearchCategory.Anime -> parsed.kind == MediaKind.ANIME
            SearchCategory.All, SearchCategory.Other, SearchCategory.Adult -> true
        }
    }

    /** Filtros por resultado de un proveedor: adulto y, si no reporta categoría, categoría por título. */
    private fun applyProviderPolicies(
        results: List<TorrentSearchResult>,
        provider: TorrentSearchProvider,
        category: SearchCategory,
        effectiveAdultOnly: Boolean,
        hideAdultContent: Boolean,
    ): List<TorrentSearchResult> {
        val adultFiltered = when {
            effectiveAdultOnly && !provider.info.hasStrictAdultCategory ->
                results.filter {
                    it.category == SearchCategory.Adult || SearchUtils.isAdultContent(it.title, it.description)
                }
            effectiveAdultOnly -> results
            hideAdultContent -> results.filterNot { SearchUtils.isAdultContent(it.title, it.description) }
            else -> results
        }
        if (provider.info.reportsCategory || effectiveAdultOnly) return adultFiltered
        return adultFiltered.filter { matchesCategoryByTitle(category, it.title) }
    }

    fun allBuiltinInfos(): List<SearchProviderInfo> = builtinProviders.map { it.info }

    fun activeProviders(
        enabledProviderIds: Set<String>,
        torznabConfigs: List<TorznabConfig>,
    ): List<TorrentSearchProvider> {
        val enabledBuiltin = builtinProviders.filter { it.info.id in enabledProviderIds }
        val torznab = torznabConfigs.map(torznabFactory)
        return enabledBuiltin + torznab
    }

    suspend fun enrichResultDetails(
        result: TorrentSearchResult,
        torznabConfigs: List<TorznabConfig> = emptyList(),
    ): TorrentSearchResult {
        val provider = (builtinProviders + torznabConfigs.map(torznabFactory))
            .find { it.info.id == result.providerId }
            ?: return result
        return try {
            withTimeoutOrNull(6_000L) { provider.enrichResult(result) } ?: result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "enrich fallo provider=${provider.info.id} ${describeThrowable(e)}", e)
            result
        }
    }

    /** Firma con parámetros sueltos. Construye un [SearchRequest] y delega en la firma nueva. */
    fun searchStreaming(
        query: String,
        category: SearchCategory,
        enabledProviderIds: Set<String>,
        torznabConfigs: List<TorznabConfig>,
        sortOrder: SearchSortOrder = SearchSortOrder.SeedersDesc,
        languageFilter: SearchLanguageFilter = SearchLanguageFilter.PrioritizeLatino,
        alternateQuery: String? = null,
        imdbId: String? = null,
        seasonHint: Int? = null,
        episodeHint: Int? = null,
        skipTitleResolution: Boolean = false,
        broadGeneralSearch: Boolean = false,
        hideAdultContent: Boolean = true,
        adultOnly: Boolean = false,
        disabledAdultProviderIds: Set<String> = emptySet(),
    ): Flow<SearchBatchUpdate> = searchStreaming(
        request = SearchRequest(
            query = query,
            category = category,
            sortOrder = sortOrder,
            languageFilter = languageFilter,
            alternateQuery = alternateQuery,
            imdbId = imdbId,
            season = seasonHint,
            episode = episodeHint,
            skipTitleResolution = skipTitleResolution,
            broadGeneralSearch = broadGeneralSearch,
            hideAdultContent = hideAdultContent,
            adultOnly = adultOnly,
            disabledAdultProviderIds = disabledAdultProviderIds,
        ),
        enabledProviderIds = enabledProviderIds,
        torznabConfigs = torznabConfigs,
    )

    /**
     * Búsqueda en streaming. Emite lotes parciales; el último tiene isFinished = true y,
     * si no hay resultados, la causa en emptyReason.
     */
    fun searchStreaming(
        request: SearchRequest,
        enabledProviderIds: Set<String>,
        torznabConfigs: List<TorznabConfig>,
    ): Flow<SearchBatchUpdate> = channelFlow {
        val query = request.query
        val category = request.category
        val sortOrder = request.sortOrder
        val languageFilter = request.languageFilter
        val alternateQuery = request.alternateQuery
        val imdbId = request.imdbId
        val seasonHint = request.season
        val episodeHint = request.episode
        val skipTitleResolution = request.skipTitleResolution
        val broadGeneralSearch = request.broadGeneralSearch
        val hideAdultContent = request.hideAdultContent
        val adultOnly = request.adultOnly
        val disabledAdultProviderIds = request.disabledAdultProviderIds
        val rawServerQuery = request.rawServerQuery
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            send(
                SearchBatchUpdate(
                    results = emptyList(),
                    completedProviders = 0,
                    totalProviders = 0,
                    failures = emptyList(),
                    isFinished = true,
                    emptyReason = SearchEmptyReason.NoHits,
                ),
            )
            return@channelFlow
        }

        val effectiveAdultOnly = !hideAdultContent && (adultOnly || category == SearchCategory.Adult)
        val effectiveSkipTitleResolution = skipTitleResolution || effectiveAdultOnly
        val parsedQuery = MediaTitleParser.parse(trimmed)
        val resolved = if (!effectiveSkipTitleResolution && (imdbId.isNullOrBlank() || alternateQuery.isNullOrBlank())) {
            withTimeoutOrNull(3_200L) {
                try {
                    titleResolver?.invoke(trimmed, category)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "resolución de título fallo ${describeThrowable(e)}", e)
                    null
                }
            }
        } else {
            null
        }

        val effectiveImdbId = imdbId?.trim()?.takeIf { it.startsWith("tt") }
            ?: resolved?.imdbId?.takeIf { it.startsWith("tt") }
            ?: trimmed.takeIf { it.startsWith("tt") && it.drop(2).all(Char::isDigit) }

        val effectiveAlternate = alternateQuery?.trim()?.takeIf { it.isNotBlank() }
            ?: resolved?.originalTitle?.takeIf { it.isNotBlank() }

        val resolutionBanner = resolved ?: if (effectiveAlternate != null || effectiveImdbId != null) {
            SearchTitleResolution(
                displayTitle = trimmed,
                originalTitle = effectiveAlternate,
                year = parsedQuery.year,
                imdbId = effectiveImdbId,
            )
        } else {
            null
        }

        val enabledList = activeProviders(enabledProviderIds, torznabConfigs)
        val categoryList = enabledList.filter {
            if (effectiveAdultOnly) {
                it.info.supportsAdultContent && it.info.id !in disabledAdultProviderIds
            } else {
                category == SearchCategory.All || category in it.info.categories
            }
        }
        val languageList = categoryList.filter {
            effectiveAdultOnly ||
                (
                    rawServerQuery ||
                    (
                        (languageFilter != SearchLanguageFilter.OnlyLatino || it.info.supportsNonEnglishQueries || it.info.isTorznab) &&
                            !ProviderLanguageProfiles.excluded(it.info.id, languageFilter)
                    )
                )
        }
        val providers = languageList.filter { provider ->
            !provider.info.requiresImdbSearch || effectiveImdbId != null
        }

        if (providers.isEmpty()) {
            // Causa del primer filtro que dejó la lista vacía.
            val reason = when {
                enabledList.isEmpty() -> SearchEmptyReason.NoProviderEnabled
                categoryList.isEmpty() -> SearchEmptyReason.NoProviderForCategory
                languageList.isEmpty() -> SearchEmptyReason.NoProviderForLanguage
                else -> SearchEmptyReason.NoProviderForImdb
            }
            send(
                SearchBatchUpdate(
                    results = emptyList(),
                    completedProviders = 0,
                    totalProviders = 0,
                    failures = emptyList(),
                    isFinished = true,
                    resolvedContext = resolutionBanner,
                    emptyReason = reason,
                ),
            )
            return@channelFlow
        }

        val mutex = Mutex()
        val aggregated = mutableListOf<TorrentSearchResult>()
        val failures = mutableListOf<ProviderFailure>()
        var doneCount = 0

        val effectiveQueryLangFilter = if (effectiveAdultOnly || rawServerQuery) SearchLanguageFilter.AllLanguages else languageFilter
        val requestOptions = SearchRequestOptions(
            broadGeneralSearch = broadGeneralSearch,
            hideAdultContent = if (effectiveAdultOnly) false else hideAdultContent,
            adultOnly = effectiveAdultOnly,
            languageFilter = effectiveQueryLangFilter,
        )

        // Emite el snapshot actual. Llamar con [mutex] tomado.
        suspend fun publishSnapshot() {
            val snapshot = applyLanguageFilterAndSort(
                results = deduplicateResults(aggregated),
                sortOrder = sortOrder,
                languageFilter = effectiveQueryLangFilter,
            )
            val finished = doneCount >= providers.size
            val emptyReason = when {
                !finished || snapshot.isNotEmpty() -> null
                failures.size >= providers.size -> SearchEmptyReason.AllProvidersFailed
                else -> SearchEmptyReason.NoHits
            }
            send(
                SearchBatchUpdate(
                    results = snapshot,
                    completedProviders = doneCount,
                    totalProviders = providers.size,
                    failures = failures.toList(),
                    isFinished = finished,
                    resolvedContext = resolutionBanner,
                    emptyReason = emptyReason,
                ),
            )
        }

        coroutineScope {
            providers.map { provider ->
                async {
                    if (isCircuitOpen(provider.info.id)) {
                        Log.d(
                            TAG,
                            "skip provider=${provider.info.id} circuit=open failures=${providerHealth[provider.info.id]?.consecutiveFailures}",
                        )
                        mutex.withLock {
                            doneCount++
                            failures.add(
                                ProviderFailure(
                                    providerId = provider.info.id,
                                    providerName = provider.info.name,
                                    message = "Pausa temporal tras fallos repetidos",
                                ),
                            )
                            publishSnapshot()
                        }
                        return@async
                    }
                    val startedAt = clockMs()
                    val timeoutMs = adaptiveTimeoutMs(provider.info.id)
                    val profileBase = effectiveAlternate?.trim()?.takeIf { it.isNotBlank() }
                        ?: trimmed.substringBefore(':').trim().ifBlank { trimmed }
                    val queriesForProvider = if (rawServerQuery) {
                        listOf(trimmed)
                    } else ProviderLanguageProfiles.queries(
                        provider.info.id,
                        effectiveQueryLangFilter,
                        profileBase,
                    )?.take(provider.info.maxQueriesPerSearch.coerceAtLeast(1)) ?: buildQueriesForProvider(
                        primary = trimmed,
                        alternate = effectiveAlternate,
                        languageFilter = effectiveQueryLangFilter,
                        supportsNonEnglish = provider.info.supportsNonEnglishQueries || provider.info.isTorznab,
                        maxQueries = provider.info.maxQueriesPerSearch,
                    )
                    Log.d(TAG, "start provider=${provider.info.id} queries=${queriesForProvider.size} timeoutMs=$timeoutMs")
                    val slots = QuerySlots(queriesForProvider.size)
                    var phase = "init"
                    // Timeout: se conservan los resultados de las queries ya completadas (parciales).
                    val outcome: ProviderRun = try {
                        val hits = withTimeoutOrNull(timeoutMs) {
                            if (provider.info.supportsImdbSearch && effectiveImdbId != null && !effectiveAdultOnly) {
                                phase = "imdb"
                                val imdbHits = provider.searchByImdb(
                                    imdbId = effectiveImdbId,
                                    category = category,
                                    season = seasonHint ?: parsedQuery.season,
                                    episode = episodeHint ?: parsedQuery.episode,
                                    mediaTypeHint = resolved?.mediaType,
                                    options = requestOptions,
                                )
                                if (imdbHits.isNotEmpty() || provider.info.requiresImdbSearch) {
                                    imdbHits
                                } else {
                                    phase = "text"
                                    searchQueries(provider, queriesForProvider, category, requestOptions, slots)
                                }
                            } else {
                                phase = "text"
                                searchQueries(provider, queriesForProvider, category, requestOptions, slots)
                            }
                        }
                        if (hits != null) {
                            ProviderRun(results = hits, error = null)
                        } else {
                            val partial = slots.snapshot()
                            ProviderRun(
                                results = partial,
                                error = ProviderTimeoutException(
                                    "Timeout (${timeoutMs / 1000}s) en fase $phase; ${partial.size} resultados parciales",
                                ),
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        ProviderRun(results = slots.snapshot(), error = e)
                    }
                    val elapsedMs = (clockMs() - startedAt).coerceAtLeast(1L)
                    val error = outcome.error
                    if (error == null) {
                        Log.d(TAG, "ok provider=${provider.info.id} results=${outcome.results.size} elapsedMs=$elapsedMs")
                    } else {
                        Log.w(
                            TAG,
                            "fail provider=${provider.info.id} fase=$phase elapsedMs=$elapsedMs ${describeThrowable(error)}",
                            error,
                        )
                    }
                    recordProviderOutcome(
                        providerId = provider.info.id,
                        success = error == null,
                        elapsedMs = elapsedMs,
                    )
                    mutex.withLock {
                        doneCount++
                        aggregated.addAll(
                            applyProviderPolicies(
                                results = outcome.results,
                                provider = provider,
                                category = category,
                                effectiveAdultOnly = effectiveAdultOnly,
                                hideAdultContent = hideAdultContent,
                            ),
                        )
                        if (error != null) {
                            failures.add(
                                ProviderFailure(
                                    providerId = provider.info.id,
                                    providerName = provider.info.name,
                                    message = failureSummary(error),
                                ),
                            )
                        }
                        publishSnapshot()
                    }
                }
            }.awaitAll()
        }
    }

    companion object {
        private const val TAG = "SearchService"
        private const val CIRCUIT_FAILURE_THRESHOLD = 2
        private const val CIRCUIT_COOLDOWN_MS = 120_000L
        private const val MIN_ADAPTIVE_TIMEOUT_MS = 3_500L
        private val EXPLICIT_LANG_TOKEN = Regex("""(?i)\b(latino|lat|castellano|espa[nñ]ol|espanol|dual|vose|sub)\b""")
        private val TRAILING_YEAR_REGEX = Regex("""\s+(?:19|20)\d{2}$""")

        private fun stripYearAndColons(input: String): String =
            TRAILING_YEAR_REGEX.replace(input, "")
                .replace(':', ' ')
                .replace(Regex("""\s{2,}"""), " ")
                .trim()

        fun buildQueriesForProvider(
            primary: String,
            alternate: String?,
            languageFilter: SearchLanguageFilter,
            supportsNonEnglish: Boolean,
            maxQueries: Int = 3,
        ): List<String> {
            val cleanPrimary = primary.trim()
            val strippedBase = cleanPrimary.substringBefore(':').trim()
                .takeIf { it.isNotBlank() && !it.equals(cleanPrimary, ignoreCase = true) }
            val cleanAlt = alternate?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals(cleanPrimary, ignoreCase = true) }

            val hasTrailingYear = TRAILING_YEAR_REGEX.containsMatchIn(cleanPrimary) ||
                (cleanAlt != null && TRAILING_YEAR_REGEX.containsMatchIn(cleanAlt))

            if (!supportsNonEnglish) {
                val base = cleanAlt ?: strippedBase ?: cleanPrimary
                val candidate = if (hasTrailingYear) stripYearAndColons(base).ifBlank { base } else base
                return listOf(candidate).take(1)
            }

            val bestGlobal = cleanAlt ?: strippedBase ?: cleanPrimary
            val cleanPrimaryNoYear = stripYearAndColons(cleanPrimary).ifBlank { cleanPrimary }
            val bestNoYear = stripYearAndColons(cleanAlt ?: strippedBase ?: cleanPrimary).ifBlank { bestGlobal }
            val hasLangKeyword = EXPLICIT_LANG_TOKEN.containsMatchIn(cleanPrimary)
            val ordered = LinkedHashSet<String>()

            if (hasTrailingYear) {
                when (languageFilter) {
                    SearchLanguageFilter.OnlyLatino -> {
                        if (hasLangKeyword) {
                            ordered += cleanPrimary
                            if (!cleanPrimaryNoYear.equals(cleanPrimary, ignoreCase = true)) {
                                ordered += cleanPrimaryNoYear
                            }
                            if (cleanAlt != null && EXPLICIT_LANG_TOKEN.containsMatchIn(cleanAlt)) {
                                ordered += cleanAlt
                            }
                        } else {
                            ordered += "$bestNoYear Latino"
                            if (!cleanPrimaryNoYear.equals(bestNoYear, ignoreCase = true)) {
                                ordered += "$cleanPrimaryNoYear Latino"
                            }
                            ordered += "$bestNoYear Dual"
                        }
                    }
                    SearchLanguageFilter.PrioritizeLatino -> {
                        if (!hasLangKeyword) {
                            ordered += "$bestNoYear Latino"
                        }
                        ordered += bestGlobal
                        if (!cleanPrimaryNoYear.equals(bestNoYear, ignoreCase = true)) {
                            ordered += "$cleanPrimaryNoYear Latino"
                        }
                        ordered += bestNoYear
                        if (!cleanPrimaryNoYear.equals(bestNoYear, ignoreCase = true)) {
                            ordered += cleanPrimaryNoYear
                        }
                    }
                    SearchLanguageFilter.SpanishAll -> {
                        if (!hasLangKeyword) {
                            ordered += "$bestNoYear Latino"
                            ordered += "$bestNoYear Español"
                        }
                        ordered += bestNoYear
                        ordered += bestGlobal
                    }
                    SearchLanguageFilter.AllLanguages -> {
                        ordered += bestGlobal
                        ordered += bestNoYear
                        if (!cleanPrimaryNoYear.equals(bestNoYear, ignoreCase = true)) {
                            ordered += cleanPrimaryNoYear
                        }
                    }
                }
                return ordered.take(maxQueries.coerceAtLeast(1))
            }

            when (languageFilter) {
                SearchLanguageFilter.OnlyLatino -> {
                    if (hasLangKeyword) {
                        ordered += cleanPrimary
                        if (cleanAlt != null) ordered += cleanAlt
                    } else {
                        ordered += "$bestGlobal Latino"
                        if (!cleanPrimary.equals(bestGlobal, ignoreCase = true)) ordered += "$cleanPrimary Latino"
                        ordered += "$bestGlobal Dual"
                    }
                }
                SearchLanguageFilter.PrioritizeLatino -> {
                    if (!hasLangKeyword) {
                        ordered += "$bestGlobal Latino"
                    }
                    ordered += bestGlobal
                    if (!cleanPrimary.equals(bestGlobal, ignoreCase = true)) {
                        ordered += "$cleanPrimary Latino"
                    }
                    if (strippedBase != null && !strippedBase.equals(bestGlobal, ignoreCase = true)) {
                        ordered += strippedBase
                    }
                    ordered += cleanPrimary
                }
                SearchLanguageFilter.SpanishAll -> {
                    if (!hasLangKeyword) {
                        ordered += "$bestGlobal Latino"
                        ordered += "$bestGlobal Español"
                    }
                    ordered += bestGlobal
                    ordered += cleanPrimary
                }
                SearchLanguageFilter.AllLanguages -> {
                    ordered += bestGlobal
                    if (!cleanPrimary.equals(bestGlobal, ignoreCase = true)) ordered += cleanPrimary
                    if (strippedBase != null) ordered += strippedBase
                }
            }
            return ordered.take(maxQueries.coerceAtLeast(1))
        }

        fun applyLanguageFilterAndSort(
            results: List<TorrentSearchResult>,
            sortOrder: SearchSortOrder,
            languageFilter: SearchLanguageFilter,
            playabilityContext: PlayabilityContext = PlayabilityContext(),
            scrapeStatsByHash: Map<String, TrackerSwarmStats> = emptyMap(),
            probeResultsByHash: Map<String, SwarmProbeResult> = emptyMap(),
        ): List<TorrentSearchResult> = evaluatePlayabilityAndSort(
            results = results,
            sortOrder = sortOrder,
            languageFilter = languageFilter,
            playabilityContext = playabilityContext,
            scrapeStatsByHash = scrapeStatsByHash,
            probeResultsByHash = probeResultsByHash,
        ).first

        /** Aceptación por idioma, prioridad de tier y orden. Delega en [SearchRanker] (fuente única). */
        fun evaluatePlayabilityAndSort(
            results: List<TorrentSearchResult>,
            sortOrder: SearchSortOrder,
            languageFilter: SearchLanguageFilter,
            playabilityContext: PlayabilityContext = PlayabilityContext(),
            scrapeStatsByHash: Map<String, TrackerSwarmStats> = emptyMap(),
            probeResultsByHash: Map<String, SwarmProbeResult> = emptyMap(),
        ): Pair<List<TorrentSearchResult>, Map<String, PlayabilityAssessment>> = SearchRanker.evaluate(
            results = results,
            sortOrder = sortOrder,
            languageFilter = languageFilter,
            playabilityContext = playabilityContext,
            scrapeStatsByHash = scrapeStatsByHash,
            probeResultsByHash = probeResultsByHash,
        )

        /** Orden sin agrupar por idioma. Delega en [SearchRanker.sortBy]. */
        fun sortResults(
            results: List<TorrentSearchResult>,
            sortOrder: SearchSortOrder,
            assessments: Map<String, PlayabilityAssessment> = emptyMap(),
        ): List<TorrentSearchResult> = SearchRanker.sortBy(results, sortOrder, assessments)

        fun deduplicateResults(items: List<TorrentSearchResult>): List<TorrentSearchResult> {
            val byKey = LinkedHashMap<String, TorrentSearchResult>()
            for (item in items) {
                val dedupeKey = item.infoHash?.takeIf { it.isNotBlank() }?.let { "hash:$it" }
                    ?: "norm:${item.parsed.lookupKey}:${item.sizeBytes ?: 0L}"
                val existing = byKey[dedupeKey]
                if (existing == null) {
                    byKey[dedupeKey] = item
                } else {
                    byKey[dedupeKey] = mergeDuplicates(existing, item)
                }
            }
            return byKey.values.toList()
        }

        private fun mergeDuplicates(a: TorrentSearchResult, b: TorrentSearchResult): TorrentSearchResult {
            val primary = if (a.seeders >= b.seeders) a else b
            val secondary = if (a.seeders >= b.seeders) b else a
            // Mejor etiqueta de idioma por tier; su confianza viaja con ella.
            val bestLang = if (LanguageRules.tier(a.languageTag) <= LanguageRules.tier(b.languageTag)) a else b
            return primary.copy(
                posterUrl = primary.posterUrl ?: secondary.posterUrl,
                imdbId = primary.imdbId ?: secondary.imdbId,
                sizeBytes = primary.sizeBytes ?: secondary.sizeBytes,
                sizeText = primary.sizeText ?: secondary.sizeText,
                uploadDateEpochSec = primary.uploadDateEpochSec ?: secondary.uploadDateEpochSec,
                detailsUrl = primary.detailsUrl ?: secondary.detailsUrl,
                description = primary.description ?: secondary.description,
                sourceRecordId = primary.sourceRecordId ?: secondary.sourceRecordId,
                languageTag = bestLang.languageTag,
                languageEvidence = bestLang.languageEvidence,
                languageConfidence = bestLang.languageConfidence,
            )
        }
    }
}
