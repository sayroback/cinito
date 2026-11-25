package org.cinito.online.search

import android.util.Log
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Pure-Java/Kotlin XML parser via Jsoup Parser.xmlParser() (does not resolve external entities / XXE).
 */
class TorznabXmlParser(
    private val providerId: String,
    private val providerName: String,
) {
    fun parse(xml: String): List<TorrentSearchResult> {
        if (xml.isBlank()) return emptyList()
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        var discarded = 0
        val results = doc.select("channel > item").mapNotNull { item ->
            runCatching { parseItem(item) }
                .onFailure { discarded++ }
                .getOrNull()
        }
        if (discarded > 0) {
            Log.w(PROVIDER_LOG_TAG, "torznab $providerId: $discarded item(s) descartados por error de parseo")
        }
        return results
    }

    private fun parseItem(item: Element): TorrentSearchResult? {
        val title = item.selectFirst("title")?.ownText()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val magnetAttr = item.select("torznab|attr[name=magneturl]").firstOrNull()?.attr("value")
        val infoHashAttr = item.select("torznab|attr[name=infohash]").firstOrNull()?.attr("value")
        val linkText = item.selectFirst("link")?.ownText()?.takeIf { it.startsWith("magnet:") }
        val enclosureMagnet = item.selectFirst("enclosure")?.attr("url")?.takeIf { it.startsWith("magnet:") }

        val magnet = magnetAttr?.takeIf { it.startsWith("magnet:") }
            ?: linkText
            ?: enclosureMagnet
            ?: infoHashAttr?.takeIf { it.isNotBlank() }?.let { SearchUtils.buildMagnet(it, title) }
            ?: return null

        val sizeBytes = item.selectFirst("size")?.ownText()?.toLongOrNull()
            ?: item.select("torznab|attr[name=size]").firstOrNull()?.attr("value")?.toLongOrNull()
        val seeders = item.select("torznab|attr[name=seeders]").firstOrNull()?.attr("value")?.toIntOrNull() ?: 0
        val peers = item.select("torznab|attr[name=peers]").firstOrNull()?.attr("value")?.toIntOrNull() ?: 0
        val pubDateEpoch = item.selectFirst("pubDate")?.ownText()?.let {
            runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond() }.getOrNull()
        }
        // Varias categorías: gana la más específica según CATEGORY_PRIORITY (no la primera).
        val category = item.select("torznab|attr[name=category]")
            .mapNotNull { it.attr("value").toIntOrNull() }
            .map { categoryOf(it) }
            .minByOrNull { CATEGORY_PRIORITY.indexOf(it) }
            ?: SearchCategory.Other

        return SearchUtils.makeResult(
            providerId = providerId,
            providerName = providerName,
            title = title,
            magnetUri = magnet,
            sizeBytes = sizeBytes,
            seeders = seeders,
            peers = peers,
            uploadDateEpochSec = pubDateEpoch,
            category = category,
        )
    }

    private fun categoryOf(catCode: Int): SearchCategory = when (catCode) {
        in 2000..2999 -> SearchCategory.Movies
        in 5000..5999 -> if (catCode == 5070) SearchCategory.Anime else SearchCategory.Series
        in 6000..6999 -> SearchCategory.Adult
        else -> SearchCategory.Other
    }

    companion object {
        /**
         * Orden de especificidad (índice menor = gana). Adult va primero para que un ítem marcado
         * como XXX no quede visible como Movies/Series; el spec solo listaba Anime > Series > Movies > Other.
         */
        private val CATEGORY_PRIORITY = listOf(
            SearchCategory.Adult,
            SearchCategory.Anime,
            SearchCategory.Series,
            SearchCategory.Movies,
            SearchCategory.Other,
        )
    }
}
