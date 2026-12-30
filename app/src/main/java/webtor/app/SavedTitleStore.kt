package webtor.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Distinguishes a catalog bookmark saved from Discover ("Descubrimiento" -> opens catalog/search)
 * from a concrete saved torrent release ("Torrent guardado" -> opens that exact torrent/files).
 */
enum class SavedKind(val wire: String) {
    CATALOG("catalog"),
    TORRENT("torrent");

    companion object {
        fun fromWire(raw: String?): SavedKind? = entries.firstOrNull { it.wire == raw }
    }
}

/** Release-specific metadata persisted for [SavedKind.TORRENT] items. */
data class SavedTorrentMeta(
    val infohash: String,
    val magnet: String = "",
    val releaseName: String = "",
    val quality: String? = null,
    val languages: List<String> = emptyList(),
    val sizeBytes: Long? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val fileCount: Int? = null,
)

/**
 * An item the user saved to "Mi lista": either a [SavedKind.CATALOG] bookmark (from Discover,
 * keyed by `media.id`) or a [SavedKind.TORRENT] concrete release (keyed by `"bt:" + infohash`).
 * Both can coexist for the same `mediaId` without overwriting each other.
 * Adult classification is derived at read time (`isAdultContent(title)`), never persisted.
 */
data class SavedTitle(
    val key: String,
    val mediaId: String?,
    val type: String?,
    val title: String,
    val year: Int?,
    val posterUrl: String?,
    val savedAt: Long,
    val kind: SavedKind = if (key.startsWith(SAVED_TITLE_BT_PREFIX)) SavedKind.TORRENT else SavedKind.CATALOG,
    val torrent: SavedTorrentMeta? = null,
)

/** Key prefix for titles identified only by torrent infohash. */
const val SAVED_TITLE_BT_PREFIX = "bt:"

fun savedTorrentKey(infohash: String): String = SAVED_TITLE_BT_PREFIX + infohash.trim().lowercase()

fun savedTitleKey(mediaId: String?, infohash: String): String =
    mediaId?.takeIf { it.isNotBlank() } ?: (SAVED_TITLE_BT_PREFIX + infohash)

fun encodeSavedTitles(titles: List<SavedTitle>): String {
    val array = JSONArray()
    titles.forEach { t ->
        // JSONObject.put(k, null) drops the key; parse treats a missing key as null.
        val obj = JSONObject()
            .put("key", t.key)
            .put("mediaId", t.mediaId)
            .put("type", t.type)
            .put("title", t.title)
            .put("year", t.year)
            .put("posterUrl", t.posterUrl)
            .put("savedAt", t.savedAt)
            .put("kind", t.kind.wire)
        t.torrent?.let { tm ->
            val langs = JSONArray()
            tm.languages.forEach { langs.put(it) }
            obj.put(
                "torrent",
                JSONObject()
                    .put("infohash", tm.infohash)
                    .put("magnet", tm.magnet)
                    .put("releaseName", tm.releaseName)
                    .put("quality", tm.quality)
                    .put("languages", langs)
                    .put("sizeBytes", tm.sizeBytes)
                    .put("season", tm.season)
                    .put("episode", tm.episode)
                    .put("fileCount", tm.fileCount),
            )
        }
        array.put(obj)
    }
    return array.toString()
}

/**
 * Parses the persisted list. Items without a usable key or title are skipped and
 * duplicate keys keep the first occurrence. Throws [JSONException] if [raw] is not
 * a JSON array, so callers can preserve the damaged payload instead of overwriting it.
 */
fun parseSavedTitles(raw: String): List<SavedTitle> {
    if (raw.isBlank()) return emptyList()
    val array = JSONArray(raw)
    val seen = HashSet<String>()
    val out = ArrayList<SavedTitle>(array.length())
    for (i in 0 until array.length()) {
        val o = array.optJSONObject(i) ?: continue
        val key = o.optStringOrNull("key") ?: continue
        val title = o.optStringOrNull("title") ?: continue
        if (!seen.add(key)) continue
        val kind = SavedKind.fromWire(o.optStringOrNull("kind"))
            ?: if (key.startsWith(SAVED_TITLE_BT_PREFIX)) SavedKind.TORRENT else SavedKind.CATALOG
        val torrentObj = o.optJSONObject("torrent")
        val torrentMeta = torrentObj?.let { tm ->
            val hash = tm.optStringOrNull("infohash")
                ?: key.removePrefix(SAVED_TITLE_BT_PREFIX).takeIf { key.startsWith(SAVED_TITLE_BT_PREFIX) }
                ?: return@let null
            val langsArr = tm.optJSONArray("languages")
            val langs = if (langsArr != null) {
                (0 until langsArr.length()).mapNotNull { idx -> langsArr.optString(idx, "").takeIf { it.isNotBlank() } }
            } else {
                emptyList()
            }
            SavedTorrentMeta(
                infohash = hash,
                magnet = tm.optString("magnet", ""),
                releaseName = tm.optString("releaseName", ""),
                quality = tm.optStringOrNull("quality"),
                languages = langs,
                sizeBytes = if (tm.has("sizeBytes") && !tm.isNull("sizeBytes")) tm.optLong("sizeBytes") else null,
                season = if (tm.has("season") && !tm.isNull("season")) tm.optInt("season") else null,
                episode = if (tm.has("episode") && !tm.isNull("episode")) tm.optInt("episode") else null,
                fileCount = if (tm.has("fileCount") && !tm.isNull("fileCount")) tm.optInt("fileCount") else null,
            )
        }
        out += SavedTitle(
            key = key,
            mediaId = o.optStringOrNull("mediaId"),
            type = o.optStringOrNull("type"),
            title = title,
            year = if (o.has("year") && !o.isNull("year")) o.optInt("year") else null,
            posterUrl = o.optStringOrNull("posterUrl"),
            savedAt = o.optLong("savedAt", 0L).coerceAtLeast(0L),
            kind = kind,
            torrent = torrentMeta,
        )
    }
    return out
}

private fun JSONObject.optStringOrNull(name: String): String? =
    if (!has(name) || isNull(name)) null else optString(name, "").takeIf { it.isNotBlank() }

/**
 * Inserts [title] or refreshes the existing entry with the same key. The original
 * `savedAt` is kept; mediaId, type, year and poster only change when the new value is
 * non-null, and the title only when non-blank. New entries are appended (UI sorts by `savedAt`).
 */
fun upsertSavedTitle(list: List<SavedTitle>, title: SavedTitle): List<SavedTitle> {
    val index = list.indexOfFirst { it.key == title.key }
    if (index < 0) return list + title
    val old = list[index]
    val merged = old.copy(
        mediaId = title.mediaId ?: old.mediaId,
        type = title.type ?: old.type,
        title = title.title.takeIf { it.isNotBlank() } ?: old.title,
        year = title.year ?: old.year,
        posterUrl = title.posterUrl ?: old.posterUrl,
        kind = title.kind,
        torrent = title.torrent ?: old.torrent,
    )
    return list.toMutableList().also { it[index] = merged }
}

/**
 * Enriches a [SavedKind.TORRENT] item (`"bt:<infohash>"`) with resolved catalog metadata without
 * collapsing its key into `media.id`, so it can coexist alongside a [SavedKind.CATALOG] bookmark.
 */
fun enrichSavedTorrentMetadata(
    list: List<SavedTitle>,
    torrentKey: String,
    media: LibraryMediaRef,
): List<SavedTitle> {
    var changed = false
    val next = list.map { t ->
        if (t.key != torrentKey) {
            t
        } else {
            val updated = t.copy(
                mediaId = media.id?.takeIf { it.isNotBlank() } ?: t.mediaId,
                type = media.type?.takeIf { it.isNotBlank() } ?: t.type,
                title = media.title.takeIf { it.isNotBlank() } ?: t.title,
                year = media.year ?: t.year,
                posterUrl = media.posterUrl?.takeIf { it.isNotBlank() } ?: t.posterUrl,
            )
            if (updated != t) changed = true
            updated
        }
    }
    return if (changed) next else list
}

fun removeSavedTitle(list: List<SavedTitle>, key: String): List<SavedTitle> = list.filterNot { it.key == key }

/**
 * Moves [oldKey] (usually `"bt:" + infohash`) to [newKey] once metadata resolves.
 * If [newKey] already exists both are merged in its position: `savedAt = min`,
 * non-null fields from the [newKey] entry win, falling back to the old entry
 * (so a non-null poster always survives). No-op when [oldKey] is absent.
 */
fun rekeySavedTitle(list: List<SavedTitle>, oldKey: String, newKey: String, mediaId: String?): List<SavedTitle> {
    val old = list.firstOrNull { it.key == oldKey } ?: return list
    if (oldKey == newKey) {
        return if (mediaId == null || old.mediaId == mediaId) list
        else list.map { if (it.key == oldKey) it.copy(mediaId = mediaId) else it }
    }
    val target = list.firstOrNull { it.key == newKey }
    val replacement = if (target == null) {
        old.copy(
            key = newKey,
            mediaId = mediaId ?: old.mediaId,
            kind = if (newKey.startsWith(SAVED_TITLE_BT_PREFIX)) SavedKind.TORRENT else SavedKind.CATALOG,
        )
    } else {
        target.copy(
            mediaId = mediaId ?: target.mediaId ?: old.mediaId,
            type = target.type ?: old.type,
            title = target.title.takeIf { it.isNotBlank() } ?: old.title,
            year = target.year ?: old.year,
            posterUrl = target.posterUrl ?: old.posterUrl,
            savedAt = minOf(target.savedAt, old.savedAt),
        )
    }
    return if (target == null) {
        list.map { if (it.key == oldKey) replacement else it }
    } else {
        list.mapNotNull {
            when (it.key) {
                oldKey -> null
                newKey -> replacement
                else -> it
            }
        }
    }
}

/**
 * One-shot import of legacy downloads into "Mi lista". Each item is
 * `Triple(key, title, addedAt)` where key already follows the SavedTitle rule
 * (`media.id ?: "bt:" + infohash`). `addedAt <= 0` falls back to [now].
 * Keys already present are left untouched (user data wins, `savedAt` is never
 * rewritten), so running it twice yields the same list. Blank keys/titles are skipped.
 */
fun migrateLegacyDownloads(
    list: List<SavedTitle>,
    downloads: List<Triple<String, String, Long>>,
    now: Long,
): List<SavedTitle> {
    val present = list.mapTo(HashSet()) { it.key }
    val added = ArrayList<SavedTitle>()
    downloads.forEach { (key, title, addedAt) ->
        if (key.isBlank() || title.isBlank() || !present.add(key)) return@forEach
        added += SavedTitle(
            key = key,
            mediaId = key.takeUnless { it.startsWith(SAVED_TITLE_BT_PREFIX) },
            type = null,
            title = title,
            year = null,
            posterUrl = null,
            savedAt = if (addedAt > 0L) addedAt else now,
        )
    }
    return if (added.isEmpty()) list else list + added
}

/** Thin SharedPreferences wrapper ("saved_titles" / "titles") over the pure functions above. */
class SavedTitleStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun load(): List<SavedTitle> {
        val raw = prefs.getString(KEY_TITLES, "[]") ?: "[]"
        return try {
            parseSavedTitles(raw)
        } catch (_: JSONException) {
            // Keep the damaged payload for recovery; never silently overwrite it.
            prefs.edit().putString("$KEY_TITLES-recovery-${System.currentTimeMillis()}", raw).commit()
            emptyList()
        }
    }

    @Synchronized
    fun save(titles: List<SavedTitle>) {
        check(prefs.edit().putString(KEY_TITLES, encodeSavedTitles(titles)).commit()) { "Could not save saved titles" }
    }

    var savedTitlesMigrated: Boolean
        get() = prefs.getBoolean(KEY_MIGRATED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_MIGRATED, value).commit()
        }

    var savedTorrentMetaMigrated: Boolean
        get() = prefs.getBoolean(KEY_TORRENT_META_MIGRATED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_TORRENT_META_MIGRATED, value).commit()
        }

    companion object {
        const val PREFS_NAME = "saved_titles"
        const val KEY_TITLES = "titles"
        const val KEY_MIGRATED = "savedTitlesMigrated"
        const val KEY_TORRENT_META_MIGRATED = "savedTorrentMetaMigrated"
    }
}
