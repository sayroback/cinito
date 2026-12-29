package org.cinito.online.diagnostics

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticsServiceTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun ringBufferEvictsOldestEventsWhenAtCapacity() {
        var clock = 1_000L
        val service = DiagnosticsService(maxEvents = 3, nowMs = { clock++ })

        repeat(5) { idx ->
            service.record(DiagSubsystem.CAST_V2, DiagLevel.INFO, "GCast", "event-$idx")
        }

        val events = service.recentEvents()
        assertEquals(3, events.size)
        assertEquals(listOf("event-2", "event-3", "event-4"), events.map { it.message })
    }

    @Test
    fun sanitizerRedactsTokensSecretsPublicIpsAndStoragePathsButKeepsLanIps() {
        val raw = "GET http://192.168.1.42:8080/0123456789abcdef0123456789abcdef/video.mkv " +
            "from 8.8.8.8 api_key=supersecret X-Auth-PSK: 1234 /storage/emulated/0/Movies/test.mkv"

        val cleaned = DiagnosticsSanitizer.sanitize(raw)

        assertTrue(cleaned.contains("192.168.1.42:8080/<token>/video.mkv"))
        assertTrue(cleaned.contains("<public-ip>"))
        assertTrue(cleaned.contains("api_key=<redacted>"))
        assertTrue(cleaned.contains("X-Auth-PSK: <redacted>"))
        assertTrue(cleaned.contains("<storage>/Movies/test.mkv"))
        assertFalse(cleaned.contains("0123456789abcdef0123456789abcdef"))
        assertFalse(cleaned.contains("supersecret"))
        assertFalse(cleaned.contains("1234"))
        assertFalse(cleaned.contains("8.8.8.8"))
    }

    @Test
    fun persistsAndReloadsEventsWithFileRotation() {
        val dir = tempFolder.newFolder("diag")
        val first = DiagnosticsService(storageDir = dir, maxEvents = 20, maxFileBytes = 300L, nowMs = { 5_000L })

        repeat(8) { idx ->
            first.record(DiagSubsystem.DISCOVERY, DiagLevel.INFO, "Discovery", "sony-probe-$idx")
        }

        assertTrue(dir.resolve("events.jsonl").exists())
        assertTrue(dir.resolve("events.jsonl.1").exists())

        val reloaded = DiagnosticsService(storageDir = dir, maxEvents = 20, maxFileBytes = 300L)
        assertTrue(reloaded.recentEvents().any { it.message == "sony-probe-7" })
    }

    @Test
    fun exportJsonIncludesDevicesAndRespectsShareCharBudget() {
        val service = DiagnosticsService(maxEvents = 200, nowMs = { 9_000L })
        service.recordDeviceSnapshot(
            DeviceFingerprint(
                id = "sony-1",
                name = "BRAVIA 4K VH21",
                protocol = "GoogleCast",
                host = "192.168.1.55",
                port = 8009,
                model = "XR-55A80J",
                manufacturer = "Sony",
            ),
        )
        repeat(100) { idx ->
            service.record(
                DiagSubsystem.CAST_V2,
                DiagLevel.WARN,
                "GCast",
                "MEDIA_STATUS payload $idx " + "x".repeat(80),
            )
        }

        val exported = service.exportJson(
            appVersion = "1.0-beta",
            androidSdk = 34,
            deviceModel = "Pixel 8",
            maxChars = 4_000,
        )

        assertTrue(exported.length <= 4_000)
        val parsed = json.decodeFromString<BetaDiagnosticsBundle>(exported)
        assertEquals("1.0-beta", parsed.appVersion)
        assertEquals(1, parsed.discoveredDevices.size)
        assertEquals("XR-55A80J", parsed.discoveredDevices.first().model)
        assertTrue(parsed.events.isNotEmpty())
        assertTrue(parsed.events.size < 100)
    }
}
