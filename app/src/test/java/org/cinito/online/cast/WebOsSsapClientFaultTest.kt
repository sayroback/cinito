package org.cinito.online.cast

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Fake LG webOS SSAP endpoint (MockWebServer WebSocket): pairing, rejection, drops and cancellation. */
class WebOsSsapClientFaultTest {
    private class MemoryKeys : SsapKeyStore {
        val map = ConcurrentHashMap<String, String>()
        override fun getKey(deviceKey: String): String? = map[deviceKey]
        override fun putKey(deviceKey: String, clientKey: String) {
            map[deviceKey] = clientKey
        }
    }

    private lateinit var tv: MockWebServer
    private val keys = MemoryKeys()
    private val disconnects = AtomicInteger(0)
    private lateinit var client: WebOsSsapClient

    @Before
    fun setUp() {
        tv = MockWebServer().also { it.start() }
        client = WebOsSsapClient(keys, onDisconnected = { disconnects.incrementAndGet() }, allowLoopbackForTest = true)
    }

    @After
    fun tearDown() {
        client.close()
        tv.shutdown()
    }

    private fun registeredReply(key: String = "KEY1") =
        """{"type":"registered","id":"reg_0","payload":{"client-key":"$key"}}"""

    private fun fakeTv(onMessage: (WebSocket, String) -> Unit) {
        tv.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) = onMessage(webSocket, text)
                    override fun onOpen(webSocket: WebSocket, response: Response) = Unit
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(code, reason)
                    }
                },
            ),
        )
    }

    private suspend fun connect(onPrompt: () -> Unit = {}) = client.connect("127.0.0.1", tv.port, onPrompt)

    @Test
    fun registersAndPersistsTheClientKey() = runBlocking {
        fakeTv { ws, text -> if ("\"register\"" in text) ws.send(registeredReply("KEY-42")) }

        assertTrue(connect())

        assertEquals("KEY-42", keys.map["127.0.0.1"])
        assertTrue(client.isConnected)
    }

    @Test
    fun pairingPromptIsReportedOnceAndConnectionCompletesAfterUserAccepts() = runBlocking {
        val prompts = AtomicInteger(0)
        fakeTv { ws, text ->
            if ("\"register\"" in text) {
                ws.send("""{"type":"response","id":"reg_0","payload":{"pairingType":"PROMPT","returnValue":true}}""")
                ws.send("""{"type":"response","id":"reg_0","payload":{"pairingType":"PROMPT","returnValue":true}}""")
                Thread { Thread.sleep(300); ws.send(registeredReply()) }.start()
            }
        }

        assertTrue(connect { prompts.incrementAndGet() })

        assertEquals(1, prompts.get())
    }

    @Test
    fun rejectedPairingFailsFastAndDoesNotRetryOtherEndpoints() = runBlocking {
        fakeTv { ws, text ->
            if ("\"register\"" in text) ws.send("""{"type":"error","id":"reg_0","error":"403 User denied access"}""")
        }

        val started = System.nanoTime()
        val connected = connect()
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        assertFalse(connected)
        assertFalse(client.isConnected)
        assertTrue("rejection must not wait for pairing timeouts (took ${elapsedMs}ms)", elapsedMs < 2_500L)
        assertEquals("only one upgrade attempt expected", 1, tv.requestCount)
    }

    @Test
    fun requestFailsFastAndNotifiesWhenTvDropsTheSocket() = runBlocking {
        fakeTv { ws, text ->
            if ("\"register\"" in text) ws.send(registeredReply()) else ws.close(1011, "tv crashed")
        }
        assertTrue(connect())

        val started = System.nanoTime()
        val reply = client.request("ssap://audio/getVolume", timeoutMs = 5_000L)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        assertNull(reply)
        assertTrue("a dropped socket must fail the request now, not after its timeout (${elapsedMs}ms)", elapsedMs < 2_000L)
        delay(200L)
        assertEquals(1, disconnects.get())
        assertFalse(client.isConnected)
    }

    @Test
    fun unansweredRequestTimesOutToNull() = runBlocking {
        fakeTv { ws, text -> if ("\"register\"" in text) ws.send(registeredReply()) }
        assertTrue(connect())

        assertNull(client.request("ssap://audio/getVolume", timeoutMs = 250L))
        assertTrue(client.isConnected)
    }

    @Test
    fun cancellingARequestDoesNotLetTheCallerKeepGoing() = runBlocking {
        fakeTv { ws, text -> if ("\"register\"" in text) ws.send(registeredReply()) }
        assertTrue(connect())
        val continued = AtomicBoolean(false)

        val job = launch(kotlinx.coroutines.Dispatchers.IO) {
            client.request("ssap://audio/getVolume", timeoutMs = 10_000L)
            // Only reachable if request() swallowed the cancellation.
            continued.set(true)
        }
        delay(200L)
        job.cancel()
        job.join()

        assertFalse("request() must propagate cancellation instead of returning null", continued.get())
    }

    @Test
    fun cancellingWhileWaitingForRegistrationStopsConnectAtOnce() = runBlocking {
        fakeTv { _, _ -> } // TV never answers the register request
        val returned = AtomicBoolean(false)

        val job = launch(kotlinx.coroutines.Dispatchers.IO) {
            connect()
            returned.set(true)
        }
        delay(800L) // socket is open and connect() is waiting for the registration reply
        val started = System.nanoTime()
        job.cancel()
        job.join()
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        assertFalse("connect() must propagate cancellation instead of waiting out pairing", returned.get())
        assertTrue("cancellation must stop connect() promptly (took ${elapsedMs}ms)", elapsedMs < 2_000L)
    }
}
