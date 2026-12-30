package webtor.app

import android.content.Context
import org.cinito.online.metadata.MediaTitleParser
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * A single chronological playback history entry, scoped per played file (`"$entryKey:$fileIndex"`).
 *
 * Unlike Continue Watching (which collapses a series to 1 active resume card), Playback History
 * preserves every played episode and every distinct torrent release in chronological order so
 * switching episodes in a series never overwrites previously watched episodes.
 */
data class HistoryItem(
    val id: String,
    val titleKey: String,
    val entryKey: String,
    val fileIndex: Int,
    val fileName: String,
    val filePath: String,
    val title: String,
    val episodeTitle: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val year: Int? = null,
    val type: String? = null,
    val posterUrl: String? = null,
    val mediaId: String? = null,
    val sourceMagnet: String? = null,
    val quality: String? = null,
    val watchedAt: Long,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val completed: Boolean = false,
)

const val MAX_PLAYBACK_HISTORY_ITEMS = 200

fun historyItemId(entryKey: String, fileIndex: Int): String = "$entryKey:$fileIndex"

fun encodeHistoryItems(items: List<HistoryItem>): String {
    val arr = JSONArray()
    items.forEach { item ->
        arr.put(
            JSONObject()
                .put("id", item.id)
                .put("titleKey", item.titleKey)
                .put("entryKey", item.entryKey)
                .put("fileIndex", item.fileIndex)
                .put("fileName", item.fileName)
                .put("filePath", item.filePath)
                .put("title", item.title)
                .put("episodeTitle", item.episodeTitle)
                .put("season", item.season)
                .put("episode", item.episode)
                .put("year", item.year)
                .put("type", item.type)
                .put("posterUrl", item.posterUrl)
                .put("mediaId", item.mediaId)
                .put("sourceMagnet", item.sourceMagnet)
                .put("quality", item.quality)
                .put("watchedAt", item.watchedAt)
                .put("positionMs", item.positionMs)
                .put("durationMs", item.durationMs)
                .put("completed", item.completed),
        )
    }
    return JSONObject()
        .put("v", 1)
        .put("items", arr)
        .toString()
}

/**
 * Parses persisted history envelope (`{"v":1,"items":[...]}`) or raw array.
 * Throws [JSONException] on malformed JSON so callers preserve a recovery copy.
 */
fun parseHistoryItems(raw: String): List<HistoryItem> {
    if (raw.isBlank()) return emptyList()
    val trimmed = raw.trim()
    val arr = if (trimmed.startsWith("[")) {
        JSONArray(trimmed)
    } else {
        JSONObject(trimmed).optJSONArray("items") ?: JSONArray()
    }
    val seen = HashSet<String>()
    val out = ArrayList<HistoryItem>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val id = o.optNonBlank("id") ?: continue
        val entryKey = o.optNonBlank("entryKey") ?: continue
        val title = o.optNonBlank("title") ?: continue
        if (!seen.add(id)) continue
        out += HistoryItem(
            id = id,
            titleKey = o.optNonBlank("titleKey") ?: (SAVED_TITLE_BT_PREFIX + entryKey),
            entryKey = entryKey,
            fileIndex = o.optInt("fileIndex", 0),
            fileName = o.optString("fileName", ""),
            filePath = o.optString("filePath", ""),
            title = title,
            episodeTitle = o.optNonBlank("episodeTitle"),
            season = o.optIntOrNull("season"),
            episode = o.optIntOrNull("episode"),
            year = o.optIntOrNull("year"),
            type = o.optNonBlank("type"),
            posterUrl = o.optNonBlank("posterUrl"),
            mediaId = o.optNonBlank("mediaId"),
            sourceMagnet = o.optNonBlank("sourceMagnet"),
            quality = o.optNonBlank("quality"),
            watchedAt = o.optLong("watchedAt", 0L).coerceAtLeast(0L),
            positionMs = o.optLong("positionMs", 0L).coerceAtLeast(0L),
            durationMs = o.optLong("durationMs", 0L).coerceAtLeast(0L),
            completed = o.optBoolean("completed", false),
        )
    }
    return out.sortedByDescending { it.watchedAt }
}

private fun JSONObject.optNonBlank(name: String): String? =
    if (!has(name) || isNull(name)) null else optString(name, "").takeIf { it.isNotBlank() }

private fun JSONObject.optIntOrNull(name: String): Int? =
    if (!has(name) || isNull(name)) null else optInt(name)

/**
 * Inserts or updates [item] by [HistoryItem.id] (`"$entryKey:$fileIndex"`), keeping non-null
 * metadata, bubbling to chronological order, and capping at [maxItems].
 */
fun upsertHistoryItem(
    list: List<HistoryItem>,
    item: HistoryItem,
    maxItems: Int = MAX_PLAYBACK_HISTORY_ITEMS,
): List<HistoryItem> {
    val existing = list.firstOrNull { it.id == item.id }
    val merged = if (existing == null) {
        item
    } else {
        item.copy(
            titleKey = item.titleKey.takeIf { it.isNotBlank() } ?: existing.titleKey,
            title = item.title.takeIf { it.isNotBlank() } ?: existing.title,
            episodeTitle = item.episodeTitle ?: existing.episodeTitle,
            season = item.season ?: existing.season,
            episode = item.episode ?: existing.episode,
            year = item.year ?: existing.year,
            type = item.type ?: existing.type,
            posterUrl = item.posterUrl ?: existing.posterUrl,
            mediaId = item.mediaId ?: existing.mediaId,
            sourceMagnet = item.sourceMagnet ?: existing.sourceMagnet,
            quality = item.quality ?: existing.quality,
            watchedAt = maxOf(item.watchedAt, existing.watchedAt),
            durationMs = if (item.durationMs > 0L) item.durationMs else existing.durationMs,
            completed = item.completed || existing.completed,
        )
    }
    val without = list.filterNot { it.id == item.id }
    return (listOf(merged) + without)
        .sortedByDescending { it.watchedAt }
        .take(maxItems.coerceAtLeast(1))
}

fun removeHistoryItemById(list: List<HistoryItem>, id: String): List<HistoryItem> =
    list.filterNot { it.id == id }

fun enrichHistoryMetadata(
    list: List<HistoryItem>,
    entryKey: String,
    media: LibraryMediaRef,
): List<HistoryItem> {
    var changed = false
    val next = list.map { item ->
        if (item.entryKey != entryKey) {
            item
        } else {
            val updated = item.copy(
                titleKey = media.id?.takeIf { it.isNotBlank() } ?: item.titleKey,
                mediaId = media.id?.takeIf { it.isNotBlank() } ?: item.mediaId,
                title = media.title.takeIf { it.isNotBlank() } ?: item.title,
                year = media.year ?: item.year,
                type = media.type?.takeIf { it.isNotBlank() } ?: item.type,
                posterUrl = media.posterUrl?.takeIf { it.isNotBlank() } ?: item.posterUrl,
            )
            if (updated != item) changed = true
            updated
        }
    }
    return if (changed) next else list
}

fun buildHistoryItemFromEntry(
    entry: DownloadEntry,
    file: SavedFile,
    watchedAt: Long,
): HistoryItem {
    val fileLabel = file.name.ifBlank { file.path.substringAfterLast('/') }
    val parsedFile = MediaTitleParser.parse(fileLabel.ifBlank { entry.title })
    val parsedEntry = MediaTitleParser.parse(entry.title)
    val season = parsedFile.season ?: entry.media?.season
    val episode = parsedFile.episode ?: entry.media?.episode
    val displayTitle = entry.media?.title?.takeIf { it.isNotBlank() }
        ?: parsedEntry.cleanTitle.takeIf { it.isNotBlank() }
        ?: entry.title
    val epTitle: String? = null
    val magnet = entry.source.takeIf { it.startsWith("magnet:", ignoreCase = true) }
    val completed = file.completedAt > 0L ||
        (file.playbackDurationMs > 0L && file.playbackPositionMs >= (file.playbackDurationMs * 0.90f).toLong())
    return HistoryItem(
        id = historyItemId(entry.key, file.index),
        titleKey = deriveTitleKey(entry),
        entryKey = entry.key,
        fileIndex = file.index,
        fileName = fileLabel,
        filePath = file.path,
        title = displayTitle,
        episodeTitle = epTitle,
        season = season,
        episode = episode,
        year = entry.media?.year ?: parsedEntry.year,
        type = entry.media?.type ?: parsedEntry.kind.name.lowercase(),
        posterUrl = entry.media?.posterUrl,
        mediaId = entry.media?.id?.takeIf { it.isNotBlank() },
        sourceMagnet = magnet,
        quality = extractQuality(fileLabel.ifBlank { entry.title }),
        watchedAt = watchedAt.coerceAtLeast(0L),
        positionMs = if (completed) 0L else file.playbackPositionMs.coerceAtLeast(0L),
        durationMs = file.playbackDurationMs.coerceAtLeast(0L),
        completed = completed,
    )
}

/**
 * One-shot idempotent migration from legacy `DownloadEntry.files` bookmarks/completedAt + `lastPlayedAt`.
 * Existing items in [existing] win on `id` collision.
 */
fun migrateLegacyHistory(
    existing: List<HistoryItem>,
    library: List<DownloadEntry>,
    maxItems: Int = MAX_PLAYBACK_HISTORY_ITEMS,
): List<HistoryItem> {
    val byId = LinkedHashMap<String, HistoryItem>(existing.size + library.size)
    existing.forEach { byId[it.id] = it }

    library.forEach { entry ->
        var emittedForEntry = false
        entry.files.forEach { file ->
            val qualified = file.completedAt > 0L ||
                (file.bookmarkUpdatedAt > 0L &&
                    (file.playbackPositionMs >= 60_000L || (file.playbackPositionMs == 0L && file.playbackDurationMs > 0L)))
            if (!qualified) return@forEach
            val fileTs = maxOf(file.completedAt, file.bookmarkUpdatedAt)
            val ts = if (fileTs > 0L) fileTs else maxOf(entry.lastPlayedAt ?: 0L, entry.addedAt)
            val id = historyItemId(entry.key, file.index)
            if (id !in byId) {
                byId[id] = buildHistoryItemFromEntry(entry, file, ts)
            }
            emittedForEntry = true
        }
        val entryLastPlayed = entry.lastPlayedAt
        if (!emittedForEntry && entryLastPlayed != null) {
            val fallbackFile = entry.resumeFile()
                ?: entry.files.firstOrNull { it.name.isVideoName() || it.path.isVideoName() }
                ?: entry.files.firstOrNull()
            if (fallbackFile != null) {
                val id = historyItemId(entry.key, fallbackFile.index)
                if (id !in byId) {
                    byId[id] = buildHistoryItemFromEntry(entry, fallbackFile, entryLastPlayed)
                }
            }
        }
    }

    return byId.values
        .sortedByDescending { it.watchedAt }
        .take(maxItems.coerceAtLeast(1))
}

/** Thin SharedPreferences wrapper ("playback_history" / "items") with corrupt-JSON recovery. */
class PlaybackHistoryStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun load(): List<HistoryItem> {
        val raw = prefs.getString(KEY_ITEMS, "") ?: ""
        return try {
            parseHistoryItems(raw)
        } catch (_: JSONException) {
            prefs.edit().putString("$KEY_ITEMS-recovery-${System.currentTimeMillis()}", raw).commit()
            emptyList()
        }
    }

    @Synchronized
    fun save(items: List<HistoryItem>) {
        check(prefs.edit().putString(KEY_ITEMS, encodeHistoryItems(items)).commit()) {
            "Could not save playback history"
        }
    }

    var historyMigrated: Boolean
        get() = prefs.getBoolean(KEY_MIGRATED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_MIGRATED, value).commit()
        }

    companion object {
        const val PREFS_NAME = "playback_history"
        const val KEY_ITEMS = "items"
        const val KEY_MIGRATED = "historyMigrated"
    }
}
