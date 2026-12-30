package org.cinito.online.diagnostics

import kotlinx.serialization.Serializable

@Serializable
enum class DiagSubsystem {
    DISCOVERY,
    CAST_V2,
    CAF_RECEIVER,
    DLNA,
    WEBOS,
    MEDIA_SERVER,
    ENGINE,
    LIBRARY,
    LOCAL_STORAGE,
    PLAYER,
    APP,
}

@Serializable
enum class DiagLevel {
    INFO,
    WARN,
    ERROR,
}

@Serializable
data class DiagEvent(
    val tsMs: Long,
    val subsystem: DiagSubsystem,
    val level: DiagLevel,
    val area: String,
    val message: String,
    val fields: Map<String, String> = emptyMap(),
)

@Serializable
data class DeviceFingerprint(
    val id: String,
    val name: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val model: String? = null,
    val manufacturer: String? = null,
    val extra: Map<String, String> = emptyMap(),
)

@Serializable
data class BetaDiagnosticsBundle(
    val schemaVersion: Int = 1,
    val generatedAtMs: Long,
    val appVersion: String,
    val androidSdk: Int,
    val deviceModel: String,
    val activeCastDevice: DeviceFingerprint? = null,
    val discoveredDevices: List<DeviceFingerprint> = emptyList(),
    val eventCount: Int = 0,
    val events: List<DiagEvent> = emptyList(),
)
