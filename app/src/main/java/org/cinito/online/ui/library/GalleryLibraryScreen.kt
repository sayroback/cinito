package org.cinito.online.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import org.cinito.online.R
import org.cinito.online.cast.CastSessionState
import org.cinito.online.metadata.MediaKind
import org.cinito.online.metadata.MediaMetadata
import org.cinito.online.metadata.MediaTitleParser
import org.cinito.online.settings.LibraryViewMode
import org.cinito.online.ui.player.CastTopBarActionButton
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import webtor.app.ContinueWatchingTarget
import webtor.app.DownloadEntry
import webtor.app.DownloadShelfState
import webtor.app.LibraryFilter
import webtor.app.LibrarySort
import webtor.app.SavedFile
import webtor.app.SavedTitle
import webtor.app.continueRow
import webtor.app.downloadRows
import webtor.app.downloadShelfState
import webtor.app.episodeProgressCounts
import webtor.app.historyRows
import webtor.app.myList
import webtor.app.titleKey

private const val ROOT_ROW_LIMIT = 15
private const val CONTINUE_ROW_LIMIT = 10
private const val COMPACT_OVERFLOW_FONT_SCALE = 1.75f

@Suppress("UNUSED_PARAMETER")
@Composable
fun GalleryLibraryScreen(
    cards: List<LibraryMediaCardModel>,
    rawEntries: List<DownloadEntry>,
    metadataMap: Map<String, MediaMetadata>,
    viewMode: LibraryViewMode,
    filter: LibraryFilter,
    sort: LibrarySort,
    searchQuery: String,
    engineStatusLine: String,
    onSearchQueryChange: (String) -> Unit,
    onFilterChange: (LibraryFilter) -> Unit,
    onSortChange: (LibrarySort) -> Unit,
    onViewModeChange: (LibraryViewMode) -> Unit,
    onOpenDetails: (LibraryMediaCardModel) -> Unit,
    onQuickPlay: (DownloadEntry, SavedFile) -> Unit,
    onPauseResume: (DownloadEntry) -> Unit,
    onOpenAddSheet: () -> Unit,
    onNavigateDiscover: () -> Unit,
    onNavigateSearch: () -> Unit,
    castState: CastSessionState = CastSessionState(),
    onOpenCast: (() -> Unit)? = null,
    hiddenAdultCount: Int = 0,
    savedTitles: List<SavedTitle> = emptyList(),
    hideAdult: Boolean = false,
    showMigrationBanner: Boolean = false,
    onDismissMigrationBanner: () -> Unit = {},
    onOpenSavedTitle: ((SavedTitle) -> Unit)? = null,
    onOpenEntry: ((DownloadEntry) -> Unit)? = null,
    onSeeAllMyList: () -> Unit = {},
    onSeeAllHistory: () -> Unit = {},
    onSeeAllDownloads: () -> Unit = {},
    onRemoveFromContinue: ((DownloadEntry, SavedFile) -> Unit)? = null,
    onToggleMyListForEntry: ((DownloadEntry) -> Unit)? = null,
    onToggleMyListForSavedTitle: ((SavedTitle) -> Unit)? = null,
    onToggleWatchedForEntry: ((DownloadEntry) -> Unit)? = null,
    onToggleWatchedForSavedTitle: ((SavedTitle) -> Unit)? = null,
    onDownloadEntry: ((DownloadEntry) -> Unit)? = null,
    onRemoveFromHistory: ((DownloadEntry) -> Unit)? = null,
    onDeleteDownload: ((DownloadEntry) -> Unit)? = null,
    onPlaySavedTitle: ((SavedTitle) -> Unit)? = null,
) {
    val continueTargets = remember(rawEntries, hideAdult) {
        rawEntries.continueRow(hideAdult = hideAdult, limit = CONTINUE_ROW_LIMIT)
    }
    val myListTitles = remember(savedTitles, hideAdult) {
        savedTitles.myList(hideAdult = hideAdult, limit = ROOT_ROW_LIMIT)
    }
    val historyEntries = remember(rawEntries, hideAdult) {
        rawEntries.historyRows(hideAdult = hideAdult, limit = ROOT_ROW_LIMIT)
    }
    val allDownloads = remember(rawEntries, hideAdult) {
        rawEntries.downloadRows(hideAdult = hideAdult, limit = Int.MAX_VALUE)
    }
    val activeOrErrorDownloads = remember(allDownloads) {
        allDownloads.filter { entry ->
            val state = entry.downloadShelfState()
            state == DownloadShelfState.ACTIVE || state == DownloadShelfState.ERROR
        }.take(ROOT_ROW_LIMIT)
    }
    val activeOrErrorDownloadCount = remember(allDownloads) {
        allDownloads.count { entry ->
            val state = entry.downloadShelfState()
            state == DownloadShelfState.ACTIVE || state == DownloadShelfState.ERROR
        }
    }
    val hasErrorDownload = remember(allDownloads) {
        allDownloads.any { it.downloadShelfState() == DownloadShelfState.ERROR }
    }

    val cardsByKey = remember(cards) { cards.associateBy { it.entry.key } }
    val entriesByTitleKey = remember(rawEntries) { rawEntries.groupBy(::titleKey) }
    val savedTitleKeys = remember(savedTitles) { savedTitles.map { it.key }.toSet() }

    var activeMenuTarget by remember { mutableStateOf<LibraryCardMenuTarget?>(null) }

    val openEntryDetails: (DownloadEntry) -> Unit = { entry ->
        if (onOpenEntry != null) {
            onOpenEntry(entry)
        } else {
            val existingCard = cardsByKey[entry.key]
            if (existingCard != null) {
                onOpenDetails(existingCard)
            } else {
                val parsed = MediaTitleParser.parse(
                    entry.title,
                    isAnimeHint = entry.media?.type.equals("anime", ignoreCase = true),
                )
                onOpenDetails(LibraryGalleryBuilder.buildCardModel(entry, metadataMap[parsed.lookupKey]))
            }
        }
    }

    val openSavedTitleDetails: (SavedTitle) -> Unit = { saved ->
        if (onOpenSavedTitle != null) {
            onOpenSavedTitle(saved)
        } else {
            entriesByTitleKey[saved.key]?.firstOrNull()?.let(openEntryDetails)
        }
    }

    val buildEntryActions: (DownloadEntry, SavedFile?, Boolean) -> LibraryCardActions =
        { entry, continueFile, includeRemoveContinue ->
            val matchingSaved = entriesByTitleKey[titleKey(entry)]?.isNotEmpty() == true &&
                titleKey(entry) in savedTitleKeys
            val isInMyList = titleKey(entry) in savedTitleKeys || matchingSaved
            val playFile = continueFile
                ?: cardsByKey[entry.key]?.primaryPlayFile
                ?: entry.files.firstOrNull { it.index in entry.selected || it.isVerifiedComplete }
            val videoFiles = entry.files.filter { it.name.isVideoName() || it.path.isVideoName() }
            val isWatched = videoFiles.isNotEmpty() && videoFiles.all { it.completedAt > 0L }

            LibraryCardActions(
                isInMyList = isInMyList,
                isWatched = isWatched,
                onPlay = playFile?.let { file -> { onQuickPlay(entry, file) } },
                onRemoveFromContinue = if (includeRemoveContinue && continueFile != null) {
                    onRemoveFromContinue?.let { cb -> { cb(entry, continueFile) } }
                } else {
                    null
                },
                onToggleMyList = onToggleMyListForEntry?.let { cb -> { cb(entry) } },
                onToggleWatched = onToggleWatchedForEntry?.let { cb -> { cb(entry) } },
                onDownload = if (entry.directPlay) {
                    onDownloadEntry?.let { cb -> { cb(entry) } }
                } else {
                    null
                },
                onOpenDetails = { openEntryDetails(entry) },
                onRemoveFromHistory = if (entry.lastPlayedAt != null) {
                    onRemoveFromHistory?.let { cb -> { cb(entry) } }
                } else {
                    null
                },
                onDeleteDownload = if (!entry.directPlay) {
                    onDeleteDownload?.let { cb -> { cb(entry) } }
                } else {
                    null
                },
            )
        }

    val buildSavedTitleActions: (SavedTitle) -> LibraryCardActions = { saved ->
        val matchingEntries = entriesByTitleKey[saved.key].orEmpty()
        val primaryEntry = matchingEntries.firstOrNull()
        val playFile = primaryEntry?.let { entry ->
            cardsByKey[entry.key]?.primaryPlayFile
                ?: entry.files.firstOrNull { it.index in entry.selected || it.isVerifiedComplete }
        }
        val videoFiles = matchingEntries.flatMap { e ->
            e.files.filter { it.name.isVideoName() || it.path.isVideoName() }
        }
        val isWatched = videoFiles.isNotEmpty() && videoFiles.all { it.completedAt > 0L }

        LibraryCardActions(
            isInMyList = true,
            isWatched = isWatched,
            onPlay = when {
                onPlaySavedTitle != null -> { { onPlaySavedTitle(saved) } }
                primaryEntry != null && playFile != null -> { { onQuickPlay(primaryEntry, playFile) } }
                else -> null
            },
            onToggleMyList = onToggleMyListForSavedTitle?.let { cb -> { cb(saved) } }
                ?: primaryEntry?.let { entry -> onToggleMyListForEntry?.let { cb -> { cb(entry) } } },
            onToggleWatched = onToggleWatchedForSavedTitle?.let { cb -> { cb(saved) } }
                ?: primaryEntry?.let { entry -> onToggleWatchedForEntry?.let { cb -> { cb(entry) } } },
            onDownload = primaryEntry?.takeIf { it.directPlay }?.let { entry ->
                onDownloadEntry?.let { cb -> { cb(entry) } }
            },
            onOpenDetails = if (onOpenSavedTitle != null || primaryEntry != null) {
                { openSavedTitleDetails(saved) }
            } else {
                null
            },
            onDeleteDownload = primaryEntry?.takeIf { !it.directPlay }?.let { entry ->
                onDeleteDownload?.let { cb -> { cb(entry) } }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaColors.Background),
    ) {
        LibraryRootTopBar(
            activeOrErrorDownloadCount = activeOrErrorDownloadCount,
            hasErrorDownload = hasErrorDownload,
            castState = castState,
            onOpenCast = onOpenCast,
            onSeeAllDownloads = onSeeAllDownloads,
            onOpenAddSheet = onOpenAddSheet,
        )

        if (hiddenAdultCount > 0) {
            Text(
                text = "$hiddenAdultCount ocultos por filtro +18",
                style = MaterialTheme.typography.labelSmall,
                color = CinemaColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(
                    horizontal = CinemaSpacing.screen,
                    vertical = CinemaSpacing.hair,
                ),
            )
        }

        val allRowsEmpty = continueTargets.isEmpty() &&
            myListTitles.isEmpty() &&
            historyEntries.isEmpty() &&
            activeOrErrorDownloads.isEmpty()

        if (allRowsEmpty) {
            if (showMigrationBanner) {
                MigrationNoticeBanner(
                    onDismiss = onDismissMigrationBanner,
                    modifier = Modifier.padding(
                        horizontal = CinemaSpacing.screen,
                        vertical = CinemaSpacing.xs,
                    ),
                )
            }
            EmptyGalleryState(
                onOpenAddSheet = onOpenAddSheet,
                onNavigateDiscover = onNavigateDiscover,
                onNavigateSearch = onNavigateSearch,
            )
        } else {
            val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = CinemaSpacing.xs,
                    bottom = CinemaSpacing.listBottom,
                ),
                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.section),
            ) {
                if (showMigrationBanner) {
                    item(key = "migration_banner") {
                        MigrationNoticeBanner(
                            onDismiss = onDismissMigrationBanner,
                            modifier = Modifier.padding(horizontal = CinemaSpacing.screen),
                        )
                    }
                }

                if (continueTargets.isNotEmpty()) {
                    item(key = "row_continue_watching") {
                        ContinueWatchingRowSection(
                            targets = continueTargets,
                            metadataMap = metadataMap,
                            onPlay = onQuickPlay,
                            buildActions = { target ->
                                buildEntryActions(target.entry, target.file, true)
                            },
                            onOpenMenu = { target, actions ->
                                val parsed = MediaTitleParser.parse(target.entry.title)
                                val displayTitle = target.entry.media?.title?.takeIf { it.isNotBlank() }
                                    ?: parsed.cleanTitle
                                activeMenuTarget = LibraryCardMenuTarget(
                                    title = displayTitle,
                                    subtitle = target.file.name.takeIf { it.isNotBlank() },
                                    actions = actions,
                                )
                            },
                        )
                    }
                }

                if (myListTitles.isNotEmpty()) {
                    item(key = "row_my_list") {
                        MyListRowSection(
                            titles = myListTitles,
                            rawEntries = rawEntries,
                            hideAdult = hideAdult,
                            entriesByTitleKey = entriesByTitleKey,
                            onSeeAll = onSeeAllMyList,
                            onClick = openSavedTitleDetails,
                            buildActions = buildSavedTitleActions,
                            onOpenMenu = { saved, actions ->
                                activeMenuTarget = LibraryCardMenuTarget(
                                    title = saved.title,
                                    subtitle = saved.year?.toString(),
                                    actions = actions,
                                )
                            },
                        )
                    }
                }

                if (historyEntries.isNotEmpty()) {
                    item(key = "row_history") {
                        EntryPosterRowSection(
                            sectionTitle = stringResource(R.string.library_row_history),
                            entries = historyEntries,
                            rawEntries = rawEntries,
                            metadataMap = metadataMap,
                            hideAdult = hideAdult,
                            onSeeAll = onSeeAllHistory,
                            onClick = openEntryDetails,
                            buildActions = { entry -> buildEntryActions(entry, null, false) },
                            onOpenMenu = { entry, actions ->
                                val parsed = MediaTitleParser.parse(entry.title)
                                val displayTitle = entry.media?.title?.takeIf { it.isNotBlank() }
                                    ?: parsed.cleanTitle
                                activeMenuTarget = LibraryCardMenuTarget(
                                    title = displayTitle,
                                    subtitle = (entry.media?.year ?: parsed.year)?.toString(),
                                    actions = actions,
                                )
                            },
                        )
                    }
                }

                if (activeOrErrorDownloads.isNotEmpty()) {
                    item(key = "row_downloads") {
                        EntryPosterRowSection(
                            sectionTitle = stringResource(R.string.library_row_downloads),
                            entries = activeOrErrorDownloads,
                            rawEntries = rawEntries,
                            metadataMap = metadataMap,
                            hideAdult = hideAdult,
                            onSeeAll = onSeeAllDownloads,
                            onClick = openEntryDetails,
                            buildActions = { entry -> buildEntryActions(entry, null, false) },
                            onOpenMenu = { entry, actions ->
                                val parsed = MediaTitleParser.parse(entry.title)
                                val displayTitle = entry.media?.title?.takeIf { it.isNotBlank() }
                                    ?: parsed.cleanTitle
                                activeMenuTarget = LibraryCardMenuTarget(
                                    title = displayTitle,
                                    subtitle = (entry.media?.year ?: parsed.year)?.toString(),
                                    actions = actions,
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    activeMenuTarget?.let { target ->
        LibraryCardOptionsSheet(
            target = target,
            onDismiss = { activeMenuTarget = null },
        )
    }
}

@Composable
private fun LibraryRootTopBar(
    activeOrErrorDownloadCount: Int,
    hasErrorDownload: Boolean,
    castState: CastSessionState,
    onOpenCast: (() -> Unit)?,
    onSeeAllDownloads: () -> Unit,
    onOpenAddSheet: () -> Unit,
) {
    val isLargeFont = LocalDensity.current.fontScale >= COMPACT_OVERFLOW_FONT_SCALE
    var overflowExpanded by remember { mutableStateOf(false) }

    val downloadsDescription = if (activeOrErrorDownloadCount > 0) {
        pluralStringResource(
            R.plurals.a11y_downloads_badge,
            activeOrErrorDownloadCount,
            activeOrErrorDownloadCount,
        )
    } else {
        stringResource(R.string.a11y_downloads)
    }
    val addDescription = stringResource(R.string.a11y_add_torrent)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = CinemaSpacing.screen,
                end = CinemaSpacing.screenEndWithIconButton,
                top = CinemaSpacing.sm,
                bottom = CinemaSpacing.xxs,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.library_title),
            style = MaterialTheme.typography.headlineLarge,
            color = CinemaColors.TextPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = CinemaSpacing.xs),
        )

        if (isLargeFont) {
            Box {
                IconButton(
                    onClick = { overflowExpanded = true },
                    modifier = Modifier.sizeIn(
                        minWidth = CinemaSizes.touchMin,
                        minHeight = CinemaSizes.touchMin,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.a11y_more_options),
                        tint = CinemaColors.TextPrimary,
                    )
                }
                DropdownMenu(
                    expanded = overflowExpanded,
                    onDismissRequest = { overflowExpanded = false },
                ) {
                    if (onOpenCast != null) {
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(Icons.Default.Cast, contentDescription = null)
                            },
                            text = {
                                Text(
                                    text = castState.connectedDevice?.name ?: "Cast",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            onClick = {
                                overflowExpanded = false
                                onOpenCast()
                            },
                        )
                    }
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(Icons.Default.Download, contentDescription = null)
                        },
                        text = {
                            val label = if (activeOrErrorDownloadCount > 0) {
                                "${stringResource(R.string.library_row_downloads)} ($activeOrErrorDownloadCount)"
                            } else {
                                stringResource(R.string.library_row_downloads)
                            }
                            Text(
                                text = label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        onClick = {
                            overflowExpanded = false
                            onSeeAllDownloads()
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(Icons.Default.Add, contentDescription = null)
                        },
                        text = {
                            Text(
                                text = addDescription,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        onClick = {
                            overflowExpanded = false
                            onOpenAddSheet()
                        },
                    )
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onOpenCast != null) {
                    CastTopBarActionButton(
                        castState = castState,
                        onClick = onOpenCast,
                        compact = true,
                    )
                }
                IconButton(
                    onClick = onSeeAllDownloads,
                    modifier = Modifier
                        .sizeIn(
                            minWidth = CinemaSizes.touchMin,
                            minHeight = CinemaSizes.touchMin,
                        )
                        .semantics {
                            contentDescription = downloadsDescription
                        },
                ) {
                    BadgedBox(
                        badge = {
                            if (activeOrErrorDownloadCount > 0) {
                                Badge(
                                    containerColor = if (hasErrorDownload) {
                                        CinemaColors.Danger
                                    } else {
                                        CinemaColors.Primary
                                    },
                                    contentColor = Color.White,
                                ) {
                                    Text(text = activeOrErrorDownloadCount.toString())
                                }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = null,
                            tint = CinemaColors.TextPrimary,
                        )
                    }
                }
                IconButton(
                    onClick = onOpenAddSheet,
                    modifier = Modifier.sizeIn(
                        minWidth = CinemaSizes.touchMin,
                        minHeight = CinemaSizes.touchMin,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = addDescription,
                        tint = CinemaColors.Primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun LibrarySectionHeader(
    title: String,
    itemCount: Int,
    onSeeAll: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val seeAllLabel = stringResource(R.string.a11y_see_all)
    val a11yCountLabel = pluralStringResource(R.plurals.a11y_row_title_count, itemCount, title, itemCount)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = CinemaSizes.rowHeader)
            .let { base ->
                if (onSeeAll != null) {
                    base.clickable(
                        role = Role.Button,
                        onClickLabel = seeAllLabel,
                        onClick = onSeeAll,
                    )
                } else {
                    base
                }
            }
            .semantics {
                heading()
                contentDescription = a11yCountLabel
            }
            .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = CinemaColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onSeeAll != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = CinemaColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun ContinueWatchingRowSection(
    targets: List<ContinueWatchingTarget>,
    metadataMap: Map<String, MediaMetadata>,
    onPlay: (DownloadEntry, SavedFile) -> Unit,
    buildActions: (ContinueWatchingTarget) -> LibraryCardActions,
    onOpenMenu: (ContinueWatchingTarget, LibraryCardActions) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs)) {
        LibrarySectionHeader(
            title = stringResource(R.string.library_row_continue_watching),
            itemCount = targets.size,
            onSeeAll = null,
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = CinemaSpacing.screen),
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
        ) {
            items(
                items = targets,
                key = { "${it.entry.key}:${it.file.index}" },
            ) { target ->
                val parsed = remember(target.entry.title) { MediaTitleParser.parse(target.entry.title) }
                val meta = metadataMap[parsed.lookupKey]
                val actions = buildActions(target)
                ContinueWatchingCard(
                    target = target,
                    onClick = { onPlay(target.entry, target.file) },
                    onMoreClick = { onOpenMenu(target, actions) },
                    modifier = Modifier.fillParentMaxWidth(CinemaSizes.backdropFraction),
                    backdropUrl = meta?.backdropUrl ?: meta?.posterUrl,
                    actions = actions,
                )
            }
        }
    }
}

@Composable
private fun MyListRowSection(
    titles: List<SavedTitle>,
    rawEntries: List<DownloadEntry>,
    hideAdult: Boolean,
    entriesByTitleKey: Map<String, List<DownloadEntry>>,
    onSeeAll: () -> Unit,
    onClick: (SavedTitle) -> Unit,
    buildActions: (SavedTitle) -> LibraryCardActions,
    onOpenMenu: (SavedTitle, LibraryCardActions) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs)) {
        LibrarySectionHeader(
            title = stringResource(R.string.library_row_my_list),
            itemCount = titles.size,
            onSeeAll = onSeeAll,
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = CinemaSpacing.screen),
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
        ) {
            items(
                items = titles,
                key = { it.key },
            ) { saved ->
                val matchingEntries = entriesByTitleKey[saved.key].orEmpty()
                val counts = remember(matchingEntries, hideAdult) {
                    if (matchingEntries.isNotEmpty()) {
                        rawEntries.episodeProgressCounts(saved.key, hideAdult = hideAdult)
                    } else {
                        null
                    }
                }
                val indicator = remember(matchingEntries) {
                    resolveSavedTitleIndicator(matchingEntries)
                }
                val actions = buildActions(saved)
                SavedTitlePosterCard(
                    item = saved,
                    onClick = { onClick(saved) },
                    onMoreClick = { onOpenMenu(saved, actions) },
                    modifier = Modifier.width(CinemaSizes.posterRow),
                    indicator = indicator,
                    watchedEpisodes = counts?.watched ?: 0,
                    totalEpisodes = counts?.total ?: 0,
                    actions = actions,
                )
            }
        }
    }
}

@Composable
private fun EntryPosterRowSection(
    sectionTitle: String,
    entries: List<DownloadEntry>,
    rawEntries: List<DownloadEntry>,
    metadataMap: Map<String, MediaMetadata>,
    hideAdult: Boolean,
    onSeeAll: () -> Unit,
    onClick: (DownloadEntry) -> Unit,
    buildActions: (DownloadEntry) -> LibraryCardActions,
    onOpenMenu: (DownloadEntry, LibraryCardActions) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs)) {
        LibrarySectionHeader(
            title = sectionTitle,
            itemCount = entries.size,
            onSeeAll = onSeeAll,
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = CinemaSpacing.screen),
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
        ) {
            items(
                items = entries,
                key = { it.key },
            ) { entry ->
                val parsed = remember(entry.title, entry.media?.type) {
                    MediaTitleParser.parse(
                        entry.title,
                        isAnimeHint = entry.media?.type.equals("anime", ignoreCase = true),
                    )
                }
                val posterOverride = entry.media?.posterUrl ?: metadataMap[parsed.lookupKey]?.posterUrl
                val key = titleKey(entry)
                val counts = remember(rawEntries, key, hideAdult) {
                    rawEntries.episodeProgressCounts(key, hideAdult = hideAdult)
                }
                val actions = buildActions(entry)
                EntryPosterCard(
                    entry = entry,
                    onClick = { onClick(entry) },
                    onMoreClick = { onOpenMenu(entry, actions) },
                    modifier = Modifier.width(CinemaSizes.posterRow),
                    posterUrlOverride = posterOverride,
                    watchedEpisodes = counts.watched,
                    totalEpisodes = counts.total,
                    actions = actions,
                )
            }
        }
    }
}

private fun resolveSavedTitleIndicator(matchingEntries: List<DownloadEntry>): LibraryPosterIndicator {
    if (matchingEntries.isEmpty()) return LibraryPosterIndicator.None
    val allVideos = matchingEntries.flatMap { e ->
        e.files.filter { it.name.isVideoName() || it.path.isVideoName() }
    }
    if (allVideos.isNotEmpty() && allVideos.all { it.completedAt > 0L }) {
        return LibraryPosterIndicator.Watched
    }
    val hasCompletedDownload = matchingEntries.any {
        !it.directPlay && it.downloadShelfState() == DownloadShelfState.COMPLETED
    }
    if (hasCompletedDownload) {
        return LibraryPosterIndicator.Downloaded
    }
    return LibraryPosterIndicator.None
}

@Composable
private fun MigrationNoticeBanner(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(CinemaRadius.md),
        color = CinemaColors.SurfaceElevated,
        border = BorderStroke(CinemaSpacing.hair / 2, CinemaColors.HairlineBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = CinemaSpacing.md,
                    end = CinemaSpacing.xs,
                    top = CinemaSpacing.xs,
                    bottom = CinemaSpacing.xs,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
        ) {
            Text(
                text = stringResource(R.string.library_migration_banner),
                style = MaterialTheme.typography.bodySmall,
                color = CinemaColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
            ) {
                Text(text = stringResource(R.string.library_migration_banner_dismiss))
            }
        }
    }
}

@Composable
fun PosterFallbackTile(title: String, kind: MediaKind) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        CinemaColors.SurfaceElevated,
                        CinemaColors.PrimaryMuted.copy(alpha = 0.45f),
                    ),
                ),
            )
            .padding(CinemaSpacing.sm),
    ) {
        Text(
            text = when (kind) {
                MediaKind.SERIES -> "SERIE"
                MediaKind.ANIME -> "ANIME"
                MediaKind.MOVIE -> "CINE"
                MediaKind.OTHER -> "MEDIA"
            },
            style = MaterialTheme.typography.labelSmall,
            color = CinemaColors.Primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopStart),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = CinemaColors.TextPrimary,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.CenterStart),
        )
    }
}

@Composable
private fun EmptyGalleryState(
    onOpenAddSheet: () -> Unit,
    onNavigateDiscover: () -> Unit,
    onNavigateSearch: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(CinemaSpacing.lg),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(CinemaRadius.lg),
            color = CinemaColors.Surface,
            border = BorderStroke(CinemaSpacing.hair / 2, CinemaColors.HairlineBorder),
        ) {
            Column(
                modifier = Modifier.padding(CinemaSpacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
            ) {
                Icon(
                    imageVector = Icons.Default.Movie,
                    contentDescription = null,
                    tint = CinemaColors.Primary,
                    modifier = Modifier.size(CinemaSizes.touchMin),
                )
                Text(
                    text = stringResource(R.string.library_empty_root),
                    style = MaterialTheme.typography.titleLarge,
                    color = CinemaColors.TextPrimary,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(CinemaSpacing.xxs))
                Button(
                    onClick = onNavigateDiscover,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CinemaSizes.buttonPrimary),
                ) {
                    Icon(Icons.Default.Explore, contentDescription = null)
                    Spacer(Modifier.width(CinemaSpacing.xs))
                    Text(
                        text = stringResource(R.string.library_empty_root_action),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = onNavigateSearch,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CinemaSizes.buttonPrimary),
                ) {
                    Icon(Icons.Default.Search, contentDescription = null)
                    Spacer(Modifier.width(CinemaSpacing.xs))
                    Text(
                        text = stringResource(R.string.a11y_search),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = onOpenAddSheet,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CinemaSizes.buttonPrimary),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(CinemaSpacing.xs))
                    Text(
                        text = stringResource(R.string.a11y_add_torrent),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun String.isVideoName(): Boolean =
    substringAfterLast('.', "").lowercase() in setOf(
        "mp4", "mkv", "avi", "mov", "webm", "m4v", "ts", "m2ts",
    )
