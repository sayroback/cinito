package org.cinito.online.search.core

import org.cinito.online.metadata.AudioLanguageTag
import org.cinito.online.search.SearchLanguageFilter
import org.cinito.online.search.SwarmProbeResult
import org.cinito.online.search.TorrentSearchResult

/**
 * Reglas puras de idioma: compuerta de confianza, aceptación por filtro, prioridad de tiers
 * y evidencia de pista real. Es la única fuente que decide aceptación o prioridad de idioma.
 * Sin dependencias de Android, red ni UI.
 */
object LanguageRules {
    /** Por debajo de este umbral, una etiqueta de audio ambigua pasa a [AudioLanguageTag.Unknown]. */
    const val AUDIO_CONFIDENCE_THRESHOLD = 0.95

    private val AUDIO_TAGS = setOf(
        AudioLanguageTag.Latino,
        AudioLanguageTag.Castellano,
        AudioLanguageTag.SpanishGeneric,
    )

    fun gate(tag: AudioLanguageTag, confidence: Double): AudioLanguageTag =
        if (tag in AUDIO_TAGS && confidence < AUDIO_CONFIDENCE_THRESHOLD) AudioLanguageTag.Unknown else tag

    /**
     * Aceptación por filtro.
     * - OnlyLatino: audio latino o español genérico (decisión de producto §8.1). Subtítulos no cuentan.
     * - SpanishAll: audio latino, castellano o español genérico. Subtítulos no cuentan.
     * - PrioritizeLatino / AllLanguages: todo; PrioritizeLatino solo agrupa por [tier].
     */
    fun accepts(filter: SearchLanguageFilter, tag: AudioLanguageTag): Boolean = when (filter) {
        SearchLanguageFilter.OnlyLatino -> tag == AudioLanguageTag.Latino ||
            tag == AudioLanguageTag.SpanishGeneric
        SearchLanguageFilter.SpanishAll -> tag == AudioLanguageTag.Latino ||
            tag == AudioLanguageTag.Castellano ||
            tag == AudioLanguageTag.SpanishGeneric
        SearchLanguageFilter.PrioritizeLatino, SearchLanguageFilter.AllLanguages -> true
    }

    /** Menor número = mayor prioridad. Latino > Castellano > Español genérico > Sub > Sin idioma > VO. */
    fun tier(tag: AudioLanguageTag): Int = when (tag) {
        AudioLanguageTag.Latino -> 0
        AudioLanguageTag.Castellano -> 1
        AudioLanguageTag.SpanishGeneric -> 2
        AudioLanguageTag.SubSpanish -> 3
        AudioLanguageTag.Unknown -> 4
        AudioLanguageTag.Other -> 5
    }

    /** Evidencia que marca un Latino confirmado por pista real del contenedor (no por título). */
    const val EVIDENCE_VERIFIED_LATINO = "pista verificada: latino"

    /**
     * Prioridad de orden: el Latino confirmado por probe va antes que cualquier otra etiqueta,
     * incluido el Latino solo por título. El resto conserva [tier].
     */
    fun rank(result: TorrentSearchResult): Int =
        if (result.languageTag == AudioLanguageTag.Latino &&
            result.languageEvidence == EVIDENCE_VERIFIED_LATINO
        ) {
            CONFIRMED_LATINO_RANK
        } else {
            tier(result.languageTag)
        }

    private const val CONFIRMED_LATINO_RANK = -1

    /**
     * Una pista de audio verificada por probe sube la evidencia del resultado (confianza 1,0).
     * Nunca la baja: sin verificación se conserva la etiqueta de título/metadatos.
     */
    fun withVerifiedAudio(result: TorrentSearchResult, probe: SwarmProbeResult?): TorrentSearchResult {
        if (probe == null) return result
        return when {
            probe.hasVerifiedLatinoAudio && result.languageEvidence != EVIDENCE_VERIFIED_LATINO ->
                result.copy(
                    languageTag = AudioLanguageTag.Latino,
                    languageConfidence = 1.0,
                    languageEvidence = EVIDENCE_VERIFIED_LATINO,
                )
            probe.hasVerifiedSpanishAudio && result.languageTag in UPGRADABLE_TO_SPANISH ->
                result.copy(
                    languageTag = AudioLanguageTag.SpanishGeneric,
                    languageConfidence = 1.0,
                    languageEvidence = "pista verificada: español",
                )
            else -> result
        }
    }

    private val UPGRADABLE_TO_SPANISH = setOf(
        AudioLanguageTag.Unknown,
        AudioLanguageTag.Other,
        AudioLanguageTag.SubSpanish,
    )
}
