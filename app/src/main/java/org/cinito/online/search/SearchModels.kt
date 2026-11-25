package org.cinito.online.search

import org.cinito.online.metadata.AudioLanguageTag
import org.cinito.online.metadata.MediaLanguageClassifier
import org.cinito.online.metadata.MediaTitleParser
import org.cinito.online.metadata.ParsedMediaTitle
import java.security.MessageDigest
import java.util.Locale

enum class SearchCategory(val label: String) {
    All("Todo"),
    Movies("Películas"),
    Series("Series"),
    Anime("Anime"),
    Other("Otros"),
    Adult("+18"),
}

enum class SearchLanguageFilter(val label: String) {
    PrioritizeLatino("Latino primero"),
    OnlyLatino("Solo Latino / Dual"),
    SpanishAll("Español (Lat + Cast)"),
    AllLanguages("Todos los idiomas"),
}

data class TorrentSearchResult(
    val id: String,
    val title: String,
    val parsed: ParsedMediaTitle,
    val sizeText: String?,
    val sizeBytes: Long?,
    val seeders: Int,
    val peers: Int,
    val providerId: String,
    val providerName: String,
    val magnetUri: String,
    val infoHash: String?,
    val uploadDateEpochSec: Long? = null,
    val category: SearchCategory = SearchCategory.All,
    val posterUrl: String? = null,
    val imdbId: String? = null,
    val detailsUrl: String? = null,
    val description: String? = null,
    val languageTag: AudioLanguageTag = AudioLanguageTag.Other,
    val languageEvidence: String? = null,
    /** Confianza [0,1] de [languageTag]; etiquetas de audio < 0,95 ya se degradaron a Unknown. */
    val languageConfidence: Double = 1.0,
    val sourceRecordId: String? = null,
) {
    val normalizedInfoHash: String?
        get() = SearchUtils.normalizedInfoHash(this)
}

data class SearchTitleResolution(
    val displayTitle: String,
    val originalTitle: String? = null,
    val year: Int? = null,
    val imdbId: String? = null,
    val mediaType: String? = null,
)

data class SearchProviderInfo(
    val id: String,
    val name: String,
    val url: String,
    val categories: Set<SearchCategory>,
    val isTorznab: Boolean = false,
    val enabledByDefault: Boolean = true,
    val supportsNonEnglishQueries: Boolean = true,
    val maxQueriesPerSearch: Int = 3,
    val supportsImdbSearch: Boolean = false,
    val requiresImdbSearch: Boolean = supportsImdbSearch,
    val supportsAdultContent: Boolean = false,
    val hasStrictAdultCategory: Boolean = false,
    /** El proveedor entrega peers reales (no 0 fijo). */
    val reportsPeers: Boolean = true,
    /** El proveedor entrega categoría por resultado; si no, el filtro de categoría es solo por proveedor. */
    val reportsCategory: Boolean = true,
    /** Límite duro de resultados por consulta que aplica el proveedor; null = desconocido. */
    val maxResults: Int? = null,
)

data class TorznabConfig(
    val id: String,
    val name: String,
    val url: String,
    val apiKey: String,
    val categories: Set<SearchCategory> = setOf(SearchCategory.Movies, SearchCategory.Series, SearchCategory.Anime),
)

data class SearchRequestOptions(
    val broadGeneralSearch: Boolean = false,
    val hideAdultContent: Boolean = true,
    val adultOnly: Boolean = false,
    val languageFilter: SearchLanguageFilter = SearchLanguageFilter.PrioritizeLatino,
)

interface TorrentSearchProvider {
    val info: SearchProviderInfo
    suspend fun search(query: String, category: SearchCategory): List<TorrentSearchResult>
    suspend fun search(
        query: String,
        category: SearchCategory,
        options: SearchRequestOptions,
    ): List<TorrentSearchResult> = search(query, category)
    suspend fun searchByImdb(
        imdbId: String,
        category: SearchCategory,
        season: Int? = null,
        episode: Int? = null,
        mediaTypeHint: String? = null,
    ): List<TorrentSearchResult> = emptyList()
    /** Variante con opciones de la petición (filtro de idioma, adulto). Por defecto delega en la básica. */
    suspend fun searchByImdb(
        imdbId: String,
        category: SearchCategory,
        season: Int?,
        episode: Int?,
        mediaTypeHint: String?,
        options: SearchRequestOptions,
    ): List<TorrentSearchResult> = searchByImdb(imdbId, category, season, episode, mediaTypeHint)
    suspend fun latest(category: SearchCategory): List<TorrentSearchResult> = emptyList()
    suspend fun enrichResult(result: TorrentSearchResult): TorrentSearchResult = result
}

object SearchUtils {
    val DEFAULT_TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://open.demonii.com:1337/announce",
        "udp://open.tracker.cl:1337/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://explodie.org:6969/announce",
        "udp://tracker.qu.ax:6969/announce",
        "udp://tracker.dler.org:6969/announce",
    )

    private val BTIH_HEX = Regex("""(?i)xt=urn:btih:([a-f0-9]{40}|[a-z2-7]{32})""")
    private val TR_PARAM_REGEX = Regex("""(?i)[?&]tr=([^&]+)""")

    fun extractInfoHash(magnetUri: String): String? =
        BTIH_HEX.find(magnetUri)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT)

    fun normalizedInfoHash(result: TorrentSearchResult): String? {
        val raw = result.infoHash?.takeIf { it.isNotBlank() } ?: extractInfoHash(result.magnetUri)
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return decodeInfoHashBytes(clean)?.first ?: clean.lowercase(Locale.ROOT)
    }

    fun extractTrackersFromMagnet(magnetUri: String): List<String> =
        TR_PARAM_REGEX.findAll(magnetUri)
            .mapNotNull { runCatching { java.net.URLDecoder.decode(it.groupValues[1], "UTF-8") }.getOrNull() }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()

    /**
     * Normalizes a 40-char hex or 32-char Base32 infoHash into `(canonicalHex40, raw20Bytes)`.
     */
    fun decodeInfoHashBytes(rawOrHex: String): Pair<String, ByteArray>? {
        val clean = rawOrHex.trim().lowercase(Locale.ROOT)
        if (clean.length == 40 && clean.all { it in '0'..'9' || it in 'a'..'f' }) {
            val out = ByteArray(20)
            for (i in 0 until 20) {
                out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
            return clean to out
        }
        if (clean.length == 32) {
            val bytes = decodeBase32(clean) ?: return null
            if (bytes.size != 20) return null
            val hex = bytes.joinToString("") { "%02x".format(it) }
            return hex to bytes
        }
        return null
    }

    private fun decodeBase32(input: String): ByteArray? {
        val alphabet = "abcdefghijklmnopqrstuvwxyz234567"
        val out = ByteArray(input.length * 5 / 8)
        var buffer = 0
        var bitsLeft = 0
        var idx = 0
        for (ch in input) {
            val v = alphabet.indexOf(ch)
            if (v < 0) return null
            buffer = (buffer shl 5) or v
            bitsLeft += 5
            if (bitsLeft >= 8) {
                out[idx++] = ((buffer shr (bitsLeft - 8)) and 0xFF).toByte()
                bitsLeft -= 8
            }
        }
        return if (idx == out.size) out else out.copyOf(idx)
    }

    fun encodeUrl(value: String): String =
        java.net.URLEncoder.encode(value.trim(), "UTF-8").replace("+", "%20")

    fun enrichMagnetTrackers(magnetUri: String, minTrackers: Int = 3): String {
        if (!magnetUri.startsWith("magnet:?", ignoreCase = true)) return magnetUri
        val existing = extractTrackersFromMagnet(magnetUri)
            .mapTo(LinkedHashSet()) { it.trim().lowercase(Locale.ROOT) }
        if (existing.size >= minTrackers) return magnetUri
        val additions = DEFAULT_TRACKERS.filter { tr ->
            existing.add(tr.lowercase(Locale.ROOT))
        }
        if (additions.isEmpty()) return magnetUri
        return magnetUri + additions.joinToString("") { "&tr=${encodeUrl(it)}" }
    }

    fun buildMagnet(infoHash: String, displayName: String? = null): String {
        val cleanHash = infoHash.trim().lowercase(Locale.ROOT)
        val tr = DEFAULT_TRACKERS.joinToString("&") { "tr=$it" }
        val dn = displayName?.takeIf { it.isNotBlank() }?.let { "&dn=${encodeUrl(it)}" }.orEmpty()
        return "magnet:?xt=urn:btih:$cleanHash$dn&$tr"
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    fun parseSizeToBytes(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val match = Regex(
            """(?i)(\d[\d.,]*)\s*(TiB|GiB|MiB|KiB|TB|GB|MB|KB|To|Go|Mo|Ko|B)\b""",
        ).find(raw) ?: return null
        val numeric = normalizeLocalizedDecimal(match.groupValues[1]) ?: return null
        if (!numeric.isFinite() || numeric <= 0.0) return null
        val unit = match.groupValues[2].uppercase(Locale.ROOT)
        val factor = when (unit) {
            "TIB" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
            "GIB" -> 1024.0 * 1024.0 * 1024.0
            "MIB" -> 1024.0 * 1024.0
            "KIB" -> 1024.0
            "TB", "TO" -> 1000.0 * 1000.0 * 1000.0 * 1000.0
            "GB", "GO" -> 1000.0 * 1000.0 * 1000.0
            "MB", "MO" -> 1000.0 * 1000.0
            "KB", "KO" -> 1000.0
            else -> 1.0
        }
        val bytes = (numeric * factor).toLong()
        return bytes.takeIf { it > 0L }
    }

    private fun normalizeLocalizedDecimal(rawNumber: String): Double? {
        val cleaned = rawNumber.trim()
        if (cleaned.isEmpty()) return null
        val hasComma = ',' in cleaned
        val hasDot = '.' in cleaned
        val normalized = when {
            hasComma && hasDot -> {
                // Whichever separator appears last is the decimal point.
                if (cleaned.lastIndexOf(',') > cleaned.lastIndexOf('.')) {
                    cleaned.replace(".", "").replace(',', '.')
                } else {
                    cleaned.replace(",", "")
                }
            }
            hasComma -> {
                val parts = cleaned.split(',')
                when {
                    parts.size > 2 -> cleaned.replace(",", "")
                    parts[1].length == 3 && parts[0].toLongOrNull()?.let { it >= 10L } == true ->
                        cleaned.replace(",", "")
                    else -> cleaned.replace(',', '.')
                }
            }
            else -> {
                val parts = cleaned.split('.')
                if (parts.size > 2) cleaned.replace(".", "") else cleaned
            }
        }
        return normalized.toDoubleOrNull()
    }

    fun stableId(providerId: String, key: String): String {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest("$providerId:$key".toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }
        return "$providerId:$hash"
    }

    private val SPAM_EXEC_SUFFIX = Regex("""(?i)(?:\.|[\s\-_]+downloader\.)(?:exe|msi|scr|bat|cmd|apk|lnk)\s*$""")
    /**
     * Título. "xXx" es franquicia (no adulto) si va seguido de ":", "(", año, "Reactivated",
     * "Return of Xander Cage" o "State of the Union". "fetish", "erotica" y "vixen" son palabras comunes: fuera.
     */
    private val ADULT_CONTENT_REGEX = Regex(
        """(?i)(?:^|[\s.\-_(\[/,|])(xxx(?![\s._-]*(?:[:(]|(?:19|20)\d{2}(?!\d)|reactivated(?!\p{L})|return[\s._-]+of[\s._-]+xander[\s._-]+cage|state[\s._-]+of[\s._-]+the[\s._-]+union))|porno?|hentai|nsfw|onlyfans|brazzers|bangbros|naughtyamerica|realitykings|mofos|blacked|tushy|javhd|jav|milf|bdsm|18\+|fc2|caribbeancom|1pondo|pornhub|xvideos|xnxx|fansly|manyvids|chaturbate|camsoda|stripchat|adult[\s._-]*(?:video|movie|film|pack)|hardcore[\s._-]*porn)(?:$|[\s.\-_)\]/,|])""",
    )

    /** Descripción: solo términos fuertes; las palabras comunes no bastan. */
    private val ADULT_DESCRIPTION_REGEX = Regex(
        """(?i)(?:^|[\s.\-_(\[/,|])(porno?|hentai|nsfw|onlyfans|brazzers|bangbros|pornhub|xvideos|xnxx|fansly|manyvids|chaturbate|camsoda|stripchat|adult[\s._-]*(?:video|movie|film|pack)|hardcore[\s._-]*porn)(?:$|[\s.\-_)\]/,|])""",
    )

    fun isExecutableSpam(title: String): Boolean = SPAM_EXEC_SUFFIX.containsMatchIn(title.trim())

    fun isAdultContent(title: String, description: String? = null): Boolean {
        if (ADULT_CONTENT_REGEX.containsMatchIn(title)) return true
        return !description.isNullOrBlank() && ADULT_DESCRIPTION_REGEX.containsMatchIn(description)
    }

    fun makeResult(
        providerId: String,
        providerName: String,
        title: String,
        magnetUri: String,
        sizeText: String? = null,
        sizeBytes: Long? = parseSizeToBytes(sizeText),
        seeders: Int = 0,
        peers: Int = 0,
        uploadDateEpochSec: Long? = null,
        category: SearchCategory = SearchCategory.All,
        posterUrl: String? = null,
        imdbId: String? = null,
        detailsUrl: String? = null,
        description: String? = null,
        providerLanguageField: String? = null,
        subtitleLanguageField: String? = null,
        sourceRecordId: String? = null,
    ): TorrentSearchResult {
        val enrichedMagnet = enrichMagnetTrackers(magnetUri)
        val hash = extractInfoHash(enrichedMagnet)
        val parsed = MediaTitleParser.parse(title, isAnimeHint = category == SearchCategory.Anime)
        val lang = MediaLanguageClassifier.classify(
            title = title,
            description = description,
            providerLanguageField = providerLanguageField,
            subtitleLanguageField = subtitleLanguageField,
        )
        val normalizedSizeBytes = sizeBytes?.takeIf { it > 0L } ?: parseSizeToBytes(sizeText)
        return TorrentSearchResult(
            id = stableId(providerId, hash ?: title),
            title = title,
            parsed = parsed,
            sizeText = sizeText ?: normalizedSizeBytes?.let(::formatBytes),
            sizeBytes = normalizedSizeBytes,
            seeders = seeders.coerceAtLeast(0),
            peers = peers.coerceAtLeast(0),
            providerId = providerId,
            providerName = providerName,
            magnetUri = enrichedMagnet,
            infoHash = hash,
            uploadDateEpochSec = uploadDateEpochSec,
            category = category,
            posterUrl = posterUrl?.takeIf { it.startsWith("https://") },
            imdbId = imdbId,
            detailsUrl = detailsUrl?.takeIf { it.startsWith("https://") },
            description = description?.takeIf { it.isNotBlank() },
            languageTag = lang.tag,
            languageEvidence = lang.matchedEvidence,
            languageConfidence = lang.confidence,
            sourceRecordId = sourceRecordId,
        )
    }
}
