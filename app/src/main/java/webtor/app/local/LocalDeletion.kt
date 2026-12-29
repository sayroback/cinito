package webtor.app.local

import webtor.app.formatBytes

/**
 * «Borrar archivo» of a video the user already had (fase 2, docs/LIBRARY_FLOW_V2.md §7).
 *
 * The rules are all here, pure and JVM-tested; `LibrarySession` only feeds the facts and the only code that
 * can touch a provider is the injected [LocalFileDeleter]. Never reachable from bulk deletion:
 * `deleteBatch`, `confirmClearAll` and the startup sweep work on `library`, which never holds a local.
 * Identity is exact, `(authority, documentId)` plus the re-derived `lf:` key: never a path prefix (R-SEC-1/2/6).
 */

/** What is using the file right now. Anything but [None] blocks the delete and is announced. */
enum class LocalUse { None, Player, Cast }

enum class LocalDeleteBlock {
    /** The key is not a local key, or the video is not in the persisted index. */
    NotFound,
    /** Persisted record does not match its own key, root is gone, or the document is a tree/volume root. */
    NotAllowed,
    /** Hidden or not visible: only a video shown in «En este teléfono» has a Detalle to delete from. */
    NotVisible,
    /** The last complete scan did not find it. */
    Stale,
    /** The folder is unreachable (permission lost, volume missing). */
    Unreachable,
    /** A CiniTo download owns this file: it is erased from Descargas, not from here. */
    Claimed,
    InUsePlayer,
    InUseCast,
}

data class LocalDeleteTarget(
    val key: String,
    /** Document URI handed to the deleter. */
    val uri: String,
    val authority: String,
    val docId: String,
    val name: String,
    val sizeBytes: Long,
    val folderName: String?,
    val isPicked: Boolean,
    /** Tree the document lives in, null for a picked file. */
    val rootId: String?,
)

sealed interface LocalDeletePlan {
    data class Allowed(val target: LocalDeleteTarget) : LocalDeletePlan
    data class Blocked(val reason: LocalDeleteBlock) : LocalDeletePlan
}

/**
 * Decides whether [key] may be deleted right now. [visibleKeys] are the keys shown in «En este teléfono»
 * (hidden, claimed and stale ones are not). [unreachableRoots] come from the last scan.
 */
fun planLocalDelete(
    key: String,
    states: List<LocalVideoState>,
    roots: List<LocalRoot>,
    claims: LocalClaims,
    visibleKeys: Set<String>,
    unreachableRoots: Set<String>,
    folderName: String?,
    use: LocalUse,
): LocalDeletePlan {
    if (!isLocalKey(key)) return LocalDeletePlan.Blocked(LocalDeleteBlock.NotFound)
    val s = states.firstOrNull { it.key == key } ?: return LocalDeletePlan.Blocked(LocalDeleteBlock.NotFound)
    // The record must be the document its key names: a corrupted or forged state is never deleted.
    if (localKey(s.authority, s.docId, s.size) != key) return LocalDeletePlan.Blocked(LocalDeleteBlock.NotAllowed)
    if (s.docId.isBlank() || s.docId.endsWith(":")) return LocalDeletePlan.Blocked(LocalDeleteBlock.NotAllowed)
    if (!LocalFolderScanner.isScannableAuthority(s.authority)) return LocalDeletePlan.Blocked(LocalDeleteBlock.NotAllowed)
    if (s.hidden || key !in visibleKeys) return LocalDeletePlan.Blocked(LocalDeleteBlock.NotVisible)
    if (s.isStale) return LocalDeletePlan.Blocked(LocalDeleteBlock.Stale)

    val uri: String
    val rootId: String?
    if (s.isPicked) {
        val ref = parseDocRef(s.fileUri.orEmpty())
        if (ref == null || ref != DocRef(s.authority, s.docId)) return LocalDeletePlan.Blocked(LocalDeleteBlock.NotAllowed)
        uri = s.fileUri.orEmpty()
        rootId = null
    } else {
        val root = roots.firstOrNull { it.id == s.rootId } ?: return LocalDeletePlan.Blocked(LocalDeleteBlock.NotAllowed)
        if (root.authority != s.authority || s.docId == root.treeDocId) {
            return LocalDeletePlan.Blocked(LocalDeleteBlock.NotAllowed)
        }
        if (s.rootId in unreachableRoots) return LocalDeletePlan.Blocked(LocalDeleteBlock.Unreachable)
        uri = localDocumentUri(root, s.docId)
        rootId = root.id
    }
    val asVideo = LocalVideo(
        key = key, rootId = s.rootId, authority = s.authority, docId = s.docId, name = s.name, size = s.size,
        lastModified = 0L, mimeType = null, ancestorDocIds = emptyList(), ancestorNames = emptyList(),
    )
    if (claims.isClaimed(asVideo)) return LocalDeletePlan.Blocked(LocalDeleteBlock.Claimed)
    when (use) {
        LocalUse.Player -> return LocalDeletePlan.Blocked(LocalDeleteBlock.InUsePlayer)
        LocalUse.Cast -> return LocalDeletePlan.Blocked(LocalDeleteBlock.InUseCast)
        LocalUse.None -> Unit
    }
    return LocalDeletePlan.Allowed(
        LocalDeleteTarget(
            key = key, uri = uri, authority = s.authority, docId = s.docId, name = s.name, sizeBytes = s.size,
            folderName = folderName, isPicked = s.isPicked, rootId = rootId,
        ),
    )
}

/** Result of asking the provider to delete one document. */
sealed interface LocalDeleteOutcome {
    object Deleted : LocalDeleteOutcome
    /** Already gone: the state is cleaned all the same. */
    object AlreadyGone : LocalDeleteOutcome
    /** The provider reports another size than the one recorded: a different file now sits there. */
    object Changed : LocalDeleteOutcome
    /** No write grant (extra folders and picked files are read-only) or the provider refuses. */
    object NoPermission : LocalDeleteOutcome
    object Failed : LocalDeleteOutcome
}

/**
 * The only way to delete a document. The Android implementation lives in `SafLocalFileDeleter`; the scanner
 * never receives one (R-SEC-4).
 */
fun interface LocalFileDeleter {
    /** Must verify [expectedSize] against the provider before deleting. Must rethrow cancellation. */
    fun delete(target: LocalDeleteTarget, expectedSize: Long): LocalDeleteOutcome
}

/** Copy and shape of the confirmation dialog (R-A11Y-7). Texts are the closed glossary of §6. */
data class LocalDeleteDialogModel(
    val title: String,
    val fileName: String,
    val sizeText: String,
    val folderText: String,
    val notDownloadedByCiniTo: String,
    val irreversible: String,
    val confirmLabel: String,
    val cancelLabel: String,
) {
    /** One paragraph for TalkBack and the dialog body. */
    val body: String get() = "$fileName · $sizeText · $folderText. $notDownloadedByCiniTo $irreversible"
}

object LocalDeleteCopy {
    const val ACTION = "Borrar archivo"
    const val CANCEL = "Cancelar"
    const val NOT_DOWNLOADED = "CiniTo no descargó este archivo: ya estaba en tu teléfono."
    const val IRREVERSIBLE = "Se borra del almacenamiento y no se puede deshacer."
    const val UNKNOWN_FOLDER = "carpeta desconocida"
    const val PICKED_FOLDER = "archivo elegido, carpeta desconocida"

    fun dialog(t: LocalDeleteTarget): LocalDeleteDialogModel {
        val folder = when {
            t.isPicked -> PICKED_FOLDER
            t.folderName.isNullOrBlank() -> UNKNOWN_FOLDER
            else -> t.folderName.orEmpty()
        }
        return LocalDeleteDialogModel(
            title = "¿Borrar “${t.name}”?",
            fileName = t.name,
            sizeText = formatBytes(t.sizeBytes.coerceAtLeast(0L)),
            folderText = "en $folder",
            notDownloadedByCiniTo = NOT_DOWNLOADED,
            irreversible = IRREVERSIBLE,
            confirmLabel = ACTION,
            cancelLabel = CANCEL,
        )
    }

    /** Cause announced when the delete is blocked (Snackbar/liveRegion). */
    fun blocked(reason: LocalDeleteBlock): String = when (reason) {
        LocalDeleteBlock.InUsePlayer -> "No se puede borrar: el video se está reproduciendo."
        LocalDeleteBlock.InUseCast -> "No se puede borrar: el video se está transmitiendo a la TV."
        LocalDeleteBlock.Claimed -> "Este video es una descarga de CiniTo. Bórralo desde Descargas."
        LocalDeleteBlock.Unreachable -> "No se puede borrar: CiniTo no tiene acceso a la carpeta ahora."
        LocalDeleteBlock.Stale -> "No se puede borrar: el archivo ya no está en la carpeta."
        LocalDeleteBlock.NotVisible, LocalDeleteBlock.NotFound -> "No se puede borrar: el video ya no está en la biblioteca."
        LocalDeleteBlock.NotAllowed -> "No se puede borrar este archivo desde CiniTo."
    }

    fun result(outcome: LocalDeleteOutcome, name: String): String = when (outcome) {
        LocalDeleteOutcome.Deleted, LocalDeleteOutcome.AlreadyGone -> "Archivo borrado: $name"
        LocalDeleteOutcome.Changed -> "No se borró: el archivo cambió desde el último escaneo. Busca videos de nuevo."
        LocalDeleteOutcome.NoPermission ->
            "No se borró: CiniTo no tiene permiso para borrar aquí. Esta carpeta o archivo es de solo lectura; bórralo desde Archivos."
        LocalDeleteOutcome.Failed -> "No se pudo borrar el archivo."
    }

    fun deletedOk(outcome: LocalDeleteOutcome): Boolean =
        outcome == LocalDeleteOutcome.Deleted || outcome == LocalDeleteOutcome.AlreadyGone
}

/** States after a successful delete: the record is gone (clean state, not hidden, not stale). */
fun withoutDeleted(states: List<LocalVideoState>, key: String): List<LocalVideoState> = states.filterNot { it.key == key }
