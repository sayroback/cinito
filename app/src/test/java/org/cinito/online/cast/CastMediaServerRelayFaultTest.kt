package org.cinito.online.cast

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.cinito.online.settings.SubtitleStyleConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * The LAN bridge is what the TV actually talks to. These tests play the TV (and a misbehaving upstream
 * torrent stream) to check the bridge degrades predictably instead of hanging or wedging its workers.
 */
class CastMediaServerRelayFaultTest {
    private val tv = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()
    private lateinit var upstream: MockWebServer
    private lateinit var bridge: CastMediaServer

    @Before
    fun setUp() {
        upstream = MockWebServer()
        upstream.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/unsatisfiable.mkv" -> MockResponse()
                    .setResponseCode(416)
                    .setHeader("Content-Range", "bytes */10")
                "/big.mkv" -> MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "video/x-matroska")
                    .setBody(Buffer().write(ByteArray(4_000_000)))
                    .throttleBody(64 * 1024, 50, TimeUnit.MILLISECONDS)
                else -> MockResponse().setResponseCode(404)
            }
        }
        upstream.start()
        bridge = CastMediaServer(context = null, assetReader = { null }, hostIpProvider = { "127.0.0.1" })
    }

    @After
    fun tearDown() {
        bridge.stop()
        runCatching { upstream.shutdown() }
    }

    private fun publish(path: String) = bridge.publish(
        sourceUri = upstream.url(path).toString(),
        mimeType = "video/x-matroska",
        title = "Movie.mkv",
        positionMs = 0L,
        subtitles = emptyList(),
        activeSubtitleIndex = null,
        subtitleStyle = SubtitleStyleConfig(),
    ).also { assertNotNull(it) }!!

    @Test
    fun upstreamDownYieldsBadGatewayInsteadOfHanging() {
        val published = publish("/big.mkv")
        upstream.shutdown()

        tv.newCall(Request.Builder().url(published.mediaUrl).build()).execute().use { resp ->
            assertEquals(502, resp.code)
        }
    }

    @Test
    fun upstreamRangeNotSatisfiableIsRelayedToTv() {
        val published = publish("/unsatisfiable.mkv")

        tv.newCall(Request.Builder().url(published.mediaUrl).header("Range", "bytes=99-").build()).execute().use { resp ->
            assertEquals(416, resp.code)
            assertEquals("bytes */10", resp.header("Content-Range"))
        }
    }

    @Test
    fun tvAbortingMidStreamDoesNotWedgeTheBridge() {
        val published = publish("/big.mkv")

        // TVs routinely drop the media connection on seek or stop; do it right after the first bytes.
        val aborted = tv.newCall(Request.Builder().url(published.mediaUrl).build())
        aborted.execute().use { resp ->
            assertEquals(200, resp.code)
            resp.body!!.source().readByteArray(1024)
            aborted.cancel()
        }

        // The bridge must still answer promptly on a fresh connection afterwards.
        val started = System.nanoTime()
        tv.newCall(Request.Builder().url(published.sessionUrl).build()).execute().use { resp ->
            assertEquals(200, resp.code)
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("session endpoint should stay responsive after an aborted stream, took ${elapsedMs}ms", elapsedMs < 3_000L)
    }

    @Test
    fun stoppingTheBridgeEndsAnInFlightRelayPromptly() {
        val published = publish("/big.mkv")
        val inFlight = tv.newCall(Request.Builder().url(published.mediaUrl).build()).execute()
        inFlight.body!!.source().readByteArray(1024)

        val started = System.nanoTime()
        bridge.stop()
        val outcome = runCatching { inFlight.body!!.source().readByteArray() }
        inFlight.close()
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        // 4 MB at 64 KiB/50 ms would take ~3 s; a stop must cut it well before the stream finishes naturally.
        val received = outcome.getOrNull()?.size ?: 0
        assertTrue("stop should truncate or fail the relay (received=$received, ${elapsedMs}ms)", outcome.isFailure || received < 3_900_000)
    }
}
