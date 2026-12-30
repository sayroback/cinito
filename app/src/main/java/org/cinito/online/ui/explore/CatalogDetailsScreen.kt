package org.cinito.online.ui.explore

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.distinctUntilChanged
import org.cinito.online.R
import org.cinito.online.cast.CastSessionState
import org.cinito.online.search.TvCodecProfile
import org.cinito.online.ui.player.CastTopBarActionButton
import org.cinito.online.metadata.MediaEpisode
import org.cinito.online.metadata.MediaKind
import org.cinito.online.metadata.MediaTitleParser
import org.cinito.online.search.PlayabilityContext
import org.cinito.online.search.PlayabilityVerdict
import org.cinito.online.search.SearchLanguageFilter
import org.cinito.online.search.SearchService
import org.cinito.online.search.SearchSortOrder
import org.cinito.online.search.TorrentSearchResult
import org.cinito.online.search.core.AutoPickOutcome
import org.cinito.online.ui.library.PosterFallbackTile
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaCompactPill
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import org.cinito.online.ui.theme.tabular
import webtor.app.DownloadEntry
import webtor.app.extractQuality
import webtor.app.TitlePlayFacts
import webtor.app.PrimaryKind
import webtor.app.PrimaryActionResolver
import webtor.app.ItemStateText
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material.icons.filled.PushPin
import webtor.app.PinMode
import webtor.app.PinModeCopy
import webtor.app.PinScope
import webtor.app.PinnedSource
import webtor.app.pinFor
import webtor.app.pinPreferenceUsable
import webtor.app.SavedFile
import webtor.app.isVideoName
import webtor.app.resumeFile
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CatalogDetailsScreen(
    detail: CatalogDetailState,
    library: List<DownloadEntry>,
    isCastingToTv: Boolean = false,
    tvCodecProfile: TvCodecProfile = TvCodecProfile.None,
    castState: CastSessionState = CastSessionState(),
    onOpenCast: (() -> Unit)? = null,
    onBack: () -> Unit,
    onSelectSeason: (Int) -> Unit,
    onSelectEpisode: (Int?) -> Unit,
    onLanguageFilterChange: (SearchLanguageFilter) -> Unit,
    onSortOrderChange: (SearchSortOrder) -> Unit,
    onToggleShowAll: () -> Unit,
    onRetrySearch: () -> Unit,
    onInspectResult: (TorrentSearchResult) -> Unit,
    onDiagnoseTop: ((List<TorrentSearchResult>) -> Unit)? = null,
    onDiagnoseResult: ((TorrentSearchResult) -> Unit)? = null,
    onStartScan: ((Int, List<TorrentSearchResult>) -> Unit)? = null,
    onPauseScan: (() -> Unit)? = null,
    onResumeScan: (() -> Unit)? = null,
    onStreamResult: (TorrentSearchResult, Int?, Int?, String) -> Unit,
    onChooseFilesResult: (TorrentSearchResult, String) -> Unit,
    onOpenLibraryEntry: (DownloadEntry) -> Unit,
    onPlayLibraryEntry: (DownloadEntry, Int?, Int?) -> Unit,
    onSearchMoreInTab: () -> Unit,
    onScrollChanged: (Int, Int) -> Unit,
    isInMyList: Boolean = false,
    onToggleMyList: (() -> Unit)? = null,
    /** All pinned versions; the pin of the visible season/episode is derived here (most specific scope). */
    pins: List<PinnedSource> = emptyList(),
    /** Pin (or unpin when it already is the pinned one) [result] for this title/season/episode. */
    onTogglePin: ((TorrentSearchResult, Int?, Int?) -> Unit)? = null,
    /** Real download of [result] (no chooser): «Descarga iniciada · en Mi lista». */
    onDownloadResult: ((TorrentSearchResult, String) -> Unit)? = null,
    /** Streams the pinned version (its magnet) when it is the primary action. */
    onPlayPinned: ((PinnedSource, String) -> Unit)? = null,
    /** Switches an active pin between «Esta versión» and «Calidad e idioma similares». */
    onSetPinMode: ((PinScope, PinMode) -> Unit)? = null,
    /** Lowercase infoHashes of torrents saved for 0 GB instant streaming. */
    savedTorrentHashes: Set<String> = emptySet(),
    /** Toggles saving a release torrent for 0 GB instant streaming. */
    onToggleSaveTorrent: ((TorrentSearchResult) -> Unit)? = null,
) {
    BackHandler(onBack = onBack)

    val media = detail.media
    val seasonArg = if (media.type == "series") detail.selectedSeason else null
    val epArg = if (media.type == "series") detail.selectedEpisode else null
    val listState = remember(detail.cacheKey) {
        LazyListState(detail.scrollIndex, detail.scrollOffset)
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (idx, off) -> onScrollChanged(idx, off) }
    }

    val activePin = remember(pins, media.id, seasonArg, epArg) {
        pinFor(pins, media.id, seasonArg, epArg)
    }
    val libraryHashes = remember(library) {
        library.map { it.key.lowercase(Locale.ROOT) }.toSet()
    }
    val playabilityContext = remember(
        media.runtime,
        media.type,
        detail.selectedSeason,
        detail.selectedEpisode,
        isCastingToTv,
        tvCodecProfile,
        libraryHashes,
    ) {
        PlayabilityContext(
            expectedDurationMinutes = PlayabilityContext.parseRuntimeMinutes(media.runtime),
            requestedSeason = if (media.type == "series") detail.selectedSeason else null,
            requestedEpisode = if (media.type == "series") detail.selectedEpisode else null,
            isCastingToTv = isCastingToTv,
            tvCodecProfile = tvCodecProfile,
            inLibraryHashes = libraryHashes,
        )
    }

    val (sortedResults, assessmentsById) = remember(
        detail.rawResults,
        detail.sortOrder,
        detail.languageFilter,
        playabilityContext,
        detail.swarmStatsByHash,
        detail.probeResultsByHash,
    ) {
        SearchService.evaluatePlayabilityAndSort(
            results = detail.rawResults,
            sortOrder = detail.sortOrder,
            languageFilter = detail.languageFilter,
            playabilityContext = playabilityContext,
            scrapeStatsByHash = detail.swarmStatsByHash,
            probeResultsByHash = detail.probeResultsByHash,
        )
    }
    val topRecommendedId = remember(sortedResults, assessmentsById, detail.sortOrder) {
        if (detail.sortOrder != SearchSortOrder.BestPlayability) null
        else sortedResults.firstOrNull()?.id?.takeIf { id ->
            val v = assessmentsById[id]?.verdict
            v == PlayabilityVerdict.Optimal || v == PlayabilityVerdict.Good
        }
    }
    // Paridad P2: mismos insumos que la lista visible; el CTA es el primer elemento rankeado.
    val autoOutcome = remember(
        detail.rawResults,
        detail.languageFilter,
        detail.sortOrder,
        playabilityContext,
        detail.swarmStatsByHash,
        detail.probeResultsByHash,
        media,
        seasonArg,
        epArg,
    ) {
        pickAutoStream(
            results = detail.rawResults,
            languageFilter = detail.languageFilter,
            sortOrder = detail.sortOrder,
            playabilityContext = playabilityContext,
            scrapeStatsByHash = detail.swarmStatsByHash,
            probeResultsByHash = detail.probeResultsByHash,
            media = media,
            requestedSeason = seasonArg,
            requestedEpisode = epArg,
        )
    }
    val bestAuto = (autoOutcome as? AutoPickOutcome.Picked)?.result
    val autoMissReason = (autoOutcome as? AutoPickOutcome.Missed)?.reason
    val matchingLibraryEntry = remember(media, library, detail.rawResults, detail.selectedSeason, detail.selectedEpisode) {
        findMatchingLibraryEntry(
            media = media,
            library = library,
            resolvedResults = detail.rawResults,
            season = if (media.type == "series") detail.selectedSeason else null,
            episode = if (media.type == "series") detail.selectedEpisode else null,
        )
    }

    var synopsisExpanded by remember(detail.cacheKey) { mutableStateOf(false) }
    var sortExpanded by remember { mutableStateOf(false) }

    val seasons = remember(media.episodes) {
        orderedSeriesSeasons(media.episodes)
    }
    val episodeCountBySeason = remember(media.episodes) {
        media.episodes.groupingBy { it.season }.eachCount()
    }
    val todayIso = remember {
        java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString()
    }
    val localEpisodeFiles = remember(matchingLibraryEntry) {
        matchingLibraryEntry?.files.orEmpty()
            .filter { it.name.isVideoName() || it.path.isVideoName() }
            .mapNotNull { file ->
                val parsed = MediaTitleParser.parse(file.path.ifBlank { file.name })
                val s = parsed.season
                val e = parsed.episode
                if (s != null && e != null) (s to e) to file else null
            }
            .toMap()
    }
    val resumeBadgeLabel = remember(matchingLibraryEntry) {
        matchingLibraryEntry?.resumeFile()?.let { file ->
            MediaTitleParser.parse(file.path.ifBlank { file.name }).episodeBadge
        }
    }
    val episodesForSeason = remember(media.episodes, detail.selectedSeason) {
        media.episodes.filter { it.season == detail.selectedSeason }.sortedBy { it.episode }
    }
    val episodesRowState = rememberLazyListState()
    LaunchedEffect(detail.selectedSeason, detail.selectedEpisode, episodesForSeason.size) {
        val targetEp = detail.selectedEpisode ?: return@LaunchedEffect
        val idx = episodesForSeason.indexOfFirst { it.episode == targetEp }
        if (idx >= 0) {
            episodesRowState.animateScrollToItem(idx)
        }
    }
    val activeEpisodeMeta = remember(episodesForSeason, detail.selectedEpisode) {
        detail.selectedEpisode?.let { ep -> episodesForSeason.find { it.episode == ep } }
    }
    val latestDisplayList = remember(sortedResults, assessmentsById, media, detail.showAllResults) {
        filterCatalogDetailResults(
            sortedResults = sortedResults,
            assessmentsById = assessmentsById,
            media = media,
            showAllResults = detail.showAllResults,
        )
    }
    val latestIds = remember(latestDisplayList) { latestDisplayList.map { it.id } }
    val latestById = remember(latestDisplayList) { latestDisplayList.associateBy { it.id } }
    var anchoredIds by remember(
        detail.cacheKey,
        detail.selectedSeason,
        detail.selectedEpisode,
        detail.sortOrder,
        detail.languageFilter,
        detail.showAllResults,
    ) { mutableStateOf(latestIds) }
    val anchoredSet = remember(anchoredIds) { anchoredIds.toHashSet() }
    val newSinceAnchor = remember(latestIds, anchoredSet) { latestIds.count { it !in anchoredSet } }
    LaunchedEffect(
        latestIds,
        listState.firstVisibleItemIndex,
        listState.isScrollInProgress,
        detail.isSearching,
        detail.probeResultsByHash.isEmpty(),
        detail.swarmScan.status,
    ) {
        val atTop = listState.firstVisibleItemIndex <= 2 && !listState.isScrollInProgress
        val noProbesYet = detail.probeResultsByHash.isEmpty()
        val scanning = detail.swarmScan.status == SwarmScanStatus.Running
        // D11: con scroll o lejos del inicio, la vista congelada no cambia; el resto se aplica con "Aplicar reorden".
        if (anchoredIds.isEmpty() || (atTop && (detail.isSearching || noProbesYet || scanning))) {
            anchoredIds = latestIds
        }
    }
    val displayList = remember(anchoredIds, latestById) { anchoredIds.mapNotNull { latestById[it] } }
    val hasPendingReorder = anchoredIds != latestIds

    val targetLabel = remember(media.type, detail.selectedSeason, detail.selectedEpisode, activeEpisodeMeta) {
        if (media.type != "series") {
            media.title
        } else if (detail.selectedEpisode != null) {
            val code = formatSeasonEpisodeCode(detail.selectedSeason, detail.selectedEpisode)
            val epTitle = activeEpisodeMeta?.title?.takeIf { it.isNotBlank() }
            if (epTitle != null) "${media.title} · $code ($epTitle)" else "${media.title} · $code"
        } else {
            "${media.title} · Pack / Serie completa"
        }
    }

    val haptic = LocalHapticFeedback.current
    val bookmarkScale = remember { Animatable(1f) }
    var previousInMyList by remember(detail.cacheKey) { mutableStateOf(isInMyList) }
    LaunchedEffect(isInMyList) {
        if (isInMyList && !previousInMyList) {
            bookmarkScale.animateTo(1.2f, animationSpec = tween(durationMillis = 100))
            bookmarkScale.animateTo(1f, animationSpec = tween(durationMillis = 100))
        }
        previousInMyList = isInMyList
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaColors.Background),
        contentPadding = PaddingValues(bottom = CinemaSpacing.listBottom),
    ) {
        item(key = "hero") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 296.dp),
            ) {
                val heroUrl = media.backdropUrl ?: media.posterUrl
                if (!heroUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = heroUrl,
                        contentDescription = null,
                        modifier = Modifier.matchParentSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(CinemaColors.PrimaryMuted, CinemaColors.Background),
                                ),
                            ),
                    )
                }
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Black.copy(alpha = 0.52f),
                                    0.45f to Color.Black.copy(alpha = 0.28f),
                                    1.0f to CinemaColors.Background,
                                ),
                            ),
                        ),
                )

                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(CinemaSpacing.sm)
                        .size(CinemaSizes.touchMin)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.56f))
                        .align(Alignment.TopStart),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.a11y_back),
                        tint = Color.White,
                    )
                }

                if (onOpenCast != null) {
                    CastTopBarActionButton(
                        castState = castState,
                        onClick = onOpenCast,
                        overHeroScrim = true,
                        modifier = Modifier
                            .statusBarsPadding()
                            .padding(CinemaSpacing.sm)
                            .align(Alignment.TopEnd),
                    )
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(
                            start = CinemaSpacing.screen,
                            end = CinemaSpacing.screen,
                            top = 64.dp,
                            bottom = CinemaSpacing.sm,
                        ),
                    horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Box(
                        modifier = Modifier
                            .width(96.dp)
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(CinemaRadius.poster))
                            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(CinemaRadius.poster))
                            .background(CinemaColors.SurfaceElevated),
                    ) {
                        if (!media.posterUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = media.posterUrl,
                                contentDescription = media.title,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            PosterFallbackTile(
                                title = media.title,
                                kind = if (media.type == "series") MediaKind.SERIES else MediaKind.MOVIE,
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                    ) {
                        Text(
                            text = media.title,
                            style = MaterialTheme.typography.headlineSmall,
                            color = CinemaColors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!media.originalTitle.isNullOrBlank() && !media.originalTitle.equals(media.title, ignoreCase = true)) {
                            Text(
                                text = media.originalTitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = CinemaColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val typeLabel = stringResource(
                            if (media.type == "series") R.string.library_type_series else R.string.library_type_movie,
                        )
                        val prefixBits = buildList {
                            add(typeLabel)
                            media.year?.let { add(it.toString()) }
                            media.runtime?.let { add(it) }
                        }.joinToString(" · ")
                        val metaAnnotated = buildAnnotatedString {
                            append(prefixBits)
                            media.rating?.let { rating ->
                                append(" · ")
                                withStyle(SpanStyle(color = CinemaColors.Gold)) {
                                    append("★ $rating")
                                }
                            }
                        }
                        Text(
                            text = metaAnnotated,
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = CinemaColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (media.genres.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                            ) {
                                media.genres.take(3).forEach { g ->
                                    Surface(
                                        shape = RoundedCornerShape(CinemaRadius.sm),
                                        color = CinemaColors.SurfaceBright,
                                    ) {
                                        Text(
                                            text = g,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CinemaColors.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.hair),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "overview_and_cta") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
            ) {
                // Canonical order (§6.2): 2. Single primary CTA + context line
                val findSourcesClickLabel = stringResource(R.string.a11y_find_sources_for, media.title)
                // Primary CTA (R-ID-3/10): label and onClickLabel come from PrimaryActionResolver and name the
                // destination ("Reproducir · 1080p, por internet"), never an implicit download.
                val pinResults = detail.rawResults
                val pinDead = remember(activePin, pinResults, assessmentsById) {
                    isPinDead(activePin, pinResults, assessmentsById)
                }
                val phoneCopy = matchingLibraryEntry?.takeIf { it.complete && !it.directPlay }
                val primary = PrimaryActionResolver.resolve(
                    TitlePlayFacts(
                        hasPhoneCopy = phoneCopy != null,
                        hasPinned = activePin != null,
                        pinDead = pinDead,
                        pinnedQuality = activePin?.quality,
                        hasLastSource = matchingLibraryEntry != null,
                        lastSourceQuality = matchingLibraryEntry?.title?.let { extractQuality(it) },
                        castActive = isCastingToTv,
                    ),
                )
                // Without a pin or library copy, the auto-picked release is still played (online), named as such.
                val autoPlay = primary.kind == PrimaryKind.SearchVersion && !pinDead && bestAuto != null
                val primaryLabel = when {
                    autoPlay && isCastingToTv -> ItemStateText.PLAY_ON_TV
                    autoPlay -> ItemStateText.playOnline(extractQuality(bestAuto?.title.orEmpty()))
                    else -> primary.label
                }
                val primaryClickLabel = when {
                    autoPlay && isCastingToTv -> ItemStateText.CLICK_ON_TV
                    autoPlay -> ItemStateText.CLICK_ONLINE
                    else -> primary.onClickLabel
                }
                val isFindSourceAction = primary.kind == PrimaryKind.SearchVersion && !autoPlay
                val pinnedStream = activePin?.takeIf { primary.kind == PrimaryKind.PlayPinned }
                Column(verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs)) {
                    Button(
                        onClick = {
                            when {
                                primary.kind == PrimaryKind.PlayOnPhone && matchingLibraryEntry != null ->
                                    onPlayLibraryEntry(matchingLibraryEntry, seasonArg, epArg)
                                pinnedStream != null ->
                                    onPlayPinned?.invoke(pinnedStream, targetLabel)
                                        ?: onSearchMoreInTab()
                                primary.kind == PrimaryKind.PlayLast && matchingLibraryEntry != null ->
                                    onPlayLibraryEntry(matchingLibraryEntry, seasonArg, epArg)
                                autoPlay && bestAuto != null ->
                                    onStreamResult(bestAuto, seasonArg, epArg, targetLabel)
                                else ->
                                    onSearchMoreInTab()
                            }
                        },
                        enabled = !isFindSourceAction || !detail.isSearching,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CinemaColors.Primary,
                            contentColor = CinemaColors.OnPrimary,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = CinemaSizes.buttonPrimary)
                            .semantics { onClick(label = primaryClickLabel, action = null) },
                    ) {
                        when {
                            isFindSourceAction && detail.isSearching -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White,
                                )
                                Spacer(Modifier.width(CinemaSpacing.sm))
                                Text(
                                    text = stringResource(
                                        R.string.detail_searching_version,
                                        detail.completedProviders,
                                        detail.totalProviders,
                                    ),
                                    style = MaterialTheme.typography.labelLarge.tabular(),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            isFindSourceAction -> {
                                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(CinemaSpacing.xs))
                                Text(text = primaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            else -> {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(CinemaSpacing.xs))
                                Text(text = primaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }

                    if (pinDead) {
                        PinDeadLine(onSearchOther = onRetrySearch)
                    }
                    if (activePin != null && onSetPinMode != null && pinPreferenceUsable(activePin)) {
                        val isPref = activePin.mode == PinMode.PREFERENCE
                        val nextMode = if (isPref) PinMode.EXACT else PinMode.PREFERENCE
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilterChip(
                                selected = isPref,
                                onClick = { onSetPinMode(activePin.scope, nextMode) },
                                label = {
                                    Text(
                                        text = if (isPref) PinModeCopy.PREFERENCE_LABEL else PinModeCopy.EXACT_LABEL,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.PushPin,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }

                    if (autoPlay && bestAuto != null) {
                        val bestSeeders = assessmentsById[bestAuto.id]?.effectiveSeeders ?: bestAuto.seeders
                        val bestSummary = listOfNotNull(
                            bestAuto.languageTag.shortLabel,
                            bestAuto.parsed.qualityBadges.take(2).joinToString(" · ").takeIf { it.isNotEmpty() },
                            bestAuto.sizeText,
                            "↑ $bestSeeders",
                        ).joinToString(" · ")
                        Text(
                            text = "${stringResource(R.string.detail_auto_selection)}: $bestSummary",
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = CinemaColors.Secondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (matchingLibraryEntry == null && autoMissReason != null && !detail.isSearching) {
                        Text(
                            text = autoPickMissMessage(autoMissReason),
                            style = MaterialTheme.typography.bodySmall,
                            color = CinemaColors.Gold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // 3. Secondary 48dp row: [Mi lista] (always available even without source);
                // choosing files lives on each concrete release card's overflow menu.
                val myListLabel = stringResource(R.string.a11y_my_list_toggle)
                val myListState = stringResource(
                    if (isInMyList) R.string.a11y_my_list_added else R.string.a11y_my_list_not_added,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                ) {
                    Surface(
                        shape = CinemaRadius.pill,
                        color = if (isInMyList) CinemaColors.PrimaryMuted else Color.Transparent,
                        border = BorderStroke(
                            1.dp,
                            if (isInMyList) CinemaColors.Primary else CinemaColors.HairlineBorderStrong,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = CinemaSizes.buttonPrimary)
                            .clip(CinemaRadius.pill)
                            .toggleable(
                                value = isInMyList,
                                enabled = onToggleMyList != null,
                                role = Role.Switch,
                                onValueChange = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onToggleMyList?.invoke()
                                },
                            )
                            .semantics {
                                contentDescription = myListLabel
                                stateDescription = myListState
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = CinemaSpacing.md, vertical = CinemaSpacing.xs),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (isInMyList) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                contentDescription = null,
                                tint = if (isInMyList) CinemaColors.Primary else CinemaColors.TextPrimary,
                                modifier = Modifier
                                    .size(18.dp)
                                    .scale(bookmarkScale.value),
                            )
                            Spacer(Modifier.width(CinemaSpacing.xs))
                            Text(
                                text = stringResource(R.string.detail_my_list),
                                style = MaterialTheme.typography.labelLarge,
                                color = CinemaColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // 4. Concrete state line (never «En tu biblioteca»): Descargado / Versión fijada.
                if (phoneCopy != null || activePin != null) {
                    val statusText = when {
                        phoneCopy != null -> stringResource(R.string.badge_downloaded)
                        else -> stringResource(R.string.badge_pinned)
                    }
                    Surface(
                        shape = RoundedCornerShape(CinemaRadius.md),
                        color = CinemaColors.Secondary.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, CinemaColors.Secondary.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = CinemaSizes.rowHeader)
                            .clip(RoundedCornerShape(CinemaRadius.md))
                            .then(
                                if (matchingLibraryEntry != null) {
                                    Modifier.clickable { onOpenLibraryEntry(matchingLibraryEntry) }
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = CinemaSpacing.sm, vertical = CinemaSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                        ) {
                            Icon(
                                imageVector = if (phoneCopy != null) Icons.Default.CloudDownload else Icons.Default.PushPin,
                                contentDescription = null,
                                tint = CinemaColors.Secondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = CinemaColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                // 5. Synopsis
                if (!media.description.isNullOrBlank()) {
                    Text(
                        text = media.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = CinemaColors.TextSecondary,
                        maxLines = if (synopsisExpanded) 16 else 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .animateContentSize()
                            .clickable { synopsisExpanded = !synopsisExpanded },
                    )
                }
            }
        }

        if (media.type == "series") {
            item(key = "series_episodes") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = CinemaSpacing.sm, bottom = CinemaSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = CinemaSpacing.screen),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.detail_episodes),
                            style = MaterialTheme.typography.titleLarge,
                            color = CinemaColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (detail.isLoadingDetails && media.episodes.isEmpty()) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = CinemaColors.Primary,
                            )
                        }
                    }

                    if (seasons.isNotEmpty()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = CinemaSpacing.screen),
                            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                        ) {
                            items(seasons, key = { it }) { seasonNum ->
                                CinemaCompactPill(
                                    label = formatSeasonChipLabel(seasonNum, episodeCountBySeason[seasonNum]),
                                    selected = detail.selectedSeason == seasonNum && detail.selectedEpisode != null,
                                    onClick = { onSelectSeason(seasonNum) },
                                )
                            }
                            item(key = "pack_chip") {
                                CinemaCompactPill(
                                    label = "Pack completo",
                                    selected = detail.selectedEpisode == null,
                                    accentBorderColor = CinemaColors.Secondary.copy(alpha = 0.7f),
                                    selectedContainerColor = CinemaColors.Secondary.copy(alpha = 0.18f),
                                    selectedTextColor = CinemaColors.Secondary,
                                    onClick = { onSelectEpisode(null) },
                                )
                            }
                        }

                        if (episodesForSeason.isNotEmpty()) {
                            LazyRow(
                                state = episodesRowState,
                                contentPadding = PaddingValues(horizontal = CinemaSpacing.screen),
                                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
                            ) {
                                items(episodesForSeason, key = { "${it.season}:${it.episode}" }) { ep ->
                                    EpisodeSelectorCard(
                                        episode = ep,
                                        selected = detail.selectedEpisode == ep.episode,
                                        localFile = localEpisodeFiles[ep.season to ep.episode],
                                        isFutureRelease = isEpisodeFutureRelease(ep.released, todayIso),
                                        onClick = { onSelectEpisode(ep.episode) },
                                    )
                                }
                            }
                        }
                    } else if (!detail.isLoadingDetails) {
                        Text(
                            text = "No se encontró guía de episodios; buscando packs y capítulos de la serie.",
                            style = MaterialTheme.typography.bodySmall,
                            color = CinemaColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = CinemaSpacing.screen),
                        )
                    }
                }
            }
        }

        item(key = "sources_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = CinemaSpacing.md, bottom = CinemaSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = CinemaSpacing.screen,
                                end = CinemaSpacing.screenEndWithIconButton,
                            ),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.hair),
                        ) {
                            Text(
                                text = stringResource(R.string.detail_sources),
                                style = MaterialTheme.typography.titleLarge,
                                color = CinemaColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val statusSub = when {
                                detail.isSearching ->
                                    "Consultando ${detail.completedProviders}/${detail.totalProviders} motores · ${sortedResults.size} encontradas"
                                detail.isScrapingSwarm ->
                                    "${displayList.size} recomendadas (${sortedResults.size} totales) · Verificando semillas…"
                                else ->
                                    "${displayList.size} mostradas de ${sortedResults.size}" +
                                        if (media.type == "series") {
                                            " · " + (detail.selectedEpisode?.let { formatSeasonEpisodeCode(detail.selectedSeason, it) } ?: "Pack / Serie")
                                        } else {
                                            ""
                                        }
                            }
                            Text(
                                text = statusSub,
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = CinemaColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box {
                                IconButton(
                                    onClick = { sortExpanded = true },
                                    modifier = Modifier.defaultMinSize(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Sort,
                                        contentDescription = stringResource(R.string.a11y_sort),
                                        tint = CinemaColors.TextPrimary,
                                    )
                                }
                                DropdownMenu(
                                    expanded = sortExpanded,
                                    onDismissRequest = { sortExpanded = false },
                                ) {
                                    SearchSortOrder.entries.forEach { order ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = order.label,
                                                    fontWeight = if (order == detail.sortOrder) FontWeight.Bold else FontWeight.Normal,
                                                )
                                            },
                                            onClick = {
                                                onSortOrderChange(order)
                                                sortExpanded = false
                                            },
                                        )
                                    }
                                }
                            }
                            IconButton(
                                onClick = onRetrySearch,
                                modifier = Modifier.defaultMinSize(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Actualizar fuentes",
                                    tint = CinemaColors.TextPrimary,
                                )
                            }
                        }
                    }

                    if (detail.isSearching) {
                        LinearProgressIndicator(
                            progress = {
                                if (detail.totalProviders > 0) {
                                    detail.completedProviders.toFloat() / detail.totalProviders.toFloat()
                                } else {
                                    0f
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = CinemaSpacing.screen),
                            color = CinemaColors.Primary,
                            trackColor = CinemaColors.SurfaceBright,
                        )
                    }
                }

                languageGroupingHint(detail.languageFilter, detail.sortOrder)?.let { hint ->
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = CinemaColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = CinemaSpacing.screen),
                    )
                }

                // Second row: language filter chips + reorder + swarm scan controls
                LazyRow(
                    contentPadding = PaddingValues(horizontal = CinemaSpacing.screen),
                    horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(SearchLanguageFilter.entries) { filter ->
                        CinemaCompactPill(
                            label = filter.label,
                            selected = detail.languageFilter == filter,
                            accentBorderColor = CinemaColors.Secondary.copy(alpha = 0.7f),
                            selectedContainerColor = CinemaColors.Secondary.copy(alpha = 0.18f),
                            selectedTextColor = CinemaColors.Secondary,
                            onClick = { onLanguageFilterChange(filter) },
                        )
                    }
                    if (hasPendingReorder) {
                        item(key = "pending_reorder") {
                            CinemaCompactPill(
                                label = pendingReorderLabel(newSinceAnchor),
                                selected = true,
                                accentBorderColor = CinemaColors.PrimarySoft.copy(alpha = 0.7f),
                                selectedContainerColor = CinemaColors.PrimaryMuted,
                                selectedTextColor = CinemaColors.PrimarySoft,
                                onClick = { anchoredIds = latestIds },
                            )
                        }
                    }
                }

                // D11: el escaneo y "Probar N" operan sobre la lista visible, no sobre el total rankeado.
                if (!detail.isSearching && displayList.isNotEmpty() && (onStartScan != null || onDiagnoseTop != null)) {
                    SwarmScanBar(
                        scan = detail.swarmScan,
                        resultCount = displayList.size,
                        probingActive = detail.probingHashes.isNotEmpty(),
                        hasPendingReorder = false,
                        onStartScan = onStartScan?.let { fn -> { n -> fn(n, displayList) } },
                        onPauseScan = onPauseScan,
                        onResumeScan = onResumeScan,
                        onDiagnoseTop = onDiagnoseTop?.let { fn -> { fn(displayList) } },
                        onApplyReorder = { anchoredIds = latestIds },
                        modifier = Modifier.padding(horizontal = CinemaSpacing.screen),
                    )
                }

                if (!detail.isSearching && detail.failures.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = CinemaSpacing.screen),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${detail.failures.size} proveedor(es) sin respuesta: ${detail.failures.joinToString { it.providerName }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = CinemaColors.Gold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onRetrySearch) {
                            Text(stringResource(R.string.release_retry))
                        }
                    }
                }
            }
        }

        if (!detail.isSearching && sortedResults.isEmpty()) {
            item(key = "empty_sources") {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.xs),
                    shape = RoundedCornerShape(CinemaRadius.md),
                    color = CinemaColors.Surface,
                    border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(CinemaSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
                    ) {
                        Text(
                            text = emptySourcesMessage(detail.emptyReason),
                            style = MaterialTheme.typography.bodyMedium,
                            color = CinemaColors.TextSecondary,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                        ) {
                            if (detail.languageFilter != SearchLanguageFilter.AllLanguages) {
                                OutlinedButton(onClick = { onLanguageFilterChange(SearchLanguageFilter.AllLanguages) }) {
                                    Text("Ver todos los idiomas")
                                }
                            }
                            if (media.type == "series" && detail.selectedEpisode != null) {
                                OutlinedButton(onClick = { onSelectEpisode(null) }) {
                                    Text("Buscar pack completo")
                                }
                            }
                            OutlinedButton(onClick = onSearchMoreInTab) {
                                Text("Editar búsqueda")
                            }
                            OutlinedButton(onClick = onRetrySearch) {
                                Text(stringResource(R.string.release_retry))
                            }
                        }
                    }
                }
            }
        }

        items(displayList, key = { it.id }) { res ->
            val canInspect = res.description == null && !res.sourceRecordId.isNullOrBlank()
            val isDownloaded = isResultInLibrary(res, library)
            val isSavedTorrent = (res.normalizedInfoHash ?: res.infoHash)
                ?.lowercase(Locale.ROOT)
                ?.let { it in savedTorrentHashes } == true
            val pinState = releasePinState(res, activePin, assessmentsById[res.id])
            Box(modifier = Modifier.padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.xxs)) {
                TorrentReleaseCard(
                    result = res,
                    isDownloaded = isDownloaded,
                    isDownloading = isResultDownloading(res, library),
                    pinState = pinState,
                    onTogglePin = onTogglePin?.let { fn -> { fn(res, seasonArg, epArg) } },
                    onDownload = onDownloadResult?.let { fn -> { fn(res, targetLabel) } },
                    onSearchOther = onRetrySearch,
                    isSavedTorrent = isSavedTorrent,
                    onToggleSaveTorrent = onToggleSaveTorrent?.let { cb -> { cb(res) } },
                    isEnriching = res.id in detail.enrichingIds,
                    assessment = assessmentsById[res.id],
                    isTopRecommended = res.id == topRecommendedId,
                    isProbingSwarm = res.normalizedInfoHash in detail.probingHashes,
                    isCastingToTv = isCastingToTv,
                    showCleanTitle = false,
                    onInspectDetails = if (canInspect) ({ onInspectResult(res) }) else null,
                    onDiagnoseSwarm = onDiagnoseResult?.let { fn -> { fn(res) } },
                    onStream = { onStreamResult(res, seasonArg, epArg, targetLabel) },
                    onChooseFiles = { onChooseFilesResult(res, targetLabel) },
                )
            }
        }

        if (sortedResults.size > displayList.size || detail.showAllResults) {
            item(key = "show_more_sources") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.xs),
                ) {
                    OutlinedButton(
                        onClick = onToggleShowAll,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = CinemaSizes.buttonPrimary),
                    ) {
                        Icon(Icons.Default.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(CinemaSpacing.xs))
                        Text(
                            text = if (detail.showAllResults) {
                                "Ver solo recomendadas con semillas"
                            } else {
                                "Ver las ${sortedResults.size - displayList.size} fuentes restantes"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeSelectorCard(
    episode: MediaEpisode,
    selected: Boolean,
    localFile: SavedFile? = null,
    isFutureRelease: Boolean = false,
    onClick: () -> Unit,
) {
    val hasProgress = localFile != null && localFile.playbackDurationMs > 0L && localFile.playbackPositionMs > 0L
    val progressFraction = if (hasProgress) {
        (localFile!!.playbackPositionMs.toFloat() / localFile.playbackDurationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val progressStateDesc = if (hasProgress) {
        val pct = (progressFraction * 100f).toInt().coerceIn(0, 100)
        val remMinutes = ((localFile!!.playbackDurationMs - localFile.playbackPositionMs).coerceAtLeast(0L) / 60_000L).toInt()
        val remText = pluralStringResource(R.plurals.a11y_remaining_minutes, remMinutes, remMinutes)
        stringResource(R.string.a11y_state_watched_progress, pct, remText)
    } else {
        null
    }
    val cardStateDesc = when {
        progressStateDesc != null -> progressStateDesc
        localFile != null && localFile.completedAt > 0L -> stringResource(R.string.a11y_state_watched)
        localFile != null -> stringResource(R.string.a11y_state_downloaded)
        else -> null
    }
    val isSelected = selected

    Surface(
        modifier = Modifier
            .width(192.dp)
            .semantics(mergeDescendants = true) {
                this.selected = isSelected
                cardStateDesc?.let { stateDescription = it }
            }
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) CinemaColors.PrimaryMuted.copy(alpha = 0.45f) else CinemaColors.Surface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) CinemaColors.Primary else CinemaColors.HairlineBorder,
        ),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(CinemaColors.SurfaceElevated),
            ) {
                if (!episode.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = episode.thumbnailUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tv,
                            contentDescription = null,
                            tint = CinemaColors.TextSecondary.copy(alpha = 0.6f),
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
                Surface(
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                    shape = RoundedCornerShape(6.dp),
                    color = if (selected) CinemaColors.Primary else Color.Black.copy(alpha = 0.72f),
                ) {
                    Text(
                        text = "E%02d".format(episode.episode),
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (localFile != null) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                        shape = CircleShape,
                        color = Color(0xCC090A0F),
                        border = BorderStroke(1.dp, CinemaColors.Secondary.copy(alpha = 0.8f)),
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Disponible en biblioteca",
                            tint = CinemaColors.Secondary,
                            modifier = Modifier.padding(3.dp).size(12.dp),
                        )
                    }
                } else if (isFutureRelease) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                        shape = RoundedCornerShape(6.dp),
                        color = Color.Black.copy(alpha = 0.76f),
                        border = BorderStroke(1.dp, CinemaColors.Gold.copy(alpha = 0.6f)),
                    ) {
                        Text(
                            text = "Próx.",
                            style = MaterialTheme.typography.labelSmall,
                            color = CinemaColors.Gold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
                if (progressStateDesc != null) {
                    LinearProgressIndicator(
                        progress = { progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .align(Alignment.BottomCenter)
                            .semantics { stateDescription = progressStateDesc },
                        color = CinemaColors.Primary,
                        trackColor = Color.Black.copy(alpha = 0.55f),
                    )
                }
            }
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = episode.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = CinemaColors.TextPrimary,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitleText = episode.overview?.takeIf { it.isNotBlank() }
                    ?: episode.released?.trim()?.take(10)?.takeIf { it.isNotBlank() }?.let { "Emisión: $it" }
                Text(
                    text = subtitleText ?: " ",
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = if (isFutureRelease && episode.overview.isNullOrBlank()) CinemaColors.Gold else CinemaColors.TextSecondary,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** «Esta versión ya no responde · Buscar otra»: polite live region, first focus on the action, ≥ 48 dp. */
@Composable
private fun PinDeadLine(onSearchOther: () -> Unit) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.detail_pin_dead_hint),
            style = MaterialTheme.typography.bodySmall,
            color = CinemaColors.Danger,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = onSearchOther,
            modifier = Modifier
                .heightIn(min = CinemaSizes.touchMin)
                .focusRequester(focusRequester),
        ) {
            Text(text = stringResource(R.string.release_pin_dead_action), maxLines = 1)
        }
    }
}
