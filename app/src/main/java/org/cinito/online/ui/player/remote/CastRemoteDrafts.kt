package org.cinito.online.ui.player.remote

/**
 * Borrador de volumen del control remoto. Sin Compose: testeable en JVM.
 *
 * Mientras [dragging] es true, el valor reportado por el TV no mueve el deslizador;
 * así el sondeo (SSAP/DLNA) no hace saltar el control bajo el dedo.
 */
data class CastVolumeDraft(
    val value: Float,
    val dragging: Boolean = false,
) {
    /** Arrastre en curso: muestra [v] acotado a 0..1. */
    fun drag(v: Float): CastVolumeDraft = copy(value = clampVolume(v), dragging = true)

    /** Fin de arrastre: [value] es el volumen que se envía al TV. */
    fun finish(): CastVolumeDraft = copy(dragging = false)

    /** Botón de paso: fija [value] + [delta] acotado, sin arrastre. */
    fun step(delta: Float): CastVolumeDraft =
        copy(value = clampVolume(value + delta), dragging = false)

    /** Valor reportado por el TV. Ignorado mientras se arrastra. */
    fun remote(reported: Float): CastVolumeDraft =
        if (dragging) this else copy(value = clampVolume(reported))

    companion object {
        const val STEP = 0.05f

        fun clampVolume(v: Float): Float = v.coerceIn(0f, 1f)
    }
}

/**
 * Borrador de posición del control remoto (scrubber). Sin Compose: testeable en JVM.
 *
 * Mientras [scrubbing] es true y la duración es válida, se muestra [positionMs]
 * en lugar de la posición reportada por el TV.
 */
data class CastScrubDraft(
    val positionMs: Long = 0L,
    val scrubbing: Boolean = false,
) {
    /** Arrastre en curso hasta [ms]. */
    fun drag(ms: Long): CastScrubDraft = copy(positionMs = ms.coerceAtLeast(0L), scrubbing = true)

    /** Posición a mostrar: la del arrastre si es válido, si no la del TV. */
    fun shownMs(remoteMs: Long, durationMs: Long): Long =
        if (scrubbing && durationMs > 0L) positionMs else remoteMs

    /** Fin de arrastre: ms a buscar en el TV, o null si no hubo arrastre válido. */
    fun finish(durationMs: Long): Long? =
        if (scrubbing && durationMs > 0L) positionMs else null

    companion object {
        /** Fracción 0..1 para el deslizador. 0 si la duración no es válida. */
        fun fraction(ms: Long, durationMs: Long): Float =
            if (durationMs > 0L) (ms.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

        /** Milisegundos desde una fracción 0..1 del deslizador. */
        fun msFromFraction(fraction: Float, durationMs: Long): Long =
            (fraction * durationMs).toLong()
    }
}
