package org.cinito.online.diagnostics

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Bounded, sanitized diagnostics collector for beta testing without physical TVs.
 * Keeps an in-memory ring buffer and optionally mirrors events to a rotating JSONL file.
 */
class DiagnosticsService(
    private val storageDir: File? = null,
    private val maxEvents: Int = DEFAULT_MAX_EVENTS,
    private val maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()
    private val ring = ArrayDeque<DiagEvent>(minOf(maxEvents, 256))
    private val deviceSnapshots = LinkedHashMap<String, DeviceFingerprint>()

    private val activeLogFile: File? = storageDir?.resolve("events.jsonl")
    private val backupLogFile: File? = storageDir?.resolve("events.jsonl.1")

    init {
        loadPersistedEvents()
    }

    fun record(
        subsystem: DiagSubsystem,
        level: DiagLevel,
        area: String,
        message: String,
        fields: Map<String, String> = emptyMap(),
    ) {
        val event = DiagEvent(
            tsMs = nowMs(),
            subsystem = subsystem,
            level = level,
            area = area.take(32),
            message = DiagnosticsSanitizer.sanitize(message),
            fields = DiagnosticsSanitizer.sanitizeFields(fields),
        )
        synchronized(lock) {
            appendToRingLocked(event)
            persistEventLocked(event)
        }
    }

    /**
     * Records an exception with sanitized class, message, root cause and top app stack frames.
     * Useful across beta flows and uncaught crash handlers without leaking private paths or secrets.
     */
    fun recordException(
        subsystem: DiagSubsystem,
        area: String,
        message: String,
        throwable: Throwable,
        fields: Map<String, String> = emptyMap(),
    ) {
        val cause = generateSequence(throwable) { it.cause }.last()
        val appFrames = throwable.stackTrace
            .filter { f -> f.className.startsWith("org.cinito.") || f.className.startsWith("webtor.") }
            .take(4)
            .joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        val enriched = LinkedHashMap<String, String>(fields.size + 4).apply {
            putAll(fields)
            put("exception", throwable.javaClass.simpleName)
            if (cause !== throwable) {
                put("rootCause", "${cause.javaClass.simpleName}: ${cause.message.orEmpty()}")
            }
            if (appFrames.isNotEmpty()) {
                put("frames", appFrames)
            }
        }
        val detail = throwable.message?.takeIf { it.isNotBlank() }?.let { "$message: $it" } ?: message
        record(subsystem, DiagLevel.ERROR, area, detail, enriched)
    }

    fun recordDeviceSnapshot(device: DeviceFingerprint) {
        val sanitized = device.copy(
            host = DiagnosticsSanitizer.sanitize(device.host, maxLen = 128),
            extra = DiagnosticsSanitizer.sanitizeFields(device.extra),
        )
        synchronized(lock) {
            deviceSnapshots[sanitized.id] = sanitized
            if (deviceSnapshots.size > MAX_DEVICE_SNAPSHOTS) {
                val oldestKey = deviceSnapshots.keys.firstOrNull()
                if (oldestKey != null) deviceSnapshots.remove(oldestKey)
            }
        }
    }

    fun recentEvents(limit: Int = maxEvents): List<DiagEvent> = synchronized(lock) {
        if (limit <= 0) return emptyList()
        if (ring.size <= limit) ring.toList() else ring.toList().takeLast(limit)
    }

    fun exportJson(
        appVersion: String,
        androidSdk: Int,
        deviceModel: String,
        activeCastDevice: DeviceFingerprint? = null,
        discoveredDevices: List<DeviceFingerprint> = emptyList(),
        maxChars: Int = DEFAULT_SHARE_MAX_CHARS,
    ): String {
        val allEvents: List<DiagEvent>
        val mergedDevices: List<DeviceFingerprint>
        synchronized(lock) {
            allEvents = ring.toList()
            val byId = LinkedHashMap(deviceSnapshots)
            discoveredDevices.forEach { d ->
                byId[d.id] = d.copy(
                    host = DiagnosticsSanitizer.sanitize(d.host, maxLen = 128),
                    extra = DiagnosticsSanitizer.sanitizeFields(d.extra),
                )
            }
            mergedDevices = byId.values.toList()
        }
        val safeActive = activeCastDevice?.copy(
            host = DiagnosticsSanitizer.sanitize(activeCastDevice.host, maxLen = 128),
            extra = DiagnosticsSanitizer.sanitizeFields(activeCastDevice.extra),
        )

        var sliceCount = allEvents.size
        while (true) {
            val slice = if (sliceCount >= allEvents.size) allEvents else allEvents.takeLast(sliceCount)
            val bundle = BetaDiagnosticsBundle(
                generatedAtMs = nowMs(),
                appVersion = appVersion,
                androidSdk = androidSdk,
                deviceModel = deviceModel,
                activeCastDevice = safeActive,
                discoveredDevices = mergedDevices,
                eventCount = slice.size,
                events = slice,
            )
            val encoded = json.encodeToString(bundle)
            if (encoded.length <= maxChars || sliceCount == 0) {
                return encoded
            }
            sliceCount = (sliceCount / 2).coerceAtLeast(0)
        }
    }

    fun clear() {
        synchronized(lock) {
            ring.clear()
            deviceSnapshots.clear()
            runCatching { activeLogFile?.delete() }
            runCatching { backupLogFile?.delete() }
        }
    }

    private fun appendToRingLocked(event: DiagEvent) {
        if (maxEvents <= 0) return
        while (ring.size >= maxEvents) {
            ring.removeFirst()
        }
        ring.addLast(event)
    }

    private fun persistEventLocked(event: DiagEvent) {
        val file = activeLogFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            if (file.exists() && file.length() >= maxFileBytes) {
                backupLogFile?.let { backup ->
                    if (backup.exists()) backup.delete()
                    file.renameTo(backup)
                }
            }
            file.appendText(json.encodeToString(event) + "\n")
        }
    }

    private fun loadPersistedEvents() {
        val file = activeLogFile ?: return
        if (!file.exists()) return
        runCatching {
            val lines = file.readLines().takeLast(maxEvents)
            synchronized(lock) {
                lines.forEach { line ->
                    if (line.isNotBlank()) {
                        runCatching { json.decodeFromString<DiagEvent>(line) }
                            .onSuccess { appendToRingLocked(it) }
                    }
                }
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_EVENTS = 1_500
        const val DEFAULT_MAX_FILE_BYTES = 1_500_000L
        const val DEFAULT_SHARE_MAX_CHARS = 150_000
        private const val MAX_DEVICE_SNAPSHOTS = 32
    }
}
