package webtor.app

import webtor.app.local.LocalItem

/**
 * Pure rules for the three commitment levels (docs/LIBRARY_FLOW_V2.md §3): Mi lista, Fijar versión,
 * Descargar. Everything here is JVM-testable; [LibrarySession] only applies the results.
 */

/** User-facing notices of the session. Spanish, closed glossary of §6 (no «fuente», no «Guardar»). */
object LibraryNotices {
    const val UNDO = "Deshacer"
    const val ADDED_WITH_VERSION = "Agregado a Mi lista con esta versión"
    const val VERSION_PINNED = "Versión fijada"
    const val VERSION_UNPINNED = "Versión quitada"
    const val ADDED_TO_MY_LIST = "Agregado a Mi lista"
    const val REMOVED_FROM_MY_LIST = "Quitado de Mi lista"
    const val LOCAL_REMOVED = "El archivo sigue en tu teléfono"
    const val LOCAL_RESTORED = "Video restaurado"
    const val SCAN_NONE_NEW = "No hay videos nuevos en tu carpeta"
    const val NO_FOLDER = "Elige una carpeta para reconocer tus videos"

    fun scanFinished(newCount: Int, unconfirmed: Int): String {
        val found = when (newCount) {
            0 -> SCAN_NONE_NEW
            1 -> "1 video nuevo en tu carpeta"
            else -> "$newCount videos nuevos en tu carpeta"
        }
        return if (unconfirmed > 0) "$found · ${unconfirmedLine(unconfirmed)}" else found
    }

    /** Line under «En este teléfono»; the action next to it is [RECOGNIZE]. */
    fun unconfirmedLine(count: Int): String =
        if (count == 1) "1 video aún no está completo" else "$count videos aún no están completos"

    const val RECOGNIZE = "Reconocer"
}

/** Minimum on-screen time of an undo notice; touch exploration needs the longer one (§8). */
const val UNDO_MIN_DURATION_MS = 10_000L
const val UNDO_ACCESSIBLE_DURATION_MS = 30_000L

private val QUALITY_RE = Regex("(?i)(?<![0-9a-z])(2160p|4k|1440p|1080p|720p|576p|480p)(?![0-9a-z])")

/** «1080p» / «4K» from a release name, or null. */
fun extractQuality(name: String): String? {
    val raw = QUALITY_RE.find(name)?.groupValues?.get(1) ?: return null
    return if (raw.equals("4k", ignoreCase = true)) "4K" else raw.lowercase(java.util.Locale.ROOT)
}

fun savedTorrentFromEntry(entry: DownloadEntry, now: Long): SavedTitle = SavedTitle(
    key = savedTorrentKey(entry.key),
    mediaId = entry.media?.id?.takeIf { it.isNotBlank() },
    type = entry.media?.type,
    title = entry.media?.title?.takeIf { it.isNotBlank() } ?: entry.title,
    year = entry.media?.year,
    posterUrl = entry.media?.posterUrl,
    savedAt = now,
    kind = SavedKind.TORRENT,
    torrent = SavedTorrentMeta(
        infohash = entry.key,
        magnet = entry.source.takeIf { it.startsWith("magnet:", ignoreCase = true) }.orEmpty(),
        releaseName = entry.title,
        quality = extractQuality(entry.title),
        sizeBytes = entry.total.takeIf { it > 0L },
        season = entry.media?.season,
        episode = entry.media?.episode,
        fileCount = entry.files.size.takeIf { it > 0 },
    ),
)

/**
 * The pin that "Descargar" / "＋ durante una muestra" create from [entry]: the exact release in use.
 * Null when the entry has no valid infohash.
 */
fun pinFromEntry(entry: DownloadEntry, now: Long): PinnedSource? {
    val hash = normalizePinHash(torrentInfoHash(entry)) ?: return null
    return normalizePin(
        PinnedSource(
            titleKey = titleKey(entry),
            season = entry.media?.season,
            episode = entry.media?.episode,
            infohash = hash,
            magnet = entry.source,
            name = entry.title,
            sizeBytes = entry.total.takeIf { it > 0L },
            quality = extractQuality(entry.title),
            languages = emptyList(),
            fileIndices = entry.selected.toList().sorted().takeIf { it.isNotEmpty() },
            providerId = null,
            pinnedAt = now,
        ),
    )
}

/**
 * Result of one atomic intent change: what to persist and how to revert exactly that change.
 * The revert is expressed as deltas for [titleKey] / [pinScope] so it never clobbers unrelated
 * edits made between the action and Deshacer.
 */
data class IntentChange(
    val savedTitles: List<SavedTitle>,
    val pins: List<PinnedSource>,
    /** Which notice the UI shows. */
    val notice: String,
    val titleKey: String,
    /** The title as it was before (null = it was not in Mi lista). */
    val previousTitle: SavedTitle?,
    val pinScope: PinScope? = null,
    /** The pin of [pinScope] as it was before (null = none). */
    val previousPin: PinnedSource? = null,
    /** Pins removed together with the title ("Quitar de Mi lista"). */
    val removedPins: List<PinnedSource> = emptyList(),
)

/** Deshacer: the lists after reverting [change] on top of the CURRENT [savedTitles]/[pins]. */
fun revertIntent(
    savedTitles: List<SavedTitle>,
    pins: List<PinnedSource>,
    change: IntentChange,
): Pair<List<SavedTitle>, List<PinnedSource>> {
    val previous = change.previousTitle
    val titles = when {
        previous == null -> removeSavedTitle(savedTitles, change.titleKey)
        savedTitles.any { it.key == change.titleKey } ->
            savedTitles.map { if (it.key == change.titleKey) previous else it }
        else -> savedTitles + previous
    }
    var nextPins = pins
    change.pinScope?.let { nextPins = undoPinChange(nextPins, it, change.previousPin) }
    if (change.removedPins.isNotEmpty()) nextPins = restorePins(nextPins, change.removedPins)
    return titles to nextPins
}

/**
 * Fijar una versión: implies Mi lista and replaces the previous pin of the scope.
 * Deshacer restores both exactly as they were (atomic).
 */
fun applyPinVersion(
    savedTitles: List<SavedTitle>,
    pins: List<PinnedSource>,
    title: SavedTitle,
    pin: PinnedSource,
): IntentChange {
    val previousTitle = savedTitles.firstOrNull { it.key == title.key }
    val change = pinSource(pins, pin)
    return IntentChange(
        savedTitles = upsertSavedTitle(savedTitles, title),
        pins = change.pins,
        notice = if (previousTitle != null) LibraryNotices.VERSION_PINNED else LibraryNotices.ADDED_WITH_VERSION,
        titleKey = title.key,
        previousTitle = previousTitle,
        pinScope = pin.scope,
        previousPin = change.previous,
    )
}

/** Quitar la versión fijada de [scope]; Mi lista no cambia. */
fun applyUnpinVersion(savedTitles: List<SavedTitle>, pins: List<PinnedSource>, scope: PinScope): IntentChange {
    val change = unpinSource(pins, scope)
    return IntentChange(
        savedTitles = savedTitles,
        pins = change.pins,
        notice = LibraryNotices.VERSION_UNPINNED,
        titleKey = scope.titleKey,
        previousTitle = savedTitles.firstOrNull { it.key == scope.titleKey },
        pinScope = scope,
        previousPin = change.previous,
    )
}

/** Quitar de Mi lista: removes the title and its pins; reverting restores both. */
fun applyUnsaveTitle(savedTitles: List<SavedTitle>, pins: List<PinnedSource>, key: String): IntentChange {
    val (kept, removed) = removePinsForTitle(pins, key)
    return IntentChange(
        savedTitles = removeSavedTitle(savedTitles, key),
        pins = kept,
        notice = LibraryNotices.REMOVED_FROM_MY_LIST,
        titleKey = key,
        previousTitle = savedTitles.firstOrNull { it.key == key },
        removedPins = removed,
    )
}

/** Pins held back after an unsave so the UI's Deshacer (`saveTitle(saved)`) brings them back. */
class PinStash(private val ttlMs: Long = 120_000L) {
    private val held = HashMap<String, Pair<List<PinnedSource>, Long>>()

    @Synchronized
    fun hold(titleKey: String, removed: List<PinnedSource>, now: Long) {
        if (removed.isEmpty()) held.remove(titleKey) else held[titleKey] = removed to now
        held.entries.removeAll { now - it.value.second > ttlMs }
    }

    /** Pins to restore for [titleKey], consumed; empty when none or expired. */
    @Synchronized
    fun take(titleKey: String, now: Long): List<PinnedSource> {
        val entry = held.remove(titleKey) ?: return emptyList()
        return if (now - entry.second <= ttlMs) entry.first else emptyList()
    }

    @Synchronized
    fun clear() = held.clear()
}

// ---------------------------------------------------------------------------------------------
// «Reproducir»: resolución de destino de un título (§6), con CopyResolver / PrimaryActionResolver.
// ---------------------------------------------------------------------------------------------

/** Where a title can be played from this phone. */
data class PlayableCopy(
    val key: String,
    val isLocal: Boolean,
    val progressMs: Long,
    val isPinned: Boolean,
    val updatedAt: Long,
)

data class TitlePlayResolution(
    val primary: PrimaryAction,
    /** None → no copy on the phone; Winner → play it; Ambiguous → show the picker with `tied`. */
    val copyChoice: CopyChoice,
    val copies: List<PlayableCopy>,
    val pin: PinnedSource?,
)

private fun normalizeTitleText(s: String): String =
    s.lowercase(java.util.Locale.ROOT).filter { it.isLetterOrDigit() }

/** A local matches a catalog title by normalised title (and year when both know it). */
fun localMatchesTitle(item: LocalItem, titleName: String?, year: Int?): Boolean {
    val wanted = titleName?.let(::normalizeTitleText)?.takeIf { it.isNotEmpty() } ?: return false
    if (normalizeTitleText(item.title) != wanted) return false
    return year == null || item.year == null || year == item.year
}

/**
 * Resolves the primary button of a title. Precedence: copy on the phone > pinned version >
 * last version > search. Among copies: progress > pin > most recent; a full tie is [CopyChoice.Ambiguous].
 * [titleName]/[year] let folder videos match a catalog title; [pinDead] and [castActive] come from the caller.
 */
fun resolveTitlePlay(
    wantedKey: String,
    titleName: String?,
    year: Int?,
    library: List<DownloadEntry>,
    locals: List<LocalItem>,
    pins: List<PinnedSource>,
    season: Int? = null,
    episode: Int? = null,
    pinDead: Boolean = false,
    castActive: Boolean = false,
): TitlePlayResolution {
    val pin = pinFor(pins, wantedKey, season, episode)
    val pinnedHash = pin?.infohash
    val mine = library.filter { titleKey(it) == wantedKey && !it.isDeleting }
    val phoneEntries = mine.filter { !it.directPlay && it.complete && it.files.any { f -> f.uri != null } }
    val copies = ArrayList<PlayableCopy>()
    for (e in phoneEntries) {
        val progress = e.files.maxOfOrNull { if (it.completedAt > 0L) 0L else it.playbackPositionMs } ?: 0L
        copies += PlayableCopy(
            key = e.key,
            isLocal = false,
            progressMs = progress,
            isPinned = pinnedHash != null && normalizePinHash(torrentInfoHash(e)) == pinnedHash,
            updatedAt = e.lastPlayedAt ?: e.addedAt,
        )
    }
    for (l in locals) {
        if (l.hidden || l.availability != Availability.Available) continue
        if (!localMatchesTitle(l, titleName, year)) continue
        if (season != null && l.season != null && l.season != season) continue
        if (episode != null && l.episode != null && l.episode != episode) continue
        copies += PlayableCopy(l.key, true, if (l.watched) 0L else l.positionMs, false, l.lastWatchedAt.coerceAtLeast(l.firstSeenAt))
    }
    val choice = CopyResolver.choose(copies.map { CopyCandidate(it.key, it.progressMs, it.isPinned, it.updatedAt) })
    val lastSource = mine.filter { it !in phoneEntries && it.source.isNotBlank() }
        .maxByOrNull { it.lastPlayedAt ?: it.addedAt }
    val primary = PrimaryActionResolver.resolve(
        TitlePlayFacts(
            hasPhoneCopy = copies.isNotEmpty(),
            hasPinned = pin != null,
            pinDead = pinDead,
            pinnedQuality = pin?.quality,
            hasLastSource = lastSource != null,
            lastSourceQuality = lastSource?.let { extractQuality(it.title) },
            castActive = castActive,
        ),
    )
    return TitlePlayResolution(primary, choice, copies, pin)
}
