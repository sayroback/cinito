package org.cinito.online.ui.explore

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.cinito.online.R
import org.cinito.online.metadata.AudioTrackProbeRepository
import org.cinito.online.search.PlayabilityScorer
import org.cinito.online.search.SwarmProbeResult
import org.cinito.online.ui.library.InlineTrackBreakdownPanel
import org.cinito.online.ui.library.VerifiedAudioSummaryPill
import org.cinito.online.ui.library.isInspectableContainerName
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import org.cinito.online.ui.theme.tabular
import webtor.app.DraftVideoPreview
import webtor.app.PrepareDraft
import webtor.app.QuickStreamTarget
import webtor.app.WebtorApp
import webtor.app.formatBytes
import webtor.app.formatSpeed
import webtor.app.isAudioName
import webtor.app.isSubtitleName
import webtor.app.isVideoName
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickStreamSheet(
    target: QuickStreamTarget?,
    draft: PrepareDraft?,
    error: String?,
    sourceStatus: String?,
    onSwitchToChooseFiles: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    qualityLabel: String? = null,
    audioLabel: String? = null,
    sizeBytes: Long? = null,
) {
    val busy = draft?.busy == true
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { true },
    )
    var elapsedSec by remember(draft?.startedAtMs) {
        mutableIntStateOf(
            draft?.startedAtMs?.let { ((System.currentTimeMillis() - it) / 1000L).toInt().coerceAtLeast(0) } ?: 0,
        )
    }
    LaunchedEffect(draft?.startedAtMs) {
        val start = draft?.startedAtMs ?: return@LaunchedEffect
        while (true) {
            elapsedSec = ((System.currentTimeMillis() - start) / 1000L).toInt().coerceAtLeast(0)
            delay(1_000L)
        }
    }
    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = true),
        containerColor = CinemaColors.Surface,
        contentColor = CinemaColors.TextPrimary,
    ) {
        BackHandler(enabled = true, onBack = onCancel)
        val torrent = draft?.torrent
        val activeError = error ?: draft?.error
        val effectiveSizeBytes = sizeBytes ?: torrent?.length?.takeIf { it > 0L }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CinemaSpacing.screen)
                .padding(bottom = CinemaSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = target?.displayTitle ?: torrent?.name ?: "Preparando reproducción",
                        style = MaterialTheme.typography.titleLarge,
                        color = CinemaColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (target?.season != null && target.episode != null) {
                        Surface(
                            shape = RoundedCornerShape(CinemaRadius.sm),
                            color = CinemaColors.PrimaryMuted,
                        ) {
                            Text(
                                text = formatSeasonEpisodeCode(target.season, target.episode),
                                style = MaterialTheme.typography.labelMedium.tabular(),
                                color = CinemaColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.hair),
                            )
                        }
                    }
                }

                val hasReleaseContext = !qualityLabel.isNullOrBlank() ||
                    !audioLabel.isNullOrBlank() ||
                    effectiveSizeBytes != null ||
                    target?.reportedSeeders != null
                if (hasReleaseContext) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        qualityLabel?.takeIf { it.isNotBlank() }?.let { quality ->
                            Surface(
                                shape = RoundedCornerShape(CinemaRadius.sm),
                                color = CinemaColors.SurfaceElevated,
                            ) {
                                Text(
                                    text = quality,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CinemaColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.hair),
                                )
                            }
                        }
                        audioLabel?.takeIf { it.isNotBlank() }?.let { audio ->
                            Surface(
                                shape = RoundedCornerShape(CinemaRadius.sm),
                                color = CinemaColors.SurfaceElevated,
                            ) {
                                Text(
                                    text = audio,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CinemaColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.hair),
                                )
                            }
                        }
                        val metaSummary = buildList {
                            effectiveSizeBytes?.let { add(formatBytes(it)) }
                            target?.reportedSeeders?.let { add("↑$it") }
                        }.joinToString(" · ")
                        if (metaSummary.isNotEmpty()) {
                            Text(
                                text = metaSummary,
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = CinemaColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                    }
                }
            }

            if (activeError != null) {
                Surface(
                    shape = RoundedCornerShape(CinemaRadius.md),
                    color = CinemaColors.Danger.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, CinemaColors.Danger.copy(alpha = 0.4f)),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(CinemaSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                    ) {
                        Text(
                            text = activeError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = CinemaColors.TextPrimary,
                        )
                    }
                }
                Button(
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth().heightIn(min = CinemaSizes.buttonPrimary),
                ) {
                    Text(
                        text = stringResource(R.string.prepare_try_another_source),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth().heightIn(min = CinemaSizes.buttonPrimary),
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(CinemaSpacing.xs))
                    Text(
                        text = stringResource(R.string.release_retry),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = CinemaColors.Primary,
                    trackColor = CinemaColors.SurfaceBright,
                )
                val connectedPeers = torrent?.numPeers ?: 0
                val statusText = when {
                    busy -> "Iniciando reproducción…"
                    torrent?.ready == true -> "Metadatos listos, preparando reproductor…"
                    sourceStatus != null -> sourceStatus
                    else -> stringResource(R.string.prepare_searching_sources)
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium.tabular(),
                    color = CinemaColors.TextSecondary,
                )
                val telemetryLine = buildList {
                    target?.reportedSeeders?.let { s ->
                        add(pluralStringResource(R.plurals.prepare_swarm_sources, s, s))
                    }
                    add(pluralStringResource(R.plurals.prepare_swarm_connected, connectedPeers, connectedPeers))
                    val speed = torrent?.downloadSpeed ?: 0L
                    add("↓ ${formatSpeed(speed)}")
                    if (draft?.startedAtMs != null) add("${elapsedSec}s")
                }.joinToString(" · ")
                Text(
                    text = telemetryLine,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = CinemaColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (draft?.startedAtMs != null && elapsedSec >= 12 && connectedPeers == 0) {
                    Surface(
                        shape = RoundedCornerShape(CinemaRadius.md),
                        color = CinemaColors.Secondary.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, CinemaColors.Secondary.copy(alpha = 0.4f)),
                    ) {
                        Text(
                            text = "Sin fuentes conectadas aún — puede estar inactivo",
                            style = MaterialTheme.typography.bodyMedium,
                            color = CinemaColors.TextPrimary,
                            modifier = Modifier.fillMaxWidth().padding(CinemaSpacing.sm),
                        )
                    }
                }
                Button(
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth().heightIn(min = CinemaSizes.buttonPrimary),
                ) {
                    Text(
                        text = stringResource(R.string.prepare_try_another_source),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(
                    onClick = onSwitchToChooseFiles,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = CinemaSizes.buttonPrimary),
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(CinemaSpacing.xs))
                    Text(
                        text = stringResource(R.string.prepare_choose_files),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChooseFilesOverlay(
    targetTitle: String?,
    draft: PrepareDraft?,
    error: String?,
    sourceStatus: String?,
    freeBytes: Long,
    destination: String,
    directPlayDefault: Boolean,
    onToggle: (Int) -> Unit,
    onSelectAll: () -> Unit,
    onSelectNone: () -> Unit,
    onSelectVideos: () -> Unit,
    onDirectPlay: () -> Unit,
    onDownload: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onPlayFile: ((Int) -> Unit)? = null,
    target: QuickStreamTarget? = null,
    cachedProbe: SwarmProbeResult? = null,
    onMeasureSwarm: (() -> Unit)? = null,
) {
    val busy = draft?.busy == true
    BackHandler(enabled = true, onBack = onCancel)

    val torrent = draft?.torrent
    val ready = torrent?.ready == true
    val files = torrent?.files.orEmpty()
    val videos = remember(files) { files.filter { it.name.isVideoName() || it.path.isVideoName() } }
    val selection = draft?.selected.orEmpty()
    val selectedBytes = files.filter { it.index in selection }.sumOf { it.length }
    var query by rememberSaveable(draft?.engineId) { mutableStateOf("") }
    var videosOnly by rememberSaveable(draft?.engineId) { mutableStateOf(false) }

    val context = LocalContext.current
    val probeRepo = remember(context) { (context.applicationContext as WebtorApp).audioProbeRepository }
    val probesMap by probeRepo.probes.collectAsState()
    val probingKeys by probeRepo.probingKeys.collectAsState()
    val scope = rememberCoroutineScope()
    val draftEngineId = draft?.engineId
    val draftInfoHash = torrent?.infoHash ?: draftEngineId?.takeIf { it.length == 40 }
    val draftEntryKey = draftEngineId?.let { "prepare:$it" }

    LaunchedEffect(ready, draftEngineId, draftInfoHash, files.size) {
        if (!ready || draftEngineId.isNullOrBlank() || videos.size > 1) return@LaunchedEffect
        files.filter { isInspectableContainerName(it.name) && it.length > 0L }
            .take(3)
            .forEach { file ->
                if (AudioTrackProbeRepository.lookupFromMap(probesMap, draftEntryKey, draftInfoHash, file.index) == null) {
                    probeRepo.probeFile(
                        entryKey = draftEntryKey,
                        infoHash = draftInfoHash,
                        fileIndex = file.index,
                        fileName = file.name,
                        fileLength = file.length,
                        engineId = draftEngineId,
                        contentUri = null,
                    )
                }
            }
    }

    val visibleFiles = remember(files, query, videosOnly) {
        val trimmed = query.trim()
        files.filter { file ->
            (!videosOnly || file.name.isVideoName() || file.path.isVideoName()) &&
                (trimmed.isEmpty() || file.path.contains(trimmed, ignoreCase = true) || file.name.contains(trimmed, ignoreCase = true))
        }
    }
    val hasVideo = files.any { it.name.isVideoName() || it.path.isVideoName() }
    val storageKnown = freeBytes >= 0L
    val insufficientSpace = storageKnown && freeBytes < selectedBytes
    val canStream = ready && selection.isNotEmpty() && !busy
    val canDownload = ready && selection.isNotEmpty() && !busy && !insufficientSpace

    val downloadButtonLabel = if (selectedBytes > 0L) {
        stringResource(R.string.prepare_download_size, formatBytes(selectedBytes))
    } else {
        stringResource(R.string.prepare_download_to_phone)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentWindowInsets = WindowInsets.statusBars,
        containerColor = CinemaColors.Background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.prepare_choose_files),
                            style = MaterialTheme.typography.titleLarge,
                            color = CinemaColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!targetTitle.isNullOrBlank()) {
                            Text(
                                text = targetTitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = CinemaColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onCancel, enabled = true) {
                        Icon(Icons.Default.Close, contentDescription = "Cerrar")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = CinemaColors.Surface,
                    titleContentColor = CinemaColors.TextPrimary,
                    actionIconContentColor = CinemaColors.TextPrimary,
                ),
            )
        },
        bottomBar = {
            if (ready) {
                Surface(
                    color = CinemaColors.Surface,
                    tonalElevation = 2.dp,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                    ) {
                        val freeLabel = if (storageKnown) {
                            stringResource(R.string.prepare_free_space, formatBytes(freeBytes))
                        } else {
                            "Espacio disponible desconocido"
                        }
                        Text(
                            text = "$destination · $freeLabel",
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = CinemaColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (insufficientSpace) {
                            Text(
                                text = "No hay espacio suficiente para descargar ${formatBytes(selectedBytes)}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = CinemaColors.Danger,
                            )
                        } else if (selection.isEmpty()) {
                            Text(
                                text = "Selecciona al menos un archivo para continuar.",
                                style = MaterialTheme.typography.bodySmall,
                                color = CinemaColors.TextSecondary,
                            )
                        }

                        if (directPlayDefault) {
                            Button(
                                onClick = onDirectPlay,
                                enabled = canStream,
                                modifier = Modifier.fillMaxWidth().heightIn(min = CinemaSizes.buttonPrimary),
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(CinemaSpacing.xs))
                                Text(
                                    text = stringResource(R.string.prepare_play),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            OutlinedButton(
                                onClick = onDownload,
                                enabled = canDownload,
                                modifier = Modifier.fillMaxWidth().heightIn(min = CinemaSizes.buttonPrimary),
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(CinemaSpacing.xs))
                                Text(
                                    text = downloadButtonLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            Button(
                                onClick = onDownload,
                                enabled = canDownload,
                                modifier = Modifier.fillMaxWidth().heightIn(min = CinemaSizes.buttonPrimary),
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(CinemaSpacing.xs))
                                Text(
                                    text = downloadButtonLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            OutlinedButton(
                                onClick = onDirectPlay,
                                enabled = canStream,
                                modifier = Modifier.fillMaxWidth().heightIn(min = CinemaSizes.buttonPrimary),
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(CinemaSpacing.xs))
                                Text(
                                    text = stringResource(R.string.prepare_play),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        val activeError = error ?: draft?.error
        if (!ready) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding).padding(CinemaSpacing.lg),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(CinemaRadius.lg),
                    color = CinemaColors.Surface,
                    border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(CinemaSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
                    ) {
                        if (activeError != null) {
                            Text("No se pudo leer este torrent", style = MaterialTheme.typography.titleMedium, color = CinemaColors.Danger)
                            Text(activeError, style = MaterialTheme.typography.bodyMedium, color = CinemaColors.TextSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs)) {
                                Button(
                                    onClick = onRetry,
                                    modifier = Modifier.weight(1f).heightIn(min = CinemaSizes.buttonPrimary),
                                ) {
                                    Text(
                                        text = stringResource(R.string.release_retry),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                OutlinedButton(
                                    onClick = onCancel,
                                    modifier = Modifier.weight(1f).heightIn(min = CinemaSizes.buttonPrimary),
                                ) {
                                    Text("Volver", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        } else {
                            Text("Obteniendo lista de archivos…", style = MaterialTheme.typography.titleMedium, color = CinemaColors.TextPrimary)
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = CinemaColors.Primary,
                                trackColor = CinemaColors.SurfaceBright,
                            )
                            val peers = torrent?.numPeers ?: 0
                            val waitLabel = when {
                                sourceStatus != null -> sourceStatus
                                peers > 0 -> "${pluralStringResource(R.plurals.prepare_swarm_connected, peers, peers)} · leyendo metadatos…"
                                else -> stringResource(R.string.prepare_searching_sources)
                            }
                            Text(waitLabel, style = MaterialTheme.typography.bodySmall.tabular(), color = CinemaColors.TextSecondary)
                            val telemetryLine = buildList {
                                target?.reportedSeeders?.let { s ->
                                    add(pluralStringResource(R.plurals.prepare_swarm_sources, s, s))
                                }
                                add(pluralStringResource(R.plurals.prepare_swarm_connected, peers, peers))
                                add("↓ ${formatSpeed(torrent?.downloadSpeed ?: 0L)}")
                            }.joinToString(" · ")
                            Text(
                                text = telemetryLine,
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = CinemaColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            OutlinedButton(
                                onClick = onCancel,
                                modifier = Modifier.fillMaxWidth().heightIn(min = CinemaSizes.buttonPrimary),
                            ) {
                                Text("Cancelar", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
        ) {
            if (activeError != null) {
                item(key = "err_banner") {
                    Surface(
                        shape = RoundedCornerShape(CinemaRadius.md),
                        color = CinemaColors.Danger.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, CinemaColors.Danger.copy(alpha = 0.4f)),
                    ) {
                        Text(
                            text = activeError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = CinemaColors.TextPrimary,
                            modifier = Modifier.padding(CinemaSpacing.md),
                        )
                    }
                }
            }
            item(key = "preview") {
                draft?.let { DraftVideoPreview(it) }
            }
            if (videos.size > 1) {
                item(key = "multi_video_banner") {
                    Surface(
                        shape = RoundedCornerShape(CinemaRadius.md),
                        color = CinemaColors.PrimaryMuted.copy(alpha = 0.25f),
                        border = BorderStroke(1.dp, CinemaColors.Primary.copy(alpha = 0.35f)),
                    ) {
                        Text(
                            text = "Este torrent tiene ${videos.size} videos. Toca ▶ para ver uno al instante o marca para descargar:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = CinemaColors.TextPrimary,
                            modifier = Modifier.fillMaxWidth().padding(CinemaSpacing.sm),
                        )
                    }
                }
            }
            item(key = "header_controls") {
                Column(verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs)) {
                    Text(
                        text = torrent.name ?: "Contenido del torrent",
                        style = MaterialTheme.typography.titleMedium,
                        color = CinemaColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${selection.size} de ${files.size} archivos seleccionados · ${formatBytes(selectedBytes)}",
                        style = MaterialTheme.typography.bodyMedium.tabular(),
                        color = CinemaColors.TextSecondary,
                    )
                    val peers = torrent.numPeers
                    val measuredBps = cachedProbe?.measuredDownloadBps?.takeIf { it > 0L }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                    ) {
                        val telemetryLine = buildList {
                            target?.reportedSeeders?.let { s ->
                                add(pluralStringResource(R.plurals.prepare_swarm_sources, s, s))
                            }
                            add(pluralStringResource(R.plurals.prepare_swarm_connected, peers, peers))
                            if (measuredBps != null) {
                                add("↓ ${formatSpeed(measuredBps)}")
                            } else {
                                add("Listo")
                            }
                        }.joinToString(" · ")
                        Text(
                            text = telemetryLine,
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = if (measuredBps != null) CinemaColors.Secondary else CinemaColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (measuredBps == null && onMeasureSwarm != null) {
                            Surface(
                                onClick = onMeasureSwarm,
                                shape = RoundedCornerShape(CinemaRadius.sm),
                                color = CinemaColors.Gold.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, CinemaColors.Gold.copy(alpha = 0.42f)),
                            ) {
                                Text(
                                    text = "⚡ Medir",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CinemaColors.Gold,
                                    modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xxs),
                                )
                            }
                        }
                    }
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        item {
                            TextButton(onClick = onSelectAll, enabled = !busy) { Text("Todos") }
                        }
                        item {
                            TextButton(onClick = onSelectNone, enabled = !busy) { Text("Ninguno") }
                        }
                        item {
                            TextButton(onClick = onSelectVideos, enabled = !busy && hasVideo) { Text("Videos y subs") }
                        }
                        item {
                            FilterChip(
                                selected = videosOnly,
                                onClick = { videosOnly = !videosOnly },
                                label = { Text("Solo videos") },
                            )
                        }
                    }
                    if (files.size >= 6 || query.isNotEmpty()) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Filtrar archivos o episodios") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            trailingIcon = if (query.isNotEmpty()) {
                                {
                                    IconButton(onClick = { query = "" }) {
                                        Icon(Icons.Default.Clear, contentDescription = "Limpiar")
                                    }
                                }
                            } else {
                                null
                            },
                            shape = RoundedCornerShape(CinemaRadius.md),
                        )
                    }
                }
            }
            if (visibleFiles.isEmpty()) {
                item(key = "no_files") {
                    Text(
                        text = "Ningún archivo coincide con el filtro.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = CinemaColors.TextSecondary,
                    )
                }
            }
            items(visibleFiles, key = { it.index }) { file ->
                val checked = file.index in selection
                val isVideo = file.name.isVideoName() || file.path.isVideoName()
                val fileProbe = AudioTrackProbeRepository.lookupFromMap(probesMap, draftEntryKey, draftInfoHash, file.index)
                val fileProbing = draftEntryKey != null && AudioTrackProbeRepository.entryKey(draftEntryKey, file.index) in probingKeys
                val canInspectFile = isInspectableContainerName(file.name) && !draftEngineId.isNullOrBlank() && file.length > 0L
                var tracksExpanded by remember(file.index) { mutableStateOf(false) }
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = CinemaSizes.rowTwoLine)
                            .toggleable(
                                value = checked,
                                enabled = !busy,
                                role = Role.Checkbox,
                                onValueChange = { onToggle(file.index) },
                            )
                            .padding(vertical = CinemaSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null, enabled = !busy)
                        Spacer(Modifier.width(CinemaSpacing.sm))
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs)) {
                            Text(
                                text = file.path.ifBlank { file.name },
                                style = MaterialTheme.typography.bodyMedium,
                                color = CinemaColors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val kindLabel = when {
                                file.name.isVideoName() || file.path.isVideoName() -> "Video"
                                file.name.isSubtitleName() || file.path.isSubtitleName() -> "Subtítulo"
                                file.name.isAudioName() || file.path.isAudioName() -> "Audio"
                                else -> "Otro"
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                            ) {
                                Text(
                                    text = "$kindLabel · ${formatBytes(file.length)}",
                                    style = MaterialTheme.typography.bodySmall.tabular(),
                                    color = CinemaColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (isVideo) {
                                    val reqMbps = remember(file.length) {
                                        PlayabilityScorer.estimateVideoRequiredMbps(file.length)
                                    }
                                    if (reqMbps != null && reqMbps > 0.0) {
                                        val swarmMbps = cachedProbe?.measuredDownloadBps
                                            ?.takeIf { it > 0L }
                                            ?.let { (it * 8.0) / 1_000_000.0 }
                                            ?: torrent.downloadSpeed
                                                .takeIf { it > 0L }
                                                ?.let { (it * 8.0) / 1_000_000.0 }
                                        val reqColor = when {
                                            swarmMbps == null -> CinemaColors.TextSecondary
                                            swarmMbps >= reqMbps * 1.5 -> CinemaColors.Secondary
                                            swarmMbps >= reqMbps -> CinemaColors.Gold
                                            else -> CinemaColors.Danger
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(CinemaRadius.sm),
                                            color = reqColor.copy(alpha = 0.14f),
                                            border = BorderStroke(1.dp, reqColor.copy(alpha = 0.35f)),
                                        ) {
                                            Text(
                                                text = "Req ~${String.format(Locale.US, "%.1f", reqMbps / 8.0)} MB/s",
                                                style = MaterialTheme.typography.labelSmall.tabular(),
                                                color = reqColor,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.hair),
                                            )
                                        }
                                    }
                                }
                                if (fileProbe != null || fileProbing) {
                                    VerifiedAudioSummaryPill(
                                        probe = fileProbe,
                                        isProbing = fileProbing,
                                        expanded = if (fileProbe != null) tracksExpanded else null,
                                        onClick = if (fileProbe != null) {
                                            { tracksExpanded = !tracksExpanded }
                                        } else {
                                            null
                                        },
                                    )
                                } else if (canInspectFile) {
                                    Surface(
                                        modifier = Modifier.clickable {
                                            scope.launch {
                                                probeRepo.probeFile(
                                                    entryKey = draftEntryKey,
                                                    infoHash = draftInfoHash,
                                                    fileIndex = file.index,
                                                    fileName = file.name,
                                                    fileLength = file.length,
                                                    engineId = draftEngineId,
                                                    contentUri = null,
                                                    forceRefresh = true,
                                                )
                                            }
                                        },
                                        shape = RoundedCornerShape(CinemaRadius.sm),
                                        color = CinemaColors.PrimaryMuted.copy(alpha = 0.42f),
                                        border = BorderStroke(1.dp, CinemaColors.Primary.copy(alpha = 0.35f)),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.hair),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Audiotrack,
                                                contentDescription = "Ver audio",
                                                tint = CinemaColors.PrimarySoft,
                                                modifier = Modifier.size(11.dp),
                                            )
                                            Text(
                                                text = "Ver audio",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = CinemaColors.PrimarySoft,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (isVideo && onPlayFile != null) {
                            IconButton(
                                onClick = { onPlayFile(file.index) },
                                enabled = !busy,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = stringResource(R.string.prepare_play),
                                    tint = CinemaColors.PrimarySoft,
                                )
                            }
                        }
                    }
                    AnimatedVisibility(visible = tracksExpanded && fileProbe != null) {
                        fileProbe?.let { probe ->
                            InlineTrackBreakdownPanel(
                                probe = probe,
                                modifier = Modifier.padding(start = CinemaSpacing.xl, bottom = CinemaSpacing.sm),
                            )
                        }
                    }
                    HorizontalDivider(color = CinemaColors.HairlineBorder)
                }
            }
        }
    }
}
