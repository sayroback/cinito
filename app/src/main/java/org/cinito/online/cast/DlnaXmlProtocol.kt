package org.cinito.online.cast

import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.util.Locale

/**
 * Pure DLNA DIDL-Lite, HTTP Range, container extension, and UPnP SOAP response helpers.
 */
object DlnaXmlProtocol {
    /** Preserves real container extensions on cast HTTP URLs because LG/DLNA renderers inspect URL suffixes. */
    fun mediaExtensionFor(title: String, mimeType: String): String {
        val ext = title.trim().substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext in setOf("mkv", "mp4", "m4v", "webm", "avi", "mov", "ts", "m2ts", "mp3", "flac")) {
            return if (ext == "m4v") ".mp4" else ".$ext"
        }
        val mime = mimeType.lowercase(Locale.ROOT)
        return when {
            "matroska" in mime || "mkv" in mime -> ".mkv"
            "webm" in mime -> ".webm"
            "mp2t" in mime -> ".ts"
            "msvideo" in mime || "avi" in mime -> ".avi"
            "quicktime" in mime -> ".mov"
            "mpeg" in mime && "audio" in mime -> ".mp3"
            "flac" in mime -> ".flac"
            else -> ".mp4"
        }
    }

    fun parseHttpRangeHeader(header: String?, totalLength: Long): LongRange? {
        if (header.isNullOrBlank() || totalLength <= 0L) return null
        val spec = header.trim().removePrefix("bytes=").takeIf { it != header.trim() } ?: return null
        if (spec.contains(',')) return null
        val parts = spec.split('-', limit = 2)
        if (parts.size != 2) return null
        val startStr = parts[0].trim()
        val endStr = parts[1].trim()

        return if (startStr.isEmpty()) {
            val suffix = endStr.toLongOrNull()?.takeIf { it > 0L } ?: return null
            val start = (totalLength - suffix).coerceAtLeast(0L)
            start until totalLength
        } else {
            val start = startStr.toLongOrNull()?.takeIf { it >= 0L && it < totalLength } ?: return null
            val end = if (endStr.isEmpty()) {
                totalLength - 1L
            } else {
                endStr.toLongOrNull()?.coerceAtLeast(start)?.coerceAtMost(totalLength - 1L) ?: return null
            }
            start..end
        }
    }

    fun escapeXml(value: String): String = buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    fun dlnaDidlMetadataXml(
        title: String,
        mediaUrl: String,
        mimeType: String,
        subtitleUrl: String? = null,
    ): String {
        val escTitle = escapeXml(title)
        val escUrl = escapeXml(mediaUrl)
        val escMime = escapeXml(mimeType)
        val subtitleTags = if (!subtitleUrl.isNullOrBlank()) {
            val escSub = escapeXml(subtitleUrl)
            """
            <pv:subtitleFileUri>$escSub</pv:subtitleFileUri>
            <sec:CaptionInfoEx sec:type="srt">$escSub</sec:CaptionInfoEx>
            """.trimIndent()
        } else {
            ""
        }
        return """
            <DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/" xmlns:sec="http://www.sec.co.kr/" xmlns:pv="http://www.pv.com/pvns/" xmlns:dlna="urn:schemas-dlna-org:metadata-1-0/">
              <item id="0" parentID="-1" restricted="1">
                <dc:title>$escTitle</dc:title>
                <upnp:class>object.item.videoItem.movie</upnp:class>
                <res protocolInfo="http-get:*:$escMime:DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000">$escUrl</res>
                $subtitleTags
              </item>
            </DIDL-Lite>
        """.trimIndent()
    }

    fun formatDlnaTime(positionMs: Long): String {
        val totalSec = (positionMs.coerceAtLeast(0L) / 1000L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return String.format(Locale.ROOT, "%02d:%02d:%02d", h, m, s)
    }

    fun parseDlnaTimeToMs(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val clean = raw.trim().substringBefore('.')
        val parts = clean.split(':')
        if (parts.size != 3) return 0L
        val h = parts[0].toLongOrNull() ?: return 0L
        val m = parts[1].toLongOrNull() ?: return 0L
        val s = parts[2].toLongOrNull() ?: return 0L
        return ((h * 3600L) + (m * 60L) + s) * 1000L
    }

    fun parseUpnpFaultMessage(xml: String): String? {
        if (xml.isBlank()) return null
        val doc = runCatching { Jsoup.parse(xml, "", Parser.xmlParser()) }.getOrNull() ?: return null
        val desc = doc.selectFirst("errorDescription")?.ownText()?.trim()?.takeIf { it.isNotEmpty() }
            ?: doc.selectFirst("faultstring")?.ownText()?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        val code = doc.selectFirst("errorCode")?.ownText()?.trim()?.takeIf { it.isNotEmpty() }
        return if (code != null) "$desc ($code)" else desc
    }

    fun parseDlnaVolume(xml: String): Float? {
        val doc = runCatching { Jsoup.parse(xml, "", Parser.xmlParser()) }.getOrNull() ?: return null
        val current = doc.selectFirst("CurrentVolume")?.ownText()?.trim()?.toFloatOrNull() ?: return null
        return (current / 100f).coerceIn(0f, 1f)
    }

    fun parseDlnaMute(xml: String): Boolean? {
        val doc = runCatching { Jsoup.parse(xml, "", Parser.xmlParser()) }.getOrNull() ?: return null
        val current = doc.selectFirst("CurrentMute")?.ownText()?.trim() ?: return null
        return current == "1" || current.equals("true", ignoreCase = true)
    }
}
