package org.cinito.online.cast

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastArchitectureHardeningTest {

    @Test
    fun sessionCapabilitiesCentralizesFallbackAndRemoteDpad() {
        val lgWithDlna = CastDevice(
            id = "webos:1",
            name = "LG OLED",
            model = "C3",
            host = "192.168.1.50",
            port = 3001,
            protocol = CastProtocol.WebOs,
            vendor = CastVendor.LG,
            avTransportControlUrl = "http://192.168.1.50:1999/avt",
        )
        val browserState = CastSessionState(
            connectedDevice = lgWithDlna,
            activeWebOsMode = CastTransportMode.Browser,
            canSwitchWebOsMode = true,
            hasSsapControl = true,
            hasCiniToTvApp = false,
        )
        val browserCaps = browserState.capabilities
        assertTrue(browserCaps.supportsRemoteDpad)
        assertTrue(browserCaps.canSwitchTransportMode)
        assertEquals(CastTransportMode.Dlna, browserCaps.fallbackTransportMode)
        assertFalse(CastTransportMode.ReceiverApp in browserCaps.availableTransportModes)
        assertTrue(browserState.isBrowserConstrainedTarget)

        val dlnaState = browserState.copy(activeWebOsMode = CastTransportMode.Dlna, hasCiniToTvApp = true)
        assertEquals(CastTransportMode.Browser, dlnaState.capabilities.fallbackTransportMode)
        assertTrue(CastTransportMode.ReceiverApp in dlnaState.capabilities.availableTransportModes)
        assertFalse(dlnaState.isBrowserConstrainedTarget)

        val gcast = CastDevice(
            id = "gcast:1",
            name = "Chromecast",
            model = "CC",
            host = "192.168.1.60",
            port = 8009,
            protocol = CastProtocol.GoogleCast,
            vendor = CastVendor.Google,
        )
        val gcastCaps = CastSessionState(connectedDevice = gcast).capabilities
        assertFalse(gcastCaps.supportsRemoteDpad)
        assertFalse(gcastCaps.canSwitchTransportMode)
        assertNull(gcastCaps.fallbackTransportMode)
    }

    @Test
    fun dlnaRendererProfilePreservesLgInvariants() {
        val lg = CastDevice(
            id = "webos:lg",
            name = "LG",
            model = "UA7500ZUA",
            host = "192.168.1.70",
            port = 3001,
            protocol = CastProtocol.WebOs,
            vendor = CastVendor.LG,
        )
        val profile = DlnaRendererProfile.forDevice(lg)
        assertTrue(profile.stopBeforeSetUri)
        assertTrue(profile.retryOnTransition701)
        assertTrue(profile.fallbackEmptyDidlOn714Or402)
        assertTrue(profile.seekWhilePausedNeedsPlayFirst)
        assertTrue(profile.supportsLgXSubtitleActions)
        assertEquals(25L, profile.longSoapReadTimeoutSec)
    }

    @Test
    fun runCancellableCatchingRethrowsCancellationAndCatchesFailures() = runTest {
        val failed = runCancellableCatching<Int> { throw IllegalStateException("boom") }
        assertTrue(failed.isFailure)

        var caughtCancellation = false
        try {
            runCancellableCatching<Unit> { throw CancellationException("cancelled") }
        } catch (_: CancellationException) {
            caughtCancellation = true
        }
        assertTrue(caughtCancellation)
    }
}
