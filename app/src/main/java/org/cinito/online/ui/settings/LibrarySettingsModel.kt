package org.cinito.online.ui.settings

import webtor.app.local.LocalFolderStatus
import webtor.app.local.LocalScanUi

/**
 * Pure copy and state mapping of the «Biblioteca y carpeta» card in Ajustes
 * (docs/LIBRARY_FLOW_V2.md §5–§7, 08-security R-SEC-8/9/10). Kept free of Compose so JVM tests cover it.
 */
internal object LibrarySettingsModel {
    const val CARD_TITLE = "Biblioteca y carpeta"

    /** Permission copy updated for phase 2 («Borrar archivo» exists only from Detalle on explicit request). */
    const val FOLDER_PERMISSION_COPY =
        "Aquí guarda CiniTo tus descargas y reconoce tus videos. No mueve tus archivos y solo borra uno si tú lo pides."

    const val EXTRA_FOLDERS_TITLE = "Carpetas adicionales (solo lectura)"
    const val EXTRA_FOLDERS_NOTE =
        "CiniTo solo lee estas carpetas para reconocer videos: no guarda descargas ni borra nada ahí."
    const val ADD_EXTRA_FOLDER = "Agregar carpeta"
    const val REMOVE_EXTRA_FOLDER = "Quitar"

    const val PICK_FILES_TITLE = "Elegir videos sueltos"
    const val PICK_FILES_ACTION = "Elegir videos"

    const val PIN_MODE_TITLE = "Al fijar una versión"
    const val PIN_MODE_NOTE =
        "Elige si «Fijar versión» guarda esa release exacta (con respaldo similar si muere) o cualquier versión de calidad e idioma similares."

    const val BACKUP_PINS_TITLE = "Incluir versiones fijadas en el backup"
    const val BACKUP_PINS_NOTE =
        "Los enlaces magnet de tus versiones fijadas viajan al backup en la nube de Android, " +
            "y así vuelven al reinstalar. Detalles en PRIVACY.md."

    const val LOCAL_LOOKUP_TITLE = "Identificar mis videos con internet"
    const val LOCAL_LOOKUP_NOTE_OFF =
        "Apagado: tus videos se identifican en el teléfono y no se envía nada."
    const val LOCAL_LOOKUP_NOTE_ON =
        "Para buscar el póster, CiniTo envía el nombre limpio del video (p. ej. “Matrix”) a JustWatch, " +
            "Cinemeta, TVmaze o TMDB, y tu IP. No envía carpetas ni el archivo."

    const val VOLUME_WARNING =
        "Elegiste todo el almacenamiento. Buscar aquí también incluye fotos y videos de la cámara y de mensajería."
    const val VOLUME_CONFIRM = "Buscar aquí de todos modos"

    const val SCAN_NOW = "Buscar videos ahora"
    const val SCANNING = "Buscando videos…"
    const val RESTORE = "Restaurar"

    const val STATE_ON = "Activado"
    const val STATE_OFF = "Desactivado"

    fun switchState(checked: Boolean): String = if (checked) STATE_ON else STATE_OFF

    fun localLookupNote(enabled: Boolean): String = if (enabled) LOCAL_LOOKUP_NOTE_ON else LOCAL_LOOKUP_NOTE_OFF

    /** «Videos quitados (N) · Restaurar». */
    fun hiddenTitle(count: Int): String = "Videos quitados ($count) · Restaurar"

    fun hiddenSupporting(count: Int): String =
        if (count == 0) "Nada quitado. Lo que quites de «En este teléfono» aparece aquí; los archivos no se tocan."
        else "Los archivos siguen en tu teléfono. Restaura el video para verlo otra vez en la biblioteca."

    fun folderStatus(status: LocalFolderStatus): String = when (status) {
        LocalFolderStatus.NoFolder -> "Sin carpeta elegida: CiniTo no reconoce tus videos."
        LocalFolderStatus.NeedsVolumeAck -> "Falta tu confirmación para buscar en todo el almacenamiento."
        LocalFolderStatus.Ready -> "Carpeta lista."
        LocalFolderStatus.PermissionLost -> "CiniTo perdió el acceso a la carpeta. Elígela de nuevo."
        LocalFolderStatus.Unavailable -> "La carpeta no está disponible ahora."
    }

    fun needsVolumeConfirmation(scan: LocalScanUi): Boolean = scan.folder == LocalFolderStatus.NeedsVolumeAck

    /** «Último escaneo: hace 3 min». [nowMs] is injected so the text is testable. */
    fun lastScan(scan: LocalScanUi, nowMs: Long): String {
        if (scan.scanning) return SCANNING
        if (scan.lastScanAt <= 0L) return "Aún no se ha buscado."
        val minutes = ((nowMs - scan.lastScanAt).coerceAtLeast(0L)) / 60_000L
        val ago = when {
            minutes < 1L -> "hace menos de 1 min"
            minutes < 60L -> "hace $minutes min"
            minutes < 24L * 60L -> "hace ${minutes / 60L} h"
            else -> "hace ${minutes / (24L * 60L)} d"
        }
        val tail = if (scan.partial) " · la lista puede estar incompleta" else ""
        return "Último escaneo: $ago$tail"
    }

    /** Scan button is idle-only; the other folder states still allow it except when no folder exists. */
    fun canScan(scan: LocalScanUi): Boolean =
        !scan.scanning && scan.folder != LocalFolderStatus.NoFolder && !needsVolumeConfirmation(scan)
}
