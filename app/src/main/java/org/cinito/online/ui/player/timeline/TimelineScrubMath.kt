package org.cinito.online.ui.player.timeline

import kotlin.math.floor

/**
 * Matemática de la barra de progreso (local y cast). Sin Compose: testeable en JVM.
 *
 * Arrastre relativo: el objetivo avanza con el movimiento del dedo, no con su posición absoluta.
 * Así cambiar de sensibilidad a mitad del gesto no provoca saltos.
 * Los valores intermedios son Double para no perder fracciones de píxel en modo preciso.
 */
object TimelineScrubMath {
    const val MINUTE_MS = 60_000L

    /** Modo afinado: 1/4 de la velocidad normal. */
    const val FINE_FACTOR = 0.25

    /** Modo preciso: 1/16 de la velocidad normal (≈ 0,4 s por píxel en una película de 2 h). */
    const val PRECISE_FACTOR = 1.0 / 16.0

    /** Factor de sensibilidad según la distancia vertical del dedo al centro de la pista (px). */
    fun factorFor(verticalDistancePx: Float, fineThresholdPx: Float, preciseThresholdPx: Float): Double =
        when {
            verticalDistancePx < fineThresholdPx -> 1.0
            verticalDistancePx < preciseThresholdPx -> FINE_FACTOR
            else -> PRECISE_FACTOR
        }

    /** Tiempo bajo el dedo en [xPx] (absoluto). Usado al empezar el arrastre y en tocar para saltar. */
    fun msFromX(xPx: Float, trackWidthPx: Float, durationMs: Long): Double {
        if (durationMs <= 0L || trackWidthPx <= 0f) return 0.0
        val fraction = (xPx / trackWidthPx).coerceIn(0f, 1f)
        return fraction.toDouble() * durationMs
    }

    /** Avanza [targetMs] según un desplazamiento horizontal [dragPx], acotado a 0..duración. */
    fun advance(
        targetMs: Double,
        dragPx: Float,
        trackWidthPx: Float,
        durationMs: Long,
        factor: Double,
    ): Double {
        if (durationMs <= 0L) return 0.0
        if (trackWidthPx <= 0f) return targetMs.coerceIn(0.0, durationMs.toDouble())
        val deltaMs = dragPx.toDouble() / trackWidthPx.toDouble() * durationMs.toDouble() * factor
        return (targetMs + deltaMs).coerceIn(0.0, durationMs.toDouble())
    }

    /** True si el paso de [previousMs] a [nextMs] cruza una frontera de minuto (para el tic háptico). */
    fun crossedMinute(previousMs: Double, nextMs: Double): Boolean =
        floor(previousMs / MINUTE_MS) != floor(nextMs / MINUTE_MS)

    /**
     * Salto del botón ±: tocar salta 10 s; mantener acelera (10 s → 30 s → 60 s → 120 s).
     * [holdMs] es el tiempo que lleva pulsado el botón.
     */
    fun seekStepMs(holdMs: Long): Long = when {
        holdMs < 1_000L -> 10_000L
        holdMs < 2_500L -> 30_000L
        holdMs < 4_000L -> 60_000L
        else -> 120_000L
    }

    /**
     * Interpreta el texto de "Ir a un tiempo":
     * `85` = 85 minutos · `1:25` = 1 min 25 s · `1:25:00` = 1 h 25 min.
     * Devuelve milisegundos, o null si el formato no es válido (incluye segundos o minutos ≥ 60 donde no corresponde).
     */
    fun parseTimecode(input: String): Long? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val parts = text.split(':')
        if (parts.any { it.isEmpty() || !it.all(Char::isDigit) }) return null
        val numbers = parts.map { it.toLongOrNull() ?: return null }
        if (numbers.any { it > MAX_TIMECODE_FIELD }) return null
        return when (numbers.size) {
            1 -> numbers[0] * MINUTE_MS
            2 -> if (numbers[1] >= 60L) {
                null
            } else {
                (numbers[0] * 60L + numbers[1]) * 1_000L
            }
            3 -> if (numbers[1] >= 60L || numbers[2] >= 60L) {
                null
            } else {
                (numbers[0] * 3_600L + numbers[1] * 60L + numbers[2]) * 1_000L
            }
            else -> null
        }
    }

    private const val MAX_TIMECODE_FIELD = 9_999_999L
}
