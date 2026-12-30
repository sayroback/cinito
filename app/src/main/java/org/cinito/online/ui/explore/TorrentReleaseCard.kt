package org.cinito.online.ui.explore

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.cinito.online.R
import org.cinito.online.metadata.AudioLanguageTag
import org.cinito.online.metadata.AudioTrackProbeRepository
import org.cinito.online.metadata.ContainerProbeResult
import org.cinito.online.search.PlayabilityAssessment
import org.cinito.online.search.PlayabilityVerdict
import org.cinito.online.search.SearchCategory
import org.cinito.online.search.SearchUtils
import org.cinito.online.search.TorrentSearchResult
import org.cinito.online.ui.library.AudioLanguageBadge
import org.cinito.online.ui.library.InlineTrackBreakdownPanel
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import org.cinito.online.ui.theme.tabular
import webtor.app.WebtorApp
import webtor.app.formatSpeed
import java.util.Locale

private val REDUNDANT_LANGUAGE_BADGES = setOf(
    "latino",
    "dual",
    "castellano",
    "español",
    "espanol",
    "sub",
    "subs",
    "multi",
)

private val RESOLUTION_BADGE_REGEX = Regex("""^(2160p|4k|1080p|720p|480p)$""", RegexOption.IGNORE_CASE)

/**
 * Canonical 4-row release card (§6.3):
 * - Row A: Quality, audio, subtitles (+18, in-downloads at end) in 1-line LazyRow | verdict + seeders.
 * - Row B: Size, codec/HDR, episode on left | measured speed / stalled / retry on right.
 * - Row C: Release name (1 line with MiddleEllipsis; tap/long-press expands full name).
 * - Row D (v2, §3/§6): Reproducir · Descargar · Fijar versión (PushPin toggle) · ⋮, every target ≥ 48 dp.
 *   «Descargar» downloads for real; «Fijar» only pins this exact release (and implies Mi lista); the
 *   audio probe lives in the ⋮ menu. With a large font the row wraps into two rows.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TorrentReleaseCard(
    result: TorrentSearchResult,
    /** True only for a verified, finished download of this exact release (badge «Descargado»), not for a sample or a transfer in progress. */
    isDownloaded: Boolean,
    isEnriching: Boolean,
    assessment: PlayabilityAssessment? = null,
    isTopRecommended: Boolean = false,
    isProbingSwarm: Boolean = false,
    isCastingToTv: Boolean = false,
    showCleanTitle: Boolean = true,
    onInspectDetails: (() -> Unit)?,
    onDiagnoseSwarm: (() -> Unit)? = null,
    onStream: () -> Unit,
    onChooseFiles: () -> Unit,
    modifier: Modifier = Modifier,
    searchQuery: String? = null,
    /** A transfer of exactly this release is in the library but not finished (button says «Descargando»). */
    isDownloading: Boolean = false,
    /** «Fijar versión» state of this exact release. */
    pinState: ReleasePinState = ReleasePinState.None,
    /** Toggles the pin of this release; null hides the Fijar button. */
    onTogglePin: (() -> Unit)? = null,
    /** Real download («Descarga iniciada · en Mi lista»); null falls back to the file chooser. */
    onDownload: (() -> Unit)? = null,
    /** Moves focus to «Buscar otra» when the pinned release is dead (set by the host list, once). */
    onSearchOther: (() -> Unit)? = null,
    /** True when this torrent is saved for 0 GB instant streaming. */
    isSavedTorrent: Boolean = false,
    /** Toggles saving this torrent for 0 GB instant streaming; null hides the Save button. */
    onToggleSaveTorrent: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as WebtorApp }
    val probeRepo = app.audioProbeRepository
    val probesMap by probeRepo.probes.collectAsState()
    val probingKeys by probeRepo.probingKeys.collectAsState()
    val unavailableKeys by probeRepo.unavailableKeys.collectAsState()
    val failureReasons by probeRepo.failureReasons.collectAsState()
    val scope = rememberCoroutineScope()

    val resolvedHash = remember(result.magnetUri, result.infoHash) {
        (result.infoHash?.takeIf { it.isNotBlank() } ?: SearchUtils.extractInfoHash(result.magnetUri))
            ?.lowercase(Locale.ROOT)
    }
    val verifiedProbe = AudioTrackProbeRepository.lookupFromMap(probesMap, null, resolvedHash ?: result.infoHash, null)
    var tracksExpanded by remember(result.id, result.infoHash) { mutableStateOf(false) }
    var titleExpanded by remember(result.id, result.infoHash) { mutableStateOf(false) }
    var menuExpanded by remember(result.id, result.infoHash) { mutableStateOf(false) }

    val shownSeeders = assessment?.effectiveSeeders ?: result.seeders
    val shownPeers = assessment?.effectivePeers ?: result.peers
    val isLiveScraped = assessment?.isLiveScraped == true

    val (resolutionBadge, secondarySpecs) = remember(result.parsed.episodeBadge, result.parsed.qualityBadges) {
        val filtered = result.parsed.qualityBadges
            .filterNot { it.trim().lowercase(Locale.ROOT) in REDUNDANT_LANGUAGE_BADGES }
        val resBadge = filtered.firstOrNull { RESOLUTION_BADGE_REGEX.matches(it.trim()) }
        val rest = buildList {
            filtered.filterNot { it == resBadge }.take(2).forEach { add(it) }
            result.parsed.episodeBadge?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
        resBadge to rest
    }

    val isDead = assessment?.verdict == PlayabilityVerdict.Dead
    val probe = assessment?.probe
    val isVerifiedWorking = !isProbingSwarm && probe != null && probe.measuredDownloadBps > 0L
    val isFailedDead = !isProbingSwarm && !isVerifiedWorking && isDead
    val contentDimModifier = if (isFailedDead) Modifier.alpha(0.58f) else Modifier

    val isAdult = result.category == SearchCategory.Adult || SearchUtils.isAdultContent(result.title, result.description)
    val connectedPeersNoFlow = if (probe != null && !probe.isPolicyBlocked && probe.measuredDownloadBps <= 0L &&
        probe.activePeers > 0 && probe.targetFileSizeBytes != null
    ) {
        probe.activePeers
    } else {
        null
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(CinemaRadius.md),
        color = CinemaColors.Surface,
        border = BorderStroke(
            width = if (isProbingSwarm || isVerifiedWorking || isTopRecommended) 1.25.dp else 1.dp,
            color = when {
                isProbingSwarm -> CinemaColors.Gold.copy(alpha = 0.72f)
                isVerifiedWorking -> CinemaColors.Secondary.copy(alpha = 0.65f)
                isDownloaded -> CinemaColors.Secondary.copy(alpha = 0.48f)
                isTopRecommended -> CinemaColors.Secondary.copy(alpha = 0.55f)
                else -> CinemaColors.HairlineBorder
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CinemaSpacing.sm),
        ) {
            // Row A: Quality -> Audio -> Subtitles (+18 / In Downloads at end) | Verdict + Seeders
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LazyRow(
                    modifier = Modifier
                        .weight(1f)
                        .then(contentDimModifier),
                    horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (resolutionBadge != null) {
                        item(key = "quality") {
                            ReleaseBadge(
                                text = resolutionBadge,
                                fg = CinemaColors.TextPrimary,
                                bg = CinemaColors.SurfaceBright,
                                borderColor = CinemaColors.HairlineBorder,
                            )
                        }
                    }
                    item(key = "audio") {
                        AudioLanguageBadge(
                            tag = result.languageTag,
                            evidence = result.languageEvidence,
                            verifiedProbe = verifiedProbe,
                            expanded = if (verifiedProbe != null) tracksExpanded else null,
                            onClick = if (verifiedProbe != null) {
                                { tracksExpanded = !tracksExpanded }
                            } else {
                                null
                            },
                        )
                    }
                    item(key = "subs") {
                        SubtitleTrackBadge(
                            result = result,
                            verifiedProbe = verifiedProbe,
                            onClick = if (verifiedProbe != null) {
                                { tracksExpanded = !tracksExpanded }
                            } else {
                                null
                            },
                        )
                    }
                    if (isAdult) {
                        item(key = "adult") {
                            ReleaseBadge(
                                text = stringResource(R.string.release_badge_adult),
                                fg = CinemaColors.Danger,
                                bg = CinemaColors.Danger.copy(alpha = 0.16f),
                                borderColor = CinemaColors.Danger.copy(alpha = 0.42f),
                                bold = true,
                            )
                        }
                    }
                    if (pinState != ReleasePinState.None) {
                        item(key = "pinned") {
                            ReleaseStateBadge(
                                icon = Icons.Default.PushPin,
                                text = stringResource(R.string.release_badge_pinned),
                                tint = if (pinState == ReleasePinState.Dead) CinemaColors.Danger else CinemaColors.PrimarySoft,
                            )
                        }
                    }
                    if (isSavedTorrent) {
                        item(key = "saved_torrent") {
                            ReleaseStateBadge(
                                icon = Icons.Default.Bolt,
                                text = stringResource(R.string.release_badge_saved_torrent),
                                tint = CinemaColors.PrimarySoft,
                            )
                        }
                    }
                    if (isDownloaded) {
                        item(key = "in_downloads") {
                            Surface(
                                modifier = Modifier.heightIn(min = CinemaSizes.badge),
                                shape = RoundedCornerShape(CinemaRadius.sm),
                                color = CinemaColors.Secondary.copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, CinemaColors.Secondary.copy(alpha = 0.35f)),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xxs),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DownloadDone,
                                        contentDescription = null,
                                        tint = CinemaColors.Secondary,
                                        modifier = Modifier.size(12.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.release_badge_in_downloads),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CinemaColors.Secondary,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                Box(modifier = contentDimModifier) {
                    SwarmVerdictBadge(
                        verdict = assessment?.verdict,
                        seeders = shownSeeders,
                        peers = shownPeers,
                        isLiveScraped = isLiveScraped,
                        isTopRecommended = isTopRecommended,
                        isProbingSwarm = isProbingSwarm,
                        isFailedDead = isFailedDead,
                        measuredDownloadBps = probe?.measuredDownloadBps,
                    )
                }
            }

            Spacer(Modifier.height(CinemaSpacing.xxs))

            // Row B: Size -> Codec/HDR -> Episode on Left | Measured Speed / Stalled / Retry on Right
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val metaParts = buildList {
                    result.sizeText?.takeIf { it.isNotBlank() }?.let { add(it) }
                    addAll(secondarySpecs)
                }
                Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    color = CinemaColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .then(contentDimModifier),
                )

                when {
                    isVerifiedWorking && probe != null -> {
                        Text(
                            text = stringResource(R.string.release_verified_speed, formatSpeed(probe.measuredDownloadBps)),
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = CinemaColors.Secondary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    connectedPeersNoFlow != null && !isFailedDead -> {
                        Text(
                            text = stringResource(R.string.release_swarm_stalled, connectedPeersNoFlow),
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = CinemaColors.Gold,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    isFailedDead && onDiagnoseSwarm != null -> {
                        // Retry action stays at alpha 1f even on dead cards (§6.3)
                        Surface(
                            onClick = onDiagnoseSwarm,
                            modifier = Modifier.heightIn(min = CinemaSizes.badge),
                            shape = RoundedCornerShape(CinemaRadius.sm),
                            color = CinemaColors.SurfaceElevated,
                            border = BorderStroke(1.dp, CinemaColors.Danger.copy(alpha = 0.35f)),
                        ) {
                            Text(
                                text = stringResource(R.string.release_retry),
                                style = MaterialTheme.typography.labelSmall,
                                color = CinemaColors.Danger,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xxs),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(CinemaSpacing.xxs))

            // Row C: Release Title (1 line MiddleEllipsis, tap/long-press expands full name)
            val shouldShowCleanTitle = showCleanTitle &&
                !result.parsed.cleanTitle.equals(result.title, ignoreCase = true) &&
                (searchQuery.isNullOrBlank() || !result.parsed.cleanTitle.equals(searchQuery.trim(), ignoreCase = true))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(contentDimModifier),
                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.hair),
            ) {
                if (shouldShowCleanTitle) {
                    Text(
                        text = result.parsed.cleanTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = CinemaColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = result.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (shouldShowCleanTitle) CinemaColors.TextSecondary else CinemaColors.TextPrimary,
                    fontWeight = if (shouldShowCleanTitle) FontWeight.Normal else FontWeight.Medium,
                    maxLines = if (titleExpanded) Int.MAX_VALUE else 1,
                    overflow = if (titleExpanded) TextOverflow.Clip else TextOverflow.MiddleEllipsis,
                    modifier = Modifier.combinedClickable(
                        onClick = { titleExpanded = !titleExpanded },
                        onLongClick = { titleExpanded = !titleExpanded },
                    ),
                )
            }

            AnimatedVisibility(visible = tracksExpanded && verifiedProbe != null) {
                verifiedProbe?.let { p ->
                    Box(modifier = Modifier.padding(top = CinemaSpacing.xs)) {
                        InlineTrackBreakdownPanel(probe = p)
                    }
                }
            }

            Spacer(Modifier.height(CinemaSpacing.sm))

            // Row D (streaming-first): Reproducir · Guardar (0 GB) · ⋮ (with Fijar & Descargar sin conexión) — every target ≥ 48 dp (R-A11Y-13).
            val largeFont = LocalDensity.current.fontScale > 1.15f
            val playText = stringResource(if (isCastingToTv) R.string.release_play_on_tv else R.string.release_play)
            val canProbeAudio = verifiedProbe == null && result.magnetUri.isNotBlank()
            val audioTrackKey = resolvedHash?.let { AudioTrackProbeRepository.hashPrimaryKey(it) }
                ?: "magnet:${result.magnetUri.hashCode()}"
            val isProbingAudio = audioTrackKey in probingKeys
            val audioUnavailable = audioTrackKey in unavailableKeys
            val actionDownload = onDownload ?: onChooseFiles

            val playButton: @Composable (Modifier) -> Unit = { m ->
                Button(
                    onClick = onStream,
                    modifier = m.heightIn(min = CinemaSizes.touchMin),
                    shape = RoundedCornerShape(CinemaRadius.sm),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CinemaColors.Primary,
                        contentColor = CinemaColors.OnPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xs),
                ) {
                    Text(
                        text = playText,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val saveButton: @Composable (Modifier) -> Unit = { m ->
                val saveIcon = if (isSavedTorrent) Icons.Default.BookmarkAdded else Icons.Default.Bolt
                val saveLabel = stringResource(
                    if (isSavedTorrent) R.string.release_saved_torrent else R.string.release_save_torrent,
                )
                if (isSavedTorrent) {
                    FilledTonalButton(
                        onClick = { onToggleSaveTorrent?.invoke() },
                        modifier = m.heightIn(min = CinemaSizes.touchMin),
                        shape = RoundedCornerShape(CinemaRadius.sm),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = CinemaColors.PrimaryMuted,
                            contentColor = CinemaColors.PrimarySoft,
                        ),
                        border = BorderStroke(1.dp, CinemaColors.Primary.copy(alpha = 0.45f)),
                        contentPadding = PaddingValues(horizontal = CinemaSpacing.sm, vertical = CinemaSpacing.xs),
                    ) {
                        Icon(
                            imageVector = saveIcon,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(CinemaSpacing.xxs))
                        Text(
                            text = saveLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = { onToggleSaveTorrent?.invoke() },
                        modifier = m.heightIn(min = CinemaSizes.touchMin),
                        shape = RoundedCornerShape(CinemaRadius.sm),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = CinemaColors.TextPrimary,
                        ),
                        border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
                        contentPadding = PaddingValues(horizontal = CinemaSpacing.sm, vertical = CinemaSpacing.xs),
                    ) {
                        Icon(
                            imageVector = saveIcon,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(CinemaSpacing.xxs))
                        Text(
                            text = saveLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            val overflowMenu: @Composable () -> Unit = {
                ReleaseOverflowMenu(
                    expanded = menuExpanded,
                    onExpandedChange = { menuExpanded = it },
                    onChooseFiles = onChooseFiles,
                    onDiagnoseSwarm = onDiagnoseSwarm,
                    onInspectDetails = onInspectDetails,
                    showAudioProbe = canProbeAudio,
                    isProbingAudio = isProbingAudio,
                    audioProbeFailed = audioUnavailable,
                    onProbeAudio = {
                        if (!isProbingAudio) {
                            scope.launch {
                                probeRepo.probeCandidate(
                                    magnetUri = result.magnetUri,
                                    infoHash = resolvedHash,
                                    preferredFileIndex = null,
                                    forceRefresh = audioUnavailable,
                                )
                            }
                        }
                    },
                    pinState = pinState,
                    onTogglePin = onTogglePin,
                    isDownloaded = isDownloaded,
                    isDownloading = isDownloading,
                    onDownload = actionDownload,
                )
            }

            if (largeFont) {
                Column(verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                    ) {
                        playButton(Modifier.weight(1f))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs, Alignment.End),
                    ) {
                        if (onToggleSaveTorrent != null) {
                            saveButton(Modifier.weight(1f))
                        }
                        overflowMenu()
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                ) {
                    playButton(Modifier.weight(1f))
                    if (onToggleSaveTorrent != null) {
                        saveButton(Modifier)
                    }
                    overflowMenu()
                }
            }

            if (pinState == ReleasePinState.Dead && onSearchOther != null) {
                ReleasePinDeadLine(onSearchOther = onSearchOther)
            }
        }
    }
}

/** «Esta versión ya no responde · Buscar otra» (R-A11Y UC): a polite live region, action ≥ 48 dp. */
@Composable
private fun ReleasePinDeadLine(onSearchOther: () -> Unit) {
    // Focus lands on «Buscar otra» once, the first time the dead pin is shown.
    val focusRequester = remember { FocusRequester() }
    var focusedOnce by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!focusedOnce) {
            focusedOnce = true
            runCatching { focusRequester.requestFocus() }
        }
    }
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
        androidx.compose.material3.TextButton(
            onClick = onSearchOther,
            modifier = Modifier
                .heightIn(min = CinemaSizes.touchMin)
                .focusRequester(focusRequester),
        ) {
            Text(text = stringResource(R.string.release_pin_dead_action), maxLines = 1)
        }
    }
}

@Composable
private fun ReleaseOverflowMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onChooseFiles: () -> Unit,
    onDiagnoseSwarm: (() -> Unit)?,
    onInspectDetails: (() -> Unit)?,
    showAudioProbe: Boolean,
    isProbingAudio: Boolean,
    audioProbeFailed: Boolean,
    onProbeAudio: () -> Unit,
    pinState: ReleasePinState,
    onTogglePin: (() -> Unit)?,
    isDownloaded: Boolean,
    isDownloading: Boolean,
    onDownload: () -> Unit,
) {
    val pinned = pinState != ReleasePinState.None
    val downloadLabel = when {
        isDownloaded -> "${stringResource(R.string.release_downloaded)} ✓"
        isDownloading -> stringResource(R.string.release_downloading)
        else -> stringResource(R.string.release_download_offline)
    }
    Box {
        IconButton(
            onClick = { onExpandedChange(true) },
            modifier = Modifier.sizeIn(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
        ) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.a11y_more_options),
                tint = CinemaColors.TextSecondary,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.release_choose_files)) },
                onClick = {
                    onExpandedChange(false)
                    onChooseFiles()
                },
            )
            if (showAudioProbe) {
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                if (isProbingAudio) R.string.release_probing_audio else R.string.release_probe_audio,
                            ),
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (audioProbeFailed) Icons.Default.Refresh else Icons.Default.Audiotrack,
                            contentDescription = null,
                        )
                    },
                    enabled = !isProbingAudio,
                    onClick = {
                        onExpandedChange(false)
                        onProbeAudio()
                    },
                )
            }
            if (onDiagnoseSwarm != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.release_test)) },
                    onClick = {
                        onExpandedChange(false)
                        onDiagnoseSwarm()
                    },
                )
            }
            if (onInspectDetails != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.library_menu_details)) },
                    onClick = {
                        onExpandedChange(false)
                        onInspectDetails()
                    },
                )
            }
            if (onTogglePin != null) {
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                if (pinned) R.string.release_pin_remove else R.string.release_pin,
                            ),
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (pinned) Icons.Default.PushPin else Icons.Outlined.PushPin,
                            contentDescription = null,
                            tint = when (pinState) {
                                ReleasePinState.None -> CinemaColors.TextSecondary
                                ReleasePinState.Pinned -> CinemaColors.PrimarySoft
                                ReleasePinState.Dead -> CinemaColors.Danger
                            },
                        )
                    },
                    onClick = {
                        onExpandedChange(false)
                        onTogglePin()
                    },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(downloadLabel) },
                leadingIcon = {
                    Icon(
                        imageVector = if (isDownloaded) Icons.Default.DownloadDone else Icons.Default.CloudDownload,
                        contentDescription = null,
                    )
                },
                onClick = {
                    onExpandedChange(false)
                    onDownload()
                },
            )
        }
    }
}

/** Small icon + text chip (pinned version). Icon + text, never colour alone. */
@Composable
private fun ReleaseStateBadge(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, tint: Color) {
    Surface(
        modifier = Modifier.heightIn(min = CinemaSizes.badge),
        shape = RoundedCornerShape(CinemaRadius.sm),
        color = tint.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(12.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ReleaseBadge(
    text: String,
    fg: Color,
    bg: Color,
    borderColor: Color,
    bold: Boolean = false,
) {
    Surface(
        modifier = Modifier.heightIn(min = CinemaSizes.badge),
        shape = RoundedCornerShape(CinemaRadius.sm),
        color = bg,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xxs),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SubtitleTrackBadge(
    result: TorrentSearchResult,
    verifiedProbe: ContainerProbeResult?,
    onClick: (() -> Unit)?,
) {
    val label: String?
    val verified: Boolean
    val hasSpanishSub: Boolean

    if (verifiedProbe != null) {
        val subs = verifiedProbe.subtitleTracks
        if (subs.isEmpty()) {
            label = "Sin subs"
            verified = true
            hasSpanishSub = false
        } else {
            val esCount = subs.count {
                it.regionTag == AudioLanguageTag.Latino ||
                    it.regionTag == AudioLanguageTag.SpanishGeneric ||
                    it.regionTag == AudioLanguageTag.Castellano ||
                    it.regionTag == AudioLanguageTag.SubSpanish
            }
            label = when {
                esCount > 0 && subs.size > esCount -> "Subs: Esp +${subs.size - esCount}"
                esCount > 0 -> "Subs: Español"
                else -> "Subs: ${subs.size}"
            }
            verified = true
            hasSpanishSub = esCount > 0
        }
    } else if (result.languageTag != AudioLanguageTag.SubSpanish &&
        result.description?.contains("Subtítulos:", ignoreCase = true) == true
    ) {
        val desc = result.description
        val hasEsCue = desc.contains("🇲🇽") || desc.contains("🇪🇸") || desc.contains("esp", ignoreCase = true)
        label = if (hasEsCue) "Subs: Esp" else "Con subs"
        verified = false
        hasSpanishSub = hasEsCue
    } else {
        label = null
        verified = false
        hasSpanishSub = false
    }

    if (label == null) return

    val fg = if (hasSpanishSub) Color(0xFFCDB9FF) else CinemaColors.TextSecondary
    val bg = if (hasSpanishSub) Color(0xFF9C7BFF).copy(alpha = 0.18f) else CinemaColors.SurfaceBright
    Surface(
        onClick = onClick ?: {},
        enabled = onClick != null,
        modifier = Modifier.heightIn(min = CinemaSizes.badge),
        shape = RoundedCornerShape(CinemaRadius.sm),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = if (verified) 0.32f else 0.16f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
        ) {
            Icon(
                imageVector = Icons.Default.Subtitles,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                fontWeight = if (hasSpanishSub) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SwarmVerdictBadge(
    verdict: PlayabilityVerdict?,
    seeders: Int,
    peers: Int,
    isLiveScraped: Boolean,
    isTopRecommended: Boolean,
    isProbingSwarm: Boolean,
    isFailedDead: Boolean,
    measuredDownloadBps: Long?,
) {
    when {
        isProbingSwarm -> {
            val probingDesc = stringResource(R.string.release_probing_a11y, seeders)
            Surface(
                modifier = Modifier
                    .heightIn(min = CinemaSizes.badge)
                    .semantics(mergeDescendants = true) { contentDescription = probingDesc },
                shape = RoundedCornerShape(CinemaRadius.sm),
                color = CinemaColors.Gold.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, CinemaColors.Gold.copy(alpha = 0.45f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(11.dp),
                        strokeWidth = 1.5.dp,
                        color = CinemaColors.Gold,
                    )
                    Text(
                        text = "Probando… · ↑$seeders",
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = CinemaColors.Gold,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        isFailedDead -> {
            val failLabel = if (measuredDownloadBps != null) {
                "✗ 0 B/s · ↑$seeders"
            } else {
                "Sin fuentes"
            }
            val failDesc = stringResource(R.string.release_dead_a11y, seeders)
            Surface(
                modifier = Modifier
                    .heightIn(min = CinemaSizes.badge)
                    .semantics(mergeDescendants = true) { contentDescription = failDesc },
                shape = RoundedCornerShape(CinemaRadius.sm),
                color = CinemaColors.Danger.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, CinemaColors.Danger.copy(alpha = 0.42f)),
            ) {
                Text(
                    text = failLabel,
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = CinemaColors.Danger,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xxs),
                )
            }
        }

        else -> {
            PlayabilityConnectionsBadge(
                verdict = verdict,
                seeders = seeders,
                peers = peers,
                isLiveScraped = isLiveScraped,
                isTopRecommended = isTopRecommended,
            )
        }
    }
}

@Composable
private fun PlayabilityConnectionsBadge(
    verdict: PlayabilityVerdict?,
    seeders: Int,
    peers: Int,
    isLiveScraped: Boolean,
    isTopRecommended: Boolean,
) {
    val effectiveVerdict = verdict ?: when {
        seeders >= 20 -> PlayabilityVerdict.Optimal
        seeders >= 5 -> PlayabilityVerdict.Good
        seeders > 0 -> PlayabilityVerdict.Risky
        else -> PlayabilityVerdict.Dead
    }
    val (bg, fg) = when (effectiveVerdict) {
        PlayabilityVerdict.Optimal -> CinemaColors.Secondary.copy(alpha = 0.18f) to CinemaColors.Secondary
        PlayabilityVerdict.Good -> CinemaColors.PrimaryMuted to CinemaColors.PrimarySoft
        PlayabilityVerdict.Risky -> CinemaColors.Gold.copy(alpha = 0.18f) to CinemaColors.Gold
        PlayabilityVerdict.Dead -> CinemaColors.Danger.copy(alpha = 0.18f) to CinemaColors.Danger
    }
    val prefix = if (isTopRecommended && effectiveVerdict != PlayabilityVerdict.Dead && effectiveVerdict != PlayabilityVerdict.Risky) {
        "Mejor"
    } else {
        effectiveVerdict.label
    }
    val peersPart = if (peers > 0 && seeders == 0) " · ↓$peers" else ""
    val liveDot = if (isLiveScraped) "✓" else ""
    val badgeDesc = stringResource(R.string.release_seeders_a11y, prefix, seeders)
    Surface(
        modifier = Modifier
            .heightIn(min = CinemaSizes.badge)
            .semantics(mergeDescendants = true) { contentDescription = badgeDesc },
        shape = RoundedCornerShape(CinemaRadius.sm),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
        ) {
            if (isTopRecommended && effectiveVerdict != PlayabilityVerdict.Dead) {
                Icon(
                    imageVector = Icons.Default.Bolt,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(11.dp),
                )
            }
            Text(
                text = "$prefix · ↑$seeders$liveDot$peersPart",
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = fg,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
