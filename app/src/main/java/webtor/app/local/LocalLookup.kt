package webtor.app.local

import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.cinito.online.metadata.MediaKind
import org.cinito.online.metadata.MediaTitleParser
import org.cinito.online.metadata.ParsedMediaTitle
import org.cinito.online.search.SearchUtils

/**
 * Network metadata for videos found in the user's folder (fase 2, R-SEC-9/10). Off by default: nothing
 * here runs unless `AppPreferences.localMetadataLookupEnabled` is on.
 *
 * What may leave the phone is ONLY a cleaned title and a year parsed from the FILE name, plus the IP of
 * the request. Never a path, a folder name, a document id, the file name itself or a name whose parsed
 * kind is [MediaKind.OTHER]. The providers are the existing ones (`MetadataRepository`), reached through [resolve].
 */
data class LocalLookupRequest(val key: String, val title: String, val year: Int?, val series: Boolean) {
    /** Same title/year/kind share one network answer. */
    val cacheKey: String get() = "${title.lowercase().filter { it.isLetterOrDigit() || it == ' ' }.trim()}|${year ?: 0}|${if (series) "s" else "m"}"

    /** The only shape sent to a provider. [ParsedMediaTitle.rawTitle] is the clean title, never the file name. */
    fun toParsed(): ParsedMediaTitle = ParsedMediaTitle(
        rawTitle = title, cleanTitle = title, year = year,
        kind = if (series) MediaKind.SERIES else MediaKind.MOVIE,
    )
}

data class LocalLookupAnswer(val title: String, val year: Int?)

object LocalLookupPlanner {
    const val RETRY_AFTER_MS = 7L * 24 * 60 * 60 * 1000
    const val MAX_PER_PASS = 24
    private const val MAX_TITLE = 120

    /**
     * Videos worth asking about now: lookup enabled, shown, readable, no title set by the user or an earlier
     * answer, not asked in the last [RETRY_AFTER_MS], a parsed movie/series/anime, not adult.
     * Newest first, at most [MAX_PER_PASS].
     */
    fun candidates(items: List<LocalItem>, enabled: Boolean, now: Long): List<LocalLookupRequest> {
        if (!enabled) return emptyList()
        val out = ArrayList<LocalLookupRequest>()
        for (item in items) {
            if (out.size >= MAX_PER_PASS) break
            if (item.hidden || item.availability != webtor.app.Availability.Available) continue
            if (item.hasTitleOverride) continue
            if (item.lookupAt > 0L && now - item.lookupAt < RETRY_AFTER_MS) continue
            requestFor(item)?.let { out += it }
        }
        return out
    }

    /** The request for [item], or null when its name must not leave the phone. */
    fun requestFor(item: LocalItem): LocalLookupRequest? {
        val parsed = MediaTitleParser.parse(item.name)
        if (parsed.kind == MediaKind.OTHER) return null
        val title = parsed.cleanTitle.trim()
        if (title.length < 2 || title.length > MAX_TITLE || title.none { it.isLetter() }) return null
        if (SearchUtils.isAdultContent(title) || SearchUtils.isAdultContent(item.name)) return null
        return LocalLookupRequest(item.key, title, parsed.year, series = parsed.kind != MediaKind.MOVIE)
    }
}

/**
 * Runs the lookups: up to [concurrency] at a time, one network call per distinct [LocalLookupRequest.cacheKey]
 * (answers and misses are cached for the life of the runner, so a title is never asked twice in a session).
 * A failure other than cancellation leaves the video unrecorded, so it is retried on the next pass;
 * [CancellationException] always propagates.
 */
class LocalLookupRunner(
    private val resolve: suspend (LocalLookupRequest) -> LocalLookupAnswer?,
    private val record: suspend (key: String, title: String?, year: Int?) -> Unit,
    private val concurrency: Int = 4,
) {
    private class Cached(val answer: LocalLookupAnswer?)

    private val cache = ConcurrentHashMap<String, Cached>()

    /** Returns how many videos were recorded. */
    suspend fun run(requests: List<LocalLookupRequest>): Int = coroutineScope {
        if (requests.isEmpty()) return@coroutineScope 0
        val gate = Semaphore(concurrency.coerceAtLeast(1))
        val distinct = requests.distinctBy { it.cacheKey }
        val failed = ConcurrentHashMap.newKeySet<String>()
        distinct.map { r ->
            async {
                if (cache.containsKey(r.cacheKey)) return@async
                gate.withPermit {
                    try {
                        cache[r.cacheKey] = Cached(resolve(r))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed += r.cacheKey
                    }
                }
            }
        }.awaitAll()
        var recorded = 0
        for (r in requests) {
            if (r.cacheKey in failed) continue
            val answer = cache[r.cacheKey]?.answer
            record(r.key, answer?.title, answer?.year)
            recorded++
        }
        recorded
    }

    fun clearCache() = cache.clear()
}
