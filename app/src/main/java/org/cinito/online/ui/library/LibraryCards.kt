package org.cinito.online.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.AsyncImage
import org.cinito.online.R
import org.cinito.online.metadata.MediaKind
import org.cinito.online.metadata.MediaTitleParser
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import org.cinito.online.ui.theme.tabular
import webtor.app.ContinueWatchingTarget
import webtor.app.DownloadEntry
import webtor.app.DiskIndicator
import webtor.app.DownloadShelfState
import webtor.app.HistoryItem
import webtor.app.ItemState
import webtor.app.MenuAction
import webtor.app.MenuEntry
import webtor.app.WatchIndicator
import webtor.app.SavedFile
import webtor.app.SavedKind
import webtor.app.SavedTitle
import webtor.app.downloadShelfState
import webtor.app.formatBytes
import webtor.app.rememberVideoPreviews
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Single visual indicator allowed on a Library poster card (§3.2).
 * Never use red Primary on the poster image; badges use a dark translucent disc with white icon.
 */
sealed interface LibraryPosterIndicator {
    data object None : LibraryPosterIndicator
    data object Watched : LibraryPosterIndicator
    data object Downloaded : LibraryPosterIndicator
    /** Paused / failed transfers are visible, never silent (R-A11Y-2: glyph + text, not colour alone). */
    data object Paused : LibraryPosterIndicator
    data object Error : LibraryPosterIndicator
    data class Progress(
        val fraction: Float,
        val stateDescription: String,
    ) : LibraryPosterIndicator
}

/**
 * Contextual actions for a library card's bottom sheet and accessibility custom actions (§3.2, §3.6).
 */
data class LibraryCardActions(
    val isInMyList: Boolean = false,
    val isWatched: Boolean = false,
    val onPlay: (() -> Unit)? = null,
    val onRemoveFromContinue: (() -> Unit)? = null,
    val onToggleMyList: (() -> Unit)? = null,
    val onToggleWatched: (() -> Unit)? = null,
    val onDownload: (() -> Unit)? = null,
    val onOpenDetails: (() -> Unit)? = null,
    val onRemoveFromHistory: (() -> Unit)? = null,
    val onDeleteDownload: (() -> Unit)? = null,
    /**
     * v2: when present the sheet and the TalkBack custom actions are generated from [ItemState.menu]
     * and routed through [onAction]; the individual lambdas above only fill rows the model
     * does not know about (e.g. «Quitar de Seguir viendo»).
     */
    val itemState: ItemState? = null,
    val onAction: ((MenuAction) -> Unit)? = null,
)

/**
 * Data needed to render the contextual `⋮` bottom sheet for any Library card.
 */
data class LibraryCardMenuTarget(
    val title: String,
    val subtitle: String? = null,
    val actions: LibraryCardActions,
)

private val PosterBadgeDiscColor = Color(0xCC090A0F)

/** «No disponible»: only the poster fades; title, subtitle and badges stay at full contrast. */
private const val POSTER_DIM_ALPHA = 0.58f

/**
 * Canonical 2:3 poster card for Mi lista, Historial, and Descargas (§3.2, §3.6).
 *
 * - At most one indicator: either a `TopStart` dark disc (watched ✓ or downloaded ⬇)
 *   or a bottom-edge progress bar.
 * - `⋮` button at `TopEnd` with a compact visible disc inside a 48-sized touch target.
 * - Full TalkBack semantics (`mergeDescendants`, `stateDescription`, `customActions`, `onLongClickLabel`).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryPosterCard(
    title: String,
    posterUrl: String?,
    subtitle: String,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    indicator: LibraryPosterIndicator = LibraryPosterIndicator.None,
    a11yStateDescription: String? = null,
    actions: LibraryCardActions? = null,
    isSeriesFallback: Boolean = false,
    itemState: ItemState? = actions?.itemState,
    onClickLabel: String? = null,
    topStartBadge: (@Composable BoxScope.() -> Unit)? = null,
) {
    val moreOptionsLabel = stringResource(R.string.a11y_more_options_for, title)
    val customA11yActions = rememberLibraryCustomActions(actions)
    val effectiveStateDescription = itemState?.stateDescription ?: a11yStateDescription
    val posterAlpha = if (itemState?.dimPoster == true) POSTER_DIM_ALPHA else 1f

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CinemaRadius.poster))
            .semantics(mergeDescendants = true) {
                if (!effectiveStateDescription.isNullOrBlank()) {
                    stateDescription = effectiveStateDescription
                }
                if (customA11yActions.isNotEmpty()) {
                    customActions = customA11yActions
                }
            }
            .combinedClickable(
                role = Role.Button,
                onClickLabel = onClickLabel,
                onClick = onClick,
                onLongClick = onMoreClick,
                onLongClickLabel = moreOptionsLabel,
            ),
        shape = RoundedCornerShape(CinemaRadius.poster),
        color = CinemaColors.Surface,
        border = BorderStroke(CinemaSpacing.hair / 2, CinemaColors.HairlineBorder),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .background(CinemaColors.SurfaceElevated),
            ) {
                // Only the poster is dimmed for «No disponible»: text and badges keep full contrast.
                Box(modifier = Modifier.fillMaxSize().alpha(posterAlpha)) {
                    if (!posterUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = posterUrl,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        PosterFallbackTile(
                            title = title,
                            kind = if (isSeriesFallback) MediaKind.SERIES else MediaKind.MOVIE,
                        )
                    }
                }

                if (topStartBadge != null) {
                    topStartBadge()
                }

                val discAlignment = if (topStartBadge != null) Alignment.BottomEnd else Alignment.TopStart
                if (itemState != null) {
                    ItemStateIndicators(itemState)
                } else when (indicator) {
                    LibraryPosterIndicator.None -> Unit
                    LibraryPosterIndicator.Watched -> {
                        PosterTopStartBadge(
                            icon = Icons.Default.CheckCircle,
                            modifier = Modifier
                                .align(discAlignment)
                                .padding(CinemaSpacing.xxs),
                        )
                    }
                    LibraryPosterIndicator.Downloaded -> {
                        PosterTopStartBadge(
                            icon = Icons.Default.DownloadDone,
                            modifier = Modifier
                                .align(discAlignment)
                                .padding(CinemaSpacing.xxs),
                        )
                    }
                    LibraryPosterIndicator.Paused -> {
                        PosterTopStartBadge(
                            icon = Icons.Default.Pause,
                            modifier = Modifier
                                .align(discAlignment)
                                .padding(CinemaSpacing.xxs),
                        )
                    }
                    LibraryPosterIndicator.Error -> {
                        PosterTopStartBadge(
                            icon = Icons.Default.ErrorOutline,
                            modifier = Modifier
                                .align(discAlignment)
                                .padding(CinemaSpacing.xxs),
                        )
                    }
                    is LibraryPosterIndicator.Progress -> {
                        LinearProgressIndicator(
                            progress = { indicator.fraction.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(CinemaSpacing.xxs)
                                .semantics {
                                    stateDescription = indicator.stateDescription
                                },
                            color = CinemaColors.Primary,
                            trackColor = CinemaColors.SurfaceBright,
                        )
                    }
                }

                PosterMoreButton(
                    contentDescription = moreOptionsLabel,
                    onClick = onMoreClick,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.hair),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = CinemaColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = CinemaColors.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Convenience poster card for a [SavedTitle] in "Mi lista".
 * Visually distinguishes [SavedKind.CATALOG] bookmarks from [SavedKind.TORRENT] concrete releases.
 */
@Composable
fun SavedTitlePosterCard(
    item: SavedTitle,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    indicator: LibraryPosterIndicator = LibraryPosterIndicator.None,
    watchedEpisodes: Int = 0,
    totalEpisodes: Int = 0,
    a11yStateDescription: String? = null,
    actions: LibraryCardActions? = null,
) {
    val isSeries = item.type.equals("series", ignoreCase = true) ||
        item.type.equals("anime", ignoreCase = true)
    val torrentSubtitle = if (item.kind == SavedKind.TORRENT) {
        val tm = item.torrent
        listOfNotNull(
            tm?.quality?.takeIf { it.isNotBlank() },
            tm?.languages?.firstOrNull()?.takeIf { it.isNotBlank() },
            "0 GB",
        ).joinToString(" · ")
    } else {
        ""
    }
    val subtitle = torrentSubtitle.ifBlank {
        buildSavedTitleSubtitle(
            year = item.year,
            isSeries = isSeries,
            watchedEpisodes = watchedEpisodes,
            totalEpisodes = totalEpisodes,
        )
    }
    LibraryPosterCard(
        title = item.title,
        posterUrl = item.posterUrl,
        subtitle = subtitle,
        onClick = onClick,
        onMoreClick = onMoreClick,
        modifier = modifier,
        indicator = indicator,
        a11yStateDescription = a11yStateDescription ?: defaultIndicatorStateDescription(indicator),
        actions = actions,
        isSeriesFallback = isSeries,
        topStartBadge = {
            SavedKindOriginPill(
                kind = item.kind,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(
                        start = CinemaSpacing.xxs,
                        top = CinemaSpacing.xxs,
                        end = CinemaSizes.chip + CinemaSpacing.xs,
                    ),
            )
        },
    )
}

@Composable
private fun SavedKindOriginPill(
    kind: SavedKind,
    modifier: Modifier = Modifier,
) {
    val isTorrent = kind == SavedKind.TORRENT
    val containerColor = if (isTorrent) {
        CinemaColors.PrimaryMuted.copy(alpha = 0.92f)
    } else {
        Color(0xD9171A23)
    }
    val borderColor = if (isTorrent) {
        CinemaColors.PrimarySoft.copy(alpha = 0.45f)
    } else {
        CinemaColors.HairlineBorderStrong
    }
    val contentColor = if (isTorrent) CinemaColors.PrimarySoft else CinemaColors.TextPrimary
    val iconTint = if (isTorrent) CinemaColors.PrimarySoft else CinemaColors.TextSecondary
    val icon = if (isTorrent) Icons.Default.Bolt else Icons.Default.Explore
    val label = stringResource(
        if (isTorrent) R.string.library_badge_torrent else R.string.library_badge_catalog,
    )

    Surface(
        modifier = modifier,
        shape = CinemaRadius.pill,
        color = containerColor,
        border = BorderStroke(CinemaSpacing.hair / 2, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = CinemaSpacing.xxs + CinemaSpacing.hair, vertical = CinemaSpacing.hair),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.hair),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(CinemaSpacing.sm),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Chronological playback history poster card for a single played episode or movie release.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HistoryItemPosterCard(
    item: HistoryItem,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    actions: LibraryCardActions? = null,
) {
    val moreOptionsLabel = stringResource(R.string.a11y_more_options_for, item.title)
    val customA11yActions = rememberLibraryCustomActions(actions)

    val season = item.season
    val episode = item.episode
    val hasEpisode = season != null && episode != null
    val episodeShort = if (season != null && episode != null) {
        stringResource(R.string.library_season_episode, season, episode)
    } else {
        null
    }
    val topStartPillLabel = episodeShort ?: item.quality?.takeIf { it.isNotBlank() }

    val hasProgress = !item.completed && item.durationMs > 0L && item.positionMs > 0L
    val progressFraction = if (hasProgress) {
        (item.positionMs.toFloat() / item.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val remainingMinutes = if (hasProgress) {
        val remainingMs = (item.durationMs - item.positionMs).coerceAtLeast(0L)
        ceil(remainingMs / 60_000.0).toInt().coerceAtLeast(1)
    } else {
        0
    }
    val remainingShort = if (remainingMinutes > 0) {
        pluralStringResource(R.plurals.library_remaining_minutes, remainingMinutes, remainingMinutes)
    } else {
        null
    }
    val watchedLabel = stringResource(R.string.a11y_state_watched)

    val detailSubtitle = when {
        episodeShort != null && !item.episodeTitle.isNullOrBlank() ->
            "$episodeShort · ${item.episodeTitle}"
        episodeShort != null && remainingShort != null ->
            stringResource(R.string.library_card_episode_remaining, episodeShort, remainingShort)
        episodeShort != null -> episodeShort
        !item.quality.isNullOrBlank() && remainingShort != null ->
            "${item.quality} · $remainingShort"
        !item.quality.isNullOrBlank() -> item.quality
        remainingShort != null -> remainingShort
        item.completed -> watchedLabel
        item.year != null -> item.year.toString()
        else -> ""
    }

    val a11yStateDesc = when {
        item.completed -> watchedLabel
        hasProgress -> {
            val pct = (progressFraction * 100f).roundToInt().coerceIn(0, 100)
            val a11yRem = pluralStringResource(R.plurals.a11y_remaining_minutes, remainingMinutes, remainingMinutes)
            stringResource(R.string.a11y_state_watched_progress, pct, a11yRem)
        }
        else -> null
    }

    val fallbackKind = when {
        item.type.equals("anime", ignoreCase = true) -> MediaKind.ANIME
        item.type.equals("series", ignoreCase = true) || hasEpisode -> MediaKind.SERIES
        else -> MediaKind.MOVIE
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CinemaRadius.poster))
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
                onLongClickLabel = moreOptionsLabel,
            ),
        shape = RoundedCornerShape(CinemaRadius.poster),
        color = CinemaColors.Surface,
        border = BorderStroke(CinemaSpacing.hair / 2, CinemaColors.HairlineBorder),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .background(CinemaColors.SurfaceElevated),
            ) {
                if (!item.posterUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = item.posterUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    PosterFallbackTile(
                        title = item.title,
                        kind = fallbackKind,
                    )
                }

                if (!topStartPillLabel.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(
                                start = CinemaSpacing.xxs,
                                top = CinemaSpacing.xxs,
                                end = CinemaSizes.chip + CinemaSpacing.xs,
                            ),
                        shape = CinemaRadius.pill,
                        color = PosterBadgeDiscColor,
                        border = BorderStroke(CinemaSpacing.hair / 2, CinemaColors.HairlineBorderStrong),
                    ) {
                        Text(
                            text = topStartPillLabel,
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(
                                horizontal = CinemaSpacing.xxs + CinemaSpacing.hair,
                                vertical = CinemaSpacing.hair,
                            ),
                        )
                    }
                }

                PosterMoreButton(
                    contentDescription = moreOptionsLabel,
                    onClick = onMoreClick,
                    modifier = Modifier.align(Alignment.TopEnd),
                )

                when {
                    item.completed -> {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(CinemaSpacing.xxs),
                            shape = CinemaRadius.pill,
                            color = PosterBadgeDiscColor,
                            border = BorderStroke(CinemaSpacing.hair / 2, CinemaColors.HairlineBorderStrong),
                        ) {
                            Row(
                                modifier = Modifier.padding(
                                    horizontal = CinemaSpacing.xxs + CinemaSpacing.hair,
                                    vertical = CinemaSpacing.hair,
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.hair),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = CinemaColors.Secondary,
                                    modifier = Modifier.size(CinemaSpacing.sm),
                                )
                                Text(
                                    text = watchedLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    hasProgress -> {
                        LinearProgressIndicator(
                            progress = { progressFraction },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(CinemaSpacing.xxs),
                            color = CinemaColors.Primary,
                            trackColor = CinemaColors.SurfaceBright,
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.hair),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = CinemaColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (detailSubtitle.isNotBlank()) {
                    Text(
                        text = detailSubtitle,
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = CinemaColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Convenience poster card for a [DownloadEntry] in "Historial" or "Descargas".
 */
@Composable
fun EntryPosterCard(
    entry: DownloadEntry,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    posterUrlOverride: String? = null,
    watchedEpisodes: Int = 0,
    totalEpisodes: Int = 0,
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
        parsed.kind == MediaKind.ANIME ||
        totalEpisodes > 1
    val year = entry.media?.year ?: parsed.year
    val posterUrl = posterUrlOverride ?: entry.media?.posterUrl

    val (indicator, stateDesc) = resolveEntryIndicatorAndState(entry)
    val itemState = actions?.itemState
    val baseSubtitle = buildEntrySubtitle(
        entry = entry,
        year = year,
        isSeries = isSeries,
        watchedEpisodes = watchedEpisodes,
        totalEpisodes = totalEpisodes,
    )
    // Origin / transfer state lives in the subtitle (icon-less text here, glyph on the poster).
    val subtitle = if (itemState != null && !entry.directPlay && itemState.disk != DiskIndicator.Downloading &&
        itemState.disk != DiskIndicator.None
    ) {
        stateSubtitle(itemState)
    } else {
        baseSubtitle
    }

    LibraryPosterCard(
        title = displayTitle,
        posterUrl = posterUrl,
        subtitle = subtitle,
        onClick = onClick,
        onMoreClick = onMoreClick,
        modifier = modifier,
        indicator = indicator,
        a11yStateDescription = stateDesc,
        actions = actions,
        isSeriesFallback = isSeries,
        itemState = itemState,
        onClickLabel = itemState?.let { itemClickLabel(it) },
    )
}

/**
 * 16:9 backdrop card for "Seguir viendo" (§3.2, §3.6).
 *
 * - `⋮` is placed in the footer next to the title, never over the image.
 * - Exposes TalkBack `contentDescription`, `stateDescription`, `onClickLabel`, and `customActions`.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContinueWatchingCard(
    target: ContinueWatchingTarget,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    backdropUrl: String? = null,
    actions: LibraryCardActions? = null,
) {
    val entry = target.entry
    val file = target.file
    val parsed = remember(entry.title, entry.media?.type) {
        MediaTitleParser.parse(
            entry.title,
            isAnimeHint = entry.media?.type.equals("anime", ignoreCase = true),
        )
    }
    val fileParsed = remember(file.path, file.name, entry.media?.type) {
        MediaTitleParser.parse(
            file.path.ifBlank { file.name },
            isAnimeHint = entry.media?.type.equals("anime", ignoreCase = true),
        )
    }
    val displayTitle = entry.media?.title?.takeIf { it.isNotBlank() } ?: parsed.cleanTitle
    val previewFrames = rememberVideoPreviews(entry, file.index)
    val previewFrame = previewFrames?.lastOrNull()
    val imageModel = backdropUrl ?: entry.media?.posterUrl

    val season = fileParsed.season ?: entry.media?.season
    val episode = fileParsed.episode ?: entry.media?.episode
    val isResume = target is ContinueWatchingTarget.Resume
    val progressFraction = if (isResume && file.playbackDurationMs > 0L) {
        (file.playbackPositionMs.toFloat() / file.playbackDurationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val remainingMinutes = if (isResume && file.playbackDurationMs > 0L) {
        val remainingMs = (file.playbackDurationMs - file.playbackPositionMs).coerceAtLeast(0L)
        ceil(remainingMs / 60_000.0).toInt().coerceAtLeast(1)
    } else {
        0
    }

    val episodeShort = if (season != null && episode != null) {
        stringResource(R.string.library_season_episode, season, episode)
    } else {
        null
    }
    val subtitle = when (target) {
        is ContinueWatchingTarget.Next -> {
            if (episodeShort != null) {
                stringResource(R.string.library_card_up_next, episodeShort)
            } else {
                stringResource(R.string.detail_episode_next)
            }
        }
        is ContinueWatchingTarget.Resume -> {
            val remainingShort = if (remainingMinutes > 0) {
                pluralStringResource(R.plurals.library_remaining_minutes, remainingMinutes, remainingMinutes)
            } else {
                null
            }
            when {
                episodeShort != null && remainingShort != null ->
                    stringResource(R.string.library_card_episode_remaining, episodeShort, remainingShort)
                remainingShort != null -> remainingShort
                episodeShort != null -> episodeShort
                else -> ""
            }
        }
    }

    val a11yEpisode = if (season != null && episode != null) {
        stringResource(R.string.a11y_season_episode, season, episode)
    } else {
        null
    }
    val a11yRemaining = if (remainingMinutes > 0) {
        pluralStringResource(R.plurals.a11y_remaining_minutes, remainingMinutes, remainingMinutes)
    } else {
        null
    }
    val a11yDescription = when {
        target is ContinueWatchingTarget.Next && a11yEpisode != null ->
            "$displayTitle, $a11yEpisode, ${stringResource(R.string.detail_episode_next)}"
        a11yEpisode != null && a11yRemaining != null ->
            stringResource(R.string.a11y_continue_card_episode, displayTitle, a11yEpisode, a11yRemaining)
        a11yRemaining != null ->
            stringResource(R.string.a11y_continue_card_movie, displayTitle, a11yRemaining)
        else -> "${stringResource(R.string.detail_continue)} $displayTitle"
    }
    val watchedPct = (progressFraction * 100f).roundToInt().coerceIn(0, 100)
    val a11yStateDesc = if (isResume && progressFraction > 0f && a11yRemaining != null) {
        stringResource(R.string.a11y_state_watched_progress, watchedPct, a11yRemaining)
    } else {
        null
    }

    val clickLabel = stringResource(R.string.a11y_continue_click_label)
    val moreOptionsLabel = stringResource(R.string.a11y_more_options)
    val customA11yActions = rememberLibraryCustomActions(actions)

    Surface(
        modifier = modifier
            .widthIn(max = CinemaSizes.backdropMaxWidth)
            .clip(RoundedCornerShape(CinemaRadius.md))
            .semantics(mergeDescendants = true) {
                contentDescription = a11yDescription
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
                onClickLabel = clickLabel,
                onLongClick = onMoreClick,
                onLongClickLabel = moreOptionsLabel,
            ),
        shape = RoundedCornerShape(CinemaRadius.md),
        color = CinemaColors.Surface,
        border = BorderStroke(CinemaSpacing.hair / 2, CinemaColors.HairlineBorder),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(CinemaColors.SurfaceElevated),
            ) {
                when {
                    previewFrame != null -> Image(
                        bitmap = previewFrame.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                    !imageModel.isNullOrBlank() -> AsyncImage(
                        model = imageModel,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                    else -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Movie,
                            contentDescription = null,
                            tint = CinemaColors.TextSecondary,
                            modifier = Modifier.size(CinemaSizes.chip),
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, CinemaColors.CardScrim),
                            ),
                        ),
                )

                if (isResume && progressFraction > 0f) {
                    LinearProgressIndicator(
                        progress = { progressFraction },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(CinemaSpacing.xxs)
                            .semantics {
                                if (!a11yStateDesc.isNullOrBlank()) {
                                    stateDescription = a11yStateDesc
                                }
                            },
                        color = CinemaColors.Primary,
                        trackColor = CinemaColors.SurfaceBright,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = CinemaSpacing.sm,
                        end = CinemaSpacing.xxs,
                        top = CinemaSpacing.xs,
                        bottom = CinemaSpacing.xs,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(CinemaSpacing.hair),
                ) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = CinemaColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = CinemaColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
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
                        contentDescription = moreOptionsLabel,
                        tint = CinemaColors.TextSecondary,
                    )
                }
            }
        }
    }
}

/**
 * Contextual `⋮` bottom sheet for Library cards (§3.2).
 *
 * Non-destructive actions appear first; destructive actions ("Quitar del historial",
 * "Borrar descarga") are placed at the end separated by a divider.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryCardOptionsSheet(
    target: LibraryCardMenuTarget,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val actions = target.actions

    val hasPrimaryActions = actions.onPlay != null ||
        actions.onRemoveFromContinue != null ||
        actions.onToggleMyList != null ||
        actions.onToggleWatched != null ||
        actions.onDownload != null ||
        actions.onOpenDetails != null
    val hasDestructiveActions = actions.onRemoveFromHistory != null || actions.onDeleteDownload != null

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CinemaColors.SurfaceElevated,
        contentColor = CinemaColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = CinemaSpacing.lg),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.hair),
            ) {
                Text(
                    text = target.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = CinemaColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!target.subtitle.isNullOrBlank()) {
                    Text(
                        text = target.subtitle,
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = CinemaColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            val itemState = actions.itemState
            val onAction = actions.onAction
            if (itemState != null && onAction != null) {
                Spacer(modifier = Modifier.height(CinemaSpacing.xs))
                ItemStateMenuRows(
                    actions = actions,
                    itemState = itemState,
                    onAction = onAction,
                    onDismiss = onDismiss,
                )
                return@Column
            }

            if (hasPrimaryActions) {
                Spacer(modifier = Modifier.height(CinemaSpacing.xs))
            }

            actions.onPlay?.let { onPlay ->
                LibrarySheetActionRow(
                    icon = Icons.Default.PlayArrow,
                    label = stringResource(R.string.detail_play),
                    onClick = {
                        onDismiss()
                        onPlay()
                    },
                )
            }
            actions.onRemoveFromContinue?.let { onRemoveContinue ->
                LibrarySheetActionRow(
                    icon = Icons.Default.Close,
                    label = stringResource(R.string.library_menu_remove_continue_watching),
                    onClick = {
                        onDismiss()
                        onRemoveContinue()
                    },
                )
            }
            actions.onToggleMyList?.let { onToggleMyList ->
                LibrarySheetActionRow(
                    icon = if (actions.isInMyList) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                    label = stringResource(
                        if (actions.isInMyList) R.string.library_menu_remove_my_list else R.string.library_menu_add_my_list,
                    ),
                    onClick = {
                        onDismiss()
                        onToggleMyList()
                    },
                )
            }
            actions.onToggleWatched?.let { onToggleWatched ->
                LibrarySheetActionRow(
                    icon = if (actions.isWatched) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    label = stringResource(
                        if (actions.isWatched) R.string.library_menu_mark_unwatched else R.string.library_menu_mark_watched,
                    ),
                    onClick = {
                        onDismiss()
                        onToggleWatched()
                    },
                )
            }
            actions.onOpenDetails?.let { onOpenDetails ->
                LibrarySheetActionRow(
                    icon = Icons.Default.Info,
                    label = stringResource(R.string.library_menu_details),
                    onClick = {
                        onDismiss()
                        onOpenDetails()
                    },
                )
            }
            actions.onDownload?.let { onDownload ->
                LibrarySheetActionRow(
                    icon = Icons.Default.Download,
                    label = stringResource(R.string.detail_download_offline),
                    onClick = {
                        onDismiss()
                        onDownload()
                    },
                )
            }

            if (hasPrimaryActions && hasDestructiveActions) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = CinemaSpacing.xs),
                    color = CinemaColors.HairlineBorder,
                )
            }

            actions.onRemoveFromHistory?.let { onRemoveHistory ->
                LibrarySheetActionRow(
                    icon = Icons.Default.RemoveCircleOutline,
                    label = stringResource(R.string.library_menu_remove_history),
                    tint = CinemaColors.Danger,
                    onClick = {
                        onDismiss()
                        onRemoveHistory()
                    },
                )
            }
            actions.onDeleteDownload?.let { onDeleteDownload ->
                LibrarySheetActionRow(
                    icon = Icons.Default.Delete,
                    label = stringResource(R.string.library_menu_delete_download),
                    tint = CinemaColors.Danger,
                    onClick = {
                        onDismiss()
                        onDeleteDownload()
                    },
                )
            }
        }
    }
}

@Composable
private fun LibrarySheetActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = CinemaColors.TextPrimary,
    supporting: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = CinemaSizes.touchMin)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.md),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(CinemaSizes.badge),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = tint,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!supporting.isNullOrBlank()) {
                Text(
                    text = supporting,
                    style = MaterialTheme.typography.bodySmall,
                    color = CinemaColors.TextSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Menu generated from [ItemState.menu] (§6): safe actions first, a divider, then destructive ones with
 * their consequence line. A blocked action stays focusable and says why; it is never disabled.
 */
@Composable
private fun ItemStateMenuRows(
    actions: LibraryCardActions,
    itemState: ItemState,
    onAction: (MenuAction) -> Unit,
    onDismiss: () -> Unit,
) {
    // Streaming samples have no bytes, so ItemState offers no «Reproducir»; keep the one v1 gave them.
    if (itemState.menu.none { it.action == MenuAction.Play }) {
        actions.onPlay?.let { onPlay ->
            LibrarySheetActionRow(
                icon = Icons.Default.PlayArrow,
                label = stringResource(R.string.detail_play),
                onClick = {
                    onDismiss()
                    onPlay()
                },
            )
        }
    }
    actions.onRemoveFromContinue?.let { onRemoveContinue ->
        LibrarySheetActionRow(
            icon = Icons.Default.Close,
            label = stringResource(R.string.library_menu_remove_continue_watching),
            onClick = {
                onDismiss()
                onRemoveContinue()
            },
        )
    }
    var dividerDone = false
    var offlineDownloadRendered = false
    itemState.menu.forEach { entry ->
        if (entry.destructive && !dividerDone) {
            if (!offlineDownloadRendered) {
                offlineDownloadRendered = true
                actions.onDownload?.let { onDownload ->
                    LibrarySheetActionRow(
                        icon = Icons.Default.Download,
                        label = stringResource(R.string.detail_download_offline),
                        onClick = {
                            onDismiss()
                            onDownload()
                        },
                    )
                }
            }
            dividerDone = true
            HorizontalDivider(
                modifier = Modifier.padding(vertical = CinemaSpacing.xs),
                color = CinemaColors.HairlineBorder,
            )
        }
        LibrarySheetActionRow(
            icon = menuActionIcon(entry.action, itemState),
            label = entry.label,
            supporting = entry.blockedReason ?: entry.consequence,
            tint = if (entry.destructive) CinemaColors.Danger else CinemaColors.TextPrimary,
            onClick = {
                if (entry.blockedReason == null) {
                    onDismiss()
                    onAction(entry.action)
                }
            },
        )
    }
    if (!offlineDownloadRendered) {
        actions.onDownload?.let { onDownload ->
            LibrarySheetActionRow(
                icon = Icons.Default.Download,
                label = stringResource(R.string.detail_download_offline),
                onClick = {
                    onDismiss()
                    onDownload()
                },
            )
        }
    }
}

/**
 * Poster glyphs from [ItemState]: disk (⬇✓ / ⏸ / ! / ⚠) top-start, watch (bar or ✓) at the bottom.
 * A transfer in progress, paused or failed shows its own bar so it is never silent.
 */
@Composable
private fun BoxScope.ItemStateIndicators(state: ItemState) {
    val diskIcon = when (state.disk) {
        DiskIndicator.Done -> Icons.Default.DownloadDone
        DiskIndicator.Paused -> Icons.Default.Pause
        DiskIndicator.Error -> Icons.Default.ErrorOutline
        DiskIndicator.Unavailable -> Icons.Default.Warning
        DiskIndicator.Downloading -> Icons.Default.Download
        DiskIndicator.None -> null
    }
    if (diskIcon != null) {
        PosterTopStartBadge(
            icon = diskIcon,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(CinemaSpacing.xxs),
        )
    }
    val facts = state.facts
    val transfer = state.disk == DiskIndicator.Downloading ||
        state.disk == DiskIndicator.Paused ||
        state.disk == DiskIndicator.Error
    when {
        state.watch == WatchIndicator.Check -> PosterTopStartBadge(
            icon = Icons.Default.CheckCircle,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(CinemaSpacing.xxs),
        )
        state.watch == WatchIndicator.Bar && facts.durationMs > 0L -> LinearProgressIndicator(
            progress = { (facts.positionMs.toFloat() / facts.durationMs.toFloat()).coerceIn(0f, 1f) },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(CinemaSpacing.xxs),
            color = CinemaColors.Primary,
            trackColor = CinemaColors.SurfaceBright,
        )
        transfer -> LinearProgressIndicator(
            progress = { (facts.downloadPercent / 100f).coerceIn(0f, 1f) },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(CinemaSpacing.xxs),
            color = when (state.disk) {
                DiskIndicator.Error -> CinemaColors.Danger
                DiskIndicator.Paused -> CinemaColors.Gold
                else -> CinemaColors.Primary
            },
            trackColor = CinemaColors.SurfaceBright,
        )
    }
}

@Composable
private fun PosterTopStartBadge(
    icon: ImageVector,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.size(CinemaSizes.badge),
        shape = CircleShape,
        color = PosterBadgeDiscColor,
        border = BorderStroke(CinemaSpacing.hair / 2, CinemaColors.HairlineBorderStrong),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(CinemaSpacing.md),
            )
        }
    }
}

@Composable
private fun PosterMoreButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.sizeIn(
            minWidth = CinemaSizes.touchMin,
            minHeight = CinemaSizes.touchMin,
        ),
    ) {
        Surface(
            modifier = Modifier.size(CinemaSizes.chip),
            shape = CircleShape,
            color = PosterBadgeDiscColor,
            border = BorderStroke(CinemaSpacing.hair / 2, CinemaColors.HairlineBorderStrong),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = contentDescription,
                    tint = Color.White,
                    modifier = Modifier.size(CinemaSpacing.md),
                )
            }
        }
    }
}

@Composable
private fun rememberLibraryCustomActions(
    actions: LibraryCardActions?,
): List<CustomAccessibilityAction> {
    if (actions == null) return emptyList()
    val itemState = actions.itemState
    val onAction = actions.onAction
    if (itemState != null && onAction != null) {
        val playLabel = stringResource(R.string.detail_play)
        val offlineDownloadLabel = stringResource(R.string.detail_download_offline)
        return buildList {
            if (itemState.menu.none { it.action == MenuAction.Play }) {
                actions.onPlay?.let { cb -> add(CustomAccessibilityAction(playLabel) { cb(); true }) }
            }
            actions.onRemoveFromContinue?.let { cb ->
                add(CustomAccessibilityAction(stringResource(R.string.library_menu_remove_continue_watching)) { cb(); true })
            }
            var offlineAdded = false
            itemState.menu.forEach { entry ->
                if (entry.destructive && !offlineAdded) {
                    offlineAdded = true
                    actions.onDownload?.let { cb ->
                        add(CustomAccessibilityAction(offlineDownloadLabel) { cb(); true })
                    }
                }
                // A blocked action keeps its row but does nothing; the sheet explains why.
                if (entry.blockedReason == null) {
                    add(CustomAccessibilityAction(entry.label) { onAction(entry.action); true })
                }
            }
            if (!offlineAdded) {
                actions.onDownload?.let { cb ->
                    add(CustomAccessibilityAction(offlineDownloadLabel) { cb(); true })
                }
            }
        }
    }
    val playLabel = stringResource(R.string.detail_play)
    val removeContinueLabel = stringResource(R.string.library_menu_remove_continue_watching)
    val myListLabel = stringResource(
        if (actions.isInMyList) R.string.library_menu_remove_my_list else R.string.library_menu_add_my_list,
    )
    val watchedLabel = stringResource(
        if (actions.isWatched) R.string.library_menu_mark_unwatched else R.string.library_menu_mark_watched,
    )
    val downloadLabel = stringResource(R.string.detail_download_offline)
    val detailsLabel = stringResource(R.string.library_menu_details)
    val removeHistoryLabel = stringResource(R.string.library_menu_remove_history)
    val deleteDownloadLabel = stringResource(R.string.library_menu_delete_download)

    return buildList {
        actions.onPlay?.let { cb ->
            add(CustomAccessibilityAction(playLabel) { cb(); true })
        }
        actions.onRemoveFromContinue?.let { cb ->
            add(CustomAccessibilityAction(removeContinueLabel) { cb(); true })
        }
        actions.onToggleMyList?.let { cb ->
            add(CustomAccessibilityAction(myListLabel) { cb(); true })
        }
        actions.onToggleWatched?.let { cb ->
            add(CustomAccessibilityAction(watchedLabel) { cb(); true })
        }
        actions.onDownload?.let { cb ->
            add(CustomAccessibilityAction(downloadLabel) { cb(); true })
        }
        actions.onOpenDetails?.let { cb ->
            add(CustomAccessibilityAction(detailsLabel) { cb(); true })
        }
        actions.onRemoveFromHistory?.let { cb ->
            add(CustomAccessibilityAction(removeHistoryLabel) { cb(); true })
        }
        actions.onDeleteDownload?.let { cb ->
            add(CustomAccessibilityAction(deleteDownloadLabel) { cb(); true })
        }
    }
}

@Composable
private fun buildSavedTitleSubtitle(
    year: Int?,
    isSeries: Boolean,
    watchedEpisodes: Int,
    totalEpisodes: Int,
): String = when {
    isSeries && totalEpisodes > 0 ->
        stringResource(R.string.library_card_series_progress, watchedEpisodes, totalEpisodes)
    isSeries -> listOfNotNull(year?.toString(), stringResource(R.string.library_type_series))
        .joinToString(" · ")
    year != null ->
        stringResource(R.string.library_card_movie_year, year.toString())
    else -> stringResource(R.string.library_type_movie)
}

@Composable
private fun buildEntrySubtitle(
    entry: DownloadEntry,
    year: Int?,
    isSeries: Boolean,
    watchedEpisodes: Int,
    totalEpisodes: Int,
): String {
    if (!entry.directPlay && entry.downloadShelfState() == DownloadShelfState.ACTIVE) {
        val pct = (entry.progress * 100f).roundToInt().coerceIn(0, 100)
        return stringResource(R.string.library_download_progress, pct)
    }
    val activeBookmark: SavedFile? = entry.files
        .filter { it.completedAt == 0L && it.playbackPositionMs > 0L && it.playbackDurationMs > 0L }
        .maxByOrNull { it.bookmarkUpdatedAt }
    if (activeBookmark != null) {
        val remainingMs = (activeBookmark.playbackDurationMs - activeBookmark.playbackPositionMs).coerceAtLeast(0L)
        val remainingMin = ceil(remainingMs / 60_000.0).toInt().coerceAtLeast(1)
        val remainingText = pluralStringResource(R.plurals.library_remaining_minutes, remainingMin, remainingMin)
        val fileParsed = MediaTitleParser.parse(
            activeBookmark.path.ifBlank { activeBookmark.name },
            isAnimeHint = entry.media?.type.equals("anime", ignoreCase = true),
        )
        val season = fileParsed.season ?: entry.media?.season
        val episode = fileParsed.episode ?: entry.media?.episode
        if (season != null && episode != null) {
            val epLabel = stringResource(R.string.library_season_episode, season, episode)
            return stringResource(R.string.library_card_episode_remaining, epLabel, remainingText)
        }
        return remainingText
    }
    return buildSavedTitleSubtitle(
        year = year,
        isSeries = isSeries,
        watchedEpisodes = watchedEpisodes,
        totalEpisodes = totalEpisodes,
    )
}

@Composable
private fun resolveEntryIndicatorAndState(
    entry: DownloadEntry,
): Pair<LibraryPosterIndicator, String?> {
    val activeBookmark = entry.files
        .filter { it.completedAt == 0L && it.playbackPositionMs > 0L && it.playbackDurationMs > 0L }
        .maxByOrNull { it.bookmarkUpdatedAt }
    if (activeBookmark != null) {
        val fraction = (activeBookmark.playbackPositionMs.toFloat() / activeBookmark.playbackDurationMs.toFloat())
            .coerceIn(0f, 1f)
        val pct = (fraction * 100f).roundToInt().coerceIn(0, 100)
        val remainingMs = (activeBookmark.playbackDurationMs - activeBookmark.playbackPositionMs).coerceAtLeast(0L)
        val remainingMin = ceil(remainingMs / 60_000.0).toInt().coerceAtLeast(1)
        val remainingText = pluralStringResource(R.plurals.a11y_remaining_minutes, remainingMin, remainingMin)
        val state = stringResource(R.string.a11y_state_watched_progress, pct, remainingText)
        return LibraryPosterIndicator.Progress(fraction, state) to state
    }

    val allVideosWatched = entry.files.isNotEmpty() &&
        entry.files.any { it.completedAt > 0L } &&
        entry.files.none { it.completedAt == 0L && it.playbackPositionMs > 0L }
    if (allVideosWatched) {
        val state = stringResource(R.string.a11y_state_watched)
        return LibraryPosterIndicator.Watched to state
    }

    if (!entry.directPlay) {
        return when (entry.downloadShelfState()) {
            DownloadShelfState.COMPLETED -> {
                val state = stringResource(R.string.a11y_state_downloaded)
                LibraryPosterIndicator.Downloaded to state
            }
            DownloadShelfState.ACTIVE -> {
                val pct = (entry.progress * 100f).roundToInt().coerceIn(0, 100)
                val state = stringResource(R.string.a11y_state_downloading, pct)
                LibraryPosterIndicator.Progress(entry.progress, state) to state
            }
            DownloadShelfState.PAUSED -> {
                val pct = (entry.progress * 100f).roundToInt().coerceIn(0, 100)
                LibraryPosterIndicator.Paused to stringResource(R.string.a11y_state_paused, pct)
            }
            DownloadShelfState.ERROR -> {
                LibraryPosterIndicator.Error to stringResource(R.string.a11y_state_error)
            }
        }
    }

    return LibraryPosterIndicator.None to null
}

@Composable
private fun defaultIndicatorStateDescription(indicator: LibraryPosterIndicator): String? = when (indicator) {
    LibraryPosterIndicator.None -> null
    LibraryPosterIndicator.Watched -> stringResource(R.string.a11y_state_watched)
    LibraryPosterIndicator.Downloaded -> stringResource(R.string.a11y_state_downloaded)
    LibraryPosterIndicator.Paused -> stringResource(R.string.a11y_state_paused_plain)
    LibraryPosterIndicator.Error -> stringResource(R.string.a11y_state_error)
    is LibraryPosterIndicator.Progress -> indicator.stateDescription
}
