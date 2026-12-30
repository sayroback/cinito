package org.cinito.online.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastCapabilityPolicyTest {
    private fun device(
        protocol: CastProtocol,
        renderingControlUrl: String? = null,
        avTransportControlUrl: String? = null,
        hasCiniToTvApp: Boolean = false,
    ) = CastDevice(
        id = "d",
        name = "TV",
        model = null,
        host = "192.168.1.10",
        port = 1,
        protocol = protocol,
        renderingControlUrl = renderingControlUrl,
        avTransportControlUrl = avTransportControlUrl,
        hasCiniToTvApp = hasCiniToTvApp,
    )

    @Test
    fun singleAudioTrackIsAlwaysSingleTrack() {
        CastProtocol.values().forEach { protocol ->
            assertEquals(
                CastAudioControlCapability.SingleTrack,
                CastCapabilityPolicy.audioCapability(device(protocol), WebOsCastMode.Auto, trackCount = 1),
            )
        }
    }

    @Test
    fun googleCastSwitchesAudioNatively_dlnaNeedsTvMenu() {
        assertEquals(
            CastAudioControlCapability.NativeSwitch,
            CastCapabilityPolicy.audioCapability(device(CastProtocol.GoogleCast), WebOsCastMode.Auto, trackCount = 2),
        )
        assertEquals(
            CastAudioControlCapability.AssistedRemoteMenu,
            CastCapabilityPolicy.audioCapability(device(CastProtocol.Dlna), WebOsCastMode.Auto, trackCount = 2),
        )
    }

    @Test
    fun webOsAudioDependsOnResolvedMode() {
        val lg = device(CastProtocol.WebOs, avTransportControlUrl = "http://192.168.1.10/av")
        assertEquals(
            CastAudioControlCapability.AssistedRemoteMenu,
            CastCapabilityPolicy.audioCapability(lg, WebOsCastMode.Dlna, trackCount = 2),
        )
        assertEquals(
            CastAudioControlCapability.NativeSwitch,
            CastCapabilityPolicy.audioCapability(lg, WebOsCastMode.ReceiverApp, trackCount = 2),
        )
        // No tracks known yet, stock LG without CiniTo TV app but with DLNA: only the TV menu can switch.
        assertEquals(
            CastAudioControlCapability.AssistedRemoteMenu,
            CastCapabilityPolicy.audioCapability(lg, WebOsCastMode.Auto, trackCount = 0),
        )
        assertEquals(
            CastAudioControlCapability.NativeSwitch,
            CastCapabilityPolicy.audioCapability(lg.copy(hasCiniToTvApp = true), WebOsCastMode.Auto, trackCount = 0),
        )
    }

    @Test
    fun subtitleCapabilityPerProtocol() {
        assertEquals(
            CastSubtitleControlCapability.ExternalTrackSelect,
            CastCapabilityPolicy.subtitleCapability(device(CastProtocol.GoogleCast), WebOsCastMode.Auto, true),
        )
        assertEquals(
            CastSubtitleControlCapability.Unsupported,
            CastCapabilityPolicy.subtitleCapability(device(CastProtocol.GoogleCast), WebOsCastMode.Auto, false),
        )
        val dlna = device(CastProtocol.Dlna, renderingControlUrl = "http://192.168.1.10/rc")
        assertEquals(
            CastSubtitleControlCapability.MixedExternalAndNative,
            CastCapabilityPolicy.subtitleCapability(dlna, WebOsCastMode.Auto, true),
        )
        assertEquals(
            CastSubtitleControlCapability.DlnaNativeToggle,
            CastCapabilityPolicy.subtitleCapability(dlna, WebOsCastMode.Auto, false),
        )
        assertEquals(
            CastSubtitleControlCapability.Unsupported,
            CastCapabilityPolicy.subtitleCapability(device(CastProtocol.Dlna), WebOsCastMode.Auto, false),
        )
    }

    @Test
    fun webOsSubtitleCapabilityFollowsMode() {
        val lg = device(CastProtocol.WebOs)
        assertEquals(
            CastSubtitleControlCapability.MixedExternalAndNative,
            CastCapabilityPolicy.subtitleCapability(lg, WebOsCastMode.Dlna, true),
        )
        assertEquals(
            CastSubtitleControlCapability.DlnaNativeToggle,
            CastCapabilityPolicy.subtitleCapability(lg, WebOsCastMode.Dlna, false),
        )
        assertEquals(
            CastSubtitleControlCapability.ExternalTrackSelect,
            CastCapabilityPolicy.subtitleCapability(lg, WebOsCastMode.ReceiverApp, true),
        )
        assertEquals(
            CastSubtitleControlCapability.Unsupported,
            CastCapabilityPolicy.subtitleCapability(lg, WebOsCastMode.Browser, false),
        )
    }

    @Test
    fun nativeSubtitleToggleOnlyForDlnaCapabilities() {
        assertTrue(CastCapabilityPolicy.supportsNativeSubtitleToggle(CastSubtitleControlCapability.DlnaNativeToggle))
        assertTrue(CastCapabilityPolicy.supportsNativeSubtitleToggle(CastSubtitleControlCapability.MixedExternalAndNative))
        assertFalse(CastCapabilityPolicy.supportsNativeSubtitleToggle(CastSubtitleControlCapability.ExternalTrackSelect))
        assertFalse(CastCapabilityPolicy.supportsNativeSubtitleToggle(CastSubtitleControlCapability.Unsupported))
    }
}
