package org.cinito.online.ui.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.AsyncImage
import org.cinito.online.R
import org.cinito.online.metadata.MediaKind
import org.cinito.online.metadata.MediaTitleParser
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaCompactPill
import org.cinito.online.ui.theme.CinemaCompactSearchField
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import org.cinito.online.ui.theme.tabular
import webtor.app.DownloadEntry
import webtor.app.DownloadShelfState
import webtor.app.HistoryItem
import webtor.app.ItemState
import webtor.app.SAVED_TITLE_BT_PREFIX
import webtor.app.SavedFile
import webtor.app.SavedKind
import webtor.app.SavedTitle
import webtor.app.downloadShelfState
import webtor.app.episodeProgressCounts
import webtor.app.formatBytes
import webtor.app.formatEta
import webtor.app.formatPeers
import webtor.app.formatSpeed
import webtor.app.isVideoName
import webtor.app.liveDownloadSpeed
import webtor.app.liveStatus
import webtor.app.resumeFile
import webtor.app.selectedEta
import webtor.app.titleKey
import kotlin.math.roundToInt

/** Sections supported by [LibrarySeeAllScreen] (§3.1). */
enum class LibrarySection {
    MY_LIST,
    HISTORY,
    DOWNLOADS,
}

/** Sort options available in [LibrarySeeAllScreen] (§3.1). */
enum class LibrarySeeAllSort {
    ADDED,
    RECENT,
    NAME,
}

/** Content-type filter chips for Mi lista and Historial (§3.1). */
enum class LibraryContentFilter {
    ALL,
    MOVIES,
    SERIES,
    ANIME,
}

/**
 * Transfer-state filter chips for Descargas (§3.1). v2: no «Listas» chip — finished downloads live in
 * «En este teléfono»; this list holds only active, paused or failed transfers.
 */
enum class DownloadFilter {
    ALL,
    ACTIVE,
    ERRORS,
}

/**
 * Full-section "Ver todo" screen for Mi lista, Historial, and Descargas (§3.1, §3.5, §3.6).
 */
@Composable
fun LibrarySeeAllScreen(
    section: LibrarySection,
    myListItems: List<SavedTitle> = emptyList(),
    historyEntries: List<DownloadEntry> = emptyList(),
    downloadEntries: List<DownloadEntry> = emptyList(),
    allEntries: List<DownloadEntry> = emptyList(),
    savedTitleKeys: Set<String> = remember(myListItems) { myListItems.mapTo(HashSet()) { it.key } },
    historyLimit: Int = 100,
    engineStatusLine: String = "",
    freeSpaceText: String? = null,
    onBack: () -> Unit,
    onOpenSavedTitle: (SavedTitle) -> Unit,
    onOpenEntry: (DownloadEntry) -> Unit,
    onQuickPlayEntry: (DownloadEntry, SavedFile) -> Unit = { _, _ -> },
    onPauseResumeDownload: (DownloadEntry) -> Unit = {},
    onToggleMyListForSaved: (SavedTitle) -> Unit = {},
    onToggleMyListForEntry: (DownloadEntry) -> Unit = {},
    onToggleWatched: (DownloadEntry) -> Unit = {},
    onRemoveFromHistory: (DownloadEntry) -> Unit = {},
    onDeleteDownload: (DownloadEntry) -> Unit = {},
    onDownloadEntry: ((DownloadEntry) -> Unit)? = null,
    onCastEntry: (DownloadEntry, SavedFile?) -> Unit = { _, _ -> },
    pinnedScopes: Set<webtor.app.PinScope> = emptySet(),
    castActive: Boolean = false,
    inUseKey: String? = null,
    onExplore: () -> Unit = {},
    modifier: Modifier = Modifier,
    historyItems: List<HistoryItem> = emptyList(),
    onPlayHistoryItem: ((HistoryItem) -> Unit)? = null,
    onOpenHistoryItem: ((HistoryItem) -> Unit)? = null,
    onRemoveHistoryItem: ((HistoryItem) -> Unit)? = null,
) {
    var searchExpanded by rememberSaveable(section) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(section) { mutableStateOf("") }
    var sort by rememberSaveable(section) {
        mutableStateOf(
            when (section) {
                LibrarySection.MY_LIST -> LibrarySeeAllSort.ADDED
                LibrarySection.HISTORY -> LibrarySeeAllSort.RECENT
                LibrarySection.DOWNLOADS -> LibrarySeeAllSort.ADDED
            },
        )
    }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var contentFilter by rememberSaveable(section) { mutableStateOf(LibraryContentFilter.ALL) }
    var originFilter by rememberSaveable(section) { mutableStateOf<SavedKind?>(null) }
    var downloadFilter by rememberSaveable(section) { mutableStateOf(DownloadFilter.ALL) }
    var menuTarget by remember { mutableStateOf<LibraryCardMenuTarget?>(null) }

    val entriesByTitleKey = remember(allEntries) {
        allEntries.groupBy { titleKey(it) }
    }
    val entriesByInfoHash = remember(allEntries) {
        allEntries.associateBy { it.key.lowercase() }
    }
    val resolveSavedTitleEntries: (SavedTitle) -> List<DownloadEntry> = { saved ->
        if (saved.kind == SavedKind.TORRENT) {
            val hash = saved.torrent?.infohash?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                ?: saved.key.removePrefix(SAVED_TITLE_BT_PREFIX)
                    .lowercase()
                    .takeIf { saved.key.startsWith(SAVED_TITLE_BT_PREFIX) }
            val byHash = hash?.let { entriesByInfoHash[it] }
            if (byHash != null) listOf(byHash) else entriesByTitleKey[saved.key].orEmpty()
        } else {
            entriesByTitleKey[saved.key].orEmpty()
        }
    }

    val titleRes = when (section) {
        LibrarySection.MY_LIST -> R.string.library_row_my_list
        LibrarySection.HISTORY -> R.string.library_row_history
        LibrarySection.DOWNLOADS -> R.string.library_row_downloads
    }

    val normalizedQuery = searchQuery.trim()

    val filteredMyList = remember(myListItems, contentFilter, originFilter, normalizedQuery, sort, entriesByTitleKey, entriesByInfoHash) {
        if (section != LibrarySection.MY_LIST) emptyList()
        else {
            myListItems
                .filter { item ->
                    (originFilter == null || item.kind == originFilter) &&
                        matchesContentFilter(item.type, item.title, contentFilter) &&
                        (normalizedQuery.isEmpty() || item.title.contains(normalizedQuery, ignoreCase = true))
                }
                .let { list ->
                    when (sort) {
                        LibrarySeeAllSort.ADDED -> list.sortedWith(
                            compareByDescending<SavedTitle> { it.savedAt }.thenBy { it.title.lowercase() },
                        )
                        LibrarySeeAllSort.RECENT -> list.sortedWith(
                            compareByDescending<SavedTitle> { title ->
                                resolveSavedTitleEntries(title).maxOfOrNull { it.lastPlayedAt ?: 0L } ?: title.savedAt
                            }.thenBy { it.title.lowercase() },
                        )
                        LibrarySeeAllSort.NAME -> list.sortedBy { it.title.lowercase() }
                    }
                }
        }
    }

    val filteredHistoryItems = remember(historyItems, contentFilter, normalizedQuery, sort) {
        if (section != LibrarySection.HISTORY || historyItems.isEmpty()) emptyList()
        else {
            historyItems
                .filter { item ->
                    matchesContentFilter(item.type, item.title, contentFilter) &&
                        (normalizedQuery.isEmpty() ||
                            item.title.contains(normalizedQuery, ignoreCase = true) ||
                            (item.episodeTitle?.contains(normalizedQuery, ignoreCase = true) == true) ||
                            item.fileName.contains(normalizedQuery, ignoreCase = true))
                }
                .let { list ->
                    when (sort) {
                        LibrarySeeAllSort.RECENT, LibrarySeeAllSort.ADDED ->
                            list.sortedByDescending { it.watchedAt }
                        LibrarySeeAllSort.NAME ->
                            list.sortedWith(
                                compareBy<HistoryItem> { it.title.lowercase() }
                                    .thenByDescending { it.watchedAt },
                            )
                    }
                }
        }
    }

    val filteredHistory = remember(historyEntries, contentFilter, normalizedQuery, sort) {
        if (section != LibrarySection.HISTORY) emptyList()
        else {
            historyEntries
                .filter { entry ->
                    matchesEntryContentFilter(entry, contentFilter) &&
                        (normalizedQuery.isEmpty() || entryDisplayTitle(entry).contains(normalizedQuery, ignoreCase = true))
                }
                .let { list ->
                    when (sort) {
                        LibrarySeeAllSort.ADDED -> list.sortedWith(
                            compareByDescending<DownloadEntry> { it.addedAt }.thenBy { entryDisplayTitle(it).lowercase() },
                        )
                        LibrarySeeAllSort.RECENT -> list.sortedWith(
                            compareByDescending<DownloadEntry> { it.lastPlayedAt ?: 0L }
                                .thenByDescending { it.addedAt },
                        )
                        LibrarySeeAllSort.NAME -> list.sortedBy { entryDisplayTitle(it).lowercase() }
                    }
                }
        }
    }

    val filteredDownloads = remember(downloadEntries, downloadFilter, normalizedQuery, sort) {
        if (section != LibrarySection.DOWNLOADS) emptyList()
        else {
            downloadEntries
                .filter { entry ->
                    entry.downloadShelfState() != DownloadShelfState.COMPLETED &&
                        matchesDownloadFilter(entry, downloadFilter) &&
                        (normalizedQuery.isEmpty() || entryDisplayTitle(entry).contains(normalizedQuery, ignoreCase = true))
                }
                .let { list ->
                    when (sort) {
                        LibrarySeeAllSort.ADDED -> list.sortedWith(
                            compareByDescending<DownloadEntry> { it.addedAt }.thenBy { entryDisplayTitle(it).lowercase() },
                        )
                        LibrarySeeAllSort.RECENT -> list.sortedWith(
                            compareByDescending<DownloadEntry> { it.lastPlayedAt ?: it.addedAt }
                                .thenByDescending { it.addedAt },
                        )
                        LibrarySeeAllSort.NAME -> list.sortedBy { entryDisplayTitle(it).lowercase() }
                    }
                }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CinemaColors.Background)
            .statusBarsPadding(),
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = CinemaSpacing.screenEndWithIconButton,
                    end = CinemaSpacing.screenEndWithIconButton,
                    top = CinemaSpacing.xs,
                    bottom = CinemaSpacing.xxs,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.sizeIn(
                    minWidth = CinemaSizes.touchMin,
                    minHeight = CinemaSizes.touchMin,
                ),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.a11y_back),
                    tint = CinemaColors.TextPrimary,
                )
            }

            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.headlineSmall,
                color = CinemaColors.TextPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = CinemaSpacing.xs),
            )

            IconButton(
                onClick = {
                    if (searchExpanded && searchQuery.isNotEmpty()) {
                        searchQuery = ""
                    } else {
                        searchExpanded = !searchExpanded
                        if (!searchExpanded) searchQuery = ""
                    }
                },
                modifier = Modifier.sizeIn(
                    minWidth = CinemaSizes.touchMin,
                    minHeight = CinemaSizes.touchMin,
                ),
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = stringResource(R.string.a11y_search),
                    tint = if (searchExpanded) CinemaColors.Primary else CinemaColors.TextPrimary,
                )
            }

            Box {
                IconButton(
                    onClick = { sortMenuExpanded = true },
                    modifier = Modifier.sizeIn(
                        minWidth = CinemaSizes.touchMin,
                        minHeight = CinemaSizes.touchMin,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Sort,
                        contentDescription = stringResource(R.string.a11y_sort),
                        tint = CinemaColors.TextPrimary,
                    )
                }
                DropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { sortMenuExpanded = false },
                ) {
                    LibrarySeeAllSort.entries.forEach { option ->
                        val labelRes = when (option) {
                            LibrarySeeAllSort.ADDED -> R.string.library_sort_added
                            LibrarySeeAllSort.RECENT -> R.string.library_sort_recent
                            LibrarySeeAllSort.NAME -> R.string.library_sort_az
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(labelRes),
                                    fontWeight = if (option == sort) FontWeight.Bold else FontWeight.Normal,
                                )
                            },
                            onClick = {
                                sort = option
                                sortMenuExpanded = false
                            },
                        )
                    }
                }
            }
        }

        // Inline search field
        AnimatedVisibility(visible = searchExpanded) {
            CinemaCompactSearchField(
                query = searchQuery,
                submittedQuery = searchQuery.trim(),
                placeholder = stringResource(R.string.a11y_search),
                onQueryChange = { searchQuery = it },
                onSubmit = {},
                onClear = { searchQuery = "" },
                submitContentDescription = stringResource(R.string.a11y_search),
                modifier = Modifier.padding(
                    horizontal = CinemaSpacing.screen,
                    vertical = CinemaSpacing.xxs,
                ),
            )
        }

        // Section subtitle (History rule) or telemetry header (Downloads) BEFORE chips (§6.1)
        when (section) {
            LibrarySection.HISTORY -> {
                Text(
                    text = stringResource(R.string.library_history_subtitle, historyLimit),
                    style = MaterialTheme.typography.bodySmall,
                    color = CinemaColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.xxs),
                )
            }
            LibrarySection.DOWNLOADS -> {
                DownloadsTelemetryHeader(
                    engineStatusLine = engineStatusLine,
                    freeSpaceText = freeSpaceText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.xxs),
                )
            }
            LibrarySection.MY_LIST -> Unit
        }

        // Single-line LazyRow filter chips (§3.1)
        LazyRow(
            contentPadding = PaddingValues(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.xxs),
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (section == LibrarySection.DOWNLOADS) {
                items(DownloadFilter.entries, key = { it.name }) { filterOption ->
                    val labelRes = when (filterOption) {
                        DownloadFilter.ALL -> R.string.library_filter_all
                        DownloadFilter.ACTIVE -> R.string.library_filter_active
                        DownloadFilter.ERRORS -> R.string.library_filter_errors
                    }
                    CinemaCompactPill(
                        label = stringResource(labelRes),
                        selected = downloadFilter == filterOption,
                        onClick = { downloadFilter = filterOption },
                    )
                }
            } else {
                items(LibraryContentFilter.entries, key = { it.name }) { filterOption ->
                    val labelRes = when (filterOption) {
                        LibraryContentFilter.ALL -> R.string.library_filter_all
                        LibraryContentFilter.MOVIES -> R.string.library_filter_movies
                        LibraryContentFilter.SERIES -> R.string.library_filter_series
                        LibraryContentFilter.ANIME -> R.string.library_filter_anime
                    }
                    CinemaCompactPill(
                        label = stringResource(labelRes),
                        selected = contentFilter == filterOption,
                        onClick = { contentFilter = filterOption },
                    )
                }
            }
        }

        if (section == LibrarySection.MY_LIST && myListItems.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.hair),
                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                modifier = Modifier.fillMaxWidth(),
            ) {
                item(key = "origin_all") {
                    CinemaCompactPill(
                        label = stringResource(R.string.library_filter_origin_all),
                        selected = originFilter == null,
                        onClick = { originFilter = null },
                    )
                }
                item(key = "origin_catalog") {
                    CinemaCompactPill(
                        label = stringResource(R.string.library_filter_origin_catalog),
                        selected = originFilter == SavedKind.CATALOG,
                        onClick = { originFilter = SavedKind.CATALOG },
                    )
                }
                item(key = "origin_torrent") {
                    CinemaCompactPill(
                        label = stringResource(R.string.library_filter_origin_torrent),
                        selected = originFilter == SavedKind.TORRENT,
                        onClick = { originFilter = SavedKind.TORRENT },
                    )
                }
            }
        }

        // Body
        when (section) {
            LibrarySection.MY_LIST -> {
                if (filteredMyList.isEmpty()) {
                    SeeAllEmptyState(
                        message = stringResource(R.string.library_empty_my_list),
                        actionLabel = stringResource(R.string.library_empty_explore_action),
                        onAction = onExplore,
                    )
                } else {
                    val gridState = rememberSaveable(section, saver = LazyGridState.Saver) { LazyGridState() }
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(CinemaSizes.posterGridMin),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = CinemaSpacing.screen,
                            end = CinemaSpacing.screen,
                            top = CinemaSpacing.xs,
                            bottom = CinemaSpacing.listBottom,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
                    ) {
                        items(filteredMyList, key = { it.key }) { item ->
                            val group = resolveSavedTitleEntries(item)
                            val progress = remember(group) { episodeProgressCounts(group) }
                            val primaryEntry = remember(group) {
                                group.maxByOrNull { it.lastPlayedAt ?: it.addedAt }
                            }
                            val hasDownload = group.any { !it.directPlay && it.downloadShelfState() == DownloadShelfState.COMPLETED }
                            val allWatched = group.isNotEmpty() && group.all { entry ->
                                entry.files.isNotEmpty() && entry.files.any { it.completedAt > 0L }
                            }
                            val indicator = when {
                                allWatched -> LibraryPosterIndicator.Watched
                                hasDownload -> LibraryPosterIndicator.Downloaded
                                else -> LibraryPosterIndicator.None
                            }
                            val actions = LibraryCardActions(
                                isInMyList = true,
                                isWatched = allWatched,
                                onPlay = primaryEntry?.let { entry ->
                                    val playable = entry.resumeFile() ?: entry.files.firstOrNull { it.name.isVideoName() || it.path.isVideoName() }
                                    playable?.let { file -> { onQuickPlayEntry(entry, file) } }
                                },
                                onToggleMyList = { onToggleMyListForSaved(item) },
                                onToggleWatched = primaryEntry?.let { entry -> { onToggleWatched(entry) } },
                                onDownload = primaryEntry?.takeIf { it.directPlay }?.let { entry ->
                                    onDownloadEntry?.let { cb -> { cb(entry) } }
                                },
                                onOpenDetails = { onOpenSavedTitle(item) },
                                onDeleteDownload = primaryEntry?.takeIf { !it.directPlay }?.let { entry ->
                                    { onDeleteDownload(entry) }
                                },
                            )
                            val openMenu = {
                                menuTarget = LibraryCardMenuTarget(
                                    title = item.title,
                                    subtitle = item.year?.toString(),
                                    actions = actions,
                                )
                            }
                            SavedTitlePosterCard(
                                item = item,
                                onClick = { onOpenSavedTitle(item) },
                                onMoreClick = openMenu,
                                indicator = indicator,
                                watchedEpisodes = progress.watched,
                                totalEpisodes = progress.total,
                                actions = actions,
                            )
                        }
                    }
                }
            }

            LibrarySection.HISTORY -> {
                if (historyItems.isNotEmpty()) {
                    if (filteredHistoryItems.isEmpty()) {
                        SeeAllEmptyState(
                            message = stringResource(R.string.library_empty_history),
                            actionLabel = null,
                            onAction = null,
                        )
                    } else {
                        val gridState = rememberSaveable(section, saver = LazyGridState.Saver) { LazyGridState() }
                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Adaptive(CinemaSizes.posterGridMin),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = CinemaSpacing.screen,
                                end = CinemaSpacing.screen,
                                top = CinemaSpacing.xs,
                                bottom = CinemaSpacing.listBottom,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
                            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
                        ) {
                            items(filteredHistoryItems, key = { it.id }) { item ->
                                val actions = LibraryCardActions(
                                    isWatched = item.completed,
                                    onPlay = onPlayHistoryItem?.let { cb -> { cb(item) } },
                                    onOpenDetails = onOpenHistoryItem?.let { cb -> { cb(item) } },
                                    onRemoveFromHistory = onRemoveHistoryItem?.let { cb -> { cb(item) } },
                                )
                                val openMenu = {
                                    val epSubtitle = if (item.season != null && item.episode != null) {
                                        val ep = "T${item.season} E${item.episode}"
                                        if (!item.episodeTitle.isNullOrBlank()) "$ep · ${item.episodeTitle}" else ep
                                    } else {
                                        item.quality ?: item.year?.toString()
                                    }
                                    menuTarget = LibraryCardMenuTarget(
                                        title = item.title,
                                        subtitle = epSubtitle,
                                        actions = actions,
                                    )
                                }
                                HistoryItemPosterCard(
                                    item = item,
                                    onClick = {
                                        if (onPlayHistoryItem != null) {
                                            onPlayHistoryItem(item)
                                        } else {
                                            onOpenHistoryItem?.invoke(item)
                                        }
                                    },
                                    onMoreClick = openMenu,
                                    actions = actions,
                                )
                            }
                        }
                    }
                } else if (filteredHistory.isEmpty()) {
                    SeeAllEmptyState(
                        message = stringResource(R.string.library_empty_history),
                        actionLabel = null,
                        onAction = null,
                    )
                } else {
                    val gridState = rememberSaveable(section, saver = LazyGridState.Saver) { LazyGridState() }
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(CinemaSizes.posterGridMin),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = CinemaSpacing.screen,
                            end = CinemaSpacing.screen,
                            top = CinemaSpacing.xs,
                            bottom = CinemaSpacing.listBottom,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
                    ) {
                        items(filteredHistory, key = { it.key }) { entry ->
                            val tKey = remember(entry.key, entry.media?.id) { titleKey(entry) }
                            val group = entriesByTitleKey[tKey].orEmpty()
                            val progress = remember(group) { episodeProgressCounts(group) }
                            val isInMyList = tKey in savedTitleKeys
                            val playable = entry.resumeFile() ?: entry.files.firstOrNull { it.name.isVideoName() || it.path.isVideoName() }
                            val itemState = ItemState.of(
                                entry.toItemFacts(
                                    inMyList = isInMyList,
                                    pinned = isEntryPinned(pinnedScopes, tKey, entry.media?.season, entry.media?.episode),
                                    castActive = castActive,
                                    inUse = inUseKey == entry.key,
                                ),
                            )
                            val actions = entryCardActions(
                                entry = entry,
                                state = itemState,
                                playFile = playable,
                                callbacks = LocalItemCallbacks(onCastEntry = onCastEntry),
                                onPlay = onQuickPlayEntry,
                                onOpenDetails = { onOpenEntry(entry) },
                                onToggleMyList = onToggleMyListForEntry,
                                onToggleWatched = onToggleWatched,
                                onRemoveFromHistory = onRemoveFromHistory,
                                onDeleteDownload = onDeleteDownload,
                                onDownload = onDownloadEntry,
                            )
                            val openMenu = {
                                menuTarget = LibraryCardMenuTarget(
                                    title = entryDisplayTitle(entry),
                                    subtitle = entry.media?.year?.toString(),
                                    actions = actions,
                                )
                            }
                            EntryPosterCard(
                                entry = entry,
                                onClick = { onOpenEntry(entry) },
                                onMoreClick = openMenu,
                                watchedEpisodes = progress.watched,
                                totalEpisodes = progress.total,
                                actions = actions,
                            )
                        }
                    }
                }
            }

            LibrarySection.DOWNLOADS -> {
                if (filteredDownloads.isEmpty()) {
                    SeeAllEmptyState(
                        message = stringResource(R.string.library_empty_downloads),
                        actionLabel = stringResource(R.string.library_empty_explore_action),
                        onAction = onExplore,
                    )
                } else {
                    val listState = rememberSaveable(section, saver = LazyListState.Saver) { LazyListState() }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = CinemaSpacing.screen,
                            end = CinemaSpacing.screen,
                            top = CinemaSpacing.xs,
                            bottom = CinemaSpacing.listBottom,
                        ),
                        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
                    ) {
                        items(filteredDownloads, key = { it.key }) { entry ->
                            val tKey = remember(entry.key, entry.media?.id) { titleKey(entry) }
                            val isInMyList = tKey in savedTitleKeys
                            val playable = entry.resumeFile() ?: entry.files.firstOrNull { it.name.isVideoName() || it.path.isVideoName() }
                            val itemState = ItemState.of(
                                entry.toItemFacts(
                                    inMyList = isInMyList,
                                    pinned = isEntryPinned(pinnedScopes, tKey, entry.media?.season, entry.media?.episode),
                                    castActive = castActive,
                                    inUse = inUseKey == entry.key,
                                ),
                            )
                            val actions = entryCardActions(
                                entry = entry,
                                state = itemState,
                                playFile = playable,
                                callbacks = LocalItemCallbacks(onCastEntry = onCastEntry),
                                onPlay = onQuickPlayEntry,
                                onOpenDetails = { onOpenEntry(entry) },
                                onToggleMyList = onToggleMyListForEntry,
                                onToggleWatched = onToggleWatched,
                                onRemoveFromHistory = onRemoveFromHistory,
                                onDeleteDownload = onDeleteDownload,
                            )
                            DownloadSeeAllRowCard(
                                entry = entry,
                                onClick = { onOpenEntry(entry) },
                                onPauseResume = { onPauseResumeDownload(entry) },
                                onMoreClick = {
                                    menuTarget = LibraryCardMenuTarget(
                                        title = entryDisplayTitle(entry),
                                        subtitle = buildDownloadTelemetryLine(entry),
                                        actions = actions,
                                    )
                                },
                                actions = actions,
                            )
                        }
                    }
                }
            }
        }
    }

    menuTarget?.let { target ->
        LibraryCardOptionsSheet(
            target = target,
            onDismiss = { menuTarget = null },
        )
    }
}

@Composable
private fun DownloadsTelemetryHeader(
    engineStatusLine: String,
    freeSpaceText: String?,
    modifier: Modifier = Modifier,
) {
    if (engineStatusLine.isBlank() && freeSpaceText.isNullOrBlank()) return
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
    ) {
        if (engineStatusLine.isNotBlank()) {
            Text(
                text = engineStatusLine,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = CinemaColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
        if (!freeSpaceText.isNullOrBlank()) {
            Text(
                text = stringResource(R.string.library_free_space, freeSpaceText),
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = CinemaColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadSeeAllRowCard(
    entry: DownloadEntry,
    onClick: () -> Unit,
    onPauseResume: () -> Unit,
    onMoreClick: () -> Unit,
    actions: LibraryCardActions? = null,
) {
    val parsed = remember(entry.title, entry.media?.type) {
        MediaTitleParser.parse(
            entry.title,
            isAnimeHint = entry.media?.type.equals("anime", ignoreCase = true),
        )
    }
    val displayTitle = entry.media?.title?.takeIf { it.isNotBlank() } ?: parsed.cleanTitle
    val isSeries = entry.media?.type.equals("series", ignoreCase = true) ||
        entry.media?.type.equals("anime", ignoreCase = true) ||
        parsed.kind == MediaKind.SERIES ||
        parsed.kind == MediaKind.ANIME
    val telemetryLine = buildDownloadTelemetryLine(entry)
    val shelfState = entry.downloadShelfState()
    val showPauseResume = shelfState != DownloadShelfState.COMPLETED && !entry.controlsBusy()
    val isStoppedOrPaused = entry.paused || entry.engineId == null || shelfState == DownloadShelfState.ERROR
    val pct = (entry.progress * 100f).roundToInt().coerceIn(0, 100)
    // The spoken state comes from ItemState (no «↓»/«%» telemetry symbols); the visual line keeps the numbers.
    val a11yStateDesc = actions?.itemState?.stateDescription ?: when (shelfState) {
        DownloadShelfState.COMPLETED -> stringResource(R.string.a11y_state_downloaded)
        DownloadShelfState.ACTIVE -> stringResource(R.string.a11y_state_downloading, pct)
        DownloadShelfState.PAUSED -> stringResource(R.string.a11y_state_paused, pct)
        DownloadShelfState.ERROR -> stringResource(R.string.a11y_state_error)
    }
    val pauseResumeLabel = stringResource(
        if (isStoppedOrPaused) R.string.a11y_download_resume_for else R.string.a11y_download_pause_for,
        displayTitle,
    )
    val customA11yActions = rememberDownloadRowCustomActions(
        actions = actions,
        pauseResumeAction = if (showPauseResume) pauseResumeLabel to onPauseResume else null,
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CinemaRadius.md))
            .semantics(mergeDescendants = true) {
                if (!a11yStateDesc.isNullOrBlank()) {
                    stateDescription = a11yStateDesc
                }
                if (customA11yActions.isNotEmpty()) {
                    customActions = customA11yActions
                }
            }
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onMoreClick,
                onLongClickLabel = stringResource(R.string.a11y_more_options_for, displayTitle),
            ),
        shape = RoundedCornerShape(CinemaRadius.md),
        color = CinemaColors.Surface,
        border = BorderStroke(CinemaSpacing.hair / 2, CinemaColors.HairlineBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CinemaSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
        ) {
            Box(
                modifier = Modifier
                    .width(CinemaSizes.rowTwoLine)
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(CinemaRadius.poster))
                    .background(CinemaColors.SurfaceElevated),
            ) {
                val posterUrl = entry.media?.posterUrl
                if (!posterUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = posterUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    PosterFallbackTile(
                        title = displayTitle,
                        kind = if (isSeries) MediaKind.SERIES else MediaKind.MOVIE,
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
            ) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = CinemaColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = telemetryLine,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = if (shelfState == DownloadShelfState.ERROR) CinemaColors.Danger else CinemaColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (shelfState != DownloadShelfState.COMPLETED) {
                    LinearProgressIndicator(
                        progress = { entry.progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(CinemaSpacing.xxs)
                            .clip(CinemaRadius.pill)
                            .semantics {
                                if (!a11yStateDesc.isNullOrBlank()) {
                                    stateDescription = a11yStateDesc
                                }
                            },
                        color = if (shelfState == DownloadShelfState.ERROR) CinemaColors.Danger else CinemaColors.Primary,
                        trackColor = CinemaColors.SurfaceBright,
                    )
                }
            }

            if (showPauseResume) {
                IconButton(
                    onClick = onPauseResume,
                    modifier = Modifier.sizeIn(
                        minWidth = CinemaSizes.touchMin,
                        minHeight = CinemaSizes.touchMin,
                    ),
                ) {
                    Icon(
                        imageVector = if (isStoppedOrPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = pauseResumeLabel,
                        tint = CinemaColors.TextPrimary,
                    )
                }
            }

            IconButton(
                onClick = onMoreClick,
                modifier = Modifier.sizeIn(
                    minWidth = CinemaSizes.touchMin,
                    minHeight = CinemaSizes.touchMin,
                ),
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.a11y_more_options_for, displayTitle),
                    tint = CinemaColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun SeeAllEmptyState(
    message: String,
    actionLabel: String?,
    onAction: (() -> Unit)?,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(CinemaSpacing.lg),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.md),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = CinemaColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
            if (actionLabel != null && onAction != null) {
                Button(
                    onClick = onAction,
                    modifier = Modifier.heightIn(min = CinemaSizes.buttonPrimary),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CinemaColors.Primary,
                        contentColor = CinemaColors.OnPrimary,
                    ),
                ) {
                    Text(
                        text = actionLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun entryDisplayTitle(entry: DownloadEntry): String {
    val mediaTitle = entry.media?.title?.takeIf { it.isNotBlank() }
    if (mediaTitle != null) return mediaTitle
    return MediaTitleParser.parse(
        entry.title,
        isAnimeHint = entry.media?.type.equals("anime", ignoreCase = true),
    ).cleanTitle
}

private fun matchesContentFilter(
    mediaType: String?,
    title: String,
    filter: LibraryContentFilter,
): Boolean {
    if (filter == LibraryContentFilter.ALL) return true
    val isAnime = mediaType.equals("anime", ignoreCase = true)
    val parsed = MediaTitleParser.parse(title, isAnimeHint = isAnime)
    val effectiveKind = when {
        isAnime -> MediaKind.ANIME
        mediaType.equals("series", ignoreCase = true) -> MediaKind.SERIES
        mediaType.equals("movie", ignoreCase = true) -> MediaKind.MOVIE
        else -> parsed.kind
    }
    return when (filter) {
        LibraryContentFilter.ALL -> true
        LibraryContentFilter.MOVIES -> effectiveKind == MediaKind.MOVIE || effectiveKind == MediaKind.OTHER
        LibraryContentFilter.SERIES -> effectiveKind == MediaKind.SERIES
        LibraryContentFilter.ANIME -> effectiveKind == MediaKind.ANIME
    }
}

private fun matchesEntryContentFilter(
    entry: DownloadEntry,
    filter: LibraryContentFilter,
): Boolean {
    if (filter == LibraryContentFilter.ALL) return true
    val isAnime = entry.media?.type.equals("anime", ignoreCase = true)
    val parsed = MediaTitleParser.parse(entry.title, isAnimeHint = isAnime)
    val hasMultipleVideos = entry.files.count { it.name.isVideoName() || it.path.isVideoName() } > 1
    val effectiveKind = when {
        isAnime || parsed.kind == MediaKind.ANIME -> MediaKind.ANIME
        entry.media?.type.equals("series", ignoreCase = true) ||
            parsed.kind == MediaKind.SERIES ||
            hasMultipleVideos -> MediaKind.SERIES
        else -> MediaKind.MOVIE
    }
    return when (filter) {
        LibraryContentFilter.ALL -> true
        LibraryContentFilter.MOVIES -> effectiveKind == MediaKind.MOVIE
        LibraryContentFilter.SERIES -> effectiveKind == MediaKind.SERIES
        LibraryContentFilter.ANIME -> effectiveKind == MediaKind.ANIME
    }
}

private fun matchesDownloadFilter(
    entry: DownloadEntry,
    filter: DownloadFilter,
): Boolean = when (filter) {
    DownloadFilter.ALL -> true
    DownloadFilter.ACTIVE -> entry.downloadShelfState() == DownloadShelfState.ACTIVE ||
        entry.downloadShelfState() == DownloadShelfState.PAUSED
    DownloadFilter.ERRORS -> entry.downloadShelfState() == DownloadShelfState.ERROR
}

private fun buildDownloadTelemetryLine(entry: DownloadEntry): String {
    val pct = (entry.progress * 100f).roundToInt().coerceIn(0, 100)
    val parts = mutableListOf<String>()
    when (entry.downloadShelfState()) {
        DownloadShelfState.COMPLETED -> {
            parts += entry.stateLabel()
            if (entry.total > 0L) parts += formatBytes(entry.total)
        }
        DownloadShelfState.ERROR -> {
            parts += entry.error ?: entry.status?.error ?: entry.stateLabel()
        }
        DownloadShelfState.PAUSED -> {
            parts += "$pct%"
            parts += entry.stateLabel()
            if (entry.total > 0L) {
                parts += "${formatBytes(entry.downloaded)} / ${formatBytes(entry.total)}"
            }
        }
        DownloadShelfState.ACTIVE -> {
            parts += "$pct%"
            entry.liveDownloadSpeed()?.takeIf { it > 0L }?.let { parts += "↓ ${formatSpeed(it)}" }
            entry.liveStatus()?.numPeers?.takeIf { it >= 0 }?.let { parts += formatPeers(it) }
            entry.selectedEta()?.let { formatEta(it) }?.let { parts += it }
        }
    }
    return parts.joinToString(" · ")
}

@Composable
private fun rememberDownloadRowCustomActions(
    actions: LibraryCardActions?,
    pauseResumeAction: Pair<String, () -> Unit>? = null,
): List<CustomAccessibilityAction> {
    val prefix = pauseResumeAction?.let { (label, cb) ->
        listOf(CustomAccessibilityAction(label) { cb(); true })
    }.orEmpty()
    if (actions == null) return prefix
    val itemState = actions.itemState
    val onAction = actions.onAction
    if (itemState != null && onAction != null) {
        return prefix + itemState.menu
            .filter { it.blockedReason == null }
            .map { entry -> CustomAccessibilityAction(entry.label) { onAction(entry.action); true } }
    }
    val playLabel = stringResource(R.string.detail_play)
    val myListLabel = stringResource(
        if (actions.isInMyList) R.string.library_menu_remove_my_list else R.string.library_menu_add_my_list,
    )
    val detailsLabel = stringResource(R.string.library_menu_details)
    val deleteDownloadLabel = stringResource(R.string.library_menu_delete_download)

    return prefix + buildList {
        actions.onPlay?.let { cb ->
            add(CustomAccessibilityAction(playLabel) { cb(); true })
        }
        actions.onToggleMyList?.let { cb ->
            add(CustomAccessibilityAction(myListLabel) { cb(); true })
        }
        actions.onOpenDetails?.let { cb ->
            add(CustomAccessibilityAction(detailsLabel) { cb(); true })
        }
        actions.onDeleteDownload?.let { cb ->
            add(CustomAccessibilityAction(deleteDownloadLabel) { cb(); true })
        }
    }
}
