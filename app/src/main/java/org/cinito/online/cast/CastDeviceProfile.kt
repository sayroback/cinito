package org.cinito.online.cast

import java.util.Locale

enum class CastDeviceProfileKind {
    LgWebOs,
    SonyBraviaGoogleTv,
    SonyBraviaLegacy,
    ChromecastGen2,
    ChromecastModern,
    AndroidTvGeneric,
    GenericDlna,
}

data class CastDeviceCapabilities(
    val profile: CastDeviceProfileKind,
    val supportsHevc: Boolean,
    val supportsAc3Passthrough: Boolean,
    val requiresAacTranscodeForSurround: Boolean,
    val strictWebVttCors: Boolean,
    val preferCafReceiver: Boolean,
)

/**
 * Pure manufacturer/hardware capability resolver for Cast targets.
 * Isolates hardware quirks (Sony BRAVIA, Chromecast 2nd Gen, LG webOS, legacy DLNA)
 * so transport drivers and transcoding policies stay testable without physical TVs.
 */
object CastDeviceProfileResolver {
    private val MODERN_CHROMECAST_MARKERS = listOf(
        "ultra",
        "google tv",
        "sabrina",
        "boreal",
        "streamer",
        "4k",
        "hd",
        "nest",
    )

    private val LEGACY_CHROMECAST_MODELS = listOf(
        "nc2-6a5",
        "h2g2-42",
        "ga00439",
        "eureka dongle",
        "chromecast",
    )

    private val SAFE_GEN2_AUDIO_CODECS = setOf(
        "aac",
        "mp4a",
        "mp3",
        "mpeg",
        "opus",
        "vorbis",
        "flac",
        "wav",
        "pcm",
    )

    private val SURROUND_UNSAFE_FOR_GEN2 = setOf(
        "ac3",
        "ac-3",
        "eac3",
        "e-ac-3",
        "ec-3",
        "dts",
        "dca",
        "truehd",
        "mlp",
    )

    fun resolve(device: CastDevice): CastDeviceCapabilities {
        val kind = classify(device)
        return when (kind) {
            CastDeviceProfileKind.LgWebOs -> CastDeviceCapabilities(
                profile = kind,
                supportsHevc = true,
                supportsAc3Passthrough = true,
                requiresAacTranscodeForSurround = false,
                strictWebVttCors = false,
                preferCafReceiver = false,
            )
            CastDeviceProfileKind.SonyBraviaGoogleTv -> CastDeviceCapabilities(
                profile = kind,
                supportsHevc = true,
                supportsAc3Passthrough = true,
                requiresAacTranscodeForSurround = false,
                strictWebVttCors = true,
                preferCafReceiver = true,
            )
            CastDeviceProfileKind.SonyBraviaLegacy -> CastDeviceCapabilities(
                profile = kind,
                supportsHevc = false,
                supportsAc3Passthrough = true,
                requiresAacTranscodeForSurround = false,
                strictWebVttCors = false,
                preferCafReceiver = false,
            )
            CastDeviceProfileKind.ChromecastGen2 -> CastDeviceCapabilities(
                profile = kind,
                supportsHevc = false,
                supportsAc3Passthrough = false,
                requiresAacTranscodeForSurround = true,
                strictWebVttCors = true,
                preferCafReceiver = true,
            )
            CastDeviceProfileKind.ChromecastModern -> CastDeviceCapabilities(
                profile = kind,
                supportsHevc = true,
                supportsAc3Passthrough = true,
                requiresAacTranscodeForSurround = false,
                strictWebVttCors = true,
                preferCafReceiver = true,
            )
            CastDeviceProfileKind.AndroidTvGeneric -> CastDeviceCapabilities(
                profile = kind,
                supportsHevc = true,
                supportsAc3Passthrough = true,
                requiresAacTranscodeForSurround = false,
                strictWebVttCors = true,
                preferCafReceiver = true,
            )
            CastDeviceProfileKind.GenericDlna -> CastDeviceCapabilities(
                profile = kind,
                supportsHevc = false,
                supportsAc3Passthrough = true,
                requiresAacTranscodeForSurround = false,
                strictWebVttCors = false,
                preferCafReceiver = false,
            )
        }
    }

    fun classify(device: CastDevice): CastDeviceProfileKind {
        if (device.protocol == CastProtocol.WebOs || device.vendor == CastVendor.LG) {
            return CastDeviceProfileKind.LgWebOs
        }
        val combined = "${device.name} ${device.model.orEmpty()}".lowercase(Locale.ROOT)
        val isSony = device.vendor == CastVendor.Sony ||
            combined.contains("sony") ||
            combined.contains("bravia")
        if (isSony) {
            return if (device.protocol == CastProtocol.GoogleCast) {
                CastDeviceProfileKind.SonyBraviaGoogleTv
            } else {
                CastDeviceProfileKind.SonyBraviaLegacy
            }
        }
        if (device.protocol == CastProtocol.GoogleCast) {
            val isSmartTvBuiltInCast = combined.contains("webos") ||
                combined.contains("[lg]") ||
                combined.contains("lg tv") ||
                combined.contains("samsung") ||
                combined.contains("hisense") ||
                combined.contains("tcl") ||
                combined.contains("philips") ||
                combined.contains("vizio")
            if (isSmartTvBuiltInCast) {
                return CastDeviceProfileKind.AndroidTvGeneric
            }
            val isGoogleDongle = device.vendor == CastVendor.Google ||
                LEGACY_CHROMECAST_MODELS.any { combined.contains(it) }
            if (isGoogleDongle) {
                val isModern = MODERN_CHROMECAST_MARKERS.any { combined.contains(it) }
                return if (isModern) {
                    CastDeviceProfileKind.ChromecastModern
                } else {
                    CastDeviceProfileKind.ChromecastGen2
                }
            }
            return CastDeviceProfileKind.AndroidTvGeneric
        }
        return CastDeviceProfileKind.GenericDlna
    }

    fun requiresAudioTranscode(codec: String?, caps: CastDeviceCapabilities): Boolean {
        if (!caps.requiresAacTranscodeForSurround) return false
        val normalized = codec?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return false
        if (SURROUND_UNSAFE_FOR_GEN2.any { normalized.contains(it) }) return true
        return SAFE_GEN2_AUDIO_CODECS.none { normalized.contains(it) }
    }

    fun isVideoCodecSupported(codec: String?, caps: CastDeviceCapabilities): Boolean {
        val normalized = codec?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return true
        val isHevc = normalized.contains("hevc") || normalized.contains("h265") || normalized.contains("h.265") || normalized.contains("hev1") || normalized.contains("hvc1")
        return !isHevc || caps.supportsHevc
    }
}
