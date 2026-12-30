package org.cinito.online.ui.player.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.cinito.online.R
import org.cinito.online.cast.CastPlaybackStatus
import org.cinito.online.cast.CastSessionState
import org.cinito.online.ui.player.timeline.PlaybackTrack
import org.cinito.online.ui.player.timeline.SeekStepButton
import org.cinito.online.ui.player.timeline.TimecodeLabel
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import org.cinito.online.ui.theme.tabular
import webtor.app.playbackTime

/**
 * Espera tras el último salto ±10 s antes de enviar el seek al TV. Varios toques o una
 * repetición al mantener pulsado se suman y producen un solo comando.
 */
private const val STEP_COMMIT_DELAY_MS = 450L

/**
 * Dock fijo bajo el panel: línea de tiempo, transporte (si hay medio) y volumen.
 * Siempre visible: no depende del scroll del panel.
 */
@Composable
internal fun CastTransportDock(
    castState: CastSessionState,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSelectPlaylistIndex: (Int) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
    ) {
        if (castState.hasActiveMedia) {
            // Estado de arrastre y de saltos nuevo por origen: nada arrastra una posición vieja.
            key(castState.activeSourceUri) {
                CastMediaControls(
                    castState = castState,
                    onTogglePlayPause = onTogglePlayPause,
                    onSeekTo = onSeekTo,
                    onSelectPlaylistIndex = onSelectPlaylistIndex,
                )
            }
        }
        CastVolumeControl(
            volume = castState.volume,
            isMuted = castState.isMuted,
            onVolumeChange = onVolumeChange,
            onToggleMute = onToggleMute,
        )
    }
}

@Composable
private fun CastMediaControls(
    castState: CastSessionState,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSelectPlaylistIndex: (Int) -> Unit,
) {
    val durationMs = castState.durationMs.coerceAtLeast(0L)
    // Objetivo de los saltos ±10 s pendientes de enviar. Null = sin salto pendiente.
    var stepTargetMs by remember { mutableStateOf<Long?>(null) }
    val latestSeekTo by rememberUpdatedState(onSeekTo)
    val basePositionMs = stepTargetMs ?: castState.positionMs

    LaunchedEffect(stepTargetMs) {
        val target = stepTargetMs ?: return@LaunchedEffect
        delay(STEP_COMMIT_DELAY_MS)
        latestSeekTo(target)
        stepTargetMs = null
    }

    val onStep: (Long) -> Unit = { deltaMs ->
        val from = stepTargetMs ?: castState.positionMs
        val upper = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        stepTargetMs = (from + deltaMs).coerceIn(0L, upper)
    }

    CastTimeline(
        basePositionMs = basePositionMs,
        durationMs = durationMs,
        onSeekTo = onSeekTo,
    )
    CastTransportRow(
        castState = castState,
        onTogglePlayPause = onTogglePlayPause,
        onStep = onStep,
        onSelectPlaylistIndex = onSelectPlaylistIndex,
    )
}

/**
 * Línea de tiempo del TV: tiempos sobre la pista. Tocar el tiempo abre "Ir a un tiempo".
 * El arrastre vive en un borrador local y solo envía un seek al soltar.
 */
@Composable
private fun CastTimeline(
    basePositionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
) {
    var draft by remember { mutableStateOf(CastScrubDraft()) }
    val shownMs = draft.shownMs(basePositionMs, durationMs)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimecodeLabel(
                text = playbackTime(shownMs),
                durationMs = durationMs,
                onJumpTo = onSeekTo,
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = CinemaColors.TextPrimary,
                modifier = Modifier.widthIn(min = CinemaSizes.timelineTimeMinWidth),
            )
            Text(
                text = if (durationMs > 0L) playbackTime(durationMs) else "--:--",
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = CinemaColors.TextSecondary,
            )
        }
        PlaybackTrack(
            positionMs = basePositionMs,
            bufferedPositionMs = basePositionMs,
            durationMs = durationMs,
            scrubPositionMs = draft.positionMs,
            isScrubbing = draft.scrubbing,
            onScrubStart = { draft = draft.drag(it) },
            onScrubMove = { draft = draft.drag(it) },
            onScrubFinish = { targetMs ->
                draft = CastScrubDraft()
                onSeekTo(targetMs)
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CastTransportRow(
    castState: CastSessionState,
    onTogglePlayPause: () -> Unit,
    onStep: (Long) -> Unit,
    onSelectPlaylistIndex: (Int) -> Unit,
) {
    val isPlaying = castState.status == CastPlaybackStatus.Playing
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (castState.hasPreviousEpisode) {
            TransportButton(
                icon = Icons.Default.SkipPrevious,
                description = stringResource(R.string.cast_prev_episode),
                onClick = { onSelectPlaylistIndex(castState.currentPlaylistIndex - 1) },
            )
        }
        SeekStepButton(
            icon = Icons.Default.Replay10,
            description = stringResource(R.string.cast_seek_back),
            forward = false,
            onStep = onStep,
            size = 56.dp,
        )
        FilledIconButton(
            onClick = onTogglePlayPause,
            modifier = Modifier
                .size(64.dp)
                .semantics { role = Role.Button },
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = CinemaColors.Primary,
                contentColor = CinemaColors.OnPrimary,
            ),
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = stringResource(if (isPlaying) R.string.cast_pause else R.string.cast_play),
                modifier = Modifier
                    .size(30.dp)
                    .then(if (!isPlaying) Modifier.offset(x = 2.dp) else Modifier),
            )
        }
        SeekStepButton(
            icon = Icons.Default.Forward10,
            description = stringResource(R.string.cast_seek_forward),
            forward = true,
            onStep = onStep,
            size = 56.dp,
        )
        if (castState.hasNextEpisode) {
            TransportButton(
                icon = Icons.Default.SkipNext,
                description = stringResource(R.string.cast_next_episode),
                onClick = { onSelectPlaylistIndex(castState.currentPlaylistIndex + 1) },
            )
        }
    }
}

@Composable
private fun TransportButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(56.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = CinemaColors.TextPrimary,
            modifier = Modifier.size(28.dp),
        )
    }
}
