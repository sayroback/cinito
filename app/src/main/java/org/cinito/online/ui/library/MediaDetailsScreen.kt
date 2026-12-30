package org.cinito.online.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import org.cinito.online.R
import org.cinito.online.cast.CastSessionState
import org.cinito.online.metadata.AudioTrackProbeRepository
import org.cinito.online.metadata.ContainerProbeResult
import org.cinito.online.metadata.MediaKind
import org.cinito.online.ui.explore.formatSeasonChipLabel
import org.cinito.online.ui.explore.sortSeasonNumbers
import org.cinito.online.ui.player.CastTopBarActionButton
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaCompactPill
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import org.cinito.online.ui.theme.tabular
import webtor.app.DownloadEntry
import webtor.app.PrimaryAction
import webtor.app.PrimaryKind
import webtor.app.SavedFile
import webtor.app.WebtorApp
import webtor.app.formatBytes
import webtor.app.formatEta
import webtor.app.formatSpeed
import webtor.app.local.LocalDeleteCopy
import webtor.app.local.LocalItem
import webtor.app.playbackTime

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MediaDetailsScreen(
    card: LibraryMediaCardModel,
    showRawFilenames: Boolean,
    onBack: () -> Unit,
    onPlayFile: (DownloadEntry, SavedFile, Boolean) -> Unit,
    onPauseResume: (DownloadEntry) -> Unit,
    onOpenFiles: (DownloadEntry) -> Unit,
    onDelete: (DownloadEntry) -> Unit,
    castState: CastSessionState = CastSessionState(),
    onOpenCast: (() -> Unit)? = null,
    isInMyList: Boolean = false,
    onToggleMyList: (() -> Unit)? = null,
    onFindSource: (() -> Unit)? = null,
    /** v2: destination of the main button, from `PrimaryActionResolver` (null keeps the v1 labels). */
    primaryAction: PrimaryAction? = null,
    /** Plays the pinned / last version over the internet when the entry has no file on the phone. */
    onPlayOnline: (() -> Unit)? = null,
    /** Non-null when viewing a folder/picked video: hides torrent controls and exposes «Borrar archivo» ONLY here. */
    localItem: LocalItem? = null,
    onHideLocal: (() -> Unit)? = null,
    onDeleteLocalFile: (() -> Unit)? = null,
    isSavedTorrent: Boolean = false,
    onToggleSaveTorrent: (() -> Unit)? = null,
    onDownloadOffline: (() -> Unit)? = null,
) {
    BackHandler(onBack = onBack)

    val seasons = remember(card.episodesBySeason) { sortSeasonNumbers(card.episodesBySeason.keys) }
    val initialSeason = remember(card.entry.key, seasons, card.primaryEpisode?.season) {
        card.primaryEpisode?.season?.takeIf { it in seasons } ?: seasons.firstOrNull() ?: 1
    }
    var selectedSeason by rememberSaveable(card.entry.key) {
        mutableIntStateOf(initialSeason)
    }
    val effectiveSeason = if (selectedSeason in seasons) selectedSeason else initialSeason
    var synopsisExpanded by remember(card.entry.key) { mutableStateOf(false) }
    var fileQualityExpanded by rememberSaveable(card.entry.key) { mutableStateOf(false) }

    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as WebtorApp }
    val probeRepo = app.audioProbeRepository
    val probesMap by probeRepo.probes.collectAsState()
    val probingKeys by probeRepo.probingKeys.collectAsState()
    val scope = rememberCoroutineScope()
    val entryInfoHash = remember(card.entry) { AudioTrackProbeRepository.extractEntryInfoHash(card.entry) }

    val primaryFile = card.primaryPlayFile
    val hasResume = (primaryFile?.playbackPositionMs ?: 0L) > 5_000L
    val primaryItem = primaryFile?.let { file -> card.flatVideos.find { it.fileIndex == file.index } }
    val canPlayPrimary = primaryItem?.canPlay == true

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaColors.Background),
        contentPadding = PaddingValues(bottom = CinemaSpacing.listBottom),
    ) {
        // 1. Hero (§6.2)
        item(key = "hero") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 296.dp),
            ) {
                val heroImg = card.backdropUrl ?: card.posterUrl
                if (!heroImg.isNullOrBlank()) {
                    AsyncImage(
                        model = heroImg,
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

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 296.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = CinemaSpacing.sm, vertical = CinemaSpacing.sm),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier
                                .size(CinemaSizes.touchMin)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.56f)),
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
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.sm),
                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(96.dp)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(CinemaRadius.md))
                                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(CinemaRadius.md))
                                .background(CinemaColors.SurfaceElevated),
                        ) {
                            if (!card.posterUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = card.posterUrl,
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            } else {
                                PosterFallbackTile(card.displayTitle, card.kind)
                            }
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                        ) {
                            Text(
                                text = card.displayTitle,
                                style = MaterialTheme.typography.headlineSmall,
                                color = CinemaColors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val originalTitle = card.metadata?.originalTitle
                            if (!originalTitle.isNullOrBlank() && !originalTitle.equals(card.displayTitle, ignoreCase = true)) {
                                Text(
                                    text = originalTitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = CinemaColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val typeLabel = if (card.kind == MediaKind.SERIES || card.kind == MediaKind.ANIME) {
                                stringResource(R.string.library_type_series)
                            } else {
                                stringResource(R.string.library_type_movie)
                            }
                            val prefixBits = buildList {
                                add(typeLabel)
                                card.year?.let { add(it.toString()) }
                                card.metadata?.runtime?.let { add(it) }
                            }.joinToString(" · ")
                            val ratingText = card.rating
                            Text(
                                text = buildAnnotatedString {
                                    append(prefixBits)
                                    if (!ratingText.isNullOrBlank()) {
                                        append(" · ")
                                        withStyle(SpanStyle(color = CinemaColors.Gold)) {
                                            append("★ $ratingText")
                                        }
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = CinemaColors.TextSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (card.genres.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                                    verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                                ) {
                                    card.genres.take(3).forEach { g ->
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
                                                modifier = Modifier.padding(
                                                    horizontal = CinemaSpacing.xs,
                                                    vertical = CinemaSpacing.hair,
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Primary CTA + Context, 3. Secondary Row (Mi lista + Desde el inicio), 4. Status Line (§6.2)
        item(key = "actions") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.sm),
            ) {
                val epLabel = if (primaryItem?.season != null && primaryItem.episode != null) {
                    stringResource(R.string.library_season_episode, primaryItem.season, primaryItem.episode)
                } else {
                    null
                }

                if (primaryFile != null) {
                    val isCasting = castState.isConnected
                    val label = when {
                        isCasting && hasResume && card.isSeriesLayout && epLabel != null ->
                            stringResource(R.string.detail_continue_on_tv_episode, epLabel)
                        isCasting && hasResume ->
                            stringResource(R.string.detail_continue_on_tv)
                        isCasting && card.isSeriesLayout && epLabel != null ->
                            stringResource(R.string.detail_continue_on_tv_episode, epLabel)
                        isCasting ->
                            stringResource(R.string.detail_continue_on_tv)
                        hasResume && card.isSeriesLayout && epLabel != null ->
                            stringResource(R.string.detail_continue_episode, epLabel)
                        hasResume ->
                            stringResource(R.string.detail_continue)
                        card.isSeriesLayout && epLabel != null ->
                            "${stringResource(R.string.detail_play)} $epLabel"
                        else ->
                            stringResource(R.string.detail_play)
                    }

                    // Never `enabled = false` (R-A11Y): if the file cannot be played the tap opens the file list
                    // so the user can repair it, and the button stays focusable with full contrast.
                    val primaryClick = {
                        if (canPlayPrimary) onPlayFile(card.entry, primaryFile, false) else onOpenFiles(card.entry)
                    }
                    Button(
                        onClick = primaryClick,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = CinemaSizes.buttonPrimary)
                            .semantics {
                                if (primaryAction != null) {
                                    onClick(label = primaryAction.onClickLabel) {
                                        primaryClick()
                                        true
                                    }
                                }
                            },
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(CinemaSpacing.xs))
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    if (hasResume) {
                        val remainingMs = (primaryFile.playbackDurationMs - primaryFile.playbackPositionMs).coerceAtLeast(0L)
                        val contextText = if (primaryFile.playbackDurationMs > 0L) {
                            val remainingMin = (remainingMs / 60_000L).toInt().coerceAtLeast(1)
                            pluralStringResource(R.plurals.library_remaining_minutes, remainingMin, remainingMin)
                        } else {
                            playbackTime(primaryFile.playbackPositionMs)
                        }
                        Spacer(Modifier.height(CinemaSpacing.xxs))
                        Text(
                            text = contextText,
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = CinemaColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                    }
                } else if (
                    primaryAction != null &&
                    (primaryAction.kind == PrimaryKind.PlayPinned || primaryAction.kind == PrimaryKind.PlayLast) &&
                    onPlayOnline != null
                ) {
                    Button(
                        onClick = onPlayOnline,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = CinemaSizes.buttonPrimary)
                            .semantics {
                                onClick(label = primaryAction.onClickLabel) {
                                    onPlayOnline()
                                    true
                                }
                            },
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(CinemaSpacing.xs))
                        Text(primaryAction.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else if (onFindSource != null) {
                    val findSourceSemanticsLabel = stringResource(R.string.a11y_find_sources_for, card.displayTitle)
                    Button(
                        onClick = onFindSource,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = CinemaSizes.buttonPrimary)
                            .semantics {
                                onClick(label = findSourceSemanticsLabel) {
                                    onFindSource()
                                    true
                                }
                            },
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null)
                        Spacer(Modifier.width(CinemaSpacing.xs))
                        Text(
                            text = stringResource(R.string.detail_find_source),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(Modifier.height(CinemaSpacing.sm))

                // Secondary row of 48dp: [Guardar torrent | Mi lista] + [Desde el inicio]
                val myListLabel = stringResource(R.string.a11y_my_list_toggle)
                val myListAdded = stringResource(R.string.a11y_my_list_added)
                val myListNotAdded = stringResource(R.string.a11y_my_list_not_added)
                val saveTorrentLabel = stringResource(
                    if (isSavedTorrent) R.string.detail_saved_torrent else R.string.detail_save_torrent,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                ) {
                    if (card.entry.directPlay && onToggleSaveTorrent != null) {
                        Surface(
                            shape = CinemaRadius.pill,
                            color = if (isSavedTorrent) CinemaColors.PrimaryMuted else Color.Transparent,
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isSavedTorrent) CinemaColors.Primary else CinemaColors.HairlineBorderStrong,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = CinemaSizes.buttonPrimary)
                                .clip(CinemaRadius.pill)
                                .toggleable(
                                    value = isSavedTorrent,
                                    role = Role.Switch,
                                    onValueChange = { onToggleSaveTorrent() },
                                )
                                .semantics {
                                    stateDescription = if (isSavedTorrent) myListAdded else myListNotAdded
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = CinemaSpacing.md, vertical = CinemaSpacing.sm),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = if (isSavedTorrent) Icons.Default.BookmarkAdded else Icons.Default.Bolt,
                                    contentDescription = null,
                                    tint = if (isSavedTorrent) CinemaColors.PrimarySoft else CinemaColors.TextPrimary,
                                    modifier = Modifier.size(CinemaSpacing.md),
                                )
                                Spacer(Modifier.width(CinemaSpacing.xs))
                                Text(
                                    text = saveTorrentLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = CinemaColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        Surface(
                            shape = CinemaRadius.pill,
                            color = if (isInMyList) CinemaColors.PrimaryMuted else Color.Transparent,
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isInMyList) CinemaColors.Primary else CinemaColors.HairlineBorderStrong,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = CinemaSizes.buttonPrimary)
                                .clip(CinemaRadius.pill)
                                .toggleable(
                                    value = isInMyList,
                                    enabled = onToggleMyList != null,
                                    role = Role.Switch,
                                    onValueChange = { onToggleMyList?.invoke() },
                                )
                                .semantics {
                                    stateDescription = if (isInMyList) myListAdded else myListNotAdded
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = CinemaSpacing.md, vertical = CinemaSpacing.sm),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = if (isInMyList) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                    contentDescription = null,
                                    tint = if (isInMyList) CinemaColors.PrimarySoft else CinemaColors.TextPrimary,
                                    modifier = Modifier.size(CinemaSpacing.md),
                                )
                                Spacer(Modifier.width(CinemaSpacing.xs))
                                Text(
                                    text = myListLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = CinemaColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    if (primaryFile != null && hasResume && canPlayPrimary) {
                        OutlinedButton(
                            onClick = { onPlayFile(card.entry, primaryFile, true) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = CinemaSizes.buttonPrimary),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Replay,
                                contentDescription = null,
                                modifier = Modifier.size(CinemaSpacing.md),
                            )
                            Spacer(Modifier.width(CinemaSpacing.xs))
                            Text(
                                text = stringResource(R.string.detail_from_start),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Single-row status line (§3.3 & §6.2)
                if (card.entry.directPlay) {
                    Spacer(Modifier.height(CinemaSpacing.sm))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = CinemaSizes.rowHeader)
                            .clip(RoundedCornerShape(CinemaRadius.sm))
                            .clickable { fileQualityExpanded = true }
                            .padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = null,
                            tint = if (isSavedTorrent) CinemaColors.Secondary else CinemaColors.PrimarySoft,
                            modifier = Modifier.size(CinemaSpacing.md),
                        )
                        Text(
                            text = stringResource(
                                if (isSavedTorrent) {
                                    R.string.detail_saved_torrent_status
                                } else {
                                    R.string.detail_streaming_zero_gb
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = CinemaColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else if (!card.swarm.isDirectPlay && !card.swarm.isCompleted) {
                    val pct = (card.entry.progress * 100f).toInt().coerceIn(0, 100)
                    Spacer(Modifier.height(CinemaSpacing.sm))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = CinemaSizes.rowHeader)
                            .clip(RoundedCornerShape(CinemaRadius.sm))
                            .clickable { fileQualityExpanded = true }
                            .padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "${stringResource(R.string.detail_status_downloading, pct)} ›",
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = CinemaColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // 5. Synopsis (§6.2: 3 lines with animateContentSize)
        if (!card.description.isNullOrBlank()) {
            item(key = "synopsis") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = CinemaSpacing.screen,
                            end = CinemaSpacing.screen,
                            top = CinemaSpacing.md,
                        ),
                ) {
                    Text(
                        text = card.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = CinemaColors.TextSecondary,
                        maxLines = if (synopsisExpanded) 14 else 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize()
                            .clickable { synopsisExpanded = !synopsisExpanded },
                    )
                }
            }
        }

        // 6. Episodes (§6.2)
        if (card.flatVideos.size > 1 || seasons.size > 1) {
            item(key = "seasons_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = CinemaSpacing.screen,
                            end = CinemaSpacing.screen,
                            top = CinemaSpacing.sectionDetail,
                            bottom = CinemaSpacing.xs,
                        ),
                    verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                ) {
                    Text(
                        text = stringResource(R.string.detail_episodes),
                        style = MaterialTheme.typography.titleLarge,
                        color = CinemaColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (seasons.size > 1) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs)) {
                            items(seasons, key = { it }) { seasonNum ->
                                CinemaCompactPill(
                                    label = formatSeasonChipLabel(seasonNum, card.episodesBySeason[seasonNum]?.size),
                                    selected = effectiveSeason == seasonNum,
                                    onClick = { selectedSeason = seasonNum },
                                )
                            }
                        }
                    }
                }
            }

            val episodesToShow = if (card.episodesBySeason.isNotEmpty()) {
                card.episodesBySeason[effectiveSeason] ?: card.flatVideos
            } else {
                card.flatVideos
            }

            item(key = "episodes_probe_warmup_$effectiveSeason") {
                LaunchedEffect(card.entry.key, effectiveSeason, card.entry.engineId, episodesToShow.size) {
                    episodesToShow
                        .filter { isInspectableContainerName(it.rawFileName) && (!it.file.uri.isNullOrBlank() || !card.entry.engineId.isNullOrBlank()) }
                        .take(10)
                        .forEach { ep ->
                            if (AudioTrackProbeRepository.lookupFromMap(probesMap, card.entry.key, entryInfoHash, ep.fileIndex) == null) {
                                probeRepo.probeFile(
                                    entryKey = card.entry.key,
                                    infoHash = entryInfoHash,
                                    fileIndex = ep.fileIndex,
                                    fileName = ep.rawFileName,
                                    fileLength = ep.sizeBytes,
                                    engineId = card.entry.engineId,
                                    contentUri = ep.file.uri,
                                )
                            }
                        }
                }
            }

            items(episodesToShow, key = { it.fileIndex }) { ep ->
                val isResumeTarget = card.flatVideos.size > 1 && ep.fileIndex == card.primaryPlayFile?.index
                val epProbe = AudioTrackProbeRepository.lookupFromMap(probesMap, card.entry.key, entryInfoHash, ep.fileIndex)
                val epProbing = AudioTrackProbeRepository.entryKey(card.entry.key, ep.fileIndex) in probingKeys
                val canInspectEp = isInspectableContainerName(ep.rawFileName) && (!ep.file.uri.isNullOrBlank() || !card.entry.engineId.isNullOrBlank())
                EpisodeRowCard(
                    item = ep,
                    showRawFilename = showRawFilenames,
                    isResumeTarget = isResumeTarget,
                    verifiedProbe = epProbe,
                    isProbingAudio = epProbing,
                    onInspectAudio = if (canInspectEp && epProbe == null && !epProbing) {
                        {
                            scope.launch {
                                probeRepo.probeFile(
                                    entryKey = card.entry.key,
                                    infoHash = entryInfoHash,
                                    fileIndex = ep.fileIndex,
                                    fileName = ep.rawFileName,
                                    fileLength = ep.sizeBytes,
                                    engineId = card.entry.engineId,
                                    contentUri = ep.file.uri,
                                    forceRefresh = true,
                                )
                            }
                        }
                    } else {
                        null
                    },
                    onClick = { onPlayFile(card.entry, ep.file, false) },
                )
            }
        }

        // 7. Technical block at the end: "Archivo y calidad" (§3.3 & §6.2)
        item(key = "file_quality") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = CinemaSpacing.screen,
                        end = CinemaSpacing.screen,
                        top = CinemaSpacing.sectionDetail,
                    ),
                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CinemaSizes.rowHeader)
                        .clip(RoundedCornerShape(CinemaRadius.sm))
                        .clickable { fileQualityExpanded = !fileQualityExpanded }
                        .padding(vertical = CinemaSpacing.xs),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.detail_file_quality),
                        style = MaterialTheme.typography.titleLarge,
                        color = CinemaColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (fileQualityExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        tint = CinemaColors.TextSecondary,
                    )
                }

                AnimatedVisibility(visible = fileQualityExpanded) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
                    ) {
                        if (localItem != null) {
                            Surface(
                                shape = RoundedCornerShape(CinemaRadius.md),
                                color = CinemaColors.Surface,
                                border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(CinemaSpacing.sm),
                                    verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                                ) {
                                    val originLabel = when {
                                        localItem.isPicked -> "Archivo elegido"
                                        !localItem.folderName.isNullOrBlank() -> "De tu carpeta · ${localItem.folderName}"
                                        else -> "De tu carpeta"
                                    }
                                    Text(
                                        text = originLabel,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = CinemaColors.Secondary,
                                    )
                                    Text(
                                        text = "${localItem.name} · ${formatBytes(localItem.sizeBytes.coerceAtLeast(0L))}",
                                        style = MaterialTheme.typography.bodySmall.tabular(),
                                        color = CinemaColors.TextSecondary,
                                    )
                                }
                            }
                        } else {
                        // Swarm telemetry
                        Surface(
                            shape = RoundedCornerShape(CinemaRadius.md),
                            color = CinemaColors.Surface,
                            border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(CinemaSpacing.sm),
                                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = card.swarm.statusLabel,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (card.swarm.isError) CinemaColors.Danger else CinemaColors.Secondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "${card.swarm.peersConnected} peers",
                                        style = MaterialTheme.typography.labelMedium.tabular(),
                                        color = CinemaColors.TextSecondary,
                                        maxLines = 1,
                                    )
                                }
                                val speedLine = buildList {
                                    if (card.swarm.downloadSpeedBps > 0L) add("↓ ${formatSpeed(card.swarm.downloadSpeedBps)}")
                                    if (card.swarm.uploadSpeedBps > 0L) add("↑ ${formatSpeed(card.swarm.uploadSpeedBps)}")
                                    formatEta(card.swarm.etaMs)?.let { add(it) }
                                    if (card.entry.total > 0L) add("${formatBytes(card.entry.downloaded)} / ${formatBytes(card.entry.total)}")
                                }.joinToString(" · ")
                                if (speedLine.isNotEmpty()) {
                                    Text(
                                        text = speedLine,
                                        style = MaterialTheme.typography.bodySmall.tabular(),
                                        color = CinemaColors.TextSecondary,
                                    )
                                }
                                if (!card.swarm.isCompleted && !card.swarm.isDirectPlay) {
                                    LinearProgressIndicator(
                                        progress = { card.entry.progress },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(CinemaSpacing.xxs)
                                            .clip(RoundedCornerShape(CinemaSpacing.hair)),
                                        color = CinemaColors.Primary,
                                        trackColor = CinemaColors.SurfaceBright,
                                    )
                                }
                                if (card.subtitleFiles.isNotEmpty()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Subtitles,
                                            contentDescription = null,
                                            modifier = Modifier.size(CinemaSpacing.md),
                                            tint = CinemaColors.Primary,
                                        )
                                        Text(
                                            text = "${card.subtitleFiles.size} archivo(s) de subtítulos detectados en el torrent",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = CinemaColors.TextSecondary,
                                        )
                                    }
                                }
                            }
                        }
                        }

                        if (primaryFile != null) {
                            VerifiedTracksCard(
                                fileName = primaryFile.name,
                                fileLength = primaryFile.length,
                                engineId = card.entry.engineId,
                                fileIndex = primaryFile.index,
                                contentUri = primaryFile.uri,
                                autoProbe = primaryFile.uri != null || !card.entry.engineId.isNullOrBlank(),
                                entryKey = card.entry.key,
                                infoHash = entryInfoHash,
                            )
                        }

                        if (localItem != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (onHideLocal != null) {
                                    OutlinedButton(
                                        onClick = onHideLocal,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = CinemaSizes.buttonPrimary),
                                    ) {
                                        Text("Quitar de la biblioteca", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (onDeleteLocalFile != null) {
                                    OutlinedButton(
                                        onClick = onDeleteLocalFile,
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CinemaColors.Danger),
                                        border = BorderStroke(1.dp, CinemaColors.Danger.copy(alpha = 0.55f)),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = CinemaSizes.buttonPrimary),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = null,
                                            modifier = Modifier.size(CinemaSpacing.md),
                                        )
                                        Spacer(Modifier.width(CinemaSpacing.xs))
                                        Text(LocalDeleteCopy.ACTION, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        } else {
                        val showPauseResume = !card.entry.directPlay && !card.swarm.isCompleted && !card.entry.controlsBusy()
                        val isStoppedOrPaused = card.entry.paused || card.entry.engineId == null || card.swarm.isError
                        if (card.entry.directPlay && onDownloadOffline != null) {
                            OutlinedButton(
                                onClick = onDownloadOffline,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = CinemaSizes.buttonPrimary),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(CinemaSpacing.md),
                                )
                                Spacer(Modifier.width(CinemaSpacing.xs))
                                Text(
                                    text = stringResource(R.string.detail_download_offline),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (showPauseResume) {
                                OutlinedButton(
                                    onClick = { onPauseResume(card.entry) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = CinemaSizes.buttonPrimary),
                                ) {
                                    Icon(
                                        imageVector = if (isStoppedOrPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                        contentDescription = null,
                                        modifier = Modifier.size(CinemaSpacing.md),
                                    )
                                    Spacer(Modifier.width(CinemaSpacing.xs))
                                    Text(
                                        text = if (isStoppedOrPaused) {
                                            stringResource(R.string.detail_resume)
                                        } else {
                                            stringResource(R.string.detail_pause)
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = { onOpenFiles(card.entry) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = CinemaSizes.buttonPrimary),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(CinemaSpacing.md),
                                )
                                Spacer(Modifier.width(CinemaSpacing.xs))
                                Text(
                                    text = "${stringResource(R.string.detail_files)} (${card.entry.files.size})",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = { onDelete(card.entry) },
                                modifier = Modifier.size(CinemaSizes.touchMin),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = stringResource(
                                        if (card.entry.directPlay && isSavedTorrent) {
                                            R.string.detail_remove_saved_torrent
                                        } else {
                                            R.string.detail_delete_download
                                        },
                                    ),
                                    tint = CinemaColors.Danger,
                                )
                            }
                        }

                        if (showRawFilenames) {
                            Text(
                                text = "Torrent: ${card.entry.title}",
                                style = MaterialTheme.typography.bodySmall,
                                color = CinemaColors.TextSecondary,
                            )
                        }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRowCard(
    item: EpisodeUiItem,
    showRawFilename: Boolean,
    isResumeTarget: Boolean,
    verifiedProbe: ContainerProbeResult? = null,
    isProbingAudio: Boolean = false,
    onInspectAudio: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    var tracksExpanded by remember(item.fileIndex) { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.xxs)
            .clickable(enabled = item.canPlay, onClick = onClick),
        shape = RoundedCornerShape(CinemaRadius.md),
        color = if (isResumeTarget) CinemaColors.PrimaryMuted.copy(alpha = 0.28f) else CinemaColors.Surface,
        border = BorderStroke(
            width = if (isResumeTarget) CinemaSpacing.hair else 1.dp,
            color = if (isResumeTarget) CinemaColors.Primary else CinemaColors.HairlineBorder,
        ),
    ) {
        Column(
            modifier = Modifier.padding(CinemaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
            ) {
                Box(
                    modifier = Modifier
                        .width(104.dp)
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(CinemaRadius.sm))
                        .background(CinemaColors.SurfaceElevated),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!item.thumbnailUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = item.thumbnailUrl,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Text(
                            text = item.episode?.let { "E%02d".format(it) } ?: "▶",
                            style = MaterialTheme.typography.titleMedium.tabular(),
                            color = CinemaColors.Primary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (item.playbackDurationMs > 0L && item.playbackPositionMs > 0L) {
                        val frac = (item.playbackPositionMs.toFloat() / item.playbackDurationMs.toFloat()).coerceIn(0f, 1f)
                        val pct = (frac * 100f).toInt().coerceIn(0, 100)
                        val remainingMin = ((item.playbackDurationMs - item.playbackPositionMs).coerceAtLeast(0L) / 60_000L)
                            .toInt()
                            .coerceAtLeast(1)
                        val remainingStr = pluralStringResource(R.plurals.a11y_remaining_minutes, remainingMin, remainingMin)
                        val progressStateDesc = stringResource(R.string.a11y_state_watched_progress, pct, remainingStr)
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .height(CinemaSpacing.xxs)
                                .semantics { stateDescription = progressStateDesc },
                            color = CinemaColors.Primary,
                            trackColor = CinemaColors.SurfaceBright,
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                ) {
                    Text(
                        text = if (item.episode != null) "${item.episode}. ${item.displayTitle}" else item.displayTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = CinemaColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (showRawFilename || !item.rawFileName.equals(item.displayTitle, ignoreCase = true)) {
                        Text(
                            text = item.rawFileName,
                            style = MaterialTheme.typography.bodySmall,
                            color = CinemaColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                    ) {
                        Text(
                            text = formatBytes(item.sizeBytes),
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = CinemaColors.TextSecondary,
                            maxLines = 1,
                        )
                        if (item.isVerifiedComplete) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Completo",
                                tint = CinemaColors.Secondary,
                                modifier = Modifier.size(CinemaSpacing.md),
                            )
                        }
                        if (item.isWatched) {
                            Text(
                                text = "· Visto",
                                style = MaterialTheme.typography.bodySmall,
                                color = CinemaColors.Secondary,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        } else if (item.playbackPositionMs > 5_000L) {
                            Text(
                                text = "· ${playbackTime(item.playbackPositionMs)}",
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = CinemaColors.PrimarySoft,
                                maxLines = 1,
                            )
                        } else if (isResumeTarget) {
                            Text(
                                text = "· ${stringResource(R.string.detail_episode_next)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = CinemaColors.PrimarySoft,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                    if (verifiedProbe != null || isProbingAudio) {
                        VerifiedAudioSummaryPill(
                            probe = verifiedProbe,
                            isProbing = isProbingAudio,
                            expanded = if (verifiedProbe != null) tracksExpanded else null,
                            onClick = if (verifiedProbe != null) {
                                { tracksExpanded = !tracksExpanded }
                            } else {
                                null
                            },
                            modifier = Modifier.padding(top = CinemaSpacing.hair),
                        )
                    } else if (onInspectAudio != null) {
                        Box(
                            modifier = Modifier
                                .padding(top = CinemaSpacing.hair)
                                .heightIn(min = CinemaSizes.touchMin)
                                .clickable(onClick = onInspectAudio),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Surface(
                                modifier = Modifier.heightIn(min = CinemaSizes.chip),
                                shape = RoundedCornerShape(CinemaRadius.sm),
                                color = CinemaColors.SurfaceBright,
                            ) {
                                Row(
                                    modifier = Modifier.padding(
                                        horizontal = CinemaSpacing.xs,
                                        vertical = CinemaSpacing.xxs,
                                    ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Audiotrack,
                                        contentDescription = null,
                                        tint = CinemaColors.PrimarySoft,
                                        modifier = Modifier.size(CinemaSpacing.sm),
                                    )
                                    Text(
                                        text = "Ver pistas audio",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CinemaColors.PrimarySoft,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = if (item.canPlay) CinemaColors.Primary else CinemaColors.TextSecondary,
                )
            }
            AnimatedVisibility(visible = tracksExpanded && verifiedProbe != null) {
                verifiedProbe?.let { probe ->
                    InlineTrackBreakdownPanel(probe = probe)
                }
            }
            if (!item.overview.isNullOrBlank()) {
                Text(
                    text = item.overview,
                    style = MaterialTheme.typography.bodySmall,
                    color = CinemaColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
