package org.cinito.online.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.cinito.online.R
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import org.cinito.online.ui.theme.tabular
import webtor.app.DownloadEntry
import webtor.app.formatPeers
import webtor.app.formatSpeed

private sealed interface PendingConfirmAction {
    data class PauseOrStop(val item: ActiveConnectionItem) : PendingConfirmAction
    data class RemoveOrClose(val item: ActiveConnectionItem) : PendingConfirmAction
    data object StopAll : PendingConfirmAction
}

@Composable
fun ActiveConnectionsScreen(
    snapshot: ActiveConnectionsSnapshot,
    onBack: () -> Unit,
    onOpenEntry: (DownloadEntry) -> Unit,
    onPauseOrStop: (ActiveConnectionItem) -> Unit,
    onResumeOrRetry: (ActiveConnectionItem) -> Unit,
    onRemoveOrClose: (ActiveConnectionItem) -> Unit,
    onStopAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingConfirm by remember { mutableStateOf<PendingConfirmAction?>(null) }
    val anyInUse = remember(snapshot.items) {
        snapshot.items.any { it.inUseBy != ConnectionInUseBy.NONE }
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
                text = stringResource(R.string.library_active_connections_title),
                style = MaterialTheme.typography.headlineSmall,
                color = CinemaColors.TextPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = CinemaSpacing.xs),
            )

            if (snapshot.items.size > 1) {
                TextButton(
                    onClick = {
                        if (anyInUse) {
                            pendingConfirm = PendingConfirmAction.StopAll
                        } else {
                            onStopAll()
                        }
                    },
                    modifier = Modifier.sizeIn(minHeight = CinemaSizes.touchMin),
                ) {
                    Text(
                        text = stringResource(R.string.library_active_connections_stop_all),
                        color = CinemaColors.Danger,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        if (snapshot.items.isNotEmpty()) {
            Text(
                text = stringResource(
                    R.string.library_active_connections_summary,
                    snapshot.items.size,
                    formatSpeed(snapshot.totalDownSpeed),
                    formatSpeed(snapshot.totalUpSpeed),
                    snapshot.totalPeers,
                ),
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = CinemaColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = CinemaSpacing.screen,
                        vertical = CinemaSpacing.xxs,
                    ),
            )
        }

        if (snapshot.items.isEmpty()) {
            ActiveConnectionsEmptyState()
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = CinemaSpacing.screen,
                    end = CinemaSpacing.screen,
                    top = CinemaSpacing.xs,
                    bottom = CinemaSpacing.listBottom,
                ),
                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
            ) {
                items(snapshot.items, key = { it.id }) { item ->
                    ActiveConnectionCard(
                        item = item,
                        onOpenEntry = onOpenEntry,
                        onPauseOrStop = {
                            if (item.inUseBy != ConnectionInUseBy.NONE) {
                                pendingConfirm = PendingConfirmAction.PauseOrStop(item)
                            } else {
                                onPauseOrStop(item)
                            }
                        },
                        onResumeOrRetry = { onResumeOrRetry(item) },
                        onRemoveOrClose = {
                            if (item.inUseBy != ConnectionInUseBy.NONE) {
                                pendingConfirm = PendingConfirmAction.RemoveOrClose(item)
                            } else {
                                onRemoveOrClose(item)
                            }
                        },
                    )
                }
            }
        }
    }

    pendingConfirm?.let { action ->
        InUseConfirmationDialog(
            action = action,
            onDismiss = { pendingConfirm = null },
            onConfirm = {
                pendingConfirm = null
                when (action) {
                    is PendingConfirmAction.PauseOrStop -> onPauseOrStop(action.item)
                    is PendingConfirmAction.RemoveOrClose -> onRemoveOrClose(action.item)
                    PendingConfirmAction.StopAll -> onStopAll()
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveConnectionCard(
    item: ActiveConnectionItem,
    onOpenEntry: (DownloadEntry) -> Unit,
    onPauseOrStop: () -> Unit,
    onResumeOrRetry: () -> Unit,
    onRemoveOrClose: () -> Unit,
) {
    val originLabel = when (item.origin) {
        ConnectionOrigin.LIVE_STREAM -> stringResource(R.string.library_active_connections_origin_live)
        ConnectionOrigin.OFFLINE_DOWNLOAD -> stringResource(R.string.library_active_connections_origin_offline)
        ConnectionOrigin.PREPARING -> stringResource(R.string.library_active_connections_origin_preparing)
    }
    val (stateLabel, stateTint) = when (item.state) {
        ConnectionState.CONNECTED -> stringResource(R.string.library_active_connections_state_connected) to CinemaColors.Secondary
        ConnectionState.CONNECTING -> stringResource(R.string.library_active_connections_state_connecting) to CinemaColors.Gold
        ConnectionState.PAUSED -> stringResource(R.string.library_active_connections_state_paused) to CinemaColors.TextSecondary
        ConnectionState.ERROR -> stringResource(R.string.library_active_connections_state_error) to CinemaColors.Danger
    }
    val inUseLabel = when (item.inUseBy) {
        ConnectionInUseBy.CAST -> stringResource(R.string.library_active_connections_in_use_cast)
        ConnectionInUseBy.PLAYER -> stringResource(R.string.library_active_connections_in_use_player)
        ConnectionInUseBy.NONE -> null
    }

    val telemetryBase = "↓ ${formatSpeed(item.downloadSpeedBytesSec)} · ↑ ${formatSpeed(item.uploadSpeedBytesSec)} · ${formatPeers(item.peers)}"
    val telemetryLine = if (!item.stateDetail.isNullOrBlank()) {
        "$telemetryBase · ${item.stateDetail}"
    } else {
        telemetryBase
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(CinemaRadius.md),
        color = CinemaColors.Surface,
        border = BorderStroke(CinemaSpacing.hair / 2, CinemaColors.HairlineBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CinemaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                ) {
                    val entry = item.entry
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = CinemaColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (entry != null) {
                            Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) { onOpenEntry(entry) }
                        } else {
                            Modifier.fillMaxWidth()
                        },
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                    ) {
                        ConnectionBadge(
                            text = originLabel,
                            textColor = CinemaColors.TextSecondary,
                            containerColor = CinemaColors.SurfaceElevated,
                        )
                        ConnectionBadge(
                            text = stateLabel,
                            textColor = stateTint,
                            containerColor = stateTint.copy(alpha = 0.14f),
                        )
                        if (inUseLabel != null) {
                            ConnectionBadge(
                                text = inUseLabel,
                                textColor = CinemaColors.PrimarySoft,
                                containerColor = CinemaColors.PrimaryMuted,
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    when (item.origin) {
                        ConnectionOrigin.LIVE_STREAM -> {
                            IconButton(
                                onClick = onPauseOrStop,
                                enabled = !item.controlsBusy,
                                modifier = Modifier.sizeIn(
                                    minWidth = CinemaSizes.touchMin,
                                    minHeight = CinemaSizes.touchMin,
                                ),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Stop,
                                    contentDescription = stringResource(
                                        R.string.a11y_active_connections_stop_for,
                                        item.title,
                                    ),
                                    tint = if (item.controlsBusy) {
                                        CinemaColors.TextTertiary
                                    } else {
                                        CinemaColors.TextPrimary
                                    },
                                )
                            }
                        }

                        ConnectionOrigin.OFFLINE_DOWNLOAD -> {
                            val (icon, contentDesc, action) = when (item.state) {
                                ConnectionState.PAUSED -> Triple(
                                    Icons.Default.PlayArrow,
                                    stringResource(R.string.a11y_active_connections_resume_for, item.title),
                                    onResumeOrRetry,
                                )
                                ConnectionState.ERROR -> Triple(
                                    Icons.Default.Refresh,
                                    stringResource(R.string.a11y_active_connections_retry_for, item.title),
                                    onResumeOrRetry,
                                )
                                ConnectionState.CONNECTED,
                                ConnectionState.CONNECTING,
                                -> Triple(
                                    Icons.Default.Pause,
                                    stringResource(R.string.a11y_active_connections_pause_for, item.title),
                                    onPauseOrStop,
                                )
                            }
                            IconButton(
                                onClick = action,
                                enabled = !item.controlsBusy,
                                modifier = Modifier.sizeIn(
                                    minWidth = CinemaSizes.touchMin,
                                    minHeight = CinemaSizes.touchMin,
                                ),
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = contentDesc,
                                    tint = if (item.controlsBusy) {
                                        CinemaColors.TextTertiary
                                    } else {
                                        CinemaColors.TextPrimary
                                    },
                                )
                            }
                        }

                        ConnectionOrigin.PREPARING -> Unit
                    }

                    IconButton(
                        onClick = onRemoveOrClose,
                        enabled = !item.controlsBusy,
                        modifier = Modifier.sizeIn(
                            minWidth = CinemaSizes.touchMin,
                            minHeight = CinemaSizes.touchMin,
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(
                                R.string.a11y_active_connections_close_for,
                                item.title,
                            ),
                            tint = if (item.controlsBusy) {
                                CinemaColors.TextTertiary
                            } else {
                                CinemaColors.TextSecondary
                            },
                        )
                    }
                }
            }

            Text(
                text = telemetryLine,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = if (item.state == ConnectionState.ERROR) {
                    CinemaColors.Danger
                } else {
                    CinemaColors.TextSecondary
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (item.origin == ConnectionOrigin.OFFLINE_DOWNLOAD && item.progress != null) {
                LinearProgressIndicator(
                    progress = { item.progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(CinemaSpacing.xxs)
                        .clip(CinemaRadius.pill),
                    color = if (item.state == ConnectionState.ERROR) {
                        CinemaColors.Danger
                    } else {
                        CinemaColors.Primary
                    },
                    trackColor = CinemaColors.SurfaceBright,
                )
            }
        }
    }
}

@Composable
private fun ConnectionBadge(
    text: String,
    textColor: Color,
    containerColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(CinemaRadius.sm),
        color = containerColor,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(
                horizontal = CinemaSpacing.xs,
                vertical = CinemaSpacing.hair,
            ),
        )
    }
}

@Composable
private fun ActiveConnectionsEmptyState() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(CinemaSpacing.lg),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
        ) {
            Icon(
                imageVector = Icons.Default.CheckCircleOutline,
                contentDescription = null,
                tint = CinemaColors.Secondary,
                modifier = Modifier.size(48.dp),
            )
            Text(
                text = stringResource(R.string.library_active_connections_empty_title),
                style = MaterialTheme.typography.titleMedium.tabular(),
                color = CinemaColors.TextPrimary,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.library_active_connections_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = CinemaColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun InUseConfirmationDialog(
    action: PendingConfirmAction,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val (title, body) = when (action) {
        PendingConfirmAction.StopAll -> {
            stringResource(R.string.library_active_connections_dialog_stop_all_title) to
                stringResource(R.string.library_active_connections_dialog_stop_all_body)
        }
        is PendingConfirmAction.PauseOrStop -> {
            val item = action.item
            val bodyRes = if (item.inUseBy == ConnectionInUseBy.CAST) {
                R.string.library_active_connections_dialog_in_use_body_cast
            } else {
                R.string.library_active_connections_dialog_in_use_body_player
            }
            stringResource(R.string.library_active_connections_dialog_in_use_title) to
                stringResource(bodyRes, item.title)
        }
        is PendingConfirmAction.RemoveOrClose -> {
            val item = action.item
            val bodyRes = if (item.inUseBy == ConnectionInUseBy.CAST) {
                R.string.library_active_connections_dialog_in_use_body_cast
            } else {
                R.string.library_active_connections_dialog_in_use_body_player
            }
            stringResource(R.string.library_active_connections_dialog_in_use_title) to
                stringResource(bodyRes, item.title)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        titleContentColor = CinemaColors.TextPrimary,
        textContentColor = CinemaColors.TextSecondary,
        title = { Text(text = title) },
        text = { Text(text = body) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.library_active_connections_dialog_confirm),
                    color = CinemaColors.Danger,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.library_active_connections_dialog_cancel),
                    color = CinemaColors.TextSecondary,
                )
            }
        },
    )
}
