package org.cinito.online.ui.explore

import org.cinito.online.metadata.CatalogFeed
import org.cinito.online.metadata.CatalogGenre
import org.cinito.online.metadata.CatalogGenreRegistry
import org.cinito.online.metadata.MediaEpisode
import org.cinito.online.metadata.MediaMetadata
import org.cinito.online.metadata.MediaTitleParser
import org.cinito.online.search.PlayabilityAssessment
import org.cinito.online.search.PlayabilityContext
import org.cinito.online.search.PlayabilityScorer
import org.cinito.online.search.PlayabilityVerdict
import org.cinito.online.search.ProviderFailure
import org.cinito.online.search.SearchCategory
import org.cinito.online.search.SearchLanguageFilter
import org.cinito.online.search.SearchSortOrder
import org.cinito.online.search.SearchTitleResolution
import org.cinito.online.search.SwarmProbeResult
import org.cinito.online.search.TorrentSearchResult
import org.cinito.online.search.TrackerSwarmStats
import org.cinito.online.search.core.AutoPick
import org.cinito.online.search.core.AutoPickOutcome
import org.cinito.online.search.core.SearchRanker
import org.cinito.online.search.core.SearchRequest
import webtor.app.DownloadEntry
import webtor.app.PinnedSource
import webtor.app.SAVED_TITLE_BT_PREFIX
import webtor.app.SavedTitle
import java.util.Locale

enum class DiscoverCategoryTab(val label: String) {
    All("Todo"),
    Movies("Películas"),
    Series("Series"),
}

data class CatalogSourceQuery(
    val query: String,
    val alternateQuery: String?,
    val imdbId: String?,
    val category: SearchCategory,
    val season: Int?,
    val episode: Int?,
)

enum class SwarmScanStatus { Idle, Running, Paused, Completed }

data class SwarmScanState(
    val status: SwarmScanStatus = SwarmScanStatus.Idle,
    val testedCount: Int = 0,
    val totalCount: Int = 0,
    val verifiedLiveCount: Int = 0,
    val deadCount: Int = 0,
    val currentHash: String? = null,
) {
    val done: Int get() = testedCount
    val total: Int get() = totalCount
    val ok: Int get() = verifiedLiveCount
    val dead: Int get() = deadCount
}

data class EpisodeSourcesSnapshot(
    val rawResults: List<TorrentSearchResult> = emptyList(),
    val queriedFilters: Set<SearchLanguageFilter> = emptySet(),
    val completedProviders: Int = 0,
    val totalProviders: Int = 0,
    val failures: List<ProviderFailure> = emptyList(),
    val swarmStatsByHash: Map<String, TrackerSwarmStats> = emptyMap(),
    val probeResultsByHash: Map<String, SwarmProbeResult> = emptyMap(),
    val isFinished: Boolean = false,
)

data class CatalogDetailState(
    val cacheKey: String,
    val media: MediaMetadata,
    val isLoadingDetails: Boolean = false,
    val selectedSeason: Int = 1,
    val selectedEpisode: Int? = null,
    val languageFilter: SearchLanguageFilter = SearchLanguageFilter.PrioritizeLatino,
    val sortOrder: SearchSortOrder = SearchSortOrder.BestPlayability,
    val rawResults: List<TorrentSearchResult> = emptyList(),
    val queriedFilters: Set<SearchLanguageFilter> = emptySet(),
    val completedProviders: Int = 0,
    val totalProviders: Int = 0,
    val failures: List<ProviderFailure> = emptyList(),
    /** Causa visible cuando no hay resultados y la búsqueda terminó. */
    val emptyReason: org.cinito.online.search.core.SearchEmptyReason? = null,
    val isSearching: Boolean = false,
    val isScrapingSwarm: Boolean = false,
    val swarmStatsByHash: Map<String, TrackerSwarmStats> = emptyMap(),
    val probeResultsByHash: Map<String, SwarmProbeResult> = emptyMap(),
    val probingHashes: Set<String> = emptySet(),
    val enrichingIds: Set<String> = emptySet(),
    val showAllResults: Boolean = false,
    val episodeSnapshots: Map<String, EpisodeSourcesSnapshot> = emptyMap(),
    val scrollIndex: Int = 0,
    val scrollOffset: Int = 0,
    val swarmScan: SwarmScanState = SwarmScanState(),
) {
    fun episodeSnapshotKey(season: Int = selectedSeason, episode: Int? = selectedEpisode): String =
        "$season:${episode ?: -1}"
}

data class DiscoverUiState(
    val categoryTab: DiscoverCategoryTab = DiscoverCategoryTab.All,
    val selectedFeed: CatalogFeed = CatalogFeed.TrendingToday,
    val selectedGenre: String? = null,
    val catalogQuery: String = "",
    val submittedCatalogQuery: String = "",
    val isCatalogSearching: Boolean = false,
    val catalogSearchResults: List<MediaMetadata> = emptyList(),
    val movies: List<MediaMetadata> = emptyList(),
    val series: List<MediaMetadata> = emptyList(),
    val feedItems: List<MediaMetadata> = emptyList(),
    val highlightItems: List<MediaMetadata> = emptyList(),
    val newReleasesRail: List<MediaMetadata> = emptyList(),
    val airingSeriesRail: List<MediaMetadata> = emptyList(),
    val dailyGenreId: String? = null,
    val dailyGenreLabel: String? = null,
    val dailyGenreRail: List<MediaMetadata> = emptyList(),
    val topRatedRail: List<MediaMetadata> = emptyList(),
    val moviesCursor: String? = null,
    val seriesCursor: String? = null,
    val hasMoreMovies: Boolean = false,
    val hasMoreSeries: Boolean = false,
    val moviesTotalCount: Int? = null,
    val seriesTotalCount: Int? = null,
    val loadedDay: String? = null,
    val loadedAtMs: Long = 0L,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val loadMoreError: Boolean = false,
    val gridScrollIndex: Int = 0,
    val gridScrollOffset: Int = 0,
    val activeDetail: CatalogDetailState? = null,
    val detailCache: Map<String, CatalogDetailState> = emptyMap(),
) {
    val hasMoreForActiveTab: Boolean
        get() = when (categoryTab) {
            DiscoverCategoryTab.All -> hasMoreMovies || hasMoreSeries
            DiscoverCategoryTab.Movies -> hasMoreMovies
            DiscoverCategoryTab.Series -> hasMoreSeries
        }

    val totalCountForActiveTab: Int?
        get() = when (categoryTab) {
            DiscoverCategoryTab.All -> listOfNotNull(moviesTotalCount, seriesTotalCount).sum().takeIf { it > 0 }
            DiscoverCategoryTab.Movies -> moviesTotalCount
            DiscoverCategoryTab.Series -> seriesTotalCount
        }
}

data class SearchUiState(
    val query: String = "",
    val submittedQuery: String = "",
    val activeAlternateQuery: String? = null,
    val activeImdbId: String? = null,
    val activeSeasonHint: Int? = null,
    val activeEpisodeHint: Int? = null,
    /** Duración esperada del título de origen (ficha). Null en búsquedas libres. */
    val activeExpectedDurationMinutes: Int? = null,
    /** Búsqueda literal: sin filtros de idioma a proveedores ni local. Desactivada por defecto. */
    val rawServerQuery: Boolean = false,
    val category: SearchCategory = SearchCategory.All,
    val sortOrder: SearchSortOrder = SearchSortOrder.BestPlayability,
    val languageFilter: SearchLanguageFilter = SearchLanguageFilter.PrioritizeLatino,
    val rawResults: List<TorrentSearchResult> = emptyList(),
    val queriedScopes: Set<String> = emptySet(),
    val resolvedContext: SearchTitleResolution? = null,
    val completedProviders: Int = 0,
    val totalProviders: Int = 0,
    val failures: List<ProviderFailure> = emptyList(),
    /** Causa visible cuando no hay resultados y la búsqueda terminó. */
    val emptyReason: org.cinito.online.search.core.SearchEmptyReason? = null,
    val isSearching: Boolean = false,
    val isScrapingSwarm: Boolean = false,
    val swarmStatsByHash: Map<String, TrackerSwarmStats> = emptyMap(),
    val probeResultsByHash: Map<String, SwarmProbeResult> = emptyMap(),
    val probingHashes: Set<String> = emptySet(),
    val enrichingIds: Set<String> = emptySet(),
    val originCatalogTitle: String? = null,
    val hideDeadResults: Boolean = true,
    val scrollIndex: Int = 0,
    val scrollOffset: Int = 0,
    val swarmScan: SwarmScanState = SwarmScanState(),
) {
    fun scopeKey(
        lang: SearchLanguageFilter = languageFilter,
        broadGeneralSearch: Boolean = false,
        hideAdultContent: Boolean = true,
        adultOnly: Boolean = false,
    ): String =
        listOf(
            submittedQuery.trim().lowercase(Locale.ROOT),
            activeAlternateQuery?.trim()?.lowercase(Locale.ROOT).orEmpty(),
            activeImdbId.orEmpty(),
            category.name,
            lang.name,
            activeSeasonHint?.toString().orEmpty(),
            activeEpisodeHint?.toString().orEmpty(),
            rawServerQuery.toString(),
            broadGeneralSearch.toString(),
            hideAdultContent.toString(),
            adultOnly.toString(),
        ).joinToString("|")
}

fun formatSeasonEpisodeCode(season: Int, episode: Int?): String = if (episode != null) {
    "S%02dE%02d".format(Locale.US, season.coerceAtLeast(0), episode.coerceAtLeast(1))
} else {
    "S%02d".format(Locale.US, season.coerceAtLeast(0))
}

/** Sorts regular seasons (>= 1) ascending and places Specials (season <= 0) at the end. */
fun sortSeasonNumbers(seasons: Iterable<Int>): List<Int> =
    seasons.distinct().sortedWith(compareBy<Int> { if (it <= 0) Int.MAX_VALUE else it }.thenBy { it })

fun orderedSeriesSeasons(episodes: List<MediaEpisode>): List<Int> =
    sortSeasonNumbers(episodes.map { it.season })

fun formatSeasonChipLabel(season: Int, episodeCount: Int? = null): String {
    val base = if (season <= 0) "Especiales" else "Temporada $season"
    return if (episodeCount != null && episodeCount > 0) "$base · $episodeCount" else base
}

private val ISO_DATE_PREFIX_REGEX = Regex("""^\d{4}-\d{2}-\d{2}$""")

fun isEpisodeFutureRelease(released: String?, todayIso: String): Boolean {
    val day = released?.trim()?.take(10) ?: return false
    if (!ISO_DATE_PREFIX_REGEX.matches(day) || !ISO_DATE_PREFIX_REGEX.matches(todayIso)) return false
    return day > todayIso
}

fun preferredEpisodeInSeason(
    episodes: List<MediaEpisode>,
    season: Int,
    todayIso: String,
): MediaEpisode? {
    val inSeason = episodes.filter { it.season == season }.sortedBy { it.episode }
    if (inSeason.isEmpty()) return null
    return inSeason.firstOrNull { !isEpisodeFutureRelease(it.released, todayIso) } ?: inSeason.first()
}

fun pickInitialSeriesTarget(
    episodes: List<MediaEpisode>,
    todayIso: String,
): Pair<Int, Int?> {
    val seasons = orderedSeriesSeasons(episodes)
    val initialSeason = seasons.firstOrNull() ?: 1
    val initialEp = preferredEpisodeInSeason(episodes, initialSeason, todayIso)?.episode
    return initialSeason to initialEp
}

fun buildCatalogSourceQuery(
    media: MediaMetadata,
    season: Int?,
    episode: Int?,
): CatalogSourceQuery {
    val isSeries = media.type == "series"
    val isAnime = media.genres.any { it.equals("Anime", ignoreCase = true) }
    val category = when {
        isAnime -> SearchCategory.Anime
        isSeries -> SearchCategory.Series
        else -> SearchCategory.Movies
    }
    val imdbId = media.id.takeIf { it.startsWith("tt") }
    val distinctOriginal = media.originalTitle
        ?.trim()
        ?.takeIf { it.isNotBlank() && !it.equals(media.title, ignoreCase = true) }

    if (isSeries) {
        val effSeason = (season ?: 1).coerceAtLeast(0)
        val suffix = if (episode != null) {
            formatSeasonEpisodeCode(effSeason, episode)
        } else if (season != null && media.episodes.isNotEmpty()) {
            formatSeasonEpisodeCode(effSeason, null)
        } else {
            null
        }
        val query = if (suffix != null) "${media.title} $suffix" else media.title
        val altQuery = distinctOriginal?.let { orig -> if (suffix != null) "$orig $suffix" else orig }
        return CatalogSourceQuery(
            query = query,
            alternateQuery = altQuery,
            imdbId = imdbId,
            category = category,
            season = if (episode != null) effSeason else season,
            episode = episode,
        )
    }

    val yearSuffix = media.year?.let { " $it" }.orEmpty()
    return CatalogSourceQuery(
        query = "${media.title}$yearSuffix",
        alternateQuery = distinctOriginal?.let { "$it$yearSuffix" },
        imdbId = imdbId,
        category = category,
        season = null,
        episode = null,
    )
}

fun extractAvailableGenres(
    movies: List<MediaMetadata>,
    series: List<MediaMetadata>,
    tab: DiscoverCategoryTab,
): List<String> {
    val source = when (tab) {
        DiscoverCategoryTab.All -> movies + series
        DiscoverCategoryTab.Movies -> movies
        DiscoverCategoryTab.Series -> series
    }
    val counts = LinkedHashMap<String, Int>()
    for (item in source) {
        for (genre in item.genres) {
            val clean = genre.trim()
            if (clean.isNotEmpty()) {
                counts[clean] = (counts[clean] ?: 0) + 1
            }
        }
    }
    return counts.entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { it.key }
        .take(12)
}

fun filterCatalogItems(
    movies: List<MediaMetadata>,
    series: List<MediaMetadata>,
    tab: DiscoverCategoryTab,
    selectedGenre: String?,
): List<MediaMetadata> {
    val combined = when (tab) {
        DiscoverCategoryTab.All -> interleaveCatalog(movies, series)
        DiscoverCategoryTab.Movies -> movies
        DiscoverCategoryTab.Series -> series
    }
    if (selectedGenre.isNullOrBlank()) return combined
    return combined.filter { item ->
        item.genres.any { it.equals(selectedGenre, ignoreCase = true) }
    }
}

fun interleaveCatalog(
    movies: List<MediaMetadata>,
    series: List<MediaMetadata>,
): List<MediaMetadata> = buildList(movies.size + series.size) {
    val max = maxOf(movies.size, series.size)
    for (i in 0 until max) {
        if (i < movies.size) add(movies[i])
        if (i < series.size) add(series[i])
    }
}

fun appendCatalogDeduplicating(
    existing: List<MediaMetadata>,
    incoming: List<MediaMetadata>,
): Pair<List<MediaMetadata>, List<MediaMetadata>> {
    if (incoming.isEmpty()) return existing to emptyList()
    val seen = HashSet<String>(existing.size + incoming.size)
    for (item in existing) {
        seen += "${item.type}:${item.id}"
    }
    val added = ArrayList<MediaMetadata>(incoming.size)
    for (item in incoming) {
        if (seen.add("${item.type}:${item.id}")) {
            added += item
        }
    }
    return if (added.isEmpty()) existing to emptyList() else (existing + added) to added
}

fun dailyFeaturedGenre(dayIso: String): CatalogGenre {
    val genres = CatalogGenreRegistry.genres
    val daySeed = dayIso.fold(0) { acc, ch -> (acc * 31 + ch.code) and 0x7fffffff }
    return genres[daySeed % genres.size]
}

fun selectDailyHighlights(
    movies: List<MediaMetadata>,
    series: List<MediaMetadata>,
    dayIso: String,
    limit: Int = 6,
    newReleases: List<MediaMetadata> = emptyList(),
    topRated: List<MediaMetadata> = emptyList(),
): List<MediaMetadata> {
    val pool = buildList {
        addAll(interleaveCatalog(movies.take(14), series.take(12)))
        addAll(newReleases.take(10))
        addAll(topRated.take(8))
    }
        .filter { !it.backdropUrl.isNullOrBlank() || !it.posterUrl.isNullOrBlank() }
        .distinctBy { "${it.type}:${it.id}" }
    if (pool.isEmpty()) return emptyList()
    val daySeed = dayIso.fold(17L) { acc, ch -> acc * 31L + ch.code.toLong() }
    val shuffled = pool.toMutableList()
    java.util.Collections.shuffle(shuffled, java.util.Random(daySeed))
    return shuffled.take(limit)
}

fun isRelevantCatalogResult(
    result: TorrentSearchResult,
    media: MediaMetadata,
): Boolean {
    if (!result.imdbId.isNullOrBlank() && media.id.startsWith("tt", ignoreCase = true)) {
        if (result.imdbId.equals(media.id, ignoreCase = true)) return true
    }
    val targets = listOfNotNull(media.title, media.originalTitle)
        .map(::normalizeCatalogTitle)
        .filter { it.isNotEmpty() }
        .distinct()
    if (targets.isEmpty()) return true

    val cleanCand = normalizeCatalogTitle(result.parsed.cleanTitle)
    val rawCand = normalizeCatalogTitle(result.title)
    if (cleanCand.isEmpty()) return true

    val candYear = result.parsed.year
    val mediaYear = media.year
    if (candYear != null && mediaYear != null && kotlin.math.abs(candYear - mediaYear) > 1) {
        return false
    }

    return targets.any { target ->
        when {
            cleanCand == target -> true
            cleanCand.startsWith("$target ") || cleanCand.endsWith(" $target") -> {
                // Reject false-prefix collisions like "call me by your name" or "tell my your name" for "your name"
                val extraWords = cleanCand.removePrefix(target).removeSuffix(target).trim()
                !cleanCand.endsWith(" $target") || extraWords in ALLOWED_TITLE_ARTICLES
            }
            target.split(' ').size >= 3 && rawCand.contains(target) -> true
            else -> false
        }
    }
}

private val ALLOWED_TITLE_ARTICLES = setOf("the", "el", "la", "los", "las", "un", "una")

fun filterCatalogDetailResults(
    sortedResults: List<TorrentSearchResult>,
    assessmentsById: Map<String, PlayabilityAssessment>,
    media: MediaMetadata,
    showAllResults: Boolean,
): List<TorrentSearchResult> {
    if (showAllResults || sortedResults.isEmpty()) return sortedResults
    val titleMatched = sortedResults.filter { isRelevantCatalogResult(it, media) }
        .ifEmpty { sortedResults }
    val liveOnly = titleMatched.filter { res ->
        val eval = assessmentsById[res.id]
        val seeders = eval?.effectiveSeeders ?: res.seeders
        eval?.verdict != PlayabilityVerdict.Dead && seeders > 0
    }
    return (liveOnly.ifEmpty { titleMatched }).take(25)
}

/**
 * "Descargado" badge on a release: the torrent has a verified, finished download in the library.
 * A Direct Play sample, a transfer in progress or an entry being removed does not count.
 */
fun isResultInLibrary(result: TorrentSearchResult, library: List<DownloadEntry>): Boolean {
    val hash = result.infoHash ?: org.cinito.online.search.SearchUtils.extractInfoHash(result.magnetUri)
    return hash != null && library.any {
        it.key.equals(hash, ignoreCase = true) && !it.directPlay && !it.isDeleting && it.complete
    }
}

/**
 * Library entry that corresponds to [media]: same torrent hash as one of [resolvedResults], or
 * the same catalog id ([DownloadEntry.media]). Never compared by title and year.
 */
fun findMatchingLibraryEntry(
    media: MediaMetadata,
    library: List<DownloadEntry>,
    resolvedResults: List<TorrentSearchResult> = emptyList(),
    season: Int? = null,
    episode: Int? = null,
): DownloadEntry? {
    if (library.isEmpty()) return null
    val resultHashes = resolvedResults.mapNotNull {
        (it.infoHash ?: org.cinito.online.search.SearchUtils.extractInfoHash(it.magnetUri))?.lowercase(Locale.ROOT)
    }.toSet()
    if (resultHashes.isNotEmpty()) {
        library.firstOrNull { it.key.lowercase(Locale.ROOT) in resultHashes }?.let { return it }
    }
    if (media.id.isBlank()) return null
    val sameMedia = library.filter { it.media?.id == media.id }
    if (sameMedia.isEmpty()) return null
    if (season != null && episode != null) {
        return sameMedia.firstOrNull { entry ->
            webtor.app.findMatchingEpisodeFileIndex(entry, season, episode) != null
        }
    }
    return sameMedia.firstOrNull()
}

/**
 * Catalog ids of the titles the user marked in "Mi lista". Drives the Bookmark badge in Discover:
 * the badge means "marked", never "there is something in the library with a similar name".
 */
data class CatalogLibraryIndex(
    private val savedMediaIds: Set<String>,
    /** Catalog ids with a finished download on the phone (⬇✓). */
    private val downloadedMediaIds: Set<String> = emptySet(),
    /** Catalog ids with a pinned version (PushPin). */
    private val pinnedMediaIds: Set<String> = emptySet(),
) {
    /** In «Mi lista» (Bookmark). Independent from [isDownloaded] and [isPinned]. */
    fun contains(media: MediaMetadata): Boolean = media.id.isNotBlank() && media.id in savedMediaIds
    fun isDownloaded(media: MediaMetadata): Boolean = media.id.isNotBlank() && media.id in downloadedMediaIds
    fun isPinned(media: MediaMetadata): Boolean = media.id.isNotBlank() && media.id in pinnedMediaIds
}

/**
 * Each badge reads its own source of truth: Bookmark ← saved titles, ⬇ ← finished downloads,
 * PushPin ← pinned versions. A pin or a download does not fake the Bookmark here (the session already
 * adds those titles to Mi lista, so the badge shows up through [savedTitles]).
 */
fun buildCatalogLibraryIndex(
    savedTitles: List<SavedTitle>,
    library: List<DownloadEntry> = emptyList(),
    pins: List<PinnedSource> = emptyList(),
): CatalogLibraryIndex {
    val ids = HashSet<String>(savedTitles.size * 2)
    for (title in savedTitles) {
        title.mediaId?.takeIf { it.isNotBlank() }?.let(ids::add)
        // `key` is the media id when metadata is known; "bt:" keys never match a catalog id.
        if (!title.key.startsWith(SAVED_TITLE_BT_PREFIX)) ids.add(title.key)
    }
    val downloaded = library
        .filter { !it.isDeleting && !it.directPlay && it.complete }
        .mapNotNullTo(HashSet()) { it.media?.id?.takeIf(String::isNotBlank) }
    val pinned = pins.mapNotNullTo(HashSet()) { it.titleKey.takeUnless { k -> k.startsWith(SAVED_TITLE_BT_PREFIX) } }
    return CatalogLibraryIndex(ids, downloaded, pinned)
}

/**
 * Selección automática "Reproducir". Delega en [AutoPick]: mismo ranking que la lista visible
 * más exclusiones explícitas (no relevante al título, S/E distinto, muerto, CAM).
 * Sin fallback silencioso: sin candidato devuelve [AutoPickOutcome.Missed] con el motivo.
 */
fun pickAutoStream(
    results: List<TorrentSearchResult>,
    languageFilter: SearchLanguageFilter,
    sortOrder: SearchSortOrder = SearchSortOrder.BestPlayability,
    playabilityContext: PlayabilityContext = PlayabilityContext(),
    scrapeStatsByHash: Map<String, TrackerSwarmStats> = emptyMap(),
    probeResultsByHash: Map<String, SwarmProbeResult> = emptyMap(),
    media: MediaMetadata? = null,
    requestedSeason: Int? = null,
    requestedEpisode: Int? = null,
): AutoPickOutcome = AutoPick.pick(
    results = results,
    languageFilter = languageFilter,
    sortOrder = sortOrder,
    playabilityContext = playabilityContext,
    scrapeStatsByHash = scrapeStatsByHash,
    probeResultsByHash = probeResultsByHash,
    isRelevant = { result -> media == null || isRelevantCatalogResult(result, media) },
    requestedSeason = requestedSeason,
    requestedEpisode = requestedEpisode,
)

/** Compatibilidad: el candidato de [pickAutoStream] o null si no hay ninguno. */
fun pickBestAutoStreamResult(
    results: List<TorrentSearchResult>,
    languageFilter: SearchLanguageFilter,
    playabilityContext: PlayabilityContext = PlayabilityContext(),
    scrapeStatsByHash: Map<String, TrackerSwarmStats> = emptyMap(),
    probeResultsByHash: Map<String, SwarmProbeResult> = emptyMap(),
    media: MediaMetadata? = null,
): TorrentSearchResult? = (
    pickAutoStream(
        results = results,
        languageFilter = languageFilter,
        playabilityContext = playabilityContext,
        scrapeStatsByHash = scrapeStatsByHash,
        probeResultsByHash = probeResultsByHash,
        media = media,
    ) as? AutoPickOutcome.Picked
)?.result

/**
 * Única descripción de una búsqueda para la pestaña Buscar y la ficha de detalle (paridad D10).
 * `skipTitleResolution` se deriva: con IMDb y título alterno la resolución ya está hecha.
 */
fun buildExploreSearchRequest(
    query: String,
    category: SearchCategory,
    sortOrder: SearchSortOrder,
    languageFilter: SearchLanguageFilter,
    alternateQuery: String?,
    imdbId: String?,
    season: Int?,
    episode: Int?,
    expectedDurationMinutes: Int?,
    broadGeneralSearch: Boolean,
    hideAdultContent: Boolean,
    adultOnly: Boolean,
    disabledAdultProviderIds: Set<String>,
    rawServerQuery: Boolean = false,
): SearchRequest = SearchRequest(
    query = query,
    category = category,
    sortOrder = sortOrder,
    languageFilter = languageFilter,
    alternateQuery = alternateQuery,
    imdbId = imdbId,
    season = season,
    episode = episode,
    expectedDurationMinutes = expectedDurationMinutes,
    skipTitleResolution = imdbId != null && alternateQuery != null,
    broadGeneralSearch = broadGeneralSearch,
    hideAdultContent = hideAdultContent,
    adultOnly = adultOnly,
    disabledAdultProviderIds = disabledAdultProviderIds,
    rawServerQuery = rawServerQuery,
)

/**
 * Hashes para el scrape UDP: los primeros [limit] de la lista rankeada y filtrada por idioma
 * (con el orden elegido), no de los crudos. Con [media], solo títulos relevantes, con el mismo
 * respaldo que la lista de detalle. No excluye `Dead`: el scrape puede revivir fuentes sin datos.
 */
fun pickScrapeCandidates(
    results: List<TorrentSearchResult>,
    sortOrder: SearchSortOrder,
    languageFilter: SearchLanguageFilter,
    playabilityContext: PlayabilityContext,
    scrapeStatsByHash: Map<String, TrackerSwarmStats> = emptyMap(),
    probeResultsByHash: Map<String, SwarmProbeResult> = emptyMap(),
    media: MediaMetadata? = null,
    limit: Int,
): List<TorrentSearchResult> {
    if (results.isEmpty()) return emptyList()
    val (ranked, _) = SearchRanker.evaluate(
        results = results,
        sortOrder = sortOrder,
        languageFilter = languageFilter,
        playabilityContext = playabilityContext,
        scrapeStatsByHash = scrapeStatsByHash,
        probeResultsByHash = probeResultsByHash,
    )
    val scoped = if (media != null) {
        ranked.filter { isRelevantCatalogResult(it, media) }.ifEmpty { ranked }
    } else {
        ranked
    }
    return scoped
        .filter { it.normalizedInfoHash != null }
        .distinctBy { it.normalizedInfoHash }
        .take(limit)
}

data class FilteredSearchResults(
    val visible: List<TorrentSearchResult>,
    val hiddenDeadCount: Int,
)

fun filterSearchPlayableResults(
    results: List<TorrentSearchResult>,
    assessments: Map<String, PlayabilityAssessment>,
    hideDeadResults: Boolean,
): FilteredSearchResults {
    if (!hideDeadResults) return FilteredSearchResults(results, 0)
    val (dead, live) = results.partition {
        (assessments[it.id]?.verdict ?: PlayabilityScorer.evaluate(it).verdict) == PlayabilityVerdict.Dead
    }
    return FilteredSearchResults(visible = live, hiddenDeadCount = dead.size)
}

private fun normalizeCatalogTitle(raw: String): String =
    raw.lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9\\s]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
