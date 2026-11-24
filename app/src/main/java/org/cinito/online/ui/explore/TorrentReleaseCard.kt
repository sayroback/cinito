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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
 * - Row D: Primary "Reproducir", tonal "Descargar", compact 32dp audio probe icon, and ⋮ overflow.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TorrentReleaseCard(
    result: TorrentSearchResult,
    inLibrary: Boolean,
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
                inLibrary -> CinemaColors.Secondary.copy(alpha = 0.48f)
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
                    if (inLibrary) {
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
                                        imageVector = Icons.Default.CheckCircle,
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
                    if (isCastingToTv) add("Enviar a TV")
                }
                Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    color = if (isCastingToTv) CinemaColors.Secondary else CinemaColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .then(contentDimModifier),
                )

                when {
                    isVerifiedWorking && probe != null -> {
                        Text(
                            text = "✓ ↓ ${formatSpeed(probe.measuredDownloadBps)}",
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = CinemaColors.Secondary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    connectedPeersNoFlow != null && !isFailedDead -> {
                        Text(
                            text = "◐ ${stringResource(R.string.release_swarm_stalled, connectedPeersNoFlow)}",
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

            // Row D: [▶ Reproducir] [⬇ Descargar] [Audio 32dp] [⋮]
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
            ) {
                Button(
                    onClick = onStream,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = CinemaSizes.buttonCompact),
                    shape = RoundedCornerShape(CinemaRadius.sm),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CinemaColors.Primary,
                        contentColor = CinemaColors.TextPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = CinemaSpacing.sm, vertical = CinemaSpacing.xs),
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.size(CinemaSpacing.xxs))
                    Text(
                        text = stringResource(R.string.release_play),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                FilledTonalButton(
                    onClick = onChooseFiles,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = CinemaSizes.buttonCompact),
                    shape = RoundedCornerShape(CinemaRadius.sm),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = CinemaColors.SurfaceElevated,
                        contentColor = CinemaColors.TextPrimary,
                    ),
                    border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
                    contentPadding = PaddingValues(horizontal = CinemaSpacing.sm, vertical = CinemaSpacing.xs),
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudDownload,
                        contentDescription = null,
                        tint = CinemaColors.PrimarySoft,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.size(CinemaSpacing.xxs))
                    Text(
                        text = stringResource(R.string.release_download),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (verifiedProbe == null && result.magnetUri.isNotBlank()) {
                    val trackKey = resolvedHash?.let { AudioTrackProbeRepository.hashPrimaryKey(it) }
                        ?: "magnet:${result.magnetUri.hashCode()}"
                    val isProbingAudio = trackKey in probingKeys
                    val isUnavailable = trackKey in unavailableKeys
                    val failureReason = failureReasons[trackKey]
                    val audioDesc = failureReason ?: stringResource(R.string.a11y_release_audio)

                    IconButton(
                        onClick = {
                            if (!isProbingAudio) {
                                scope.launch {
                                    probeRepo.probeCandidate(
                                        magnetUri = result.magnetUri,
                                        infoHash = resolvedHash,
                                        preferredFileIndex = null,
                                        forceRefresh = isUnavailable,
                                    )
                                }
                            }
                        },
                        enabled = !isProbingAudio,
                        modifier = Modifier.sizeIn(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
                    ) {
                        Surface(
                            modifier = Modifier.size(CinemaSizes.chip),
                            shape = CircleShape,
                            color = CinemaColors.SurfaceElevated,
                            border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (isProbingAudio) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 1.5.dp,
                                        color = CinemaColors.PrimarySoft,
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (isUnavailable) Icons.Default.Refresh else Icons.Default.Audiotrack,
                                        contentDescription = audioDesc,
                                        tint = if (isUnavailable && failureReason != null) {
                                            CinemaColors.Gold
                                        } else {
                                            CinemaColors.PrimarySoft
                                        },
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.sizeIn(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = stringResource(R.string.a11y_more_options),
                            tint = CinemaColors.TextSecondary,
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.release_choose_files)) },
                            onClick = {
                                menuExpanded = false
                                onChooseFiles()
                            },
                        )
                        if (onDiagnoseSwarm != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.release_test)) },
                                onClick = {
                                    menuExpanded = false
                                    onDiagnoseSwarm()
                                },
                            )
                        }
                        if (onInspectDetails != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.library_menu_details)) },
                                onClick = {
                                    menuExpanded = false
                                    onInspectDetails()
                                },
                            )
                        }
                    }
                }
            }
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
            Surface(
                modifier = Modifier.heightIn(min = CinemaSizes.badge),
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
            Surface(
                modifier = Modifier.heightIn(min = CinemaSizes.badge),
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
    Surface(
        modifier = Modifier.heightIn(min = CinemaSizes.badge),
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
