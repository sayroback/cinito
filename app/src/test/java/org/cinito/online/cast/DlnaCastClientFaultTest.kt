package org.cinito.online.cast

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Fault injection against a fake DLNA TV (MockWebServer): the phone must keep working, fail fast
 * and report something readable when the TV misbehaves. No emulator or real TV involved.
 */
class DlnaCastClientFaultTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private val avNs = "urn:schemas-upnp-org:service:AVTransport:1"
    private val rcNs = "urn:schemas-upnp-org:service:RenderingControl:1"

    private fun device() = CastDevice(
        id = "dlna:fault-tv",
        name = "TV Falla",
        model = "X",
        host = "127.0.0.1",
        port = server.port,
        protocol = CastProtocol.Dlna,
        vendor = CastVendor.LG,
        avTransportControlUrl = server.url("/upnp/control/AVTransport1").toString(),
        renderingControlUrl = server.url("/upnp/control/RenderingControl1").toString(),
    )

    private fun soapOk(action: String, ns: String, inner: String = "") = MockResponse().setResponseCode(200).setBody(
        """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body>""" +
            """<u:${action}Response xmlns:u="$ns">$inner</u:${action}Response></s:Body></s:Envelope>""",
    )

    private fun upnpFault(code: Int, description: String) = MockResponse().setResponseCode(500).setBody(
        """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><s:Fault>""" +
            """<faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring><detail>""" +
            """<UPnPError xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>$code</errorCode>""" +
            """<errorDescription>$description</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>""",
    )

    /** Healthy TV answers; [override] may replace any action's response (return null to fall through). */
    private fun fakeTv(override: (action: String) -> MockResponse? = { null }) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val action = request.getHeader("SOAPACTION").orEmpty().substringAfter('#').trim('"')
                request.body.readUtf8()
                return override(action) ?: when (action) {
                    "GetPositionInfo" -> soapOk(action, avNs, "<RelTime>00:01:30</RelTime><TrackDuration>01:00:00</TrackDuration>")
                    "GetTransportInfo" -> soapOk(
                        action,
                        avNs,
                        "<CurrentTransportState>PLAYING</CurrentTransportState><CurrentTransportStatus>OK</CurrentTransportStatus>",
                    )
                    "GetVolume" -> soapOk(action, rcNs, "<CurrentVolume>40</CurrentVolume>")
                    "X_GetSubtitle" -> upnpFault(401, "Invalid Action")
                    else -> soapOk(action, if (action.contains("Volume") || action.contains("Mute")) rcNs else avNs)
                }
            }
        }
    }

    private suspend fun connect(client: DlnaCastClient, onUpdate: (CastRemoteUpdate) -> Unit) = client.connectAndLoad(
        device = device(),
        mediaUrl = "http://192.168.1.50:8080/movie.mkv",
        mimeType = "video/x-matroska",
        title = "Movie",
        positionMs = 0L,
        subtitles = emptyList(),
        onUpdate = onUpdate,
    )

    private suspend fun awaitCondition(what: () -> String = { "condition" }, timeoutMs: Long = 6_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            delay(20L)
        }
        assertTrue("Timed out after ${timeoutMs}ms waiting for: ${what()}", predicate())
    }

    @Test
    fun pollKeepsRunningWhenStatusCallbackThrows() = runBlocking {
        fakeTv()
        val calls = AtomicInteger(0)
        val client = DlnaCastClient(allowLoopbackForTest = true, pollIntervalMs = 30L)
        try {
            connect(client) { update ->
                // First poll update blows up (e.g. a bug in a downstream listener); polling must survive.
                if (update.status != null && calls.incrementAndGet() == 1) error("listener bug")
            }
            awaitCondition { calls.get() >= 3 }
        } finally {
            client.close()
        }
    }

    @Test
    fun stopIsCancellableWhileTvHangs() = runBlocking {
        val hang = java.util.concurrent.atomic.AtomicBoolean(false)
        fakeTv { action -> if (action == "Stop" && hang.get()) MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) else null }
        val client = DlnaCastClient(allowLoopbackForTest = true, pollIntervalMs = 30L)
        try {
            connect(client) { }
            hang.set(true)
            val started = System.nanoTime()
            val outcome = runCatching { withTimeout(1_000L) { client.stop() } }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertTrue("stop() should time out", outcome.exceptionOrNull() is TimeoutCancellationException)
            assertTrue("cancellation must cut the HTTP call, took ${elapsedMs}ms", elapsedMs < 3_000L)
        } finally {
            client.close()
        }
    }

    @Test
    fun pollReportsConnectionLostThenRecoversWhenTvComesBack() = runBlocking {
        val outage = java.util.concurrent.atomic.AtomicBoolean(false)
        fakeTv { action ->
            if (outage.get() && action != "X_GetSubtitle") MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) else null
        }
        val updates = CopyOnWriteArrayList<CastRemoteUpdate>()
        val client = DlnaCastClient(allowLoopbackForTest = true, pollIntervalMs = 30L)
        try {
            connect(client) { updates += it }
            awaitCondition({ "first Playing update" }) { updates.any { it.status == CastPlaybackStatus.Playing } }
            outage.set(true)
            awaitCondition({ "connection-lost Error update; updates=${updates.map { it.status }} reqs=${server.requestCount}" }) { updates.any { it.status == CastPlaybackStatus.Error } }
            assertEquals("Se perdió la conexión DLNA con el televisor.", updates.first { it.status == CastPlaybackStatus.Error }.errorMessage)
            val errorsBefore = updates.size
            outage.set(false)
            awaitCondition({ "Playing after recovery" }) { updates.drop(errorsBefore).any { it.status == CastPlaybackStatus.Playing } }
        } finally {
            client.close()
        }
    }

    @Test
    fun garbageSoapBodyDoesNotKillPolling() = runBlocking {
        val garbage = java.util.concurrent.atomic.AtomicBoolean(true)
        fakeTv { action ->
            if (garbage.get() && action == "GetTransportInfo") MockResponse().setResponseCode(200).setBody("<<<not xml at all") else null
        }
        val updates = CopyOnWriteArrayList<CastRemoteUpdate>()
        val client = DlnaCastClient(allowLoopbackForTest = true, pollIntervalMs = 30L)
        try {
            connect(client) { updates += it }
            awaitCondition { updates.count { it.status != null } >= 2 }
            assertFalse(updates.any { it.status == CastPlaybackStatus.Error })
            garbage.set(false)
            awaitCondition { updates.any { it.status == CastPlaybackStatus.Playing } }
        } finally {
            client.close()
        }
    }

    @Test
    fun connectAndLoadSurfacesUpnpFaultFromSetUri() = runBlocking {
        fakeTv { action -> if (action == "SetAVTransportURI") upnpFault(714, "Illegal MIME-type") else null }
        val client = DlnaCastClient(allowLoopbackForTest = true, pollIntervalMs = 30L)
        try {
            val failure = runCatching { connect(client) { } }.exceptionOrNull()
            assertTrue("expected a failure", failure != null)
            assertTrue("message should name the TV fault: ${failure?.message}", failure?.message.orEmpty().contains("Illegal MIME-type"))
        } finally {
            client.close()
        }
    }
}
