package org.cinito.online.ui.player.remote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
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
import org.cinito.online.settings.SubtitleStyleConfig
import org.cinito.online.ui.library.languageBadgeColors
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing

/**
 * Variante visual para bloques compartidos entre la hoja de dispositivos (`CompactChips`)
 * y las hojas dedicadas del control remoto (`RadioList`).
 */
enum class CastTrackLayout {
    CompactChips,
    RadioList,
}

private val SharedRowShape = RoundedCornerShape(CinemaRadius.md)

@Composable
fun CastPairingBanner(
    deviceName: String?,
    modifier: Modifier = Modifier,
) {
    if (deviceName == null) return
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = SharedRowShape,
        color = CinemaColors.PrimaryMuted,
        border = BorderStroke(1.dp, CinemaColors.Primary),
    ) {
        Text(
            text = stringResource(R.string.cast_remote_pairing, deviceName),
            style = MaterialTheme.typography.bodySmall,
            color = CinemaColors.TextPrimary,
            modifier = Modifier.padding(horizontal = CinemaSpacing.md, vertical = CinemaSpacing.sm),
        )
    }
}

/**
 * Aviso de error de comando remoto del TV (`CastSessionState.commandNotice`).
 * Siempre se anuncia con `LiveRegionMode.Polite` en todas las superficies.
 */
@Composable
fun CastCommandNoticeText(
    notice: String?,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
) {
    if (notice == null) return
    Text(
        text = notice,
        style = MaterialTheme.typography.bodySmall,
        color = CinemaColors.Danger,
        textAlign = textAlign,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
fun CastPlayPauseIconButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = CinemaColors.TextPrimary,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minWidth = 52.dp, minHeight = 52.dp),
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = stringResource(if (isPlaying) R.string.cast_pause else R.string.cast_play),
            tint = tint,
        )
    }
}

/**
 * Selector centralizado de modo LG webOS (`ReceiverApp`, `Dlna`, `Browser`).
 * Única fuente de verdad para visibilidad de App TV y disponibilidad de DLNA.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CastWebOsModeSelector(
    castState: CastSessionState,
    hasDlna: Boolean,
    onSelectMode: (WebOsCastMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!castState.canSwitchWebOsMode) return
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
    ) {
        Text(
            text = stringResource(
                if (castState.hasCiniToTvApp) R.string.cast_webos_mode_hint_app else R.string.cast_webos_mode_hint_stock,
            ),
            style = MaterialTheme.typography.labelMedium,
            color = CinemaColors.TextSecondary,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
        ) {
            WebOsCastMode.entries.forEach { mode ->
                if (!CastUiPolicies.isWebOsModeVisible(mode, castState.hasCiniToTvApp, castState.activeWebOsMode)) {
                    return@forEach
                }
                val modeEnabled = CastUiPolicies.isWebOsModeEnabled(mode, hasDlna)
                FilterChip(
                    selected = castState.activeWebOsMode == mode,
                    enabled = modeEnabled,
                    onClick = { onSelectMode(mode) },
                    label = { Text(mode.label, maxLines = 1) },
                    modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
                )
            }
        }
        if (!hasDlna) {
            Text(
                text = stringResource(
                    if (castState.isDiscovering) R.string.cast_webos_dlna_discovering else R.string.cast_webos_dlna_missing,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = CinemaColors.TextSecondary,
            )
        }
    }
}

/**
 * Selector centralizado de subtítulos en TV (DLNA nativos + externos/extraídos + tamaño)
 * con variantes `CompactChips` y `RadioList`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CastSubtitleControlSection(
    castState: CastSessionState,
    subtitleStyle: SubtitleStyleConfig,
    onSelectSubtitle: (Int?) -> Unit,
    onToggleTvSubtitles: (Boolean) -> Unit,
    layout: CastTrackLayout,
    onPickLocalSubtitle: (() -> Unit)? = null,
    onUpdateSubtitleStyle: ((SubtitleStyleConfig) -> Unit)? = null,
    onSwitchMode: ((WebOsCastMode) -> Unit)? = null,
    onRemoteKey: ((WebOsRemoteKey) -> Unit)? = null,
    onOpenDpad: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val capability = castState.subtitleControlCapability
    val isDlnaCapable = CastCapabilityPolicy.supportsNativeSubtitleToggle(capability)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
    ) {
        if (layout == CastTrackLayout.RadioList && onPickLocalSubtitle != null) {
            OutlinedButton(
                onClick = onPickLocalSubtitle,
                modifier = Modifier.fillMaxWidth().heightIn(min = CinemaSizes.touchMin),
            ) {
                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(CinemaSpacing.xs))
                Text(stringResource(R.string.cast_sheet_load_subtitle_file))
            }
        }

        if (isDlnaCapable) {
            when (layout) {
                CastTrackLayout.CompactChips -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.cast_sheet_dlna_subs_title),
                                style = MaterialTheme.typography.labelMedium,
                                color = CinemaColors.TextPrimary,
                            )
                            Text(
                                text = stringResource(
                                    when (castState.subtitlesEnabledOnTv) {
                                        true -> R.string.cast_sheet_dlna_subs_on
                                        false -> R.string.cast_sheet_dlna_subs_off
                                        null -> R.string.cast_sheet_dlna_subs_unknown
                                    },
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = CinemaColors.TextSecondary,
                            )
                        }
                        Switch(
                            checked = castState.subtitlesEnabledOnTv ?: false,
                            onCheckedChange = onToggleTvSubtitles,
                        )
                    }
                    if (castState.embeddedSubtitleLabels.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.cast_sheet_embedded_dlna_hint, castState.embeddedSubtitleLabels.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = CinemaColors.TextSecondary,
                        )
                    }
                }
                CastTrackLayout.RadioList -> {
                    DlnaTvSubtitleCard(
                        castState = castState,
                        onToggleTvSubtitles = onToggleTvSubtitles,
                        onRemoteKey = onRemoteKey,
                        onOpenDpad = onOpenDpad,
                    )
                }
            }
        }

        if (castState.subtitles.isNotEmpty()) {
            val sectionHeader = if (isDlnaCapable) {
                stringResource(R.string.cast_sheet_external_tracks)
            } else {
                stringResource(R.string.cast_sheet_title_subtitles)
            }
            if (layout == CastTrackLayout.CompactChips || isDlnaCapable) {
                Text(
                    text = sectionHeader,
                    style = MaterialTheme.typography.labelMedium,
                    color = CinemaColors.TextSecondary,
                )
            }

            when (layout) {
                CastTrackLayout.CompactChips -> {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                    ) {
                        FilterChip(
                            selected = castState.activeSubtitleIndex == null,
                            onClick = { onSelectSubtitle(null) },
                            label = { Text(stringResource(R.string.cast_sheet_subtitles_off_short)) },
                            modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
                        )
                        castState.subtitles.forEach { sub ->
                            val chipLabel = when (sub.kind) {
                                CastSubtitleKind.ExtractedEmbedded ->
                                    sub.language?.takeIf { it.isNotBlank() }?.uppercase()?.let { "$it · MKV" } ?: "MKV · ${sub.name}"
                                CastSubtitleKind.LocalFile ->
                                    sub.language?.takeIf { it.isNotBlank() }?.uppercase()?.let { "$it · Local" } ?: "Local · ${sub.name}"
                                else -> sub.language?.takeIf { it.isNotBlank() }?.uppercase() ?: sub.name
                            }
                            FilterChip(
                                selected = castState.activeSubtitleIndex == sub.index,
                                onClick = { onSelectSubtitle(sub.index) },
                                label = { Text(chipLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
                            )
                        }
                    }
                }
                CastTrackLayout.RadioList -> {
                    val offSelected = castState.activeSubtitleIndex == null
                    Surface(
                        shape = SharedRowShape,
                        color = if (offSelected) CinemaColors.PrimaryMuted else CinemaColors.SurfaceElevated,
                        border = BorderStroke(1.dp, if (offSelected) CinemaColors.Primary else CinemaColors.HairlineBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = CinemaSizes.touchMin)
                            .clip(SharedRowShape)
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
                            shape = SharedRowShape,
                            color = if (selected) CinemaColors.PrimaryMuted else CinemaColors.SurfaceElevated,
                            border = BorderStroke(1.dp, if (selected) CinemaColors.Primary else CinemaColors.HairlineBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = CinemaSizes.touchMin)
                                .clip(SharedRowShape)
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
                    if (capability == CastSubtitleControlCapability.ExternalTrackSelect && onUpdateSubtitleStyle != null) {
                        HorizontalDivider(color = CinemaColors.HairlineBorder)
                        Text(
                            text = stringResource(R.string.cast_sheet_subtitle_size, subtitleStyle.fontSizeSp.toInt()),
                            style = MaterialTheme.typography.labelMedium,
                            color = CinemaColors.TextSecondary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs)) {
                            OutlinedButton(
                                onClick = {
                                    onUpdateSubtitleStyle(
                                        CastUiPolicies.adjustSubtitleFontSize(subtitleStyle, deltaSp = -2f),
                                    )
                                },
                                modifier = Modifier.weight(1f).heightIn(min = CinemaSizes.touchMin),
                            ) {
                                Icon(
                                    Icons.Default.Remove,
                                    contentDescription = stringResource(R.string.cast_sheet_font_smaller),
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(CinemaSpacing.xxs))
                                Text("A-")
                            }
                            OutlinedButton(
                                onClick = {
                                    onUpdateSubtitleStyle(
                                        CastUiPolicies.adjustSubtitleFontSize(subtitleStyle, deltaSp = 2f),
                                    )
                                },
                                modifier = Modifier.weight(1f).heightIn(min = CinemaSizes.touchMin),
                            ) {
                                Icon(
                                    Icons.Default.Add,
                                    contentDescription = stringResource(R.string.cast_sheet_font_larger),
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(CinemaSpacing.xxs))
                                Text("A+")
                            }
                        }
                    }
                }
            }
        } else if (!isDlnaCapable) {
            val labels = castState.embeddedSubtitleLabels
            if (layout == CastTrackLayout.CompactChips) {
                if (capability == CastSubtitleControlCapability.Unsupported && labels.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.cast_sheet_embedded_streaming_short, labels.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = CinemaColors.TextSecondary,
                    )
                }
            } else {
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
                        shape = SharedRowShape,
                        color = CinemaColors.SurfaceElevated,
                        border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(CinemaSpacing.sm),
                            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                        ) {
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = CinemaColors.TextSecondary,
                            )
                            if (onSwitchMode != null &&
                                castState.canSwitchWebOsMode &&
                                castState.connectedDevice?.hasDlna == true
                            ) {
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
        }
    }
}

@Composable
private fun DlnaTvSubtitleCard(
    castState: CastSessionState,
    onToggleTvSubtitles: (Boolean) -> Unit,
    onRemoteKey: ((WebOsRemoteKey) -> Unit)?,
    onOpenDpad: (() -> Unit)?,
) {
    val tvSubsEnabled = castState.subtitlesEnabledOnTv ?: false
    Surface(
        shape = SharedRowShape,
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
                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.cast_sheet_dlna_subs_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = CinemaColors.TextPrimary,
                    )
                    Text(
                        text = stringResource(
                            when (castState.subtitlesEnabledOnTv) {
                                true -> R.string.cast_sheet_dlna_subs_on
                                false -> R.string.cast_sheet_dlna_subs_off
                                null -> R.string.cast_sheet_dlna_subs_unknown
                            },
                        ),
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
                if (castState.hasSsapControl && onRemoteKey != null && onOpenDpad != null) {
                    OutlinedButton(
                        onClick = {
                            onRemoteKey(WebOsRemoteKey.INFO)
                            onOpenDpad()
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = CinemaSizes.touchMin),
                    ) {
                        Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(CinemaSpacing.xs))
                        Text(stringResource(R.string.cast_sheet_open_tv_menu_for_track))
                    }
                }
            }
        }
    }
}

@Composable
internal fun formatSubtitleOriginDetail(kind: CastSubtitleKind, language: String?): String? {
    val lang = language?.takeIf { it.isNotBlank() }?.uppercase()
    return when (kind) {
        CastSubtitleKind.ExtractedEmbedded -> listOfNotNull(stringResource(R.string.cast_sheet_origin_embedded_mkv), lang).joinToString(" · ")
        CastSubtitleKind.LocalFile -> listOfNotNull(stringResource(R.string.cast_sheet_origin_local_file), lang).joinToString(" · ")
        CastSubtitleKind.NativeEmbedded -> listOfNotNull(stringResource(R.string.cast_sheet_origin_native_tv), lang).joinToString(" · ")
        CastSubtitleKind.ExternalSidecar -> lang
    }
}

/**
 * Acciones de cierre de sesión para la hoja de dispositivos con semántica explícita:
 * `onStopPlaybackKeepTv` detiene el video dejando el TV conectado; `onDisconnectTv` desconecta el TV.
 */
@Composable
fun CastSessionActionButtons(
    hasActiveMedia: Boolean,
    onStopPlaybackKeepTv: (() -> Unit)?,
    onDisconnectTv: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
    ) {
        if (hasActiveMedia && onStopPlaybackKeepTv != null) {
            OutlinedButton(
                onClick = onStopPlaybackKeepTv,
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = CinemaSizes.touchMin),
            ) {
                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(CinemaSpacing.xxs))
                Text(stringResource(R.string.cast_stop), maxLines = 1)
            }
        }
        Button(
            onClick = onDisconnectTv,
            colors = ButtonDefaults.buttonColors(containerColor = CinemaColors.Danger),
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = CinemaSizes.touchMin),
        ) {
            Text(stringResource(R.string.cast_disconnect), maxLines = 1)
        }
    }
}

/**
 * Reglas puras de visibilidad y límites para los controles Cast compartidos (100 % testeables en JVM).
 */
object CastUiPolicies {
    const val MIN_SUBTITLE_FONT_SP = 14f
    const val MAX_SUBTITLE_FONT_SP = 32f

    fun isWebOsModeVisible(
        mode: WebOsCastMode,
        hasCiniToTvApp: Boolean,
        activeWebOsMode: WebOsCastMode,
    ): Boolean =
        mode != WebOsCastMode.ReceiverApp || hasCiniToTvApp || activeWebOsMode == WebOsCastMode.ReceiverApp

    fun isWebOsModeEnabled(mode: WebOsCastMode, hasDlna: Boolean): Boolean =
        mode != WebOsCastMode.Dlna || hasDlna

    fun adjustSubtitleFontSize(style: SubtitleStyleConfig, deltaSp: Float): SubtitleStyleConfig =
        style.copy(fontSizeSp = (style.fontSizeSp + deltaSp).coerceIn(MIN_SUBTITLE_FONT_SP, MAX_SUBTITLE_FONT_SP))
}
