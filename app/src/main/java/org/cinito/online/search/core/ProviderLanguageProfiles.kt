package org.cinito.online.search.core

import org.cinito.online.search.SearchLanguageFilter

/**
 * Perfil de idioma por proveedor y filtro. Fuente: auditoría en vivo de títulos reales (Mario Bros 2023).
 * - Sufijos: consultas de texto extra. "" = consulta base. Sin entrada para un filtro = comportamiento genérico
 *   de [org.cinito.online.search.SearchService.buildQueriesForProvider].
 * - Exclusiones: proveedores sin audio en español para ese filtro (sin latinos en la prueba).
 * Torrentio (IMDb) no usa texto: su filtro real es el clasificador. Torrents-CSV no acepta "Latino" (0 resultados).
 */
object ProviderLanguageProfiles {
    private val OnlyLatino = SearchLanguageFilter.OnlyLatino
    private val SpanishAll = SearchLanguageFilter.SpanishAll
    private val PrioritizeLatino = SearchLanguageFilter.PrioritizeLatino

    private val SUFFIXES: Map<String, Map<SearchLanguageFilter, List<String>>> = mapOf(
        // Prueba en vivo (Mario 2023, SolidTorrents / TheRarBG / Knaben): "lat" 7/7, "Latino" 3/3, "Castellano" 7/7.
        // "lat" y "Latino" se complementan (TheRarBG: 1 vs 3). "dual lat" es el marcador de Cinecalidad (Iron Man: Dual-Lat).
        // "multi" y "es" no se usan: no garantizan español (web: MULTi = varias pistas; ES = también inglés en [ES-EN]).
        "solidtorrents" to mapOf(OnlyLatino to listOf("Latino", "lat", "dual lat"), SpanishAll to listOf("Latino", "lat", "Castellano", "dual lat"), PrioritizeLatino to listOf("Latino", "")),
        "therarbg" to mapOf(OnlyLatino to listOf("Latino", "lat", "dual lat"), SpanishAll to listOf("Latino", "lat", "Castellano", "dual lat"), PrioritizeLatino to listOf("Latino", "")),
        "knaben" to mapOf(OnlyLatino to listOf("Latino", "lat", "dual lat"), SpanishAll to listOf("Latino", "lat", "Castellano", "dual lat"), PrioritizeLatino to listOf("Latino", "")),
        "bitsearch" to mapOf(OnlyLatino to listOf("Latino", "lat", "dual lat"), SpanishAll to listOf("Latino", "lat", "Castellano", "dual lat"), PrioritizeLatino to listOf("Latino", "")),
        // "Latino" da 0: no se usa. "Castellano" da 2 latinos en prueba.
        "torrentscsv" to mapOf(OnlyLatino to listOf(""), SpanishAll to listOf("", "Castellano"), PrioritizeLatino to listOf("")),
    )

    private val EXCLUDED: Map<String, Set<SearchLanguageFilter>> = mapOf(
        // Sin marcadores latinos en la prueba (YTS, Nyaa solo anime, IA, SubsPlease fansubs en inglés).
        "yts" to setOf(OnlyLatino, SpanishAll),
        "nyaa" to setOf(OnlyLatino, SpanishAll),
        "internetarchive" to setOf(OnlyLatino, SpanishAll),
        "subsplease" to setOf(OnlyLatino, SpanishAll),
    )

    /** true si el proveedor no debe consultarse con este filtro. */
    fun excluded(providerId: String, filter: SearchLanguageFilter): Boolean =
        EXCLUDED[providerId]?.contains(filter) == true

    /** Consultas para [base] con el sufijo de cada filtro; null = usar el comportamiento genérico. */
    fun queries(providerId: String, filter: SearchLanguageFilter, base: String): List<String>? {
        val suffixes = SUFFIXES[providerId]?.get(filter) ?: return null
        return suffixes.map { s -> if (s.isEmpty()) base else "$base $s" }.distinct()
    }
}
