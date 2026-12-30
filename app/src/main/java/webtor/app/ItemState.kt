package webtor.app

/**
 * Biblioteca v2 §4/§6/§8 — modelo de estado único y PURO (sin Android ni Compose).
 *
 * Genera, a partir de hechos, el indicador de cada canal (bytes / visionado / intención),
 * el `stateDescription` en español, el subtítulo, las etiquetas, las acciones de menú y
 * la etiqueta del botón principal. Tarjeta, lista, detalle, HUD y Cast consumen lo mismo.
 *
 * Los textos viven en [ItemStateText] (glosario cerrado de §6). Nada de «Archivo local»,
 * «Enviar a TV», «fuente» ni telemetría hacia TalkBack.
 */

/** Referencia al ítem: una descarga del motor o un video local reconocido en la carpeta. */
sealed interface ItemRef {
    val key: String

    data class Torrent(override val key: String) : ItemRef
    data class Local(override val key: String) : ItemRef
}

enum class ItemOrigin { CiniTo, Folder }

/** Canal «bytes». Un local siempre se normaliza a [Verified]: nunca tiene motor. */
enum class BytesPhase { None, Downloading, Paused, Error, Verified }

enum class Availability {
    Available,

    /** El archivo ya no está. */
    Missing,

    /** Se perdió el permiso de la carpeta. */
    NoAccess,
}

/** Canal «intención». Fijar implica Mi lista. */
enum class Intent { None, MyList, Pinned }

data class ItemFacts(
    val ref: ItemRef,
    val bytes: BytesPhase = BytesPhase.None,
    /** 0..100, solo con [BytesPhase.Downloading]/[BytesPhase.Paused]/[BytesPhase.Error]. */
    val downloadPercent: Int = 0,
    val sizeBytes: Long = 0L,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val watched: Boolean = false,
    val intent: Intent = Intent.None,
    /** Solo con [Intent.Pinned]: el enlace de la versión fijada ya no responde. */
    val pinDead: Boolean = false,
    val availability: Availability = Availability.Available,
    val castActive: Boolean = false,
    /** Reproduciéndose o transmitiéndose ahora (lease/sesión Cast). */
    val inUse: Boolean = false,
    /** Hay entrada en Historial (permite «Quitar del historial»). */
    val inHistory: Boolean = false,
) {
    /** El origen se deduce del ref: `Local` = carpeta, `Torrent` = CiniTo. */
    val origin: ItemOrigin
        get() = if (ref is ItemRef.Local) ItemOrigin.Folder else ItemOrigin.CiniTo

    /** Bytes efectivos: un local es siempre un archivo completo. */
    val effectiveBytes: BytesPhase
        get() = if (ref is ItemRef.Local) BytesPhase.Verified else bytes

    val effectiveIntent: Intent
        get() = intent
}

/** Disco ← bytes (arriba-izquierda del póster). */
enum class DiskIndicator { None, Downloading, Paused, Error, Done, Unavailable }

/** Barra/✓ ← visionado. ✓ reemplaza la barra. */
enum class WatchIndicator { None, Bar, Check }

/** Glifo de intención (subtítulo / toggles). */
enum class IntentGlyph { None, Bookmark, PushPin }

/** Icono lógico resumen, por prioridad: lo que más importa para actuar. */
enum class ItemIcon {
    Unavailable, DownloadError, DownloadPaused, Downloading, Downloaded,
    FromFolder, Pinned, MyList, None,
}

enum class MenuAction {
    Play, CastToTv, SearchData, SearchVersion, GrantFolderAccess,
    ToggleMyList, ToggleWatched, Details,
    RemoveFromHistory, RemoveFromLibrary, DeleteDownload,
}

/** R-A11Y-6: inmediata · reversible con Deshacer · irreversible. */
enum class ActionClass { Immediate, Reversible, Irreversible }

data class MenuEntry(
    val action: MenuAction,
    val label: String,
    /** Frase bajo la opción cuando la consecuencia importa; `null` si no hace falta. */
    val consequence: String? = null,
    val actionClass: ActionClass = ActionClass.Immediate,
    /** Destructiva: va al final, tras un separador. */
    val destructive: Boolean = false,
    /** La guarda de uso/Cast no deshabilita: anuncia la causa. */
    val blockedReason: String? = null,
)

data class ItemState(
    val facts: ItemFacts,
    val disk: DiskIndicator,
    val watch: WatchIndicator,
    val intentGlyph: IntentGlyph,
    val icon: ItemIcon,
    val stateDescription: String,
    val subtitle: String,
    val badges: List<String>,
    /** Atenuar SOLO el póster; el texto va a contraste pleno (R-A11Y-3). */
    val dimPoster: Boolean,
    val menu: List<MenuEntry>,
) {
    val menuActions: List<MenuAction> get() = menu.map { it.action }

    companion object {
        fun of(f: ItemFacts): ItemState {
            val isLocal = f.ref is ItemRef.Local
            val bytes = f.effectiveBytes
            val available = f.availability == Availability.Available
            val hasFile = bytes != BytesPhase.None

            val disk = when {
                !available && hasFile -> DiskIndicator.Unavailable
                bytes == BytesPhase.Downloading -> DiskIndicator.Downloading
                bytes == BytesPhase.Paused -> DiskIndicator.Paused
                bytes == BytesPhase.Error -> DiskIndicator.Error
                bytes == BytesPhase.Verified -> DiskIndicator.Done
                else -> DiskIndicator.None
            }
            val inProgress = !f.watched && f.positionMs > 0L && f.durationMs > 0L
            val watch = when {
                f.watched -> WatchIndicator.Check
                inProgress -> WatchIndicator.Bar
                else -> WatchIndicator.None
            }
            val glyph = when (f.intent) {
                Intent.Pinned -> IntentGlyph.PushPin
                Intent.MyList -> IntentGlyph.Bookmark
                Intent.None -> IntentGlyph.None
            }
            val icon = when {
                !available -> ItemIcon.Unavailable
                bytes == BytesPhase.Error -> ItemIcon.DownloadError
                bytes == BytesPhase.Paused -> ItemIcon.DownloadPaused
                bytes == BytesPhase.Downloading -> ItemIcon.Downloading
                bytes == BytesPhase.Verified && isLocal -> ItemIcon.FromFolder
                bytes == BytesPhase.Verified -> ItemIcon.Downloaded
                f.intent == Intent.Pinned -> ItemIcon.Pinned
                f.intent == Intent.MyList -> ItemIcon.MyList
                else -> ItemIcon.None
            }
            return ItemState(
                facts = f,
                disk = disk,
                watch = watch,
                intentGlyph = glyph,
                icon = icon,
                stateDescription = describe(f),
                subtitle = subtitle(f),
                badges = badges(f),
                dimPoster = !available,
                menu = menu(f),
            )
        }

        private fun percent(f: ItemFacts): Int =
            if (f.durationMs <= 0L) 0
            else (f.positionMs * 100L / f.durationMs).toInt().coerceIn(0, 100)

        private fun remainingMinutes(f: ItemFacts): Int =
            (((f.durationMs - f.positionMs).coerceAtLeast(0L) + 59_999L) / 60_000L)
                .toInt().coerceAtLeast(1)

        /** ≤3 partes, orden disponibilidad+origen → visto → intención. Sin símbolos ni telemetría. */
        internal fun describe(f: ItemFacts): String {
            val isLocal = f.ref is ItemRef.Local
            val bytes = f.effectiveBytes
            val parts = ArrayList<String>(3)

            // 1) Disponibilidad + origen.
            val first = when {
                f.availability == Availability.Missing -> ItemStateText.UNAVAILABLE_MISSING
                f.availability == Availability.NoAccess -> ItemStateText.UNAVAILABLE_NO_ACCESS
                bytes == BytesPhase.Verified && isLocal -> ItemStateText.DESC_LOCAL_AVAILABLE
                bytes == BytesPhase.Verified -> ItemStateText.DESC_DOWNLOADED_AVAILABLE
                bytes == BytesPhase.Downloading -> ItemStateText.descDownloading(f.downloadPercent)
                bytes == BytesPhase.Paused -> ItemStateText.descPaused(f.downloadPercent)
                bytes == BytesPhase.Error -> ItemStateText.DESC_DOWNLOAD_ERROR
                else -> null
            }
            if (first != null) parts += first

            // 2) Visionado.
            when {
                f.watched -> parts += ItemStateText.WATCHED
                f.positionMs > 0L && f.durationMs > 0L ->
                    parts += ItemStateText.watchedProgress(percent(f), remainingMinutes(f))
            }

            // 3) Intención (y uso). Una sola frase para no pasar de 3 partes.
            val intentText = when {
                f.intent == Intent.Pinned && f.pinDead -> ItemStateText.PIN_DEAD
                f.intent == Intent.Pinned -> ItemStateText.PINNED_VERSION
                f.intent == Intent.MyList -> ItemStateText.IN_MY_LIST
                else -> null
            }
            val third = listOfNotNull(intentText, if (f.inUse) ItemStateText.IN_USE else null)
                .joinToString(", ")
            if (third.isNotEmpty()) parts += third

            return parts.joinToString(". ")
        }

        internal fun subtitle(f: ItemFacts): String {
            val bytes = f.effectiveBytes
            val lead = when {
                f.ref is ItemRef.Local -> ItemStateText.ORIGIN_FOLDER
                bytes == BytesPhase.Verified -> ItemStateText.ORIGIN_CINITO
                bytes == BytesPhase.Downloading -> ItemStateText.DOWNLOADING
                bytes == BytesPhase.Paused -> ItemStateText.PAUSED
                bytes == BytesPhase.Error -> ItemStateText.DOWNLOAD_ERROR
                f.intent == Intent.Pinned -> ItemStateText.PINNED_VERSION_CAP
                f.intent == Intent.MyList -> ItemStateText.MY_LIST
                else -> ""
            }
            val size = if (f.sizeBytes > 0L) ItemStateText.formatSize(f.sizeBytes) else null
            return listOfNotNull(lead.ifEmpty { null }, size).joinToString(" · ")
        }

        /** Chips: «Descargado» solo con bytes reales (R-ID-7). */
        internal fun badges(f: ItemFacts): List<String> {
            val out = ArrayList<String>(4)
            val bytes = f.effectiveBytes
            if (f.availability != Availability.Available) out += ItemStateText.UNAVAILABLE
            if (bytes == BytesPhase.Verified) {
                out += if (f.ref is ItemRef.Local) ItemStateText.ON_THIS_PHONE else ItemStateText.DOWNLOADED
            }
            when (f.intent) {
                Intent.Pinned -> out += ItemStateText.PINNED_VERSION_CAP
                Intent.MyList -> out += ItemStateText.MY_LIST
                Intent.None -> Unit
            }
            if (f.watched) out += ItemStateText.WATCHED
            return out
        }

        internal fun menu(f: ItemFacts): List<MenuEntry> {
            val isLocal = f.ref is ItemRef.Local
            val bytes = f.effectiveBytes
            val available = f.availability == Availability.Available
            val hasFile = bytes != BytesPhase.None
            val inList = f.intent != Intent.None
            val safe = ArrayList<MenuEntry>(6)
            val destructive = ArrayList<MenuEntry>(2)

            val myList = MenuEntry(
                MenuAction.ToggleMyList,
                if (inList) ItemStateText.MENU_REMOVE_MY_LIST else ItemStateText.MY_LIST,
            )
            val blocked = if (f.inUse) ItemStateText.BLOCKED_IN_USE else null

            if (isLocal) {
                // Locales: Reproducir · Transmitir a TV · Buscar datos · Mi lista ─ Quitar de la biblioteca.
                // Nunca Descargar ni controles de motor ni Borrar.
                if (available) {
                    safe += MenuEntry(MenuAction.Play, ItemStateText.PLAY)
                    safe += MenuEntry(MenuAction.CastToTv, ItemStateText.CAST_TO_TV)
                } else if (f.availability == Availability.NoAccess) {
                    safe += MenuEntry(MenuAction.GrantFolderAccess, ItemStateText.GRANT_FOLDER_ACCESS)
                }
                safe += MenuEntry(MenuAction.SearchData, ItemStateText.SEARCH_DATA)
                safe += myList
                safe += MenuEntry(MenuAction.Details, ItemStateText.DETAILS)
                destructive += MenuEntry(
                    MenuAction.RemoveFromLibrary,
                    ItemStateText.REMOVE_FROM_LIBRARY,
                    consequence = ItemStateText.REMOVE_KEEPS_FILE,
                    actionClass = ActionClass.Reversible,
                    destructive = true,
                )
            } else {
                // Torrent: igual a v1 (Reproducir · Transmitir a TV · Mi lista · Visto · Detalles
                // ─ Quitar del historial · Borrar descarga), con «Buscar versión» si no hay bytes.
                if (hasFile && available) {
                    safe += MenuEntry(MenuAction.Play, ItemStateText.PLAY)
                    safe += MenuEntry(MenuAction.CastToTv, ItemStateText.CAST_TO_TV)
                } else if (!hasFile) {
                    safe += MenuEntry(MenuAction.SearchVersion, ItemStateText.SEARCH_VERSION)
                } else if (f.availability == Availability.NoAccess) {
                    safe += MenuEntry(MenuAction.GrantFolderAccess, ItemStateText.GRANT_FOLDER_ACCESS)
                }
                safe += myList
                if (hasFile) {
                    safe += MenuEntry(
                        MenuAction.ToggleWatched,
                        if (f.watched) ItemStateText.MENU_UNMARK_WATCHED else ItemStateText.MENU_MARK_WATCHED,
                    )
                }
                safe += MenuEntry(MenuAction.Details, ItemStateText.DETAILS)
                if (f.inHistory) {
                    destructive += MenuEntry(
                        MenuAction.RemoveFromHistory,
                        ItemStateText.REMOVE_FROM_HISTORY,
                        actionClass = ActionClass.Reversible,
                        destructive = true,
                    )
                }
                if (hasFile) {
                    destructive += MenuEntry(
                        MenuAction.DeleteDownload,
                        ItemStateText.DELETE_DOWNLOAD,
                        consequence = ItemStateText.DELETE_DOWNLOAD_CONSEQUENCE,
                        actionClass = ActionClass.Irreversible,
                        destructive = true,
                        blockedReason = blocked,
                    )
                }
            }
            return safe + destructive
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Botón principal de título (§6): destino y costo; precedencia teléfono > fijada > última > buscar.
// ---------------------------------------------------------------------------------------------

enum class PrimaryKind { PlayOnPhone, PlayPinned, PlayLast, SearchVersion }

data class PrimaryAction(
    val kind: PrimaryKind,
    val label: String,
    /** `onClickLabel` de accesibilidad: dice el destino (R-A11Y-10 / T13). */
    val onClickLabel: String,
)

data class TitlePlayFacts(
    /** Hay copia completa y accesible en el teléfono (descargada o de la carpeta). */
    val hasPhoneCopy: Boolean = false,
    val hasPinned: Boolean = false,
    val pinDead: Boolean = false,
    /** Calidad de la versión fijada, p. ej. «1080p». */
    val pinnedQuality: String? = null,
    val hasLastSource: Boolean = false,
    val lastSourceQuality: String? = null,
    val castActive: Boolean = false,
)

object PrimaryActionResolver {
    fun resolve(t: TitlePlayFacts): PrimaryAction {
        val kind = when {
            t.hasPhoneCopy -> PrimaryKind.PlayOnPhone
            t.hasPinned && !t.pinDead -> PrimaryKind.PlayPinned
            t.hasLastSource -> PrimaryKind.PlayLast
            else -> PrimaryKind.SearchVersion
        }
        if (kind == PrimaryKind.SearchVersion) {
            return PrimaryAction(kind, ItemStateText.SEARCH_VERSION, ItemStateText.SEARCH_VERSION)
        }
        if (t.castActive) {
            return PrimaryAction(kind, ItemStateText.PLAY_ON_TV, ItemStateText.CLICK_ON_TV)
        }
        return when (kind) {
            PrimaryKind.PlayOnPhone ->
                PrimaryAction(kind, ItemStateText.PLAY, ItemStateText.CLICK_FROM_PHONE)
            PrimaryKind.PlayPinned ->
                PrimaryAction(kind, ItemStateText.playOnline(t.pinnedQuality), ItemStateText.CLICK_ONLINE)
            else ->
                PrimaryAction(kind, ItemStateText.playOnline(t.lastSourceQuality), ItemStateText.CLICK_ONLINE)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Varias copias del mismo título: progreso > pin > más reciente; sin criterio → selector.
// ---------------------------------------------------------------------------------------------

data class CopyCandidate(
    val key: String,
    val progressMs: Long = 0L,
    val isPinned: Boolean = false,
    val updatedAt: Long = 0L,
)

sealed interface CopyChoice {
    object None : CopyChoice
    data class Winner(val copy: CopyCandidate) : CopyChoice

    /** Empate total: mostrar selector. */
    data class Ambiguous(val tied: List<CopyCandidate>) : CopyChoice
}

object CopyResolver {
    private val order = compareBy<CopyCandidate>({ it.progressMs }, { it.isPinned }, { it.updatedAt })

    fun choose(copies: List<CopyCandidate>): CopyChoice {
        if (copies.isEmpty()) return CopyChoice.None
        if (copies.size == 1) return CopyChoice.Winner(copies[0])
        val sorted = copies.sortedWith(order.reversed())
        val top = sorted[0]
        val tied = sorted.takeWhile { order.compare(it, top) == 0 }
        return if (tied.size == 1) CopyChoice.Winner(top) else CopyChoice.Ambiguous(tied)
    }
}

// ---------------------------------------------------------------------------------------------
// Glosario cerrado (§6). Único lugar de textos de estado; migrar a strings.xml queda al integrador.
// ---------------------------------------------------------------------------------------------

object ItemStateText {
    const val PLAY = "Reproducir"
    const val PLAY_ON_TV = "Reproducir en TV"
    const val CAST_TO_TV = "Transmitir a TV"
    const val SEARCH_DATA = "Buscar datos"
    const val SEARCH_VERSION = "Buscar versión"
    const val MY_LIST = "Mi lista"
    const val MENU_REMOVE_MY_LIST = "Quitar de Mi lista"
    const val MENU_MARK_WATCHED = "Marcar como visto"
    const val MENU_UNMARK_WATCHED = "Marcar como no visto"
    const val DETAILS = "Detalles"
    const val REMOVE_FROM_HISTORY = "Quitar del historial"
    const val REMOVE_FROM_LIBRARY = "Quitar de la biblioteca"
    const val REMOVE_KEEPS_FILE = "El archivo sigue en tu teléfono"
    const val DELETE_DOWNLOAD = "Borrar descarga"
    const val DELETE_DOWNLOAD_CONSEQUENCE = "Se borra del teléfono. No se puede deshacer."
    const val GRANT_FOLDER_ACCESS = "Dar acceso a la carpeta"
    const val BLOCKED_IN_USE = "En uso: se está reproduciendo o transmitiendo"

    const val PINNED_VERSION = "versión fijada"
    const val PINNED_VERSION_CAP = "Versión fijada"
    const val PIN_DEAD = "Esta versión ya no responde · Buscar otra"
    const val IN_MY_LIST = "en Mi lista"
    const val IN_USE = "en uso"

    const val ON_THIS_PHONE = "En este teléfono"
    const val DOWNLOADED = "Descargado"
    const val WATCHED = "Visto"
    const val UNAVAILABLE = "No disponible"
    const val UNAVAILABLE_MISSING = "No disponible, falta el archivo"
    const val UNAVAILABLE_NO_ACCESS = "No disponible, sin acceso a la carpeta"

    const val ORIGIN_CINITO = "Descargado en CiniTo"
    const val ORIGIN_FOLDER = "De tu carpeta"
    const val DOWNLOADING = "Descargando"
    const val PAUSED = "Descarga en pausa"
    const val DOWNLOAD_ERROR = "Error en la descarga"

    const val DESC_LOCAL_AVAILABLE = "De tu carpeta, disponible sin conexión"
    const val DESC_DOWNLOADED_AVAILABLE = "Descargado con CiniTo, disponible sin conexión"
    const val DESC_DOWNLOAD_ERROR = "Error en la descarga"

    const val CLICK_FROM_PHONE = "Reproducir desde el teléfono"
    const val CLICK_ONLINE = "Reproducir por internet"
    const val CLICK_ON_TV = "Reproducir en la TV"

    fun descDownloading(p: Int) = "Descargando con CiniTo, ${p.coerceIn(0, 100)} %"
    fun descPaused(p: Int) = "Descarga en pausa, ${p.coerceIn(0, 100)} %"

    fun watchedProgress(percent: Int, minutesLeft: Int): String {
        val m = if (minutesLeft == 1) "queda 1 minuto" else "quedan $minutesLeft minutos"
        return "Visto al $percent %, $m"
    }

    /** «Reproducir · 1080p, por internet» / «Reproducir · por internet». */
    fun playOnline(quality: String?): String =
        if (quality.isNullOrBlank()) "Reproducir · por internet" else "Reproducir · $quality, por internet"

    /** Tamaño con coma decimal, sin depender del locale del JVM. */
    fun formatSize(bytes: Long): String {
        val kb = 1024.0
        val b = bytes.toDouble()
        return when {
            b >= kb * kb * kb -> "${oneDecimal(b / (kb * kb * kb))} GB"
            b >= kb * kb -> "${(b / (kb * kb)).toLong()} MB"
            b >= kb -> "${(b / kb).toLong()} KB"
            else -> "$bytes B"
        }
    }

    private fun oneDecimal(v: Double): String {
        val tenths = Math.round(v * 10.0)
        return "${tenths / 10},${tenths % 10}"
    }

    /** Términos vetados en cualquier texto de UI de este módulo. */
    val FORBIDDEN: List<String> = listOf(
        "Archivo local", "Encontrado", "Enviar a TV", "Direct Play", "En tu biblioteca",
        "fuente", "Fuente", "infohash", "seeders", "torrent",
    )
}
