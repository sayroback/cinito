package org.cinito.online.ui.player.remote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.cinito.online.R
import org.cinito.online.cast.CastCapabilityPolicy
import org.cinito.online.cast.CastSessionState
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing

/**
 * Accesos rápidos del panel. Cada chip muestra el valor activo y abre su hoja.
 * Altura mínima [CinemaSizes.buttonCompact] (40 dp); el control es la hoja, no el chip.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CastQuickChips(
    castState: CastSessionState,
    onOpenAudio: () -> Unit,
    onOpenSubtitles: () -> Unit,
    onOpenControl: () -> Unit,
    onOpenEpisodes: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
    ) {
        val activeAudio = castState.audioTracks.firstOrNull { it.index == castState.activeAudioIndex }
            ?: castState.audioTracks.firstOrNull()
        val audioLabel = when {
            activeAudio != null -> stringResource(R.string.cast_chip_audio_value, activeAudio.name)
            castState.audioTracks.isEmpty() -> stringResource(R.string.cast_chip_audio_tv)
            else -> stringResource(R.string.player_audio)
        }
        CastQuickChip(
            icon = Icons.Default.Audiotrack,
            label = audioLabel,
            highlighted = castState.audioTracks.size > 1,
            onClick = onOpenAudio,
        )

        val activeSubtitle = castState.activeSubtitleIndex?.let { idx ->
            castState.subtitles.firstOrNull { it.index == idx } ?: castState.subtitles.getOrNull(idx)
        }
        val isDlnaSubtitleCapable = CastCapabilityPolicy.supportsNativeSubtitleToggle(castState.subtitleControlCapability)
        val subtitlesEnabledOnTv = castState.subtitlesEnabledOnTv
        val subtitleLabel = when {
            activeSubtitle != null -> stringResource(R.string.cast_chip_subs_value, activeSubtitle.name)
            isDlnaSubtitleCapable && subtitlesEnabledOnTv != null -> stringResource(
                if (subtitlesEnabledOnTv) R.string.cast_chip_subs_tv_on else R.string.cast_chip_subs_tv_off,
            )
            castState.subtitles.isNotEmpty() -> stringResource(R.string.cast_chip_subs_off)
            else -> stringResource(R.string.player_subtitles)
        }
        CastQuickChip(
            icon = Icons.Default.Subtitles,
            label = subtitleLabel,
            highlighted = activeSubtitle != null || (isDlnaSubtitleCapable && subtitlesEnabledOnTv == true),
            onClick = onOpenSubtitles,
        )

        if (castState.capabilities.supportsRemoteDpad) {
            CastQuickChip(
                icon = Icons.Default.Gamepad,
                label = stringResource(R.string.cast_chip_control),
                highlighted = false,
                onClick = onOpenControl,
            )
        }
        if (castState.playlist.size > 1) {
            CastQuickChip(
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                label = stringResource(
                    R.string.cast_chip_episodes,
                    castState.currentPlaylistIndex + 1,
                    castState.playlist.size,
                ),
                highlighted = false,
                onClick = onOpenEpisodes,
            )
        }
    }
}

@Composable
private fun CastQuickChip(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minHeight = CinemaSizes.buttonCompact)
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(CinemaRadius.md),
        color = if (highlighted) CinemaColors.PrimaryMuted else CinemaColors.SurfaceElevated,
        border = BorderStroke(
            1.dp,
            if (highlighted) CinemaColors.Primary.copy(alpha = 0.55f) else CinemaColors.HairlineBorder,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = CinemaSpacing.sm, vertical = CinemaSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (highlighted) CinemaColors.PrimarySoft else CinemaColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = CinemaColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
