package org.cinito.online.search.core

import org.cinito.online.search.SearchCategory
import org.cinito.online.search.SearchLanguageFilter
import org.cinito.online.search.SearchSortOrder

/**
 * Petición semántica de búsqueda. Única forma en que UI, explorador, biblioteca y
 * auto-selección describen una búsqueda. Inmutable. Fuentes y credenciales no viven aquí.
 */
data class SearchRequest(
    val query: String,
    val category: SearchCategory = SearchCategory.All,
    val sortOrder: SearchSortOrder = SearchSortOrder.BestPlayability,
    val languageFilter: SearchLanguageFilter = SearchLanguageFilter.PrioritizeLatino,
    val alternateQuery: String? = null,
    val imdbId: String? = null,
    val year: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    /** Duración esperada del título; alimenta PlayabilityContext en ambos flujos (paridad P1). */
    val expectedDurationMinutes: Int? = null,
    val skipTitleResolution: Boolean = false,
    val broadGeneralSearch: Boolean = false,
    val hideAdultContent: Boolean = true,
    val adultOnly: Boolean = false,
    val disabledAdultProviderIds: Set<String> = emptySet(),
    /**
     * Búsqueda literal: el texto tal cual, sin sufijos de idioma, sin filtro de idioma enviado a
     * los proveedores ni aplicado localmente (el orden elegido sí se aplica).
     */
    val rawServerQuery: Boolean = false,
)
