package org.cinito.online.ui.player.remote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.cinito.online.R
import org.cinito.online.cast.CastAudioControlCapability
import org.cinito.online.cast.CastSessionState
import org.cinito.online.cast.CastTransportMode
import org.cinito.online.ui.library.languageBadgeColors
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing

private val AudioRowShape = RoundedCornerShape(CinemaRadius.md)

/**
 * Selector centralizado de pistas de audio en TV con variantes `CompactChips` y `RadioList`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CastAudioTrackSection(
    castState: CastSessionState,
    onSelectAudio: (Int) -> Unit,
    layout: CastTrackLayout,
    onSwitchMode: ((CastTransportMode) -> Unit)? = null,
    onOpenDpad: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val canSwitchDirectly = castState.audioControlCapability == CastAudioControlCapability.NativeSwitch ||
        (castState.connectedDevice?.protocol == org.cinito.online.cast.CastProtocol.GoogleCast && castState.audioTracks.size > 1)
    val caps = castState.capabilities
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
    ) {
        when (layout) {
            CastTrackLayout.CompactChips -> {
                if (castState.audioTracks.isEmpty()) return
                Text(
                    text = stringResource(R.string.cast_sheet_audio_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = CinemaColors.TextSecondary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                ) {
                    castState.audioTracks.forEach { aud ->
                        val label = buildString {
                            append(aud.name)
                            aud.codec?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
                        }
                        FilterChip(
                            selected = castState.activeAudioIndex == aud.index,
                            enabled = canSwitchDirectly,
                            onClick = { onSelectAudio(aud.index) },
                            leadingIcon = {
                                Icon(Icons.Default.Audiotrack, contentDescription = null, modifier = Modifier.size(15.dp))
                            },
                            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
                        )
                    }
                }
            }
            CastTrackLayout.RadioList -> {
                if (castState.audioTracks.isEmpty()) {
                    Text(
                        text = stringResource(R.string.cast_sheet_audio_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = CinemaColors.TextSecondary,
                    )
                } else {
                    castState.audioTracks.forEach { track ->
                        val selected = castState.activeAudioIndex == track.index
                        val (_, accent) = languageBadgeColors(track.regionTag)
                        Surface(
                            shape = AudioRowShape,
                            color = if (selected) CinemaColors.PrimaryMuted else CinemaColors.SurfaceElevated,
                            border = BorderStroke(1.dp, if (selected) CinemaColors.Primary else CinemaColors.HairlineBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = CinemaSizes.touchMin)
                                .clip(AudioRowShape)
                                .selectable(
                                    selected = selected,
                                    enabled = canSwitchDirectly,
                                    role = Role.RadioButton,
                                    onClick = { onSelectAudio(track.index) },
                                ),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    Icons.Default.Audiotrack,
                                    contentDescription = null,
                                    tint = if (canSwitchDirectly) accent else accent.copy(alpha = 0.45f),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.cast_sheet_audio_track, track.index + 1, track.name),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (canSwitchDirectly) CinemaColors.TextPrimary else CinemaColors.TextSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val detail = listOfNotNull(track.language, track.codec).joinToString(" · ")
                                    if (detail.isNotBlank()) {
                                        Text(
                                            text = detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = CinemaColors.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (selected) {
                                    Icon(Icons.Default.Check, contentDescription = null, tint = CinemaColors.Secondary)
                                }
                            }
                        }
                    }
                }
            }
        }

        when (castState.audioControlCapability) {
            CastAudioControlCapability.AssistedRemoteMenu -> {
                if (layout == CastTrackLayout.RadioList && (onOpenDpad != null || onSwitchMode != null)) {
                    Surface(
                        shape = AudioRowShape,
                        color = CinemaColors.SurfaceElevated,
                        border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
                    ) {
                        Column(
                            modifier = Modifier.padding(CinemaSpacing.sm),
                            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                        ) {
                            Text(
                                text = stringResource(R.string.cast_sheet_audio_dlna_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = CinemaColors.TextSecondary,
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs)) {
                                if (caps.supportsRemoteDpad && onOpenDpad != null) {
                                    OutlinedButton(
                                        onClick = onOpenDpad,
                                        modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
                                    ) {
                                        Text(stringResource(R.string.cast_sheet_open_tv_control))
                                    }
                                }
                                if (onSwitchMode != null) {
                                    if (caps.hasDedicatedReceiverApp) {
                                        OutlinedButton(
                                            onClick = { onSwitchMode(CastTransportMode.ReceiverApp) },
                                            modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
                                        ) {
                                            Text(stringResource(R.string.cast_sheet_use_tv_app))
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { onSwitchMode(CastTransportMode.Browser) },
                                        modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
                                    ) {
                                        Text(stringResource(R.string.cast_sheet_use_webos_browser))
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = stringResource(R.string.cast_sheet_audio_dlna_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = CinemaColors.TextSecondary,
                    )
                }
            }
            CastAudioControlCapability.SingleTrack, CastAudioControlCapability.None -> {
                if (!canSwitchDirectly && (castState.audioTracks.isNotEmpty() || castState.audioControlCapability == CastAudioControlCapability.SingleTrack)) {
                    Text(
                        text = stringResource(R.string.cast_sheet_audio_not_supported),
                        style = if (layout == CastTrackLayout.RadioList) MaterialTheme.typography.bodySmall else MaterialTheme.typography.labelSmall,
                        color = CinemaColors.TextSecondary,
                    )
                }
            }
            CastAudioControlCapability.NativeSwitch -> Unit
        }
    }
}
