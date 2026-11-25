package org.cinito.online.ui.search

import org.cinito.online.search.ProviderFailure
import org.cinito.online.search.SearchCategory
import org.cinito.online.search.SearchLanguageFilter
import org.cinito.online.search.core.SearchEmptyReason

/**
 * Textos de lista vacía y de fallos parciales de la pestaña Buscar.
 * Funciones puras: sin Android ni Compose, testeables en JVM.
 */
object SearchEmptyMessages {

    const val NO_PROVIDER_FOR_LANGUAGE = "Ningún proveedor soporta este filtro de idioma."

    private const val MAX_FAILURES_SHOWN = 4
    private const val MAX_FAILURE_MESSAGE_CHARS = 60

    data class Message(val title: String, val detail: String? = null)

    /**
     * Causa efectiva. Si el coordinador no la informó: todos los proveedores fallaron
     * -> [SearchEmptyReason.AllProvidersFailed]; en otro caso -> [SearchEmptyReason.NoHits].
     */
    fun effectiveReason(
        explicit: SearchEmptyReason?,
        totalProviders: Int,
        failureCount: Int,
    ): SearchEmptyReason = explicit ?: if (totalProviders > 0 && failureCount >= totalProviders) {
        SearchEmptyReason.AllProvidersFailed
    } else {
        SearchEmptyReason.NoHits
    }

    fun forReason(
        reason: SearchEmptyReason,
        query: String,
        category: SearchCategory,
        languageFilter: SearchLanguageFilter,
        failures: List<ProviderFailure>,
        alternateTitle: String? = null,
    ): Message = when (reason) {
        SearchEmptyReason.NoProviderEnabled -> Message(
            title = "No hay motores de búsqueda activos.",
            detail = "Actívalos en Ajustes, sección Motores de búsqueda y Torznab.",
        )
        SearchEmptyReason.NoProviderForCategory -> Message(
            title = "Ningún motor activo cubre la categoría ${category.label}.",
            detail = "Cambia de categoría o activa otro motor en Ajustes.",
        )
        SearchEmptyReason.NoProviderForLanguage -> Message(
            title = NO_PROVIDER_FOR_LANGUAGE,
            detail = "Cambia el filtro de idioma para ver otras fuentes.",
        )
        SearchEmptyReason.NoProviderForImdb -> Message(
            title = "Esta búsqueda requiere IMDb y no hay ID resuelto.",
            detail = "Prueba con el título original o con el año.",
        )
        SearchEmptyReason.AllProvidersFailed -> Message(
            title = "Todas las fuentes fallaron.",
            detail = failures.takeIf { it.isNotEmpty() }?.let { failureDetail(it) },
        )
        SearchEmptyReason.NoHits -> Message(
            title = noHitsTitle(query, category, languageFilter, alternateTitle),
        )
    }

    /** Solo nombra el filtro cuando restringe resultados. "Latino primero" ordena, no filtra. */
    fun noHitsTitle(
        query: String,
        category: SearchCategory,
        languageFilter: SearchLanguageFilter,
        alternateTitle: String?,
    ): String {
        val scope = buildList {
            if (category != SearchCategory.All) add("en ${category.label}")
            if (languageFilter == SearchLanguageFilter.OnlyLatino ||
                languageFilter == SearchLanguageFilter.SpanishAll
            ) {
                add("con el filtro \"${languageFilter.label}\"")
            }
        }
        val suffix = if (scope.isEmpty()) "" else " " + scope.joinToString(" ")
        return "Sin resultados para \"$query\"${altNote(alternateTitle)}$suffix."
    }

    fun adultNoHits(query: String, alternateTitle: String?): String =
        "Sin resultados +18 para \"$query\"${altNote(alternateTitle)}. " +
            "Solo se consultaron fuentes compatibles con contenido +18."

    fun hiddenDeadMessage(count: Int): String =
        if (count == 1) "Se ocultó 1 resultado sin fuentes" else "Se ocultaron $count resultados sin fuentes"

    /** Banner de fallos parciales: hay resultados, pero algunos proveedores no respondieron. */
    fun partialFailuresBanner(failures: List<ProviderFailure>): String =
        "${failures.size} proveedor(es) no respondieron: ${failures.joinToString { it.providerName }}"

    fun failureDetail(failures: List<ProviderFailure>): String {
        val shown = failures.take(MAX_FAILURES_SHOWN).joinToString("; ") { failure ->
            if (failure.message.isBlank()) {
                failure.providerName
            } else {
                "${failure.providerName} (${failure.message.take(MAX_FAILURE_MESSAGE_CHARS)})"
            }
        }
        val rest = failures.size - MAX_FAILURES_SHOWN
        return if (rest > 0) "$shown; y $rest más." else "$shown."
    }

    private fun altNote(alternateTitle: String?): String =
        alternateTitle?.takeIf { it.isNotBlank() }?.let { " (ni como \"$it\")" }.orEmpty()
}
