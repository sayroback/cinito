package org.cinito.online.search.core

/**
 * Marcas de calidad de release derivadas del título. Fuente única: PlayabilityScorer y AutoPick
 * usan estas funciones; no duplicar regex en otros archivos.
 */
object ReleaseFlags {
    private val CAM_REGEX = Regex(
        """(?i)\b(hdcam|camrip|cam|hdts|telesync|telecine|workprint|wp|scr|screener|ts)\b""",
    )

    /** Grabación desde sala o pantalla (CAM/TS/SCR). */
    fun isCam(title: String): Boolean = CAM_REGEX.containsMatchIn(title)
}
