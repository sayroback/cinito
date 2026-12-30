package org.cinito.online.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastDeviceProfileTest {
    @Test
    fun detectsSonyBraviaGoogleTvAndLegacyDlna() {
        val sonyGoogleTv = CastDevice(
            id = "sony-1",
            name = "BRAVIA 4K VH21",
            model = "XR-55A80J",
            host = "192.168.1.30",
            port = 8009,
            protocol = CastProtocol.GoogleCast,
            vendor = CastVendor.Sony,
        )
        val sonyLegacy = sonyGoogleTv.copy(
            id = "sony-old",
            protocol = CastProtocol.Dlna,
            port = 52323,
        )

        val modernCaps = CastDeviceProfileResolver.resolve(sonyGoogleTv)
        val legacyCaps = CastDeviceProfileResolver.resolve(sonyLegacy)

        assertEquals(CastDeviceProfileKind.SonyBraviaGoogleTv, modernCaps.profile)
        assertTrue(modernCaps.preferCafReceiver)
        assertTrue(modernCaps.supportsHevc)
        assertEquals(CastDeviceProfileKind.SonyBraviaLegacy, legacyCaps.profile)
        assertFalse(legacyCaps.preferCafReceiver)
    }

    @Test
    fun detectsChromecastGen2AndFlagsSurroundAudioAndHevc() {
        val gen2 = CastDevice(
            id = "cc-gen2",
            name = "Sala TV",
            model = "Chromecast",
            host = "192.168.1.44",
            port = 8009,
            protocol = CastProtocol.GoogleCast,
            vendor = CastVendor.Google,
        )
        val ccGoogleTv = gen2.copy(
            id = "cc-gtv",
            model = "Chromecast with Google TV",
        )

        val gen2Caps = CastDeviceProfileResolver.resolve(gen2)
        val gtvCaps = CastDeviceProfileResolver.resolve(ccGoogleTv)

        assertEquals(CastDeviceProfileKind.ChromecastGen2, gen2Caps.profile)
        assertTrue(gen2Caps.requiresAacTranscodeForSurround)
        assertFalse(gen2Caps.supportsHevc)
        assertTrue(CastDeviceProfileResolver.requiresAudioTranscode("ac3", gen2Caps))
        assertTrue(CastDeviceProfileResolver.requiresAudioTranscode("e-ac-3", gen2Caps))
        assertTrue(CastDeviceProfileResolver.requiresAudioTranscode("dts", gen2Caps))
        assertFalse(CastDeviceProfileResolver.requiresAudioTranscode("aac", gen2Caps))
        assertFalse(CastDeviceProfileResolver.isVideoCodecSupported("hevc", gen2Caps))
        assertTrue(CastDeviceProfileResolver.isVideoCodecSupported("h264", gen2Caps))

        assertEquals(CastDeviceProfileKind.ChromecastModern, gtvCaps.profile)
        assertFalse(gtvCaps.requiresAacTranscodeForSurround)
        assertTrue(gtvCaps.supportsHevc)
    }

    @Test
    fun keepsLgWebOsIsolatedFromCaf() {
        val lg = CastDevice(
            id = "lg-1",
            name = "LG OLED C2",
            model = "OLED55C2PSA",
            host = "192.168.1.20",
            port = 3001,
            protocol = CastProtocol.WebOs,
            vendor = CastVendor.LG,
        )

        val caps = CastDeviceProfileResolver.resolve(lg)

        assertEquals(CastDeviceProfileKind.LgWebOs, caps.profile)
        assertFalse(caps.preferCafReceiver)
        assertFalse(caps.requiresAacTranscodeForSurround)
    }

    @Test
    fun subtitlePipelineStripsBomAndNormalizesWebVttForGen2() {
        val bomVtt = "\uFEFFWEBVTT\n\n00:00:01.000 --> 00:00:03.000\nHola\n"
        val normalized = SubtitlePipelineService.convertBytes(
            rawBytes = bomVtt.toByteArray(Charsets.UTF_8),
            fileName = "movie.vtt",
            asWebVtt = true,
        )

        assertTrue(normalized.startsWith("WEBVTT"))
        assertFalse(normalized.startsWith("\uFEFF"))
    }

    @Test
    fun lgBuiltInChromecastGetsModernAndroidTvProfileInsteadOfGen2() {
        val lgBuiltInCast = CastDevice(
            id = "lg-gcast",
            name = "[LG] webOS TV UA7500ZUA",
            model = "50UA7500ZUA.BUSULKR",
            host = "192.168.0.171",
            port = 8009,
            protocol = CastProtocol.GoogleCast,
            vendor = CastVendor.Google,
        )

        val caps = CastDeviceProfileResolver.resolve(lgBuiltInCast)
        assertEquals(CastDeviceProfileKind.AndroidTvGeneric, caps.profile)
        assertTrue(caps.supportsHevc)
        assertFalse(caps.requiresAacTranscodeForSurround)
    }
}
