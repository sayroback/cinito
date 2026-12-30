package org.cinito.online.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.cinito.online.R
import org.cinito.online.cast.CastPlaybackStatus
import org.cinito.online.cast.CastProtocol
import org.cinito.online.cast.CastSessionState
import org.cinito.online.cast.CastVendor
import org.cinito.online.settings.SubtitleStyleConfig
import org.cinito.online.ui.player.remote.CastAudioTrackSection
import org.cinito.online.ui.player.remote.CastCommandNoticeText
import org.cinito.online.ui.player.remote.CastPairingBanner
import org.cinito.online.ui.player.remote.CastPlayPauseIconButton
import org.cinito.online.ui.player.remote.CastSessionActionButtons
import org.cinito.online.ui.player.remote.CastSubtitleControlSection
import org.cinito.online.ui.player.remote.CastTrackLayout
import org.cinito.online.ui.player.remote.CastUiActions
import org.cinito.online.ui.player.remote.CastVolumeControl
import org.cinito.online.ui.player.remote.CastWebOsModeSelector
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import org.cinito.online.ui.theme.tabular
import webtor.app.playbackTime

@Composable
fun CastTopBarActionButton(
    castState: CastSessionState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    overHeroScrim: Boolean = false,
    compact: Boolean = false,
) {
    if (castState.isConnected) {
        val devName = castState.connectedDevice?.name ?: "TV"
        val connectedDesc = stringResource(R.string.cast_connected_to, devName)
        val tint = if (castState.hasActiveMedia) CinemaColors.Secondary else CinemaColors.PrimarySoft
        if (compact && !overHeroScrim) {
            Box(
                modifier = modifier
                    .size(CinemaSizes.touchMin)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(role = Role.Button, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier.size(38.dp),
                    shape = RoundedCornerShape(19.dp),
                    color = CinemaColors.PrimaryMuted,
                    border = BorderStroke(1.dp, tint.copy(alpha = 0.65f)),
                ) {
                    Icon(
                        imageVector = Icons.Default.CastConnected,
                        contentDescription = connectedDesc,
                        tint = tint,
                        modifier = Modifier.padding(10.dp).size(18.dp),
                    )
                }
            }
        } else {
            Box(
                modifier = modifier
                    .heightIn(min = CinemaSizes.touchMin)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(role = Role.Button, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (overHeroScrim) Color.Black.copy(alpha = 0.68f) else CinemaColors.PrimaryMuted,
                    border = BorderStroke(1.dp, tint.copy(alpha = 0.55f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.CastConnected,
                            contentDescription = connectedDesc,
                            tint = tint,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = devName,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 112.dp),
                        )
                    }
                }
            }
        }
    } else if (overHeroScrim) {
        Box(
            modifier = modifier
                .size(CinemaSizes.touchMin)
                .clip(RoundedCornerShape(24.dp))
                .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.size(40.dp),
                shape = RoundedCornerShape(20.dp),
                color = Color.Black.copy(alpha = 0.56f),
            ) {
                Icon(
                    imageVector = Icons.Default.Cast,
                    contentDescription = stringResource(R.string.cast_connect_to_tv),
                    tint = Color.White,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }
    } else {
        IconButton(onClick = onClick, modifier = modifier) {
            Icon(
                imageVector = Icons.Default.Cast,
                contentDescription = stringResource(R.string.cast_connect_to_tv),
                tint = CinemaColors.TextPrimary,
            )
        }
    }
}

@Composable
fun CastDeviceSheetContent(
    castState: CastSessionState,
    actions: CastUiActions,
    subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    showOpenRemoteButton: Boolean = true,
    onDismiss: (() -> Unit)? = null,
) {
    var showManualIp by remember { mutableStateOf(false) }
    var manualIpInput by remember { mutableStateOf("") }
    var manualIpBusy by remember { mutableStateOf(false) }
    var manualIpError by remember { mutableStateOf<String?>(null) }

    fun submitManualIp() {
        val clean = manualIpInput.trim()
        if (clean.isEmpty() || manualIpBusy) return
        manualIpBusy = true
        manualIpError = null
        actions.onConnectByIp(
            clean,
            { err ->
                manualIpBusy = false
                manualIpError = err
            },
            {
                manualIpBusy = false
                showManualIp = false
                onDismiss?.invoke()
            },
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CinemaSpacing.screen),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                ) {
                    Icon(
                        imageVector = if (castState.isConnected) Icons.Default.CastConnected else Icons.Default.Cast,
                        contentDescription = null,
                        tint = CinemaColors.Primary,
                    )
                    Text(
                        text = stringResource(
                            when {
                                castState.hasActiveMedia -> R.string.cast_sheet_header_casting
                                castState.isConnected -> R.string.cast_sheet_header_standby
                                else -> R.string.cast_sheet_header_connect
                            },
                        ),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { showManualIp = !showManualIp },
                        modifier = Modifier.defaultMinSize(minHeight = CinemaSizes.touchMin),
                    ) {
                        Icon(Icons.Default.Lan, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(CinemaSpacing.xxs))
                        Text(stringResource(R.string.cast_sheet_ip_button))
                    }
                    IconButton(
                        onClick = actions.onRefreshDiscovery,
                        modifier = Modifier.defaultMinSize(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
                    ) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.cast_sheet_refresh),
                            tint = CinemaColors.TextSecondary,
                        )
                    }
                }
            }
            if (castState.isDiscovering || castState.isConnectingDevice) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = CinemaColors.Primary,
                    trackColor = CinemaColors.SurfaceBright,
                )
            }
        }

        item {
            AnimatedVisibility(visible = showManualIp) {
                Surface(
                    shape = RoundedCornerShape(CinemaRadius.md),
                    color = CinemaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(CinemaSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                    ) {
                        Text(
                            text = stringResource(R.string.cast_sheet_manual_ip_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = CinemaColors.TextSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = manualIpInput,
                                onValueChange = {
                                    manualIpInput = it
                                    manualIpError = null
                                },
                                placeholder = { Text("192.168.1.100") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Go,
                                ),
                                keyboardActions = KeyboardActions(onGo = { submitManualIp() }),
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                enabled = manualIpInput.isNotBlank() && !manualIpBusy,
                                onClick = ::submitManualIp,
                                modifier = Modifier.defaultMinSize(minHeight = CinemaSizes.touchMin),
                            ) {
                                if (manualIpBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = CinemaColors.TextPrimary,
                                    )
                                } else {
                                    Text(stringResource(R.string.cast_sheet_manual_ip_connect))
                                }
                            }
                        }
                        manualIpError?.let { err ->
                            Text(err, style = MaterialTheme.typography.bodySmall, color = CinemaColors.Danger)
                        }
                    }
                }
            }
        }

        if (castState.pairingPromptDeviceName != null) {
            item {
                CastPairingBanner(deviceName = castState.pairingPromptDeviceName)
            }
        }

        if (castState.commandNotice != null) {
            item {
                CastCommandNoticeText(
                    notice = castState.commandNotice,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        castState.errorMessage?.let { err ->
            item {
                Surface(
                    shape = RoundedCornerShape(CinemaRadius.md),
                    color = CinemaColors.Danger.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, CinemaColors.Danger.copy(alpha = 0.4f)),
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = CinemaColors.Danger,
                        modifier = Modifier.fillMaxWidth().padding(CinemaSpacing.sm),
                    )
                }
            }
        }

        castState.connectedDevice?.let { activeTv ->
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = CinemaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, CinemaColors.Primary.copy(alpha = 0.5f)),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(activeTv.name, style = MaterialTheme.typography.titleMedium, color = Color.White)
                                val modeTag = castState.activeModeLabel ?: activeTv.protocol.label
                                val subtitle = if (castState.hasActiveMedia) {
                                    "$modeTag · ${playbackTime(castState.positionMs)} / ${playbackTime(castState.durationMs)}"
                                } else {
                                    stringResource(R.string.cast_sheet_standby_subtitle, modeTag)
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall.tabular(),
                                    color = CinemaColors.Secondary,
                                )
                            }
                            if (castState.hasActiveMedia) {
                                CastPlayPauseIconButton(
                                    isPlaying = castState.status == CastPlaybackStatus.Playing,
                                    onClick = actions.onTogglePlayPause,
                                    tint = Color.White,
                                )
                            }
                        }

                        if (!castState.hasActiveMedia) {
                            Text(
                                text = stringResource(R.string.cast_sheet_standby_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = CinemaColors.TextSecondary,
                            )
                        }

                        CastWebOsModeSelector(
                            castState = castState,
                            hasDlna = activeTv.hasDlna,
                            onSelectMode = actions.onSelectWebOsMode,
                        )

                        CastVolumeControl(
                            volume = castState.volume,
                            isMuted = castState.isMuted,
                            onVolumeChange = actions.onVolumeChange,
                            onToggleMute = actions.onToggleMute,
                        )

                        if (castState.hasActiveMedia) {
                            CastAudioTrackSection(
                                castState = castState,
                                onSelectAudio = actions.onSelectAudio,
                                layout = CastTrackLayout.CompactChips,
                            )
                            CastSubtitleControlSection(
                                castState = castState,
                                subtitleStyle = subtitleStyle,
                                onSelectSubtitle = actions.onSelectSubtitle,
                                onToggleTvSubtitles = actions.onToggleTvSubtitles,
                                layout = CastTrackLayout.CompactChips,
                            )
                        }

                        if (showOpenRemoteButton) {
                            Button(
                                onClick = {
                                    onDismiss?.invoke()
                                    actions.onOpenRemote()
                                },
                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = CinemaSizes.touchMin),
                            ) {
                                Icon(Icons.Default.Tv, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(CinemaSpacing.xs))
                                Text(stringResource(R.string.cast_sheet_open_full_remote))
                            }
                        }

                        CastSessionActionButtons(
                            hasActiveMedia = castState.hasActiveMedia,
                            onStopPlaybackKeepTv = actions.onStopPlaybackKeepTv?.let { stopFn ->
                                {
                                    onDismiss?.invoke()
                                    stopFn()
                                }
                            },
                            onDisconnectTv = {
                                onDismiss?.invoke()
                                actions.onDisconnectTv()
                            },
                        )
                    }
                }
            }
        }

        if (castState.devices.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = CinemaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(CinemaSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
                    ) {
                        Text(
                            text = stringResource(
                                if (castState.isDiscovering) R.string.cast_sheet_discovering else R.string.cast_sheet_no_devices,
                            ),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.cast_sheet_no_devices_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = CinemaColors.TextSecondary,
                        )
                    }
                }
            }
        } else {
            items(castState.devices, key = { it.id }) { dev ->
                val isCurrent = castState.connectedDevice?.id == dev.id
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .clip(RoundedCornerShape(CinemaRadius.md))
                        .selectable(
                            selected = isCurrent,
                            onClick = {
                                onDismiss?.invoke()
                                actions.onSelectDevice(dev)
                            },
                            role = Role.RadioButton,
                        ),
                    shape = RoundedCornerShape(CinemaRadius.md),
                    color = if (isCurrent) CinemaColors.PrimaryMuted else CinemaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, if (isCurrent) CinemaColors.Primary else CinemaColors.HairlineBorder),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tv,
                            contentDescription = null,
                            tint = if (isCurrent) CinemaColors.Primary else CinemaColors.TextPrimary,
                            modifier = Modifier.size(28.dp),
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = dev.name,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val protoDetail = when {
                                dev.protocol == CastProtocol.WebOs && dev.hasDlna -> stringResource(R.string.cast_proto_webos_dlna)
                                dev.protocol == CastProtocol.WebOs -> stringResource(R.string.cast_proto_webos)
                                dev.protocol == CastProtocol.GoogleCast -> stringResource(R.string.cast_proto_google_cast)
                                dev.vendor != CastVendor.Generic -> stringResource(R.string.cast_proto_vendor_dlna, dev.vendor.label)
                                else -> stringResource(R.string.cast_proto_generic_dlna)
                            }
                            val detail = buildList {
                                add(protoDetail)
                                dev.model?.let { add(it) }
                                add(dev.host)
                            }.joinToString(" · ")
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = CinemaColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (isCurrent) {
                            Text(
                                text = stringResource(R.string.cast_device_active),
                                style = MaterialTheme.typography.labelSmall,
                                color = CinemaColors.Secondary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }

        actions.onOpenExternalFallback?.let { openExternal ->
            item {
                HorizontalDivider(color = CinemaColors.HairlineBorder)
                Spacer(Modifier.height(CinemaSpacing.xxs))
                OutlinedButton(
                    onClick = {
                        onDismiss?.invoke()
                        openExternal()
                    },
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = CinemaSizes.touchMin),
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(CinemaSpacing.xs))
                    Text(stringResource(R.string.cast_external_fallback))
                }
            }
        }
    }
}

@Composable
fun CastMiniControlBar(
    castState: CastSessionState,
    onOpenRemote: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNextEpisode: (() -> Unit)? = null,
    onStopCasting: () -> Unit,
) {
    val dev = castState.connectedDevice ?: return
    val isPlayingOrLoading = castState.hasActiveMedia
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CinemaSpacing.sm, vertical = CinemaSpacing.xs)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onOpenRemote),
        shape = RoundedCornerShape(14.dp),
        color = CinemaColors.SurfaceBright,
        border = BorderStroke(
            width = 1.dp,
            color = if (isPlayingOrLoading) CinemaColors.Secondary.copy(alpha = 0.5f) else CinemaColors.Primary.copy(alpha = 0.55f),
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CinemaSpacing.sm, vertical = CinemaSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.CastConnected,
                    contentDescription = null,
                    tint = if (isPlayingOrLoading) CinemaColors.Secondary else CinemaColors.PrimarySoft,
                )
                Spacer(Modifier.width(CinemaSpacing.sm))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isPlayingOrLoading) {
                            castState.mediaTitle.ifBlank { dev.name }
                        } else {
                            stringResource(R.string.cast_connected_to, dev.name)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = CinemaColors.TextPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val alertText = castState.commandNotice
                        ?: castState.errorMessage
                        ?: castState.pairingPromptDeviceName?.let { stringResource(R.string.cast_remote_pairing, it) }
                    val isErrorAlert = castState.commandNotice != null || castState.errorMessage != null
                    val statusSubtitle = alertText ?: if (isPlayingOrLoading) {
                        val label = castState.activeModeLabel ?: dev.name
                        val timeText = if (castState.durationMs > 0L) {
                            stringResource(R.string.cast_position, playbackTime(castState.positionMs), playbackTime(castState.durationMs))
                        } else {
                            playbackTime(castState.positionMs)
                        }
                        "$label · $timeText"
                    } else if (castState.isConnectingDevice) {
                        stringResource(R.string.cast_mini_connecting, dev.name)
                    } else {
                        stringResource(R.string.cast_mini_standby)
                    }
                    Text(
                        text = statusSubtitle,
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = when {
                            isErrorAlert -> CinemaColors.Danger
                            castState.pairingPromptDeviceName != null -> CinemaColors.PrimarySoft
                            isPlayingOrLoading -> CinemaColors.Secondary
                            else -> CinemaColors.TextSecondary
                        },
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (alertText != null) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                    )
                }
                if (isPlayingOrLoading) {
                    Spacer(Modifier.width(CinemaSpacing.xs))
                    CastPlayPauseIconButton(
                        isPlaying = castState.status == CastPlaybackStatus.Playing,
                        onClick = onTogglePlayPause,
                        tint = CinemaColors.TextPrimary,
                    )
                    if (castState.hasNextEpisode && onNextEpisode != null) {
                        IconButton(
                            onClick = onNextEpisode,
                            modifier = Modifier.defaultMinSize(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
                        ) {
                            Icon(
                                imageVector = Icons.Default.SkipNext,
                                contentDescription = stringResource(R.string.cast_next_episode),
                                tint = CinemaColors.TextPrimary,
                            )
                        }
                    }
                }
                Spacer(Modifier.width(CinemaSpacing.md))
                IconButton(
                    onClick = onStopCasting,
                    modifier = Modifier.defaultMinSize(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(if (isPlayingOrLoading) R.string.cast_stop else R.string.cast_disconnect),
                        tint = CinemaColors.TextSecondary,
                    )
                }
            }
            if (isPlayingOrLoading && castState.durationMs > 0L) {
                val progress = (castState.positionMs.toFloat() / castState.durationMs.toFloat()).coerceIn(0f, 1f)
                val progressDesc = stringResource(R.string.cast_mini_progress_percent, (progress * 100).toInt())
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(CinemaSpacing.hair)
                        .semantics { stateDescription = progressDesc },
                    color = CinemaColors.Secondary,
                    trackColor = CinemaColors.SurfaceElevated,
                )
            }
        }
    }
}
