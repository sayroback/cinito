package org.cinito.online.cast

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Commands issued before any TV transport exists must surface as failures (not silent success).
 * No sockets or device involved: the TV bridge and key store are inert fakes.
 */
class WebOsCastClientCommandTest {
    private val bridge = object : TvBridge {
        override fun currentMediaId(): Long = -1L
        override fun setTvReportListener(expectedMediaId: Long, listener: ((TvBridgeReport) -> Unit)?) = Unit
        override fun clearTvReportListener(expectedMediaId: Long) = Unit
        override fun enqueueTvCommand(type: String, positionMs: Long, audioIndex: Int?) = Unit
        override fun updateSubtitleSelection(index: Int?) = Unit
        override fun updateAudioSelection(index: Int?) = Unit
    }

    private val keyStore = object : SsapKeyStore {
        override fun getKey(deviceKey: String): String? = null
        override fun putKey(deviceKey: String, clientKey: String) = Unit
    }

    @Test
    fun commandsWithoutTransportReportFailure() = runBlocking {
        val client = WebOsCastClient(mediaServer = bridge, ssapKeyStore = keyStore)

        assertTrue(CastCommandResult.run { client.play() } is CastCommandResult.Failed)
        assertTrue(CastCommandResult.run { client.pause() } is CastCommandResult.Failed)
        assertTrue(CastCommandResult.run { client.seekTo(1_000L) } is CastCommandResult.Failed)
        assertTrue(CastCommandResult.run { client.setVolume(0.5f) } is CastCommandResult.Failed)
        assertTrue(CastCommandResult.run { client.setMuted(true) } is CastCommandResult.Failed)
    }
}
