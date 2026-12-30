package webtor.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Scope of a pinned version: a whole title, one season, or one episode.
 * [titleKey] follows the SavedTitle rule (`media.id` or `"bt:" + infohash`).
 */
data class PinScope(val titleKey: String, val season: Int? = null, val episode: Int? = null)

/**
 * "Versión fijada": the exact release the user wants for a [scope]. One pin per scope.
 * Never creates a DownloadEntry; it is only intent. [quality] / [languages] are structured
 * badges (e.g. "1080p", ["es-419"]) used to find a similar release if this one dies.
 */
data class PinnedSource(
    val titleKey: String,
    val season: Int?,
    val episode: Int?,
    val infohash: String,
    val magnet: String,
    val name: String,
    val sizeBytes: Long?,
    val quality: String?,
    val languages: List<String>,
    val fileIndices: List<Int>?,
    val providerId: String?,
    val pinnedAt: Long,
    /** «Esta versión» (exact, falls back to a similar one) or «Calidad e idioma similares» (any release that matches). */
    val mode: PinMode = PinMode.EXACT,
) {
    val scope: PinScope get() = PinScope(titleKey, season, episode)
}

/**
 * How a pin is honoured. [EXACT]: this release, with the fallback to a similar one if it dies (decision 1).
 * [PREFERENCE]: the user pinned a quality/language, not a release; the best live release that matches wins.
 */
enum class PinMode(val wire: String) {
    EXACT("exact"),
    PREFERENCE("preference");

    companion object {
        fun fromWire(raw: String?): PinMode = entries.firstOrNull { it.wire == raw } ?: EXACT
    }
}

/** Words of the two pin modes (glosario cerrado: «versión», nunca «fuente»). */
object PinModeCopy {
    const val EXACT_LABEL = "Esta versión"
    const val PREFERENCE_LABEL = "Calidad e idioma similares"
    const val EXACT_NOTE = "Fijar: esta versión exacta; si deja de responder, busco una parecida."
    const val PREFERENCE_NOTE = "Fijar: la mejor versión con la misma calidad e idioma."
    const val NOT_USABLE = "Esta versión no tiene calidad ni idioma conocidos: se queda fijada tal cual."

    /** Suffix of the «Versión fijada» notice; null for the default exact mode. */
    fun suffix(pin: PinnedSource): String? =
        if (pin.mode == PinMode.PREFERENCE) " · calidad e idioma similares" else null

    fun changed(mode: PinMode): String =
        if (mode == PinMode.PREFERENCE) "Versión fijada: calidad e idioma similares" else "Versión fijada: esta versión"
}

/** A preference needs something to match on: a quality or at least one language. */
fun pinPreferenceUsable(p: PinnedSource): Boolean = p.quality != null || p.languages.isNotEmpty()

/** Result of [pinSource]/[unpinSource]: new list plus the pin it displaced (for Deshacer). */
data class PinChange(val pins: List<PinnedSource>, val previous: PinnedSource?)

private const val PINS_SCHEMA = 1
private const val MAX_NAME = 255
private const val MAX_MAGNET = 4096
private val HASH_RE = Regex("^[0-9a-f]{40}$")

private fun sanitizeLabel(s: String): String =
    s.filter { c -> !c.isISOControl() && c.code !in 0x202A..0x202E && c.code !in 0x2066..0x2069 }
        .trim().take(MAX_NAME)

/** Lowercase 40-hex infohash or null. */
fun normalizePinHash(raw: String?): String? = raw?.trim()?.lowercase()?.takeIf { HASH_RE.matches(it) }

/** Keeps [magnet] only when it is a bounded `magnet:?` URI; otherwise rebuilds a bare one from [infohash]. */
fun sanitizePinMagnet(magnet: String?, infohash: String): String {
    val m = magnet?.trim().orEmpty()
    return if (m.startsWith("magnet:?") && m.length <= MAX_MAGNET && m.none { it.isISOControl() }) m
    else "magnet:?xt=urn:btih:$infohash"
}

/**
 * Normalizes a pin; returns null if it has no blank-free titleKey or no valid infohash.
 * Name is stripped of control/bidi characters and capped; negative season/episode are dropped
 * to null; an episode without season keeps the episode (absolute numbering).
 */
fun normalizePin(p: PinnedSource): PinnedSource? {
    if (p.titleKey.isBlank()) return null
    val hash = normalizePinHash(p.infohash) ?: return null
    return p.copy(
        infohash = hash,
        magnet = sanitizePinMagnet(p.magnet, hash),
        name = sanitizeLabel(p.name),
        season = p.season?.takeIf { it >= 0 },
        episode = p.episode?.takeIf { it >= 0 },
        sizeBytes = p.sizeBytes?.takeIf { it > 0 },
        quality = p.quality?.trim()?.takeIf { it.isNotEmpty() },
        languages = p.languages.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        fileIndices = p.fileIndices?.filter { it >= 0 }?.distinct()?.takeIf { it.isNotEmpty() },
        providerId = p.providerId?.trim()?.takeIf { it.isNotEmpty() },
        pinnedAt = p.pinnedAt.coerceAtLeast(0L),
        mode = p.mode,
    ).let { n -> if (n.mode == PinMode.PREFERENCE && !pinPreferenceUsable(n)) n.copy(mode = PinMode.EXACT) else n }
}

/** [pin] switched to [mode]; a preference without quality or language stays exact. */
fun withPinMode(pin: PinnedSource, mode: PinMode): PinnedSource =
    normalizePin(pin.copy(mode = mode)) ?: pin

fun encodePinnedSources(pins: List<PinnedSource>): String {
    val array = JSONArray()
    pins.forEach { p ->
        array.put(
            JSONObject()
                .put("titleKey", p.titleKey)
                .put("season", p.season)
                .put("episode", p.episode)
                .put("infohash", p.infohash)
                .put("magnet", p.magnet)
                .put("name", p.name)
                .put("sizeBytes", p.sizeBytes)
                .put("quality", p.quality)
                .put("languages", JSONArray(p.languages))
                .put("fileIndices", p.fileIndices?.let { JSONArray(it) })
                .put("providerId", p.providerId)
                .put("pinnedAt", p.pinnedAt)
                .put("mode", p.mode.wire)
        )
    }
    return JSONObject().put("v", PINS_SCHEMA).put("pins", array).toString()
}

/**
 * Parses the persisted payload (`{"v":1,"pins":[...]}`; a bare array is accepted too).
 * Invalid items are skipped; duplicate scopes keep the first. Throws [JSONException] when the
 * payload is not JSON or its schema is newer than this build, so the caller preserves it
 * instead of overwriting.
 */
fun parsePinnedSources(raw: String): List<PinnedSource> {
    if (raw.isBlank()) return emptyList()
    val array = if (raw.trimStart().startsWith("[")) {
        JSONArray(raw)
    } else {
        val root = JSONObject(raw)
        if (root.optInt("v", PINS_SCHEMA) > PINS_SCHEMA) throw JSONException("Unsupported pins schema")
        root.getJSONArray("pins")
    }
    val seen = HashSet<PinScope>()
    val out = ArrayList<PinnedSource>(array.length())
    for (i in 0 until array.length()) {
        val o = array.optJSONObject(i) ?: continue
        val langs = o.optJSONArray("languages")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } } }.orEmpty()
        val idx = o.optJSONArray("fileIndices")?.let { a -> (0 until a.length()).map { a.optInt(it, -1) } }
        val pin = normalizePin(
            PinnedSource(
                titleKey = o.optStr("titleKey") ?: continue,
                season = o.optIntOrNull("season"),
                episode = o.optIntOrNull("episode"),
                infohash = o.optStr("infohash") ?: continue,
                magnet = o.optStr("magnet").orEmpty(),
                name = o.optStr("name").orEmpty(),
                sizeBytes = if (o.has("sizeBytes") && !o.isNull("sizeBytes")) o.optLong("sizeBytes") else null,
                quality = o.optStr("quality"),
                languages = langs,
                fileIndices = idx,
                providerId = o.optStr("providerId"),
                pinnedAt = o.optLong("pinnedAt", 0L),
                mode = PinMode.fromWire(o.optStr("mode")),
            )
        ) ?: continue
        if (seen.add(pin.scope)) out += pin
    }
    return out
}

private fun JSONObject.optStr(name: String): String? =
    if (!has(name) || isNull(name)) null else optString(name, "").takeIf { it.isNotBlank() }

private fun JSONObject.optIntOrNull(name: String): Int? =
    if (!has(name) || isNull(name)) null else optInt(name)

/**
 * Pins [pin] for its scope, replacing any previous pin of that scope (returned in
 * [PinChange.previous] so Deshacer can restore it). Invalid pins leave the list unchanged.
 */
fun pinSource(pins: List<PinnedSource>, pin: PinnedSource): PinChange {
    val clean = normalizePin(pin) ?: return PinChange(pins, null)
    val previous = pins.firstOrNull { it.scope == clean.scope }
    val next = pins.filterNot { it.scope == clean.scope } + clean
    return PinChange(next, previous)
}

/** Removes the pin of [scope]; [PinChange.previous] is the removed pin (null if none). */
fun unpinSource(pins: List<PinnedSource>, scope: PinScope): PinChange {
    val previous = pins.firstOrNull { it.scope == scope }
    return PinChange(if (previous == null) pins else pins.filterNot { it.scope == scope }, previous)
}

/** Deshacer for [pinSource]/[unpinSource]: puts [previous] back, or clears [scope] if it was null. */
fun undoPinChange(pins: List<PinnedSource>, scope: PinScope, previous: PinnedSource?): List<PinnedSource> =
    unpinSource(pins, scope).pins.let { cleared -> if (previous == null) cleared else pinSource(cleared, previous).pins }

/** Removes every pin of [titleKey]; returns the removed ones so Deshacer can restore them with [restorePins]. */
fun removePinsForTitle(pins: List<PinnedSource>, titleKey: String): Pair<List<PinnedSource>, List<PinnedSource>> {
    val (removed, kept) = pins.partition { it.titleKey == titleKey }
    return kept to removed
}

fun restorePins(pins: List<PinnedSource>, restored: List<PinnedSource>): List<PinnedSource> =
    restored.fold(pins) { acc, p -> if (acc.any { it.scope == p.scope }) acc else pinSource(acc, p).pins }

/** Effective pins = pins whose title is still marked ("Mi lista"). Orphans stay stored but inert. */
fun effectivePins(pins: List<PinnedSource>, savedKeys: Set<String>): List<PinnedSource> =
    pins.filter { it.titleKey in savedKeys }

/**
 * Most specific effective pin for a playback target: episode, then season, then whole title.
 */
fun pinFor(pins: List<PinnedSource>, titleKey: String, season: Int?, episode: Int?): PinnedSource? {
    val own = pins.filter { it.titleKey == titleKey }
    return own.firstOrNull { it.season == season && it.episode == episode && (season != null || episode != null) }
        ?: own.firstOrNull { it.season == season && it.episode == null && season != null }
        ?: own.firstOrNull { it.season == null && it.episode == null }
}

/**
 * Moves pins of [oldKey] to [newKey] (copy → change → delete), as `attachMedia` resolves `bt:` keys.
 * On a scope collision the pin already under [newKey] wins unless the old one is newer.
 * No-op when [oldKey] has no pins or equals [newKey].
 */
fun rekeyPins(pins: List<PinnedSource>, oldKey: String, newKey: String): List<PinnedSource> {
    if (oldKey == newKey || pins.none { it.titleKey == oldKey }) return pins
    val copies = pins.filter { it.titleKey == oldKey }.map { it.copy(titleKey = newKey) }
    var result = pins.filterNot { it.titleKey == oldKey }
    copies.forEach { c ->
        val existing = result.firstOrNull { it.scope == c.scope }
        result = if (existing == null) result + c
        else if (c.pinnedAt > existing.pinnedAt) result.map { if (it.scope == c.scope) c else it }
        else result
    }
    return result
}

/** A release found in search, as seen by the resolver. */
data class PinCandidate(
    val infohash: String,
    val magnet: String,
    val name: String,
    val sizeBytes: Long?,
    val quality: String?,
    val languages: List<String>,
    val seeders: Int?,
    val providerId: String?,
)

sealed interface PinResolution {
    /** The pinned release itself is available. */
    data class Exact(val candidate: PinCandidate) : PinResolution
    /** Pinned release gone; same quality and language available. UI must say it is a similar version. */
    data class Similar(val candidate: PinCandidate) : PinResolution
    /** Nothing equivalent; fall back to normal search. */
    data object None : PinResolution
}

/**
 * Resolves a pin against live [candidates]. Exact infohash first; otherwise the best candidate
 * with the same quality (case-insensitive) and overlapping languages (when the pin has some),
 * ranked by seeders then closeness of size. Never picks a different quality/language silently.
 */
fun resolvePinned(pin: PinnedSource, candidates: List<PinCandidate>): PinResolution {
    if (pin.mode == PinMode.PREFERENCE && pinPreferenceUsable(pin)) return resolvePreference(pin, candidates)
    candidates.firstOrNull { normalizePinHash(it.infohash) == pin.infohash }?.let { return PinResolution.Exact(it) }
    val similar = candidates.filter { c ->
        val hash = normalizePinHash(c.infohash) ?: return@filter false
        hash != pin.infohash &&
            pin.quality != null && c.quality.equals(pin.quality, ignoreCase = true) &&
            (pin.languages.isEmpty() || c.languages.any { l -> pin.languages.any { it.equals(l, ignoreCase = true) } })
    }
    val best = similar.sortedWith(
        compareByDescending<PinCandidate> { it.seeders ?: 0 }
            .thenBy { c -> if (pin.sizeBytes != null && c.sizeBytes != null) kotlin.math.abs(c.sizeBytes - pin.sizeBytes) else Long.MAX_VALUE }
    ).firstOrNull()
    return if (best != null) PinResolution.Similar(best) else PinResolution.None
}

/**
 * «Calidad e idioma similares»: any candidate with the pinned quality (when there is one) and an overlapping
 * language (when the pin has some) is acceptable; the most seeded wins, then the pinned release itself, then
 * the closest size. The result is [PinResolution.Exact] only when the winner is the pinned release.
 */
private fun resolvePreference(pin: PinnedSource, candidates: List<PinCandidate>): PinResolution {
    val matching = candidates.filter { c ->
        normalizePinHash(c.infohash) != null &&
            (pin.quality == null || c.quality.equals(pin.quality, ignoreCase = true)) &&
            (pin.languages.isEmpty() || c.languages.any { l -> pin.languages.any { it.equals(l, ignoreCase = true) } })
    }
    val best = matching.sortedWith(
        compareByDescending<PinCandidate> { it.seeders ?: 0 }
            .thenByDescending { normalizePinHash(it.infohash) == pin.infohash }
            .thenBy { c -> if (pin.sizeBytes != null && c.sizeBytes != null) kotlin.math.abs(c.sizeBytes - pin.sizeBytes) else Long.MAX_VALUE }
    ).firstOrNull() ?: return PinResolution.None
    return if (normalizePinHash(best.infohash) == pin.infohash) PinResolution.Exact(best) else PinResolution.Similar(best)
}

/**
 * SharedPreferences wrapper. Pins live in "pinned_sources" (included in cloud backup) or, when
 * the user disabled `backup_pins_enabled`, in "pinned_sources_local" (never in backup rules).
 * [backupEnabled] is read on every access so toggling takes effect; call [applyBackupPreference]
 * after the toggle changes to move the data.
 */
class PinnedSourceStore(context: Context, private val backupEnabled: () -> Boolean = { true }) {
    private val appContext = context.applicationContext
    private val backed = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val local = appContext.getSharedPreferences(PREFS_NAME_LOCAL, Context.MODE_PRIVATE)
    private val active get() = if (backupEnabled()) backed else local

    @Synchronized
    fun load(): List<PinnedSource> = read(active)

    @Synchronized
    fun save(pins: List<PinnedSource>) {
        check(active.edit().putString(KEY_PINS, encodePinnedSources(pins)).commit()) { "Could not save pinned sources" }
    }

    /** Moves stored pins to the file matching the current toggle and empties the other (so no magnets linger in backup). */
    @Synchronized
    fun applyBackupPreference() {
        val (from, to) = if (backupEnabled()) local to backed else backed to local
        val moving = read(from)
        if (moving.isNotEmpty()) {
            val merged = restorePins(read(to), moving)
            check(to.edit().putString(KEY_PINS, encodePinnedSources(merged)).commit()) { "Could not move pinned sources" }
        }
        from.edit().remove(KEY_PINS).commit()
    }

    /** "Borrar todo": wipes pins from both files. */
    @Synchronized
    fun clearAll() {
        backed.edit().remove(KEY_PINS).commit()
        local.edit().remove(KEY_PINS).commit()
    }

    private fun read(prefs: android.content.SharedPreferences): List<PinnedSource> {
        val raw = prefs.getString(KEY_PINS, null) ?: return emptyList()
        return try {
            parsePinnedSources(raw)
        } catch (_: JSONException) {
            prefs.edit().putString("$KEY_PINS-recovery-${System.currentTimeMillis()}", raw).commit()
            emptyList()
        }
    }

    companion object {
        const val PREFS_NAME = "pinned_sources"
        const val PREFS_NAME_LOCAL = "pinned_sources_local"
        const val KEY_PINS = "pins"
    }
}
