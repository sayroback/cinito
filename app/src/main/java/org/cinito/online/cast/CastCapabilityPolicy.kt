package org.cinito.online.cast

/**
 * Pure rules that decide which audio/subtitle controls a TV protocol can actually honour.
 * Kept free of Android and session state so the rules can be unit-tested and reused by clients and UI.
 */
object CastCapabilityPolicy {
    fun audioCapability(
        device: CastDevice,
        webOsMode: WebOsCastMode,
        trackCount: Int,
    ): CastAudioControlCapability {
        if (trackCount == 1) return CastAudioControlCapability.SingleTrack
        return when (device.protocol) {
            CastProtocol.GoogleCast -> CastAudioControlCapability.NativeSwitch
            CastProtocol.Dlna -> CastAudioControlCapability.AssistedRemoteMenu
            CastProtocol.WebOs -> when (webOsMode) {
                WebOsCastMode.Dlna -> CastAudioControlCapability.AssistedRemoteMenu
                WebOsCastMode.ReceiverApp, WebOsCastMode.Browser, WebOsCastMode.Auto ->
                    if (trackCount == 0 && !device.hasCiniToTvApp && device.hasDlna) {
                        CastAudioControlCapability.AssistedRemoteMenu
                    } else {
                        CastAudioControlCapability.NativeSwitch
                    }
            }
        }
    }

    fun subtitleCapability(
        device: CastDevice,
        webOsMode: WebOsCastMode,
        hasExternalSubtitles: Boolean,
    ): CastSubtitleControlCapability = when (device.protocol) {
        CastProtocol.GoogleCast -> if (hasExternalSubtitles) {
            CastSubtitleControlCapability.ExternalTrackSelect
        } else {
            CastSubtitleControlCapability.Unsupported
        }
        CastProtocol.Dlna -> if (hasExternalSubtitles) {
            CastSubtitleControlCapability.MixedExternalAndNative
        } else if (device.renderingControlUrl != null) {
            CastSubtitleControlCapability.DlnaNativeToggle
        } else {
            CastSubtitleControlCapability.Unsupported
        }
        CastProtocol.WebOs -> when (webOsMode) {
            WebOsCastMode.Dlna -> if (hasExternalSubtitles) {
                CastSubtitleControlCapability.MixedExternalAndNative
            } else {
                CastSubtitleControlCapability.DlnaNativeToggle
            }
            WebOsCastMode.ReceiverApp, WebOsCastMode.Browser, WebOsCastMode.Auto -> if (hasExternalSubtitles) {
                CastSubtitleControlCapability.ExternalTrackSelect
            } else {
                CastSubtitleControlCapability.Unsupported
            }
        }
    }

    /** True when the TV can toggle its own (native) subtitles, alone or alongside external tracks. */
    fun supportsNativeSubtitleToggle(capability: CastSubtitleControlCapability): Boolean =
        capability == CastSubtitleControlCapability.DlnaNativeToggle ||
            capability == CastSubtitleControlCapability.MixedExternalAndNative
}
