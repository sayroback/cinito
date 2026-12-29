package org.cinito.online.cast

import java.util.Locale

/**
 * Pure subtitle format normalization shared by HTTP serving (DLNA/webOS/CC1AD845)
 * and upcoming CAF custom-channel Blob delivery.
 */
object SubtitlePipelineService {
    fun convertBytes(
        rawBytes: ByteArray,
        fileName: String,
        asWebVtt: Boolean,
    ): String {
        val decodedText = SubtitleFormatConverter.decodeSubtitleBytes(rawBytes)
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return if (asWebVtt) {
            when (ext) {
                "ass", "ssa" -> SubtitleFormatConverter.assToWebVtt(decodedText)
                "vtt" -> normalizeWebVttHeader(decodedText)
                else -> SubtitleFormatConverter.srtToWebVtt(decodedText)
            }
        } else {
            when (ext) {
                "vtt" -> SubtitleFormatConverter.vttToSrt(decodedText)
                "ass", "ssa" -> SubtitleFormatConverter.vttToSrt(SubtitleFormatConverter.assToWebVtt(decodedText))
                else -> decodedText
            }
        }
    }

    /** Ensures UTF-8 WebVTT starts cleanly with `WEBVTT` (strips BOM that older Chromecast Gen 2 rejects). */
    fun normalizeWebVttHeader(rawVtt: String): String {
        val stripped = rawVtt.removePrefix("\uFEFF").trimStart()
        return if (stripped.startsWith("WEBVTT")) stripped else "WEBVTT\n\n$stripped"
    }
}
