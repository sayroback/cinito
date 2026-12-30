package webtor.app.local

/** Title and year guessed from a file name. Local only: nothing here touches the network. */
data class ParsedLocalName(
    val title: String,
    val year: Int?,
    val season: Int? = null,
    val episode: Int? = null,
)

/**
 * Pure, offline parser of scene-style file names ("Mi.Pelicula.2019.1080p.BluRay.x264-GRP.mkv").
 * It cuts the name at the first year, `SxxExx`, or release tag and cleans the rest into a title.
 * It never fails: an unparseable name returns the cleaned stem as the title.
 */
object LocalFilenameParser {
    private val EXTENSION = Regex("\\.(mp4|m4v|mkv|webm|mov|avi)$", RegexOption.IGNORE_CASE)
    private val BRACKET_GROUPS = Regex("\\[[^\\]]*\\]|\\{[^\\}]*\\}")
    private val SEASON_EPISODE = Regex("(?i)^s(\\d{1,2})[ ._-]?e(\\d{1,3})(?:e\\d{1,3})*$")
    private val ALT_SEASON_EPISODE = Regex("(?i)^(\\d{1,2})x(\\d{2,3})$")
    private val YEAR = Regex("^(?:\\(?(19\\d{2}|20\\d{2})\\)?)$")
    private val RELEASE_TAGS = setOf(
        "480p", "576p", "720p", "1080p", "1080i", "2160p", "4k", "uhd", "hdr", "hdr10", "dv",
        "bluray", "blu-ray", "bdrip", "brrip", "webrip", "web-dl", "webdl", "web", "hdtv", "hdrip", "dvdrip", "dvdscr",
        "x264", "x265", "h264", "h265", "hevc", "avc", "xvid", "divx", "10bit", "8bit",
        "aac", "ac3", "dts", "ddp5", "dd5", "atmos", "flac",
        "remux", "proper", "repack", "extended", "unrated", "internal",
        "latino", "castellano", "dual", "multi", "subs", "subbed", "dubbed", "esp", "eng",
    )
    private const val MAX_TITLE = 120

    fun parse(fileName: String): ParsedLocalName {
        val rawStem = fileName.replace(EXTENSION, "")
        val stem = rawStem.replace(BRACKET_GROUPS, " ")
        val spaced = if (rawStem.contains(' ')) stem else stem.replace('.', ' ').replace('_', ' ')
        val tokens = spaced.split(Regex("[\\s]+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return ParsedLocalName(cleanFallback(fileName), null)

        var yearAt = -1
        var seasonEpisodeAt = -1
        var tagAt = -1
        var year: Int? = null
        var season: Int? = null
        var episode: Int? = null
        for ((i, raw) in tokens.withIndex()) {
            if (i == 0) continue // A leading number is part of the title ("2012", "1917").
            val token = raw.trim('-', '(', ')', '[', ']')
            if (seasonEpisodeAt < 0) {
                val se = SEASON_EPISODE.matchEntire(token) ?: ALT_SEASON_EPISODE.matchEntire(token)
                if (se != null) {
                    season = se.groupValues[1].toInt()
                    episode = se.groupValues[2].toInt()
                    seasonEpisodeAt = i
                    continue
                }
            }
            if (yearAt < 0) {
                val y = YEAR.matchEntire(raw)
                if (y != null) {
                    year = y.groupValues[1].toInt()
                    yearAt = i
                    continue
                }
            }
            if (tagAt < 0 && token.lowercase() in RELEASE_TAGS) tagAt = i
        }
        val cut = listOf(yearAt, seasonEpisodeAt, tagAt).filter { it >= 0 }.minOrNull() ?: tokens.size
        val title = tokens.take(cut).joinToString(" ").trim(' ', '-', '.', '_').take(MAX_TITLE)
        return ParsedLocalName(title.ifBlank { cleanFallback(fileName) }, year, season, episode)
    }

    private fun cleanFallback(fileName: String): String =
        fileName.replace(EXTENSION, "").replace('.', ' ').replace('_', ' ').trim().take(MAX_TITLE)
            .ifBlank { LOCAL_UNNAMED }
}
