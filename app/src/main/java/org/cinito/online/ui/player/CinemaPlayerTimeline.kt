package org.cinito.online.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import org.cinito.online.player.CinemaPlayerUiLogic
import org.cinito.online.ui.player.timeline.PlaybackTrack
import org.cinito.online.ui.player.timeline.TimecodeLabel
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import org.cinito.online.ui.theme.tabular
import webtor.app.playbackTime

/**
 * Línea de tiempo del reproductor local: tiempo actual (toca para ir a un minuto exacto),
 * pista de precisión y duración restante/total.
 */
@Composable
fun CinemaPlayerTimeline(
    positionMs: Long,
    bufferedPositionMs: Long,
    durationMs: Long,
    scrubPositionMs: Long,
    isScrubbing: Boolean,
    onScrubStart: (Long) -> Unit,
    onScrubMove: (Long) -> Unit,
    onScrubFinish: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onJumpDialogOpenChange: (Boolean) -> Unit = {},
) {
    var showRemaining by remember { mutableStateOf(false) }

    val safeDuration = durationMs.coerceAtLeast(0L)
    val rawPos = if (isScrubbing) scrubPositionMs else positionMs
    val displayPos = if (safeDuration > 0L) rawPos.coerceIn(0L, safeDuration) else rawPos.coerceAtLeast(0L)

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
    ) {
        TimecodeLabel(
            text = playbackTime(displayPos),
            durationMs = safeDuration,
            onJumpTo = onScrubFinish,
            style = MaterialTheme.typography.labelMedium.tabular(),
            color = if (isScrubbing) CinemaColors.Primary else CinemaColors.TextPrimary,
            modifier = Modifier.widthIn(min = CinemaSizes.timelineTimeMinWidth),
            onDialogOpenChange = onJumpDialogOpenChange,
        )

        PlaybackTrack(
            positionMs = positionMs,
            bufferedPositionMs = bufferedPositionMs,
            durationMs = safeDuration,
            scrubPositionMs = scrubPositionMs,
            isScrubbing = isScrubbing,
            onScrubStart = onScrubStart,
            onScrubMove = onScrubMove,
            onScrubFinish = onScrubFinish,
            modifier = Modifier.weight(1f),
        )

        val rightLabel = if (showRemaining && safeDuration > 0L) {
            CinemaPlayerUiLogic.formatRemainingTime(displayPos, safeDuration)
        } else {
            playbackTime(safeDuration)
        }
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin)
                .clip(RoundedCornerShape(CinemaRadius.sm))
                .clickable(
                    enabled = safeDuration > 0L,
                    role = Role.Button,
                    onClickLabel = "Alternar tiempo restante",
                    onClick = { showRemaining = !showRemaining },
                )
                .padding(horizontal = CinemaSpacing.xxs),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Text(
                text = rightLabel,
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = CinemaColors.TextSecondary,
            )
        }
    }
}
