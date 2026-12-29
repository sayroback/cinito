package org.cinito.online.player

import kotlinx.coroutines.CancellationException
import webtor.app.DownloadEntry
import webtor.app.PlaybackItem
import webtor.app.PlaybackProvider
import webtor.app.SavedFile

/**
 * Guarda best-effort para persistir progreso de reproducción desde bucles periódicos o cierre.
 * Re-lanza `CancellationException` (invariante AGENTS.md §3.7) y requiere un manejador explícito
 * `onError` para que nunca se traguen fallos sin registro de diagnóstico.
 */
object PlaybackBookmarkRecorder {
    inline fun recordBestEffort(
        onError: (Throwable) -> Unit,
        block: () -> Unit,
    ) {
        try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            onError(t)
        }
    }
}

/**
 * Resolución única de un `SavedFile` a partir de un `PlaybackItem` de playlist.
 * Compartida por cambio de episodio local, cambio de episodio en Cast y listas de episodios.
 */
object EpisodeFileResolver {
    fun findFile(
        entry: DownloadEntry?,
        item: PlaybackItem,
        bookmarkUris: Map<String, String> = emptyMap(),
        uriForFile: (DownloadEntry, SavedFile) -> String = { e, f -> PlaybackProvider.uriFor(e, f).toString() },
    ): SavedFile? {
        if (entry == null) return null
        val targetBookmarkUri = bookmarkUris[item.uri] ?: item.uri
        return entry.files.find {
            uriForFile(entry, it) == targetBookmarkUri
        } ?: entry.files.find { it.name == item.name }
    }
}

/**
 * Helpers puros compartidos entre reproducción local y Cast para subtítulos y temporización.
 */
object PlaybackSessionHelpers {
    const val MIN_DISCOVERY_FLOOR_MS: Long = 2_500L

    /** Añade un subtítulo local evitando duplicados por URI. */
    fun withAttachedSubtitle(
        existing: List<PlaybackItem>,
        item: PlaybackItem,
    ): List<PlaybackItem> =
        if (existing.any { it.uri == item.uri }) existing else existing + item

    /** Milisegundos restantes para cumplir el piso mínimo de escaneo Cast al cerrar la hoja. */
    fun remainingDiscoveryFloorMs(
        startedAtMs: Long,
        nowMs: Long,
        floorMs: Long = MIN_DISCOVERY_FLOOR_MS,
    ): Long {
        if (startedAtMs <= 0L) return 0L
        val elapsed = (nowMs - startedAtMs).coerceAtLeast(0L)
        return (floorMs - elapsed).coerceAtLeast(0L)
    }
}
