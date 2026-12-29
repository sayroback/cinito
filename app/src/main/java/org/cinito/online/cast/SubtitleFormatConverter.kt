package org.cinito.online.cast

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

/**
 * Pure subtitle decoding and format transcoding (SRT/ASS/SSA/WebVTT) for TV receivers and DLNA renderers.
 */
object SubtitleFormatConverter {
    private val SRT_TIMESTAMP = Regex("""(\d{1,2}):(\d{2}:\d{2}),(\d{3})\s*-->\s*(\d{1,2}):(\d{2}:\d{2}),(\d{3})""")
    private val VTT_TIMESTAMP = Regex("""^(?:(\d{1,2}):)?(\d{2}):(\d{2})\.(\d{1,3})$""")
    private val ASS_OVERRIDE_TAG = Regex("""\{[^}\r\n]*\}""")
    private val VTT_INLINE_TAG = Regex("""</?(?:c|v)(?:\.[^>\s]*)?(?:\s+[^>]*)?>|<\d{1,2}:\d{2}(?::\d{2})?\.\d{3}>""")

    /** Decodes subtitle bytes using UTF-8/UTF-16 BOM, strict UTF-8 validation, or Windows-1252/ISO-8859-1 fallback. */
    fun decodeSubtitleBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        val utf8Decoded = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull()
        if (utf8Decoded != null) return utf8Decoded

        val fallbackCharset = runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)
        return String(bytes, fallbackCharset)
    }

    fun srtToWebVtt(rawSrt: String): String {
        val cleaned = rawSrt.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val withoutTags = ASS_OVERRIDE_TAG.replace(cleaned, "")
        val converted = SRT_TIMESTAMP.replace(withoutTags) { m ->
            val h1 = m.groupValues[1].padStart(2, '0')
            val h2 = m.groupValues[4].padStart(2, '0')
            "$h1:${m.groupValues[2]}.${m.groupValues[3]} --> $h2:${m.groupValues[5]}.${m.groupValues[6]}"
        }
        val trimmed = converted.trimStart()
        return if (trimmed.startsWith("WEBVTT")) trimmed else "WEBVTT\n\n$trimmed\n"
    }

    /** Converts ASS/SSA dialogue events into clean WebVTT cues. */
    fun assToWebVtt(rawAss: String): String {
        val normalized = rawAss.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        var inEvents = false
        var startIdx = 1
        var endIdx = 2
        var textIdx = 9
        var columnCount = 10
        val cues = mutableListOf<String>()

        for (rawLine in normalized.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith(";")) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                inEvents = line.equals("[Events]", ignoreCase = true)
                continue
            }
            if (!inEvents) continue

            if (line.startsWith("Format:", ignoreCase = true)) {
                val cols = line.substringAfter(':').split(',').map { it.trim().lowercase(Locale.ROOT) }
                if (cols.isNotEmpty()) {
                    columnCount = cols.size
                    cols.indexOf("start").takeIf { it >= 0 }?.let { startIdx = it }
                    cols.indexOf("end").takeIf { it >= 0 }?.let { endIdx = it }
                    cols.indexOf("text").takeIf { it >= 0 }?.let { textIdx = it }
                }
                continue
            }

            if (line.startsWith("Dialogue:", ignoreCase = true)) {
                val body = line.substringAfter(':').trimStart()
                val parts = body.split(',', limit = columnCount.coerceAtLeast(textIdx + 1))
                if (parts.size <= maxOf(startIdx, endIdx, textIdx)) continue
                val startVtt = assTimestampToVtt(parts[startIdx].trim()) ?: continue
                val endVtt = assTimestampToVtt(parts[endIdx].trim()) ?: continue
                val cleanedText = ASS_OVERRIDE_TAG.replace(parts[textIdx], "")
                    .replace("\\N", "\n")
                    .replace("\\n", "\n")
                    .replace("\\h", " ")
                    .lines()
                    .joinToString("\n") { it.trim() }
                    .trim()
                if (cleanedText.isEmpty()) continue
                cues += "$startVtt --> $endVtt\n$cleanedText"
            }
        }

        return if (cues.isEmpty()) {
            "WEBVTT\n\n"
        } else {
            "WEBVTT\n\n${cues.joinToString("\n\n")}\n"
        }
    }

    /** Converts WebVTT cues into standard SubRip (.srt) format for DLNA/legacy TV renderers. */
    fun vttToSrt(rawVtt: String): String {
        val normalized = rawVtt.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val blocks = normalized.split(Regex("""\n\s*\n"""))
        val srtCues = mutableListOf<String>()
        var cueNum = 1

        for (rawBlock in blocks) {
            val lines = rawBlock.lines().map { it.trimEnd() }.dropWhile { it.isBlank() }
            if (lines.isEmpty()) continue
            val first = lines.first().trim()
            if (first.startsWith("WEBVTT", ignoreCase = true) ||
                first.startsWith("NOTE", ignoreCase = true) ||
                first.startsWith("STYLE", ignoreCase = true) ||
                first.startsWith("REGION", ignoreCase = true)
            ) {
                continue
            }

            val timingIdx = lines.indexOfFirst { "-->" in it }
            if (timingIdx < 0) continue

            val timingLine = lines[timingIdx]
            val arrowParts = timingLine.split("-->", limit = 2)
            if (arrowParts.size != 2) continue
            val startToken = arrowParts[0].trim().split(Regex("""\s+"""), limit = 2).firstOrNull().orEmpty()
            val endToken = arrowParts[1].trim().split(Regex("""\s+"""), limit = 2).firstOrNull().orEmpty()
            val startSrt = vttTimestampToSrt(startToken) ?: continue
            val endSrt = vttTimestampToSrt(endToken) ?: continue

            val text = lines.drop(timingIdx + 1)
                .joinToString("\n") { VTT_INLINE_TAG.replace(it, "") }
                .trim()
            if (text.isEmpty()) continue

            srtCues += "${cueNum++}\n$startSrt --> $endSrt\n$text"
        }

        return if (srtCues.isEmpty()) "" else "${srtCues.joinToString("\n\n")}\n"
    }

    private fun assTimestampToVtt(ts: String): String? {
        val parts = ts.split(':')
        if (parts.size != 3) return null
        val h = parts[0].trim().toIntOrNull() ?: return null
        val m = parts[1].trim().toIntOrNull() ?: return null
        val secParts = parts[2].trim().split('.', ',')
        if (secParts.size != 2) return null
        val s = secParts[0].toIntOrNull() ?: return null
        val fracRaw = secParts[1].filter { it.isDigit() }
        if (fracRaw.isEmpty()) return null
        val ms = fracRaw.take(3).padEnd(3, '0')
        return String.format(Locale.ROOT, "%02d:%02d:%02d.%s", h, m, s, ms)
    }

    private fun vttTimestampToSrt(ts: String): String? {
        val match = VTT_TIMESTAMP.matchEntire(ts.trim()) ?: return null
        val h = (match.groupValues[1].ifEmpty { "0" }).padStart(2, '0')
        val m = match.groupValues[2]
        val s = match.groupValues[3]
        val ms = match.groupValues[4].padEnd(3, '0')
        return "$h:$m:$s,$ms"
    }
}
