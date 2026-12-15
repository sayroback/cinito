package org.cinito.online.ui.player.remote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.cinito.online.R
import org.cinito.online.cast.CastAudioControlCapability
import org.cinito.online.cast.CastCapabilityPolicy
import org.cinito.online.cast.CastSessionState
import org.cinito.online.cast.CastSubtitleControlCapability
import org.cinito.online.cast.CastSubtitleKind
import org.cinito.online.cast.WebOsCastMode
import org.cinito.online.cast.WebOsRemoteKey
import org.cinito.online.player.CinemaPlayerUiLogic
import org.cinito.online.settings.SubtitleStyleConfig
import org.cinito.online.ui.library.languageBadgeColors
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.tabular

private val SheetRowShape = RoundedCornerShape(12.dp)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RemoteAudioSheet(
    castState: CastSessionState,
    onSelectAudio: (Int) -> Unit,
    onSwitchMode: (WebOsCastMode) -> Unit,
    onOpenDpad: () -> Unit,
    commandNotice: String? = null,
) {
    val canSwitchDirectly = castState.audioControlCapability == CastAudioControlCapability.NativeSwitch
    val audioTitle = stringResource(R.string.cast_sheet_title_audio)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp)
            .navigationBarsPadding()
            .semantics { paneTitle = audioTitle },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RemoteSheetCommandNotice(commandNotice)
        Text(audioTitle, style = MaterialTheme.typography.titleLarge, color = CinemaColors.TextPrimary)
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
                    shape = SheetRowShape,
                    color = if (selected) CinemaColors.PrimaryMuted else CinemaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, if (selected) CinemaColors.Primary else CinemaColors.HairlineBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CinemaSizes.touchMin)
                        .clip(SheetRowShape)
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

        when (castState.audioControlCapability) {
            CastAudioControlCapability.AssistedRemoteMenu -> {
                Surface(
                    shape = SheetRowShape,
                    color = CinemaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.cast_sheet_audio_dlna_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = CinemaColors.TextSecondary,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (castState.hasSsapControl) {
                                OutlinedButton(
                                    onClick = onOpenDpad,
                                    modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
                                ) {
                                    Text(stringResource(R.string.cast_sheet_open_tv_control))
                                }
                            }
                            if (castState.hasCiniToTvApp) {
                                OutlinedButton(
                                    onClick = { onSwitchMode(WebOsCastMode.ReceiverApp) },
                                    modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
                                ) {
                                    Text(stringResource(R.string.cast_sheet_use_tv_app))
                                }
                            }
                            OutlinedButton(
                                onClick = { onSwitchMode(WebOsCastMode.Browser) },
                                modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
                            ) {
                                Text(stringResource(R.string.cast_sheet_use_webos_browser))
                            }
                        }
                    }
                }
            }
            CastAudioControlCapability.SingleTrack, CastAudioControlCapability.None -> {
                if (castState.audioTracks.isNotEmpty() || castState.audioControlCapability == CastAudioControlCapability.SingleTrack) {
                    Text(
                        text = stringResource(R.string.cast_sheet_audio_not_supported),
                        style = MaterialTheme.typography.bodySmall,
                        color = CinemaColors.TextSecondary,
                    )
                }
            }
            CastAudioControlCapability.NativeSwitch -> Unit
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
internal fun RemoteSubtitleSheet(
    castState: CastSessionState,
    subtitleStyle: SubtitleStyleConfig,
    onSelectSubtitle: (Int?) -> Unit,
    onToggleTvSubtitles: (Boolean) -> Unit = {},
    onPickLocalSubtitle: () -> Unit,
    onUpdateSubtitleStyle: (SubtitleStyleConfig) -> Unit,
    onSwitchMode: (WebOsCastMode) -> Unit = {},
    onRemoteKey: (WebOsRemoteKey) -> Unit = {},
    onOpenDpad: () -> Unit = {},
    commandNotice: String? = null,
) {
    val capability = castState.subtitleControlCapability
    val isDlnaCapable = CastCapabilityPolicy.supportsNativeSubtitleToggle(capability)
    val subtitlesTitle = stringResource(R.string.cast_sheet_title_subtitles)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp)
            .navigationBarsPadding()
            .semantics { paneTitle = subtitlesTitle },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RemoteSheetCommandNotice(commandNotice)
        Text(subtitlesTitle, style = MaterialTheme.typography.titleLarge, color = CinemaColors.TextPrimary)
        OutlinedButton(
            onClick = onPickLocalSubtitle,
            modifier = Modifier.fillMaxWidth().heightIn(min = CinemaSizes.touchMin),
        ) {
            Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.cast_sheet_load_subtitle_file))
        }

        if (isDlnaCapable) {
            DlnaTvSubtitleCard(
                castState = castState,
                onToggleTvSubtitles = onToggleTvSubtitles,
                onRemoteKey = onRemoteKey,
                onOpenDpad = onOpenDpad,
            )
        }

        if (castState.subtitles.isNotEmpty()) {
            if (isDlnaCapable) {
                Text(
                    text = stringResource(R.string.cast_sheet_external_tracks),
                    style = MaterialTheme.typography.labelMedium,
                    color = CinemaColors.TextSecondary,
                )
            }
            val offSelected = castState.activeSubtitleIndex == null
            Surface(
                shape = SheetRowShape,
                color = if (offSelected) CinemaColors.PrimaryMuted else CinemaColors.SurfaceElevated,
                border = BorderStroke(1.dp, if (offSelected) CinemaColors.Primary else CinemaColors.HairlineBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = CinemaSizes.touchMin)
                    .clip(SheetRowShape)
                    .selectable(
                        selected = offSelected,
                        role = Role.RadioButton,
                        onClick = { onSelectSubtitle(null) },
                    ),
            ) {
                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.cast_sheet_subtitles_off),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (offSelected) {
                        Icon(Icons.Default.Check, contentDescription = null, tint = CinemaColors.Secondary)
                    }
                }
            }
            castState.subtitles.forEach { sub ->
                val selected = castState.activeSubtitleIndex == sub.index
                val originDetail = formatSubtitleOriginDetail(sub.kind, sub.language)
                Surface(
                    shape = SheetRowShape,
                    color = if (selected) CinemaColors.PrimaryMuted else CinemaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, if (selected) CinemaColors.Primary else CinemaColors.HairlineBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CinemaSizes.touchMin)
                        .clip(SheetRowShape)
                        .selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            onClick = { onSelectSubtitle(sub.index) },
                        ),
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = sub.name,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            originDetail?.let { detail ->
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
            if (capability == CastSubtitleControlCapability.ExternalTrackSelect) {
                HorizontalDivider(color = CinemaColors.HairlineBorder)
                Text(
                    text = stringResource(R.string.cast_sheet_subtitle_size, subtitleStyle.fontSizeSp.toInt()),
                    style = MaterialTheme.typography.labelMedium,
                    color = CinemaColors.TextSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onUpdateSubtitleStyle(subtitleStyle.copy(fontSizeSp = (subtitleStyle.fontSizeSp - 2f).coerceAtLeast(14f))) },
                        modifier = Modifier.weight(1f).heightIn(min = CinemaSizes.touchMin),
                    ) {
                        Icon(
                            Icons.Default.Remove,
                            contentDescription = stringResource(R.string.cast_sheet_font_smaller),
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("A-")
                    }
                    OutlinedButton(
                        onClick = { onUpdateSubtitleStyle(subtitleStyle.copy(fontSizeSp = (subtitleStyle.fontSizeSp + 2f).coerceAtMost(32f))) },
                        modifier = Modifier.weight(1f).heightIn(min = CinemaSizes.touchMin),
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = stringResource(R.string.cast_sheet_font_larger),
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("A+")
                    }
                }
            }
        } else if (!isDlnaCapable) {
            val labels = castState.embeddedSubtitleLabels
            if (labels.isNotEmpty()) {
                val message = if (capability == CastSubtitleControlCapability.Unsupported) {
                    stringResource(
                        R.string.cast_sheet_embedded_streaming_mkv,
                        labels.size,
                        labels.take(3).joinToString(),
                    )
                } else {
                    stringResource(
                        R.string.cast_sheet_embedded_not_external,
                        labels.size,
                        labels.take(3).joinToString(),
                    )
                }
                Surface(
                    shape = SheetRowShape,
                    color = CinemaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = CinemaColors.TextSecondary,
                        )
                        if (castState.canSwitchWebOsMode && castState.connectedDevice?.hasDlna == true) {
                            Button(
                                onClick = { onSwitchMode(WebOsCastMode.Dlna) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = CinemaSizes.touchMin),
                            ) {
                                Text(stringResource(R.string.cast_sheet_switch_to_dlna))
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.cast_sheet_no_external_subtitles),
                    style = MaterialTheme.typography.bodyMedium,
                    color = CinemaColors.TextSecondary,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun DlnaTvSubtitleCard(
    castState: CastSessionState,
    onToggleTvSubtitles: (Boolean) -> Unit,
    onRemoteKey: (WebOsRemoteKey) -> Unit,
    onOpenDpad: () -> Unit,
) {
    val tvSubsEnabled = castState.subtitlesEnabledOnTv ?: false
    Surface(
        shape = SheetRowShape,
        color = if (tvSubsEnabled) CinemaColors.PrimaryMuted else CinemaColors.SurfaceElevated,
        border = BorderStroke(
            1.dp,
            if (tvSubsEnabled) CinemaColors.Primary else CinemaColors.HairlineBorder,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = CinemaSizes.touchMin)
                    .toggleable(
                        value = tvSubsEnabled,
                        role = Role.Switch,
                        onValueChange = onToggleTvSubtitles,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.cast_sheet_dlna_subs_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = CinemaColors.TextPrimary,
                    )
                    Text(
                        text = when (castState.subtitlesEnabledOnTv) {
                            true -> stringResource(R.string.cast_sheet_dlna_subs_on)
                            false -> stringResource(R.string.cast_sheet_dlna_subs_off)
                            null -> stringResource(R.string.cast_sheet_dlna_subs_unknown)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = CinemaColors.TextSecondary,
                    )
                }
                Switch(
                    checked = tvSubsEnabled,
                    onCheckedChange = null,
                )
            }

            if (castState.embeddedSubtitleLabels.isNotEmpty()) {
                val labels = castState.embeddedSubtitleLabels
                val moreSuffix = if (labels.size > 5) {
                    " " + stringResource(R.string.cast_sheet_embedded_more, labels.size - 5)
                } else {
                    ""
                }
                HorizontalDivider(color = CinemaColors.HairlineBorder)
                Text(
                    text = stringResource(R.string.cast_sheet_embedded_count, labels.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = CinemaColors.TextPrimary,
                )
                Text(
                    text = labels.take(5).joinToString(" · ") + moreSuffix,
                    style = MaterialTheme.typography.bodySmall,
                    color = CinemaColors.TextSecondary,
                )
                if (castState.hasSsapControl) {
                    OutlinedButton(
                        onClick = {
                            onRemoteKey(WebOsRemoteKey.INFO)
                            onOpenDpad()
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = CinemaSizes.touchMin),
                    ) {
                        Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.cast_sheet_open_tv_menu_for_track))
                    }
                }
            }
        }
    }
}

@Composable
private fun formatSubtitleOriginDetail(kind: CastSubtitleKind, language: String?): String? {
    val lang = language?.takeIf { it.isNotBlank() }?.uppercase()
    return when (kind) {
        CastSubtitleKind.ExtractedEmbedded -> listOfNotNull(stringResource(R.string.cast_sheet_origin_embedded_mkv), lang).joinToString(" · ")
        CastSubtitleKind.LocalFile -> listOfNotNull(stringResource(R.string.cast_sheet_origin_local_file), lang).joinToString(" · ")
        CastSubtitleKind.NativeEmbedded -> listOfNotNull(stringResource(R.string.cast_sheet_origin_native_tv), lang).joinToString(" · ")
        CastSubtitleKind.ExternalSidecar -> lang
    }
}

@Composable
internal fun RemoteEpisodesSheet(
    castState: CastSessionState,
    onSelectIndex: (Int) -> Unit,
    commandNotice: String? = null,
) {
    val episodesTitle = stringResource(R.string.cast_sheet_title_episodes)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp)
            .navigationBarsPadding()
            .semantics { paneTitle = episodesTitle },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RemoteSheetCommandNotice(commandNotice)
        Text(episodesTitle, style = MaterialTheme.typography.titleLarge, color = CinemaColors.TextPrimary)
        LazyColumn(
            modifier = Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 20.dp),
        ) {
            itemsIndexed(castState.playlist, key = { idx, item -> "$idx:${item.uri}" }) { idx, item ->
                val isCurrent = idx == castState.currentPlaylistIndex
                val formatted = remember(item.name) { CinemaPlayerUiLogic.formatMediaTitle(item.name) }
                Surface(
                    shape = SheetRowShape,
                    color = if (isCurrent) CinemaColors.PrimaryMuted else CinemaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, if (isCurrent) CinemaColors.Primary else CinemaColors.HairlineBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CinemaSizes.touchMin)
                        .clip(SheetRowShape)
                        .selectable(
                            selected = isCurrent,
                            role = Role.RadioButton,
                            onClick = { onSelectIndex(idx) },
                        ),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = formatted.episodeBadge ?: "#${idx + 1}",
                            style = MaterialTheme.typography.labelMedium.tabular(),
                            color = if (isCurrent) CinemaColors.Secondary else CinemaColors.PrimarySoft,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = formatted.primaryTitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = CinemaColors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (isCurrent) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = CinemaColors.Secondary)
                        }
                    }
                }
            }
        }
    }
}

/** Aviso de error del TV dentro de una hoja: primero en la hoja, anunciado como live region. */
@Composable
private fun RemoteSheetCommandNotice(notice: String?) {
    notice?.let { text ->
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = CinemaColors.Danger,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}
