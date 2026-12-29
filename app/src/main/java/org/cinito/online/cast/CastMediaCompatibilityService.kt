package org.cinito.online.cast

import java.util.Locale

data class CastCompatibilityAdvice(
    val capabilities: CastDeviceCapabilities,
    val recommendedAudioIndex: Int?,
    val audioSwitchedToCompatibleTrack: Boolean = false,
    val needsAudioTranscodeToAac: Boolean = false,
    val videoUnsupportedHevc: Boolean = false,
    val warningNotice: String? = null,
)

/**
 * Evaluates media/device codec compatibility before casting.
 * Prevents silent audio or black-screen failures on strict hardware like Chromecast 2nd Gen
 * by preferring compatible AAC tracks when present and surfacing actionable notices otherwise.
 */
object CastMediaCompatibilityService {
    private val HEVC_TITLE_REGEX = Regex("""(?i)(?:^|[\s._\-\[\(])(hevc|h\.?265|x265)(?:$|[\s._\-\]\)])""")

    fun evaluate(
        device: CastDevice,
        media: CastMediaSource,
        requestedAudioIndex: Int?,
        videoCodecHint: String? = null,
    ): CastCompatibilityAdvice {
        val caps = CastDeviceProfileResolver.resolve(device)
        val hevcDetected = !CastDeviceProfileResolver.isVideoCodecSupported(videoCodecHint, caps) ||
            (!caps.supportsHevc && looksLikeHevcTitle(media.title))

        val tracks = media.audioTracks
        val selectedTrack = requestedAudioIndex?.let { idx -> tracks.firstOrNull { it.index == idx } }
            ?: tracks.firstOrNull()

        var recommendedIdx = selectedTrack?.index ?: requestedAudioIndex
        var switched = false
        var needsTranscode = false

        if (selectedTrack != null && CastDeviceProfileResolver.requiresAudioTranscode(selectedTrack.codec, caps)) {
            val safeTracks = tracks.filter { !CastDeviceProfileResolver.requiresAudioTranscode(it.codec, caps) }
            val sameLangSafe = selectedTrack.language?.let { lang ->
                safeTracks.firstOrNull { it.language.equals(lang, ignoreCase = true) }
            }
            val fallbackSafe = sameLangSafe ?: safeTracks.firstOrNull()
            if (fallbackSafe != null) {
                recommendedIdx = fallbackSafe.index
                switched = true
            } else {
                needsTranscode = true
            }
        }

        val notice = when {
            hevcDetected -> "Chromecast 2ª gen no soporta video HEVC/H.265; elige una versión H.264."
            switched -> "Se eligió pista de audio compatible (AAC) para ${device.name}."
            needsTranscode -> "Audio ${selectedTrack?.codec?.uppercase(Locale.ROOT) ?: "surround"} no soportado en Chromecast 2ª gen (requiere pista AAC)."
            else -> null
        }

        return CastCompatibilityAdvice(
            capabilities = caps,
            recommendedAudioIndex = recommendedIdx,
            audioSwitchedToCompatibleTrack = switched,
            needsAudioTranscodeToAac = needsTranscode,
            videoUnsupportedHevc = hevcDetected,
            warningNotice = notice,
        )
    }

    private fun looksLikeHevcTitle(title: String): Boolean =
        HEVC_TITLE_REGEX.containsMatchIn(title)
}
