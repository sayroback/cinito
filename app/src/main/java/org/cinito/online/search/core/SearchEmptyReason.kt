package org.cinito.online.search.core

/** Causa visible de una lista vacía. Reemplaza el "Sin resultados" genérico. */
enum class SearchEmptyReason {
    /** Ningún proveedor habilitado para esta búsqueda. */
    NoProviderEnabled,
    /** Ningún proveedor soporta la categoría pedida. */
    NoProviderForCategory,
    /** El filtro de idioma excluye todos los proveedores (p. ej. OnlyLatino sin soporte no inglés). */
    NoProviderForLanguage,
    /** Requiere búsqueda por IMDb y no hay ID resuelto. */
    NoProviderForImdb,
    /** Todos los proveedores consultados fallaron. */
    AllProvidersFailed,
    /** Hubo respuestas, pero ningún resultado pasó los filtros. */
    NoHits,
}
