package org.cinito.online.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.cinito.online.R
import org.cinito.online.player.CinemaPlayerState
import org.cinito.online.player.CinemaPlayerUiLogic
import org.cinito.online.player.FormattedPlayerMedia
import org.cinito.online.player.NextEpisodePromptMode
import org.cinito.online.player.P2pBufferingStatus
import org.cinito.online.player.PlayerAspectMode
import org.cinito.online.ui.player.timeline.SeekStepButton
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import org.cinito.online.ui.theme.tabular
import kotlin.math.abs

enum class GestureHudKind {
    Brightness,
    Volume,
    Seek,
}

enum class PlayerSheet {
    None,
    Audio,
    Subtitles,
    Speed,
    Aspect,
    Episodes,
    Cast,
}

@Composable
fun PlayerTopBar(
    formattedTitle: FormattedPlayerMedia,
    castConnected: Boolean,
    isLandscape: Boolean,
    isSavedInLibrary: Boolean = false,
    p2pTelemetryLabel: String? = null,
    onSaveToLibrary: (() -> Unit)? = null,
    onBack: () -> Unit,
    onOpenCast: () -> Unit,
    onRequestPip: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onToggleOrientation: () -> Unit = {},
    modifier: Modifier = Modifier,
    isInMyList: Boolean = false,
    onToggleMyList: (() -> Unit)? = null,
    downloadProgressPercent: Int? = null,
    onOpenSheet: ((PlayerSheet) -> Unit)? = null,
    onLock: (() -> Unit)? = null,
    onMenuOpenChange: (Boolean) -> Unit = {},
    isSavedTorrent: Boolean = false,
    onToggleSaveTorrent: (() -> Unit)? = null,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(menuExpanded) { onMenuOpenChange(menuExpanded) }
    val haptic = LocalHapticFeedback.current
    val bookmarkScale = remember { Animatable(1f) }
    var previousInMyList by remember { mutableStateOf(isInMyList) }
    LaunchedEffect(isInMyList) {
        if (isInMyList != previousInMyList) {
            previousInMyList = isInMyList
            bookmarkScale.snapTo(1f)
            bookmarkScale.animateTo(1.2f, tween(durationMillis = 100))
            bookmarkScale.animateTo(1f, tween(durationMillis = 100))
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xD6000000), Color.Transparent),
                ),
            )
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.defaultMinSize(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.a11y_back),
                tint = CinemaColors.TextPrimary,
            )
        }

        Column(
            modifier = Modifier.weight(1f).padding(horizontal = CinemaSpacing.xxs),
            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.hair),
        ) {
            Text(
                text = formattedTitle.primaryTitle,
                style = MaterialTheme.typography.titleLarge,
                color = CinemaColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = formattedTitle.episodeBadge ?: formattedTitle.secondaryTag
            if (subtitle != null || p2pTelemetryLabel != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                ) {
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = CinemaColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (p2pTelemetryLabel != null) {
                        Text(
                            text = p2pTelemetryLabel,
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = CinemaColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
            }
        }

        if (onToggleMyList != null) {
            val myListLabel = stringResource(R.string.a11y_my_list_toggle)
            val myListState = if (isInMyList) {
                stringResource(R.string.a11y_my_list_added)
            } else {
                stringResource(R.string.a11y_my_list_not_added)
            }
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin)
                    .clip(CircleShape)
                    .toggleable(
                        value = isInMyList,
                        role = Role.Switch,
                        onValueChange = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleMyList()
                        },
                    )
                    .semantics {
                        contentDescription = myListLabel
                        stateDescription = myListState
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isInMyList) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                    contentDescription = null,
                    tint = if (isInMyList) CinemaColors.Primary else CinemaColors.TextPrimary,
                    modifier = Modifier.scale(bookmarkScale.value),
                )
            }
        }

        IconButton(
            onClick = onOpenCast,
            modifier = Modifier.defaultMinSize(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
        ) {
            Icon(
                imageVector = if (castConnected) Icons.Default.CastConnected else Icons.Default.Cast,
                contentDescription = "Transmitir a TV",
                tint = if (castConnected) CinemaColors.Secondary else CinemaColors.TextPrimary,
            )
        }
        if (isLandscape) {
            IconButton(
                onClick = onRequestPip,
                modifier = Modifier.defaultMinSize(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
            ) {
                Icon(Icons.Default.PictureInPictureAlt, contentDescription = "Imagen en imagen", tint = CinemaColors.TextPrimary)
            }
        }

        val hasSaveTorrentItem = onToggleSaveTorrent != null
        val hasDownloadItem = downloadProgressPercent != null || isSavedInLibrary || onSaveToLibrary != null
        val hasPortraitItems = !isLandscape
        if (hasSaveTorrentItem || hasDownloadItem || hasPortraitItems) {
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.defaultMinSize(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.a11y_more_options),
                        tint = CinemaColors.TextPrimary,
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = CinemaColors.Surface,
                ) {
                    if (onToggleSaveTorrent != null) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(
                                        if (isSavedTorrent) {
                                            R.string.player_menu_saved_torrent
                                        } else {
                                            R.string.player_menu_save_torrent
                                        },
                                    ),
                                    color = if (isSavedTorrent) CinemaColors.Secondary else CinemaColors.TextPrimary,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Bolt,
                                    contentDescription = null,
                                    tint = if (isSavedTorrent) CinemaColors.Secondary else CinemaColors.PrimarySoft,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onToggleSaveTorrent()
                            },
                        )
                    }

                    if (!isLandscape) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.player_menu_pip), color = CinemaColors.TextPrimary) },
                            leadingIcon = {
                                Icon(Icons.Default.PictureInPictureAlt, contentDescription = null, tint = CinemaColors.TextPrimary)
                            },
                            onClick = {
                                menuExpanded = false
                                onRequestPip()
                            },
                        )
                        if (onOpenSheet != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.player_menu_speed), color = CinemaColors.TextPrimary) },
                                leadingIcon = {
                                    Icon(Icons.Default.Speed, contentDescription = null, tint = CinemaColors.TextPrimary)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onOpenSheet(PlayerSheet.Speed)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.player_menu_screen), color = CinemaColors.TextPrimary) },
                                leadingIcon = {
                                    Icon(Icons.Default.AspectRatio, contentDescription = null, tint = CinemaColors.TextPrimary)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onOpenSheet(PlayerSheet.Aspect)
                                },
                            )
                        }
                        if (onLock != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.player_menu_lock), color = CinemaColors.TextPrimary) },
                                leadingIcon = {
                                    Icon(Icons.Outlined.Lock, contentDescription = null, tint = CinemaColors.TextPrimary)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onLock()
                                },
                            )
                        }
                    }

                    if (hasDownloadItem) {
                        if (hasSaveTorrentItem || hasPortraitItems) {
                            HorizontalDivider(color = CinemaColors.HairlineBorder)
                        }
                        when {
                            downloadProgressPercent != null -> {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(R.string.player_menu_downloading, downloadProgressPercent),
                                            color = CinemaColors.TextSecondary,
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.CloudDownload, contentDescription = null, tint = CinemaColors.PrimarySoft)
                                    },
                                    enabled = false,
                                    onClick = {},
                                )
                            }
                            isSavedInLibrary -> {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(R.string.player_menu_in_downloads),
                                            color = CinemaColors.Secondary,
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Check, contentDescription = null, tint = CinemaColors.Secondary)
                                    },
                                    enabled = false,
                                    onClick = {},
                                )
                            }
                            onSaveToLibrary != null -> {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(R.string.detail_download_offline),
                                            color = CinemaColors.TextPrimary,
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.CloudDownload, contentDescription = null, tint = CinemaColors.PrimarySoft)
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onSaveToLibrary()
                                    },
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
fun PlayerCenterTransport(
    state: CinemaPlayerState,
    onPreviousEpisode: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
    onNextEpisode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth().padding(horizontal = CinemaSpacing.md)) {
        val wide = maxWidth >= 520.dp
        val showEpisodeButtons = maxWidth >= 340.dp
        val gap = if (wide) 44.dp else CinemaSpacing.lg
        val sideSize = if (wide) 56.dp else CinemaSizes.touchMin
        val playSize = if (wide) 76.dp else 64.dp

        Row(
            modifier = Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showEpisodeButtons && state.hasPreviousEpisode) {
                BorderlessTransportButton(
                    icon = Icons.Default.SkipPrevious,
                    contentDescription = "Episodio anterior",
                    size = sideSize,
                    iconSize = if (wide) 34.dp else 28.dp,
                    onClick = onPreviousEpisode,
                )
            }
            SeekStepButton(
                icon = Icons.Default.Replay10,
                description = "Retroceder 10 segundos",
                forward = false,
                onStep = onSeekBy,
                modifier = Modifier,
                size = sideSize,
                iconSize = if (wide) 36.dp else 32.dp,
            )

            Box(
                modifier = Modifier
                    .size(playSize)
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = if (state.isPlaying) "Pausar" else "Reproducir",
                        onClick = onTogglePlayPause,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (state.isBuffering && state.errorMessage == null) {
                    CircularProgressIndicator(
                        color = CinemaColors.Primary,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(playSize - 8.dp),
                    )
                }
                AnimatedContent(
                    targetState = state.isPlaying,
                    transitionSpec = {
                        (fadeIn(tween(120)) + scaleIn(initialScale = 0.85f, animationSpec = tween(120)))
                            .togetherWith(fadeOut(tween(90)))
                    },
                    label = "playPauseIcon",
                ) { playing ->
                    Icon(
                        imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (playing) "Pausar" else "Reproducir",
                        tint = CinemaColors.TextPrimary,
                        modifier = Modifier
                            .size(if (wide) 52.dp else 44.dp)
                            .then(if (!playing) Modifier.offset(x = 3.dp) else Modifier),
                    )
                }
            }

            SeekStepButton(
                icon = Icons.Default.Forward10,
                description = "Adelantar 10 segundos",
                forward = true,
                onStep = onSeekBy,
                modifier = Modifier,
                size = sideSize,
                iconSize = if (wide) 36.dp else 32.dp,
            )
            if (showEpisodeButtons && state.hasNextEpisode) {
                BorderlessTransportButton(
                    icon = Icons.Default.SkipNext,
                    contentDescription = "Episodio siguiente",
                    size = sideSize,
                    iconSize = if (wide) 34.dp else 28.dp,
                    onClick = onNextEpisode,
                )
            }
        }
    }
}

@Composable
private fun BorderlessTransportButton(
    icon: ImageVector,
    contentDescription: String,
    size: Dp,
    iconSize: Dp,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(size),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = CinemaColors.TextPrimary,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
fun PlayerBottomBar(
    state: CinemaPlayerState,
    scrubPositionMs: Long,
    isScrubbing: Boolean,
    showSkipIntro: Boolean,
    bufferingStatus: P2pBufferingStatus?,
    onScrubStart: (Long) -> Unit,
    onScrubMove: (Long) -> Unit,
    onScrubFinish: (Long) -> Unit,
    onSkipIntro: () -> Unit,
    onLock: () -> Unit,
    onOpenSheet: (PlayerSheet) -> Unit,
    modifier: Modifier = Modifier,
    isLandscape: Boolean = false,
    onToggleOrientation: () -> Unit = {},
    onJumpDialogOpenChange: (Boolean) -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color(0xDE000000)),
                ),
            )
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(horizontal = CinemaSpacing.md, vertical = CinemaSpacing.xxs),
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.hair),
    ) {
        if (bufferingStatus != null || showSkipIntro) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = CinemaSpacing.hair),
                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (bufferingStatus != null) {
                        Surface(
                            shape = RoundedCornerShape(CinemaRadius.sm),
                            color = Color(0xB8131722),
                            border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
                        ) {
                            Text(
                                text = "${bufferingStatus.headline} · ${bufferingStatus.detail}",
                                style = MaterialTheme.typography.labelSmall.tabular(),
                                color = CinemaColors.Secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xxs),
                            )
                        }
                    }
                }

                if (showSkipIntro) {
                    Surface(
                        onClick = onSkipIntro,
                        shape = RoundedCornerShape(CinemaRadius.xl),
                        color = Color(0xCC131722),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                        modifier = Modifier.defaultMinSize(minHeight = CinemaSizes.touchMin),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = CinemaSpacing.sm, vertical = CinemaSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                        ) {
                            Icon(Icons.Default.FastForward, contentDescription = null, tint = CinemaColors.TextPrimary, modifier = Modifier.size(16.dp))
                            Text(
                                text = stringResource(R.string.player_skip_intro),
                                style = MaterialTheme.typography.labelMedium.tabular().copy(fontWeight = FontWeight.SemiBold),
                                color = CinemaColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        CinemaPlayerTimeline(
            positionMs = state.positionMs,
            bufferedPositionMs = state.bufferedPositionMs,
            durationMs = state.durationMs,
            scrubPositionMs = scrubPositionMs,
            isScrubbing = isScrubbing,
            onScrubStart = onScrubStart,
            onScrubMove = onScrubMove,
            onScrubFinish = onScrubFinish,
            onJumpDialogOpenChange = onJumpDialogOpenChange,
        )

        val audioBase = stringResource(R.string.player_audio)
        val audioLang = state.activeAudioTrack?.languageCode?.uppercase()
        val audioLabel = if (audioLang != null) "$audioBase · $audioLang" else audioBase
        val speedModified = abs(state.playbackSpeed - 1.0f) > 0.01f
        val speedBase = stringResource(R.string.player_menu_speed)
        val speedLabel = if (speedModified) {
            "$speedBase · ${CinemaPlayerUiLogic.formatSpeedLabel(state.playbackSpeed)}"
        } else {
            speedBase
        }
        val aspectModified = state.aspectMode != PlayerAspectMode.Fit
        val aspectLabel = if (aspectModified) state.aspectMode.label else stringResource(R.string.player_menu_screen)
        val subLang = state.activeSubtitleTrack?.languageCode?.uppercase()
        val subLabel = when {
            state.subtitlesDisabled -> "Sin subs"
            subLang != null -> "Subs · $subLang"
            else -> stringResource(R.string.player_subtitles)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
        ) {
            BoxWithConstraints(modifier = Modifier.weight(1f)) {
                val arrangement = if (maxWidth >= 520.dp) {
                    Arrangement.spacedBy(CinemaSpacing.sm, Alignment.CenterHorizontally)
                } else {
                    Arrangement.spacedBy(CinemaSpacing.xxs, Alignment.Start)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = arrangement,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    InlinePlayerAction(
                        icon = Icons.Default.GraphicEq,
                        label = audioLabel,
                        highlighted = false,
                        onClick = { onOpenSheet(PlayerSheet.Audio) },
                    )
                    InlinePlayerAction(
                        icon = Icons.Default.Subtitles,
                        label = subLabel,
                        highlighted = state.localSubtitles.isNotEmpty() && !state.subtitlesDisabled,
                        onClick = { onOpenSheet(PlayerSheet.Subtitles) },
                    )
                    if (state.playlist.size > 1) {
                        InlinePlayerAction(
                            icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                            label = stringResource(R.string.player_episodes),
                            highlighted = false,
                            onClick = { onOpenSheet(PlayerSheet.Episodes) },
                        )
                    }
                    if (isLandscape) {
                        InlinePlayerAction(
                            icon = Icons.Default.Speed,
                            label = speedLabel,
                            highlighted = speedModified,
                            onClick = { onOpenSheet(PlayerSheet.Speed) },
                        )
                        InlinePlayerAction(
                            icon = Icons.Default.AspectRatio,
                            label = aspectLabel,
                            highlighted = aspectModified,
                            onClick = { onOpenSheet(PlayerSheet.Aspect) },
                        )
                        InlinePlayerAction(
                            icon = Icons.Outlined.Lock,
                            label = stringResource(R.string.player_menu_lock),
                            highlighted = false,
                            onClick = onLock,
                        )
                    }
                }
            }

            IconButton(
                onClick = onToggleOrientation,
                modifier = Modifier.defaultMinSize(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
            ) {
                Icon(
                    imageVector = if (isLandscape) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                    contentDescription = if (isLandscape) "Cambiar a vertical" else "Pantalla completa horizontal",
                    tint = CinemaColors.TextPrimary,
                )
            }
        }
    }
}

@Composable
private fun InlinePlayerAction(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val contentColor = if (highlighted) CinemaColors.Primary else CinemaColors.TextPrimary
    Row(
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.tabular(),
            color = contentColor,
            maxLines = 1,
        )
    }
}

@Composable
fun PlayerBufferingOverlay(
    status: P2pBufferingStatus,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = Color(0xC80B0D12),
        border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(
                color = CinemaColors.Primary,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(24.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = status.headline,
                    style = MaterialTheme.typography.titleMedium,
                    color = CinemaColors.TextPrimary,
                )
                Text(
                    text = status.detail,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = CinemaColors.Secondary,
                )
            }
        }
    }
}

@Composable
fun PlayerGestureHud(
    visible: Boolean,
    kind: GestureHudKind,
    label: String,
    fraction: Float?,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(110)) + scaleIn(initialScale = 0.94f, animationSpec = tween(110)),
        exit = fadeOut(tween(180)),
        modifier = modifier,
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xCC0B0D12),
            border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val icon = when (kind) {
                        GestureHudKind.Brightness -> Icons.Default.Brightness6
                        GestureHudKind.Volume -> Icons.AutoMirrored.Filled.VolumeUp
                        GestureHudKind.Seek -> Icons.Default.FastForward
                    }
                    Icon(icon, contentDescription = null, tint = CinemaColors.TextPrimary, modifier = Modifier.size(20.dp))
                    Text(label, style = MaterialTheme.typography.titleMedium.tabular(), color = CinemaColors.TextPrimary)
                }
                fraction?.let { frac ->
                    LinearProgressIndicator(
                        progress = { frac.coerceIn(0f, 1f) },
                        modifier = Modifier.width(124.dp).height(4.dp),
                        color = CinemaColors.Primary,
                        trackColor = CinemaColors.SurfaceBright,
                    )
                }
            }
        }
    }
}

@Composable
fun BoxScope.PlayerDoubleTapFeedback(
    deltaMs: Long,
    isLeftSide: Boolean,
    visible: Boolean,
) {
    AnimatedVisibility(
        visible = visible && deltaMs != 0L,
        enter = fadeIn(tween(90)) + scaleIn(initialScale = 0.88f, animationSpec = tween(90)),
        exit = fadeOut(tween(160)),
        modifier = Modifier
            .align(if (isLeftSide) Alignment.CenterStart else Alignment.CenterEnd)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 28.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = Color(0xA6000000),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (deltaMs < 0L) Icons.Default.FastRewind else Icons.Default.FastForward,
                    contentDescription = null,
                    tint = CinemaColors.TextPrimary,
                    modifier = Modifier.size(24.dp),
                )
                val secs = abs(deltaMs) / 1000L
                Text(
                    text = if (deltaMs < 0L) "-${secs}s" else "+${secs}s",
                    style = MaterialTheme.typography.titleMedium.tabular(),
                    color = CinemaColors.TextPrimary,
                )
            }
        }
    }
}

@Composable
fun PlayerSpeedBoostBadge(
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(100)) + scaleIn(initialScale = 0.92f, animationSpec = tween(100)),
        exit = fadeOut(tween(140)),
        modifier = modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .padding(top = 12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xCC0B0D12),
            border = BorderStroke(1.dp, CinemaColors.Primary.copy(alpha = 0.55f)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Default.FastForward, contentDescription = null, tint = CinemaColors.Primary, modifier = Modifier.size(16.dp))
                Text(
                    text = "2x · Adelantando",
                    style = MaterialTheme.typography.labelLarge.tabular(),
                    color = CinemaColors.TextPrimary,
                )
            }
        }
    }
}

@Composable
fun PlayerLockedPill(
    visible: Boolean,
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(150)),
        modifier = modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .padding(bottom = 20.dp),
    ) {
        Surface(
            onClick = onUnlock,
            shape = RoundedCornerShape(24.dp),
            color = Color(0xBF0B0D12),
            border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Default.LockOpen, contentDescription = null, tint = CinemaColors.TextPrimary, modifier = Modifier.size(18.dp))
                Text("Pantalla bloqueada · Desbloquear", style = MaterialTheme.typography.labelLarge, color = CinemaColors.TextPrimary)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NextEpisodeOverlay(
    mode: NextEpisodePromptMode,
    nextEpisodeRawName: String,
    nextIndex: Int,
    countdownSec: Int,
    showRawFilenames: Boolean,
    onPlayNextNow: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = mode != NextEpisodePromptMode.Hidden,
        enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.95f, animationSpec = tween(180)),
        exit = fadeOut(tween(150)),
        modifier = modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        val nextInfo = CinemaPlayerUiLogic.formatEpisodeRow(
            rawFileName = nextEpisodeRawName,
            index = nextIndex,
            showRawFilename = showRawFilenames,
        )
        Surface(
            modifier = Modifier.widthIn(max = 360.dp),
            shape = RoundedCornerShape(16.dp),
            color = Color(0xEB131722),
            border = BorderStroke(1.dp, CinemaColors.Primary.copy(alpha = 0.55f)),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Siguiente episodio",
                        style = MaterialTheme.typography.labelMedium,
                        color = CinemaColors.Primary,
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = CinemaColors.PrimaryMuted,
                    ) {
                        Text(
                            text = nextInfo.badge,
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = CinemaColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }

                Text(
                    text = nextInfo.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = CinemaColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = onPlayNextNow,
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        val label = if (mode == NextEpisodePromptMode.AutoCountdown && countdownSec > 0) {
                            "Siguiente (${countdownSec}s)"
                        } else {
                            "Reproducir ahora"
                        }
                        Text(label, style = MaterialTheme.typography.labelLarge.tabular())
                    }
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text("Ocultar", color = CinemaColors.TextSecondary)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerErrorCard(
    errorMessage: String,
    onRetry: () -> Unit,
    onOpenExternal: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.padding(24.dp).widthIn(max = 420.dp),
        shape = RoundedCornerShape(16.dp),
        color = CinemaColors.Surface,
        border = BorderStroke(1.dp, CinemaColors.Danger.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("No se pudo reproducir", style = MaterialTheme.typography.titleMedium, color = CinemaColors.Danger)
            Text(errorMessage, style = MaterialTheme.typography.bodySmall, color = CinemaColors.TextSecondary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onRetry,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Reintentar")
                }
                OutlinedButton(
                    onClick = onOpenExternal,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("App externa")
                }
                TextButton(
                    onClick = onBack,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Salir", color = CinemaColors.TextSecondary)
                }
            }
        }
    }
}
