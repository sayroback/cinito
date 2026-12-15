package org.cinito.online.ui.player.timeline

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.withTimeoutOrNull
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaSizes

/** Salto corto de un toque, en milisegundos. */
private const val TAP_STEP_MS = 10_000L

/** Hasta este tiempo pulsado, un toque se considera tap y no repetición. */
private const val REPEAT_START_MS = 400L

/** Intervalo entre repeticiones mientras se mantiene pulsado. */
private const val REPEAT_INTERVAL_MS = 300L

/**
 * Botón ±10 s con aceleración: toque = salto de 10 s; mantener pulsado repite el salto
 * y lo acelera (ver [TimelineScrubMath.seekStepMs]).
 *
 * [onStep] recibe el delta en milisegundos (con signo). El llamador decide cómo aplicarlo:
 * local = seek directo; cast = acumular y comprometer al soltar (evita un SOAP Seek por paso).
 */
@Composable
internal fun SeekStepButton(
    icon: ImageVector,
    description: String,
    forward: Boolean,
    onStep: (Long) -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = CinemaSizes.touchMin,
    iconSize: Dp = 28.dp,
) {
    val latestOnStep by rememberUpdatedState(onStep)
    val sign = if (forward) 1L else -1L

    Box(
        modifier = modifier
            .size(size)
            .semantics {
                role = Role.Button
                contentDescription = description
            }
            .pointerInput(forward) {
                awaitEachGesture {
                    awaitFirstDown()
                    val startMs = System.currentTimeMillis()
                    var nextRepeatAtMs = REPEAT_START_MS
                    var repeated = false
                    var released = false
                    while (!released) {
                        val waitMs = (nextRepeatAtMs - (System.currentTimeMillis() - startMs)).coerceAtLeast(1L)
                        val event = withTimeoutOrNull(waitMs) { awaitPointerEvent() }
                        if (event == null) {
                            val heldMs = System.currentTimeMillis() - startMs
                            latestOnStep(sign * TimelineScrubMath.seekStepMs(heldMs))
                            repeated = true
                            nextRepeatAtMs += REPEAT_INTERVAL_MS
                        } else {
                            event.changes.forEach { it.consume() }
                            if (event.changes.none { it.pressed }) released = true
                        }
                    }
                    if (!repeated) latestOnStep(sign * TAP_STEP_MS)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = CinemaColors.TextPrimary,
            modifier = Modifier.size(iconSize),
        )
    }
}
