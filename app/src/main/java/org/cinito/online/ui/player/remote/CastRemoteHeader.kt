package org.cinito.online.ui.player.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.cinito.online.R
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing

/**
 * Cabecera de la pantalla: minimizar, nombre del TV y modo, cambiar TV y menú de sesión (⋮).
 * Las acciones de sesión (ver en teléfono, detener, desconectar) van en el menú para que
 * el panel quede libre y no compita con el transporte.
 */
@Composable
internal fun CastRemoteHeader(
    deviceName: String,
    modeLabel: String?,
    onBack: () -> Unit,
    onOpenCastDevices: () -> Unit,
    downloadProgressPercent: Int?,
    onSaveToLibrary: (() -> Unit)?,
    isSavedInLibrary: Boolean,
    onWatchOnPhone: (() -> Unit)?,
    onStopPlayback: (() -> Unit)?,
    onDisconnectTv: (() -> Unit)?,
    isSavedTorrent: Boolean = false,
    onToggleSaveTorrent: (() -> Unit)? = null,
) {
    var menuExpanded by rememberSaveable { mutableStateOf(false) }
    val hasSaveTorrentEntry = onToggleSaveTorrent != null
    val hasDownloadEntry = downloadProgressPercent != null || onSaveToLibrary != null || isSavedInLibrary
    val hasSessionEntry = onWatchOnPhone != null || onStopPlayback != null || onDisconnectTv != null

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CinemaSpacing.screenEndWithIconButton, vertical = CinemaSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(52.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.cast_remote_minimize),
                tint = CinemaColors.TextPrimary,
            )
        }
        Column(modifier = Modifier.weight(1f).padding(horizontal = CinemaSpacing.xs)) {
            Text(
                text = deviceName,
                style = MaterialTheme.typography.titleMedium,
                color = CinemaColors.Secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            modeLabel?.let { mode ->
                Text(
                    text = mode,
                    style = MaterialTheme.typography.labelSmall,
                    color = CinemaColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(
            onClick = onOpenCastDevices,
            modifier = Modifier.size(52.dp),
        ) {
            Icon(
                imageVector = Icons.Default.CastConnected,
                contentDescription = stringResource(R.string.cast_remote_change_tv),
                tint = CinemaColors.Primary,
            )
        }
        if (hasSaveTorrentEntry || hasDownloadEntry || hasSessionEntry) {
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(52.dp),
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
                    containerColor = CinemaColors.SurfaceElevated,
                ) {
                    if (onToggleSaveTorrent != null) {
                        CastMenuEntry(
                            text = stringResource(
                                if (isSavedTorrent) {
                                    R.string.cast_menu_saved_torrent
                                } else {
                                    R.string.cast_menu_save_torrent
                                },
                            ),
                            icon = Icons.Default.Bolt,
                            tint = if (isSavedTorrent) CinemaColors.Secondary else CinemaColors.PrimarySoft,
                        ) {
                            menuExpanded = false
                            onToggleSaveTorrent()
                        }
                    }
                    if (hasSaveTorrentEntry && hasDownloadEntry) {
                        HorizontalDivider(color = CinemaColors.HairlineBorder)
                    }
                    when {
                        downloadProgressPercent != null -> CastMenuEntry(
                            text = stringResource(R.string.cast_menu_downloading, downloadProgressPercent),
                            icon = Icons.Default.CloudDownload,
                            tint = CinemaColors.PrimarySoft,
                        ) { menuExpanded = false }
                        onSaveToLibrary != null -> CastMenuEntry(
                            text = stringResource(R.string.detail_download_offline),
                            icon = Icons.Default.CloudDownload,
                            tint = CinemaColors.PrimarySoft,
                        ) {
                            menuExpanded = false
                            onSaveToLibrary()
                        }
                        isSavedInLibrary -> CastMenuEntry(
                            text = stringResource(R.string.cast_menu_in_downloads),
                            icon = Icons.Default.CheckCircle,
                            tint = CinemaColors.Secondary,
                        ) { menuExpanded = false }
                    }
                    if ((hasSaveTorrentEntry || hasDownloadEntry) && hasSessionEntry) {
                        HorizontalDivider(color = CinemaColors.HairlineBorder)
                    }
                    if (onWatchOnPhone != null) {
                        CastMenuEntry(
                            text = stringResource(R.string.cast_watch_on_phone),
                            icon = Icons.Default.PhoneAndroid,
                            tint = CinemaColors.TextPrimary,
                        ) {
                            menuExpanded = false
                            onWatchOnPhone()
                        }
                    }
                    if (onStopPlayback != null) {
                        CastMenuEntry(
                            text = stringResource(R.string.cast_stop),
                            icon = Icons.Default.Stop,
                            tint = CinemaColors.TextPrimary,
                        ) {
                            menuExpanded = false
                            onStopPlayback()
                        }
                    }
                    if (onDisconnectTv != null) {
                        CastMenuEntry(
                            text = stringResource(R.string.cast_disconnect),
                            icon = Icons.Default.LinkOff,
                            tint = CinemaColors.Danger,
                        ) {
                            menuExpanded = false
                            onDisconnectTv()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CastMenuEntry(
    text: String,
    icon: ImageVector,
    tint: Color,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = {
            Icon(imageVector = icon, contentDescription = null, tint = tint)
        },
        onClick = onClick,
    )
}
