package webtor.app

import webtor.app.local.LocalItem

/**
 * Selector shown when [CopyResolver] cannot decide between several copies of a title on the phone
 * (fase 2, «resolución de duplicados avanzada»). Pure: the dialog only draws these options.
 * Each option tells where the copy comes from, how big it is and how far the user got, in words
 * (never only a colour or an icon).
 */
data class DuplicateOption(
    val key: String,
    val isLocal: Boolean,
    /** «Descargado en CiniTo» or «De tu carpeta · Películas». */
    val origin: String,
    val sizeBytes: Long,
    /** 0-100 of the furthest unfinished playback, 0 when not started. */
    val progressPercent: Int,
    val watched: Boolean,
    /** File name shown under the origin. */
    val fileName: String,
) {
    val sizeText: String get() = if (sizeBytes > 0L) formatBytes(sizeBytes) else "tamaño desconocido"

    val progressText: String
        get() = when {
            watched -> "visto"
            progressPercent > 0 -> "visto al $progressPercent %"
            else -> "sin empezar"
        }

    /** «Descargado en CiniTo · 1,40 GB · visto al 35 %». */
    val summary: String get() = "$origin · $sizeText · $progressText"
}

/**
 * Builds the options for the tied copies, keeping their order. A key that no longer exists is dropped; the
 * caller plays the only remaining option directly instead of asking.
 */
fun buildDuplicateOptions(
    tied: List<CopyCandidate>,
    library: List<DownloadEntry>,
    locals: List<LocalItem>,
): List<DuplicateOption> = tied.mapNotNull { copy ->
    val local = locals.firstOrNull { it.key == copy.key }
    if (local != null) {
        val origin = local.folderName?.takeIf { it.isNotBlank() }
            ?.let { "${ItemStateText.ORIGIN_FOLDER} · $it" } ?: ItemStateText.ORIGIN_FOLDER
        return@mapNotNull DuplicateOption(
            key = local.key, isLocal = true, origin = origin, sizeBytes = local.sizeBytes,
            progressPercent = (local.progressFraction * 100f).toInt().coerceIn(0, 100),
            watched = local.watched, fileName = local.name,
        )
    }
    val entry = library.firstOrNull { it.key == copy.key && !it.isDeleting } ?: return@mapNotNull null
    val videos = entry.files.filter { it.name.isVideoName() || it.path.isVideoName() }.ifEmpty { entry.files }
    val furthest = videos.filter { it.completedAt == 0L && it.playbackPositionMs > 0L && it.playbackDurationMs > 0L }
        .maxByOrNull { it.playbackPositionMs * 100L / it.playbackDurationMs }
    DuplicateOption(
        key = entry.key, isLocal = false, origin = ItemStateText.ORIGIN_CINITO,
        sizeBytes = entry.total.takeIf { it > 0L } ?: videos.sumOf { it.length },
        progressPercent = furthest?.let { (it.playbackPositionMs * 100L / it.playbackDurationMs).toInt().coerceIn(0, 100) } ?: 0,
        watched = videos.isNotEmpty() && videos.all { it.completedAt > 0L },
        fileName = (videos.firstOrNull() ?: entry.files.firstOrNull())?.name ?: entry.title,
    )
}
