package org.cinito.online.player

import org.cinito.online.metadata.AudioLanguageTag

/**
 * Dueño único de las etiquetas de pista (audio y subtítulo) usadas por el reproductor,
 * la sonda de contenedor y el cast. La equivalencia de idiomas vive en [TrackLanguageFormatter].
 */
object TrackLabels {
    private const val PROBE_SEPARATOR = " · "
    private const val PLAYER_TITLE_SEPARATOR = " — "

    /** Nombre regional visible para pistas españolas; null cuando el idioma debe derivarse del código. */
    fun regionalLanguageName(regionTag: AudioLanguageTag): String? = when (regionTag) {
        AudioLanguageTag.Latino -> "Español Latino"
        AudioLanguageTag.Castellano -> "Castellano"
        AudioLanguageTag.SpanishGeneric -> "Español"
        AudioLanguageTag.SubSpanish, AudioLanguageTag.Other, AudioLanguageTag.Unknown -> null
    }

    /** Etiqueta de pista de la sonda: "idioma · nombre · códec", omitiendo partes vacías o repetidas. */
    fun probeLabel(languageName: String, name: String?, codec: String?): String =
        listOfNotNull(
            languageName,
            name?.takeIf { it.isNotBlank() && !it.equals(languageName, ignoreCase = true) },
            codec?.takeIf { it.isNotBlank() },
        ).joinToString(PROBE_SEPARATOR)

    /** Etiqueta de subtítulo embebido de la sonda; cae a "Subtítulo N" si no hay texto. */
    fun probeSubtitleLabel(displayLabel: String, index: Int): String =
        displayLabel.takeIf { it.isNotBlank() } ?: "Subtítulo ${index + 1}"

    /** Etiqueta de audio del reproductor: "idioma — título", con el título solo si aporta. */
    fun playerAudioLabel(languageCode: String?, title: String?): String {
        val languageName = TrackLanguageFormatter.formatLanguage(languageCode)
        val titlePart = title?.takeIf { it.isNotBlank() && !it.equals(languageName, ignoreCase = true) }
        return listOfNotNull(languageName, titlePart).joinToString(PLAYER_TITLE_SEPARATOR)
    }

    /** Etiqueta de subtítulo embebido del reproductor; [index] es la posición entre subtítulos mostrados. */
    fun playerSubtitleLabel(languageCode: String?, title: String?, index: Int): String {
        val languageName = TrackLanguageFormatter.formatLanguage(languageCode)
        val label = title?.takeIf { it.isNotBlank() }
        return when {
            label != null && languageCode != null && !label.equals(languageName, ignoreCase = true) ->
                "$languageName$PLAYER_TITLE_SEPARATOR$label"
            label != null -> label
            languageCode != null -> languageName
            else -> "Subtítulo ${index + 1}"
        }
    }

    /** Etiqueta de audio reportada por el receptor de cast: nombre, o idioma, o "Pista N". */
    fun receiverAudioLabel(name: String?, languageCode: String?, index: Int): String =
        name?.takeIf { it.isNotBlank() }
            ?: languageCode?.let(TrackLanguageFormatter::formatLanguage)
            ?: "Pista ${index + 1}"
}
