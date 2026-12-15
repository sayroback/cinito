package org.cinito.online.ui.player.timeline

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import android.util.Log
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import org.cinito.online.R
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.tabular
import webtor.app.playbackTime
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal const val GESTURE_TAG = "PlayerGesture"

/** Distancia vertical (dp) desde la pista a partir de la cual el arrastre pasa a 1/4. */
private val FINE_THRESHOLD = 36.dp

/** Distancia vertical (dp) a partir de la cual el arrastre pasa a 1/16. */
private val PRECISE_THRESHOLD = 90.dp

/** Umbral horizontal (px) para considerar que el dedo empezó a moverse en horizontal. */
private const val HORIZONTAL_START_PX = 0.5f

/**
 * Pista de progreso compartida por el reproductor local y el control remoto de cast.
 *
 * Gestos:
 * - Tocar salta a ese punto.
 * - Arrastrar horizontal mueve el objetivo; cuanto más se aleja el dedo de la pista en vertical,
 *   más fino el movimiento (1 → 1/4 → 1/16). Así una película de 2 h cae en un minuto exacto.
 * - Un tic háptico marca cada minuto que se cruza en modo fino.
 *
 * Accesibilidad: TalkBack puede saltar 1 y 10 minutos con acciones personalizadas.
 *
 * La pista no guarda el estado de reproducción: el llamador posee [isScrubbing] y [scrubPositionMs].
 */
@Composable
internal fun PlaybackTrack(
    positionMs: Long,
    bufferedPositionMs: Long,
    durationMs: Long,
    scrubPositionMs: Long,
    isScrubbing: Boolean,
    onScrubStart: (Long) -> Unit,
    onScrubMove: (Long) -> Unit,
    onScrubFinish: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var trackWidthPx by remember { mutableIntStateOf(0) }
    var pillWidthPx by remember { mutableIntStateOf(0) }
    // Factor de sensibilidad del arrastre en curso (1f = normal). Solo para la pastilla.
    var precision by remember { mutableFloatStateOf(1f) }

    val safeDuration = durationMs.coerceAtLeast(0L)
    val rawPos = if (isScrubbing) scrubPositionMs else positionMs
    val displayPos = if (safeDuration > 0L) rawPos.coerceIn(0L, safeDuration) else rawPos.coerceAtLeast(0L)
    val activeFraction = if (safeDuration > 0L) (displayPos.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f) else 0f
    val bufferedFraction = if (safeDuration > 0L) {
        (bufferedPositionMs.toFloat() / safeDuration.toFloat()).coerceIn(activeFraction, 1f)
    } else {
        0f
    }

    val trackHeight by animateDpAsState(
        targetValue = if (isScrubbing) 5.dp else 3.dp,
        animationSpec = tween(durationMillis = 120),
        label = "timelineTrackHeight",
    )
    val thumbDiameter by animateDpAsState(
        targetValue = if (isScrubbing) 18.dp else 12.dp,
        animationSpec = tween(durationMillis = 120),
        label = "timelineThumbSize",
    )

    val latestDuration by rememberUpdatedState(safeDuration)
    val latestPosition by rememberUpdatedState(displayPos)
    val latestOnStart by rememberUpdatedState(onScrubStart)
    val latestOnMove by rememberUpdatedState(onScrubMove)
    val latestOnFinish by rememberUpdatedState(onScrubFinish)
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val fineThresholdPx = with(density) { FINE_THRESHOLD.toPx() }
    val preciseThresholdPx = with(density) { PRECISE_THRESHOLD.toPx() }

    val minuteBackLabel = stringResource(R.string.timeline_action_back_minute)
    val minuteForwardLabel = stringResource(R.string.timeline_action_forward_minute)
    val tenBackLabel = stringResource(R.string.timeline_action_back_ten)
    val tenForwardLabel = stringResource(R.string.timeline_action_forward_ten)
    val label = stringResource(R.string.timeline_label)
    val stateText = if (safeDuration > 0L) {
        stringResource(R.string.timeline_state, playbackTime(displayPos), playbackTime(safeDuration))
    } else {
        playbackTime(displayPos)
    }

    fun jumpBy(deltaMs: Long): Boolean {
        if (latestDuration > 0L) {
            latestOnFinish((latestPosition + deltaMs).coerceIn(0L, latestDuration))
        }
        return true
    }

    Box(
        modifier = modifier
            .height(48.dp)
            .onSizeChanged { trackWidthPx = it.width }
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(activeFraction, 0f..1f)
                stateDescription = stateText
                customActions = listOf(
                    CustomAccessibilityAction(minuteBackLabel) { jumpBy(-TimelineScrubMath.MINUTE_MS) },
                    CustomAccessibilityAction(minuteForwardLabel) { jumpBy(TimelineScrubMath.MINUTE_MS) },
                    CustomAccessibilityAction(tenBackLabel) { jumpBy(-10 * TimelineScrubMath.MINUTE_MS) },
                    CustomAccessibilityAction(tenForwardLabel) { jumpBy(10 * TimelineScrubMath.MINUTE_MS) },
                )
                if (safeDuration > 0L) {
                    setProgress { targetFrac ->
                        latestOnFinish((targetFrac.coerceIn(0f, 1f) * latestDuration).toLong())
                        true
                    }
                }
            }
            .pointerInput(Unit) {
                // Diagnóstico: observa Press/Release en el pase Initial sin consumirlos.
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press || event.type == PointerEventType.Release) {
                            val p = event.changes.first().position
                            Log.i(GESTURE_TAG, "track ${event.type} x=${p.x} y=${p.y} w=${size.width} h=${size.height}")
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { offset ->
                        Log.i(GESTURE_TAG, "track tap x=${offset.x} w=${size.width} dur=$latestDuration")
                        if (latestDuration > 0L) {
                            latestOnFinish(
                                TimelineScrubMath.msFromX(offset.x, size.width.toFloat(), latestDuration).roundToLong(),
                            )
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                var target = 0.0
                var started = false
                detectDragGestures(
                    onDragStart = { start ->
                        Log.i(GESTURE_TAG, "track dragStart x=${start.x} y=${start.y} w=${size.width} h=${size.height} pos=$latestPosition dur=$latestDuration")
                        started = false
                        precision = 1f
                        // Ancla relativa: el arrastre parte de la posición mostrada, no del punto tocado.
                        target = latestPosition.toDouble()
                    },
                    onDragEnd = {
                        Log.i(GESTURE_TAG, "track dragEnd started=$started target=${target.roundToLong()}")
                        if (started && latestDuration > 0L) latestOnFinish(target.roundToLong())
                        started = false
                        precision = 1f
                    },
                    onDragCancel = {
                        Log.i(GESTURE_TAG, "track dragCancel started=$started target=${target.roundToLong()}")
                        if (started && latestDuration > 0L) latestOnFinish(target.roundToLong())
                        started = false
                        precision = 1f
                    },
                    onDrag = { change, dragAmount ->
                        Log.d(GESTURE_TAG, "track drag dx=${dragAmount.x} y=${change.position.y} started=$started")
                        if (latestDuration <= 0L) return@detectDragGestures
                        change.consume()
                        val distance = abs(change.position.y - size.height / 2f)
                        val factor = TimelineScrubMath.factorFor(distance, fineThresholdPx, preciseThresholdPx)
                        if (!started) {
                            if (abs(dragAmount.x) < HORIZONTAL_START_PX) return@detectDragGestures
                            started = true
                            latestOnStart(target.roundToLong())
                        }
                        val previous = target
                        target = TimelineScrubMath.advance(
                            targetMs = target,
                            dragPx = dragAmount.x,
                            trackWidthPx = size.width.toFloat(),
                            durationMs = latestDuration,
                            factor = factor,
                        )
                        precision = factor.toFloat()
                        if (factor < 1.0 && TimelineScrubMath.crossedMinute(previous, target)) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        latestOnMove(target.roundToLong())
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        AnimatedVisibility(
            visible = isScrubbing && safeDuration > 0L,
            enter = fadeIn(tween(100)) + scaleIn(initialScale = 0.92f, animationSpec = tween(100)),
            exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.94f, animationSpec = tween(120)),
            modifier = Modifier
                .align(Alignment.TopStart)
                .onSizeChanged { pillWidthPx = it.width }
                .offset {
                    val centerPx = (activeFraction * trackWidthPx).roundToInt()
                    val maxOffset = (trackWidthPx - pillWidthPx).coerceAtLeast(0)
                    IntOffset(
                        x = (centerPx - pillWidthPx / 2).coerceIn(0, maxOffset),
                        y = (-44).dp.roundToPx(),
                    )
                },
        ) {
            ScrubPill(
                scrubPositionMs = scrubPositionMs,
                positionMs = positionMs,
                precision = precision,
            )
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            val trackPx = trackHeight.toPx()
            val thumbRadius = (thumbDiameter / 2).toPx()
            val usableWidth = size.width
            val centerY = size.height / 2f
            val trackTop = centerY - trackPx / 2f
            val corner = CornerRadius(trackPx / 2f, trackPx / 2f)

            drawRoundRect(
                color = Color.White.copy(alpha = 0.28f),
                topLeft = Offset(0f, trackTop),
                size = Size(usableWidth, trackPx),
                cornerRadius = corner,
            )
            if (bufferedFraction > 0f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.50f),
                    topLeft = Offset(0f, trackTop),
                    size = Size(usableWidth * bufferedFraction, trackPx),
                    cornerRadius = corner,
                )
            }
            val activeWidth = (usableWidth * activeFraction).coerceIn(0f, usableWidth)
            if (activeWidth > 0f) {
                drawRoundRect(
                    color = CinemaColors.Primary,
                    topLeft = Offset(0f, trackTop),
                    size = Size(activeWidth, trackPx),
                    cornerRadius = corner,
                )
            }
            val thumbX = activeWidth.coerceIn(thumbRadius, (usableWidth - thumbRadius).coerceAtLeast(thumbRadius))
            if (isScrubbing) {
                drawCircle(
                    color = CinemaColors.Primary.copy(alpha = 0.30f),
                    radius = thumbRadius * 1.75f,
                    center = Offset(thumbX, centerY),
                )
            }
            drawCircle(
                color = if (isScrubbing) CinemaColors.Primary else CinemaColors.TextPrimary,
                radius = thumbRadius,
                center = Offset(thumbX, centerY),
            )
        }
    }
}

@Composable
private fun ScrubPill(
    scrubPositionMs: Long,
    positionMs: Long,
    precision: Float,
) {
    val deltaMs = scrubPositionMs - positionMs
    val deltaText = if (abs(deltaMs) >= 1_000L) {
        val sign = if (deltaMs > 0L) "+" else "-"
        " · $sign${playbackTime(abs(deltaMs))}"
    } else {
        ""
    }
    val isFine = precision < 0.99f
    val hint = when {
        precision < 0.1f -> stringResource(R.string.timeline_precision_precise)
        precision < 0.99f -> stringResource(R.string.timeline_precision_fine)
        else -> stringResource(R.string.timeline_precision_hint)
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xEB131722),
        border = BorderStroke(1.dp, CinemaColors.HairlineBorder),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "${playbackTime(scrubPositionMs)}$deltaText",
                style = MaterialTheme.typography.labelLarge.tabular().copy(fontWeight = FontWeight.SemiBold),
                color = CinemaColors.TextPrimary,
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = if (isFine) CinemaColors.PrimarySoft else CinemaColors.TextSecondary,
            )
        }
    }
}
