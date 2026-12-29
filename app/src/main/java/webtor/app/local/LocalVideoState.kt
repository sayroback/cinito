package webtor.app.local

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

const val LOCAL_STATE_VERSION = 1

/** 30 days a vanished file keeps its watch state before it is purged. */
const val LOCAL_STALE_RETENTION_MS = 30L * 24 * 60 * 60 * 1000

/**
 * User facts about a local file (position, watched, hidden, metadata). Persisted; the file
 * index itself ([LocalVideo]) is not. `staleSince != null` means the file was not found by
 * a complete scan; the state waits for a relink until [LOCAL_STALE_RETENTION_MS] passes.
 */
data class LocalVideoState(
    val key: String,
    val rootId: String,
    val authority: String,
    val docId: String,
    val size: Long,
    val name: String,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val watched: Boolean = false,
    val lastWatchedAt: Long = 0L,
    val hidden: Boolean = false,
    val title: String? = null,
    val year: Int? = null,
    val firstSeenAt: Long = 0L,
    val staleSince: Long? = null,
    /**
     * Document URI of a file the user picked one by one («Elegir archivos»). Null for files found by a
     * folder scan. Picked files are never rescanned: they leave and come back only through
     * [LocalPicked] (availability probe or picking them again).
     */
    val fileUri: String? = null,
    /** Last network metadata lookup (0 = never). Keeps a negative answer from being asked again on every start. */
    val lookupAt: Long = 0L,
) {
    val isPicked: Boolean get() = fileUri != null
    val isStale: Boolean get() = staleSince != null
}

/** The persisted payload is damaged or written by a newer version. Callers keep it, never overwrite it. */
class LocalStateFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

fun encodeLocalStates(states: List<LocalVideoState>): String {
    val arr = states.map { s ->
        val m = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
        m["key"] = JsonPrimitive(s.key)
        m["rootId"] = JsonPrimitive(s.rootId)
        m["authority"] = JsonPrimitive(s.authority)
        m["docId"] = JsonPrimitive(s.docId)
        m["size"] = JsonPrimitive(s.size)
        m["name"] = JsonPrimitive(s.name)
        m["positionMs"] = JsonPrimitive(s.positionMs)
        m["durationMs"] = JsonPrimitive(s.durationMs)
        m["watched"] = JsonPrimitive(s.watched)
        m["lastWatchedAt"] = JsonPrimitive(s.lastWatchedAt)
        m["hidden"] = JsonPrimitive(s.hidden)
        s.title?.let { m["title"] = JsonPrimitive(it) }
        s.year?.let { m["year"] = JsonPrimitive(it) }
        m["firstSeenAt"] = JsonPrimitive(s.firstSeenAt)
        s.staleSince?.let { m["staleSince"] = JsonPrimitive(it) }
        s.fileUri?.let { m["fileUri"] = JsonPrimitive(it) }
        if (s.lookupAt > 0L) m["lookupAt"] = JsonPrimitive(s.lookupAt)
        JsonObject(m)
    }
    return JsonObject(
        mapOf("v" to JsonPrimitive(LOCAL_STATE_VERSION), "states" to JsonArray(arr)),
    ).toString()
}

/**
 * Parses the versioned payload. Entries without key/authority/docId are dropped; duplicate
 * keys keep the first. Throws [LocalStateFormatException] on malformed JSON or a newer version.
 */
fun parseLocalStates(raw: String): List<LocalVideoState> {
    if (raw.isBlank()) return emptyList()
    val root = try {
        Json.parseToJsonElement(raw) as? JsonObject ?: throw LocalStateFormatException("not an object")
    } catch (e: LocalStateFormatException) {
        throw e
    } catch (e: IllegalArgumentException) {
        throw LocalStateFormatException("malformed JSON", e)
    }
    val version = (root["v"] as? JsonPrimitive)?.longOrNull ?: throw LocalStateFormatException("missing version")
    if (version > LOCAL_STATE_VERSION) throw LocalStateFormatException("newer version $version")
    val list = root["states"] as? JsonArray ?: throw LocalStateFormatException("missing states")
    val seen = HashSet<String>()
    val out = ArrayList<LocalVideoState>(list.size)
    for (el in list) {
        val o = el as? JsonObject ?: continue
        val key = o.str("key") ?: continue
        val authority = o.str("authority") ?: continue
        val docId = o.str("docId") ?: continue
        if (!isLocalKey(key) || !seen.add(key)) continue
        out += LocalVideoState(
            key = key,
            rootId = o.str("rootId") ?: "",
            authority = authority,
            docId = docId,
            size = (o.num("size") ?: 0L).coerceAtLeast(0L),
            name = o.str("name") ?: LOCAL_UNNAMED,
            positionMs = (o.num("positionMs") ?: 0L).coerceAtLeast(0L),
            durationMs = (o.num("durationMs") ?: 0L).coerceAtLeast(0L),
            watched = (o["watched"] as? JsonPrimitive)?.booleanOrNull ?: false,
            lastWatchedAt = (o.num("lastWatchedAt") ?: 0L).coerceAtLeast(0L),
            hidden = (o["hidden"] as? JsonPrimitive)?.booleanOrNull ?: false,
            title = o.str("title"),
            year = o.num("year")?.toInt(),
            firstSeenAt = (o.num("firstSeenAt") ?: 0L).coerceAtLeast(0L),
            staleSince = o.num("staleSince"),
            fileUri = o.str("fileUri"),
            lookupAt = (o.num("lookupAt") ?: 0L).coerceAtLeast(0L),
        )
    }
    return out
}

private fun JsonObject.str(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.num(name: String): Long? = (this[name] as? JsonPrimitive)?.longOrNull
