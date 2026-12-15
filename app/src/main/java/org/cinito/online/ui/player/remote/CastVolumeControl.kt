package org.cinito.online.ui.player.remote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import org.cinito.online.R
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing

/**
 * Colores del deslizador de la UI remota. La pista inactiva usa blanco al 40 %:
 * 3:1 sobre #0B0D12 y #101219 (WCAG 1.4.11). Con 24 % quedaba en 2.1:1.
 */
@Composable
internal fun castSliderColors(): SliderColors = SliderDefaults.colors(
    thumbColor = CinemaColors.Primary,
    activeTrackColor = CinemaColors.Primary,
    inactiveTrackColor = Color.White.copy(alpha = 0.40f),
)

/**
 * Control de volumen del TV compartido por la UI remota y la hoja de dispositivos.
 * Posee su propio borrador ([CastVolumeDraft]): el sondeo del TV no mueve el deslizador
 * mientras el usuario arrastra, y no hay temporizadores de reinicio.
 */
@Composable
internal fun CastVolumeControl(
    volume: Float,
    isMuted: Boolean,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var draft by remember { mutableStateOf(CastVolumeDraft(volume)) }
    LaunchedEffect(volume) { draft = draft.remote(volume) }

    val volumeLabel = stringResource(R.string.cast_volume_label)
    val volumeState = stringResource(R.string.cast_volume_state, (draft.value * 100).toInt())
    val muteLabel = stringResource(if (isMuted) R.string.cast_unmute else R.string.cast_mute)

    Surface(
        shape = RoundedCornerShape(CinemaRadius.md),
        color = CinemaColors.Surface,
        border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CinemaSpacing.xs, vertical = CinemaSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
        ) {
            IconButton(
                onClick = { onToggleMute(!isMuted) },
                modifier = Modifier.size(CinemaSizes.touchMin),
            ) {
                Icon(
                    imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = muteLabel,
                    tint = if (isMuted) CinemaColors.Danger else CinemaColors.TextSecondary,
                )
            }
            IconButton(
                onClick = {
                    val next = draft.step(-CastVolumeDraft.STEP)
                    draft = next
                    onVolumeChange(next.value)
                },
                modifier = Modifier.size(CinemaSizes.touchMin),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.VolumeDown,
                    contentDescription = stringResource(R.string.cast_volume_down),
                    tint = CinemaColors.TextPrimary,
                )
            }
            Slider(
                value = draft.value,
                onValueChange = { draft = draft.drag(it) },
                onValueChangeFinished = {
                    val next = draft.finish()
                    draft = next
                    onVolumeChange(next.value)
                },
                valueRange = 0f..1f,
                colors = castSliderColors(),
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        contentDescription = volumeLabel
                        stateDescription = volumeState
                    },
            )
            IconButton(
                onClick = {
                    val next = draft.step(CastVolumeDraft.STEP)
                    draft = next
                    onVolumeChange(next.value)
                },
                modifier = Modifier.size(CinemaSizes.touchMin),
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(R.string.cast_volume_up),
                    tint = CinemaColors.TextPrimary,
                )
            }
        }
    }
}
