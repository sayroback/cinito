package org.cinito.online.ui.explore

import org.cinito.online.search.SearchLanguageFilter
import org.cinito.online.search.SearchSortOrder
import org.cinito.online.search.core.AutoPickMiss
import org.cinito.online.search.core.SearchEmptyReason

/** Mensaje del CTA "Reproducir" cuando la auto-selección no devuelve candidato. */
fun autoPickMissMessage(reason: AutoPickMiss): String = when (reason) {
    AutoPickMiss.NoResults -> "Aún no hay fuentes"
    AutoPickMiss.NotRelevantToTitle -> "Ninguna fuente coincide con el título"
    AutoPickMiss.EpisodeMismatch -> "No hay fuentes para este episodio"
    AutoPickMiss.NoLatinoSource -> "No hay fuentes en latino para esta búsqueda"
    AutoPickMiss.OnlyDead -> "Solo hay fuentes sin datos de vida"
    AutoPickMiss.OnlyCam -> "Solo hay copias de cine (CAM)"
}

/** Causa de lista vacía. No nombra filtros: describe el motivo real de [SearchEmptyReason]. */
fun emptySourcesMessage(reason: SearchEmptyReason?): String = when (reason) {
    null -> "Aún no hay fuentes"
    SearchEmptyReason.NoProviderEnabled -> "No hay proveedores activos para esta búsqueda"
    SearchEmptyReason.NoProviderForCategory -> "Ningún proveedor activo cubre esta categoría"
    SearchEmptyReason.NoProviderForLanguage -> "Ningún proveedor activo soporta este idioma"
    SearchEmptyReason.NoProviderForImdb -> "Esta búsqueda requiere IMDb y no hay ID resuelto"
    SearchEmptyReason.AllProvidersFailed -> "Todos los proveedores fallaron"
    SearchEmptyReason.NoHits -> "Hubo respuestas, pero ningún resultado pasó los filtros"
}

/** Ayuda bajo el menú de orden. Null cuando el agrupado por idioma no aplica. */
fun languageGroupingHint(languageFilter: SearchLanguageFilter, sortOrder: SearchSortOrder): String? =
    if (languageFilter == SearchLanguageFilter.PrioritizeLatino && sortOrder != SearchSortOrder.BestPlayability) {
        "Agrupado por idioma; orden dentro de cada grupo"
    } else {
        null
    }

/** Botón de reorden pendiente: cuántos resultados nuevos esperan fuera de la lista congelada. */
fun pendingReorderLabel(newCount: Int): String = when {
    newCount <= 0 -> "Aplicar reorden"
    newCount == 1 -> "1 nuevo · Aplicar reorden"
    else -> "$newCount nuevos · Aplicar reorden"
}
