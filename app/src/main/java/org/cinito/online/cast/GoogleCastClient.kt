package org.cinito.online.cast

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.putJsonArray
import org.cinito.online.network.NetworkSafety
import org.cinito.online.settings.SubtitleEdgeStyle
import org.cinito.online.settings.SubtitleStyleConfig
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.math.roundToInt

/**
 * Pure-Kotlin Cast V2 TLS client (port 8009) targeting Default Media Receiver (CC1AD845)
 * or an optional Custom CAF Web Receiver App ID (with automatic fallback to CC1AD845).
 * Requires zero Google Play Services SDK and keeps all communication inside the private Wi-Fi LAN.
 */
class GoogleCastClient(
    private val customReceiverAppId: String? = null,
    private val subtitleVttProvider: ((Int) -> Pair<CastSubtitleTrack, String>?)? = null,
) : CastSessionClient {
    override val canReuseConnection: Boolean
        get() = socket?.let { !it.isClosed && it.isConnected } == true && transportId != null

    val isUsingCustomReceiver: Boolean
        get() = activeAppId != DEFAULT_MEDIA_RECEIVER_APP_ID

    val canSwitchAudioNatively: Boolean
        get() = remoteAudioTrackIds.size > 1

    private fun currentModeLabel(): String = if (isUsingCustomReceiver) {
        "Google Cast · CAF ($activeAppId)"
    } else if (!customReceiverAppId.isNullOrBlank()) {
        "Google Cast · Fallback ($DEFAULT_MEDIA_RECEIVER_APP_ID)"
    } else {
        "Google Cast ($DEFAULT_MEDIA_RECEIVER_APP_ID)"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val requestId = AtomicInteger(1)
    private val writeLock = Any()

    private var socket: SSLSocket? = null
    private var outputStream: OutputStream? = null
    private var readerJob: Job? = null
    private var keepAliveJob: Job? = null

    @Volatile private var activeAppId: String =
        customReceiverAppId?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_MEDIA_RECEIVER_APP_ID
    @Volatile private var connectedHost: String? = null
    @Volatile private var transportId: String? = null
    @Volatile private var mediaSessionId: Int? = null
    @Volatile private var lastDurationMs: Long = 0L
    @Volatile private var activeAudioTrackId: Int? = null
    @Volatile private var activeTextTrackId: Int? = null
    @Volatile private var remoteAudioTrackIds: List<Int> = emptyList()
    @Volatile private var remoteTextTrackIds: List<Int> = emptyList()
    @Volatile private var currentSubtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig()
    @Volatile private var hasLoadedExternalSubtitles: Boolean = false
    @Volatile private var liveSubtitleIndexMap: Map<Int, Int> = emptyMap()
    @Volatile private var activeLiveSubTrackIndex: Int? = null
    @Volatile private var pendingInitialAudioIndex: Int? = null
    @Volatile private var loadedAudioTracksHint: List<CastAudioTrack> = emptyList()
    @Volatile private var pendingTracksUpdate: Boolean = false
    @Volatile private var lastSubCommandAtMs: Long = 0L
    @Volatile private var lastAudioCommandAtMs: Long = 0L
    @Volatile private var lastRxAtMs: Long = 0L
    @Volatile private var transportReady: CompletableDeferred<String>? = null
    @Volatile private var closedByUser: Boolean = false
    private var statusCallback: ((CastRemoteUpdate) -> Unit)? = null

    override suspend fun connectIdle(
        device: CastDevice,
        mediaServerBaseUrl: String?,
        onUpdate: (CastRemoteUpdate) -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        statusCallback = onUpdate
        ensureConnectedTransport(device)
        true
    }

    private suspend fun ensureConnectedTransport(device: CastDevice): String {
        val currentSock = socket
        val currentTid = transportId
        if (currentSock != null && !currentSock.isClosed && currentSock.isConnected &&
            currentTid != null && connectedHost == device.host
        ) {
            return currentTid
        }
        closeTransport(clearCallback = false)
        closedByUser = false
        require(NetworkSafety.isPrivateLanHost(device.host)) {
            "Bloqueada conexión Cast fuera de la red local (${device.host})"
        }

        val trustLocalCastDevice = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslCtx = SSLContext.getInstance("TLS")
        sslCtx.init(null, arrayOf(trustLocalCastDevice), SecureRandom())

        val sock = (sslCtx.socketFactory.createSocket() as SSLSocket).apply {
            CastLog.i("GCast", "connecting TLS ${device.host}:${device.port}")
            connect(InetSocketAddress(device.host, device.port), 6_000)
            soTimeout = 6_000
            startHandshake()
            soTimeout = 10_000
            CastLog.i("GCast", "TLS connected ${device.host}:${device.port}")
        }
        socket = sock
        connectedHost = device.host
        outputStream = sock.outputStream

        val readySignal = CompletableDeferred<String>()
        transportReady = readySignal
        startReaderLoop(sock)
        startHeartbeatAndPoller()

        // Connect to receiver and launch target receiver (Custom CAF or Default Media Receiver),
        // skipping any custom CAF app ID that already returned LAUNCH_ERROR on this device.
        val candidateCaf = customReceiverAppId?.trim()?.takeIf { it.isNotEmpty() }
        val knownFailed = failedCafAppIdsByHost[device.host].orEmpty()
        activeAppId = if (candidateCaf != null && candidateCaf !in knownFailed) {
            candidateCaf
        } else {
            DEFAULT_MEDIA_RECEIVER_APP_ID
        }
        sendJson(SENDER_ID, RECEIVER_ID, NS_CONNECTION, buildConnectPayload())
        sendLaunch(activeAppId)

        val appTransport = withTimeout(18_000L) { readySignal.await() }
        transportId = appTransport
        statusCallback?.invoke(CastRemoteUpdate(modeLabelOverride = currentModeLabel()))
        return appTransport
    }

    private suspend fun sendLaunch(appId: String) {
        val launchId = nextId()
        sendJson(SENDER_ID, RECEIVER_ID, NS_RECEIVER, buildJsonObject {
            put("type", JsonPrimitive("LAUNCH"))
            put("appId", JsonPrimitive(appId))
            put("requestId", JsonPrimitive(launchId))
        })
    }

    /**
     * Pushes a WebVTT subtitle payload directly over the Cast V2 TLS custom namespace so the CAF
     * receiver can mount it as a local Blob URL without HTTP/CORS/Mixed-Content fetches.
     */
    suspend fun sendSubtitleBlob(
        trackId: Int,
        name: String,
        language: String?,
        vttText: String,
        active: Boolean = true,
    ): Boolean {
        val tId = transportId ?: return false
        if (!isUsingCustomReceiver) return false
        sendJson(SENDER_ID, tId, NS_CINITO_CUSTOM, buildJsonObject {
            put("type", JsonPrimitive("LOAD_SUBTITLE_BLOB"))
            put("trackId", JsonPrimitive(trackId))
            put("name", JsonPrimitive(name))
            put("language", JsonPrimitive(language ?: "und"))
            put("vttText", JsonPrimitive(vttText))
            put("active", JsonPrimitive(active))
        })
        return true
    }

    /**
     * Pushes a batch of live-sniffed MKV embedded subtitle cues over Cast V2 TLS so the CAF
     * receiver can render them in sync with `playerManager.getCurrentTimeSec()`.
     */
    suspend fun sendLiveSubtitleCues(cues: List<LiveSubtitleCue>): Boolean {
        val tId = transportId ?: return false
        if (!isUsingCustomReceiver || cues.isEmpty()) return false
        // Batch cues keeping each Cast V2 JSON message well under the 64 KB frame limit.
        val currentBatch = ArrayList<LiveSubtitleCue>(16)
        var approxBytes = 64
        suspend fun flushBatch() {
            if (currentBatch.isEmpty()) return
            sendJson(SENDER_ID, tId, NS_CINITO_CUSTOM, buildJsonObject {
                put("type", JsonPrimitive("PUSH_LIVE_CUES"))
                putJsonArray("cues") {
                    currentBatch.forEach { c ->
                        add(buildJsonObject {
                            put("t", JsonPrimitive(c.trackIndex))
                            put("s", JsonPrimitive(c.startMs))
                            put("e", JsonPrimitive(c.endMs))
                            if (c.isClear) {
                                put("clr", JsonPrimitive(true))
                            } else if (!c.imageDataUrl.isNullOrBlank()) {
                                put("img", JsonPrimitive(c.imageDataUrl))
                            } else {
                                put("x", JsonPrimitive(c.text))
                            }
                        })
                    }
                }
            })
            currentBatch.clear()
            approxBytes = 64
        }
        for (c in cues) {
            val est = 48 + (c.imageDataUrl?.length ?: c.text.length)
            if (est > 54_000) continue // Skip oversized single image exceeding Cast V2 64 KB limit
            if (currentBatch.isNotEmpty() && (currentBatch.size >= 40 || approxBytes + est > 44_000)) {
                flushBatch()
            }
            currentBatch += c
            approxBytes += est
        }
        flushBatch()
        return true
    }

    suspend fun setLiveSubtitleTrack(liveTrackIndex: Int?): Boolean {
        val tId = transportId ?: return false
        if (!isUsingCustomReceiver) return false
        sendJson(SENDER_ID, tId, NS_CINITO_CUSTOM, buildJsonObject {
            put("type", JsonPrimitive("SET_LIVE_SUBTITLE_TRACK"))
            put("trackIndex", JsonPrimitive(liveTrackIndex ?: -1))
        })
        return true
    }

    override suspend fun connectAndLoad(
        device: CastDevice,
        mediaUrl: String,
        mimeType: String,
        title: String,
        positionMs: Long,
        subtitles: List<CastSubtitleTrack>,
        audioTracks: List<CastAudioTrack>,
        initialAudioIndex: Int?,
        initialSubtitleIndex: Int?,
        subtitleStyle: SubtitleStyleConfig,
        onUpdate: (CastRemoteUpdate) -> Unit,
    ): Unit = withContext(Dispatchers.IO) {
        statusCallback = onUpdate
        remoteAudioTrackIds = emptyList()
        remoteTextTrackIds = emptyList()
        activeAudioTrackId = null
        pendingInitialAudioIndex = initialAudioIndex
        loadedAudioTracksHint = audioTracks
        pendingTracksUpdate = false
        currentSubtitleStyle = subtitleStyle
        hasLoadedExternalSubtitles = subtitles.isNotEmpty()
        val liveSubs = subtitles.filter { it.kind == CastSubtitleKind.NativeEmbedded && it.vttUrl.isBlank() }
        liveSubtitleIndexMap = liveSubs.mapIndexed { pos, tr -> tr.index to pos }.toMap()
        val validInitialSubIndex = initialSubtitleIndex?.takeIf { idx -> subtitles.any { it.index == idx } }
        val initialLiveIdx = validInitialSubIndex?.let { liveSubtitleIndexMap[it] }
        activeLiveSubTrackIndex = initialLiveIdx
        activeTextTrackId = if (initialLiveIdx == null) {
            validInitialSubIndex?.let { SUBTITLE_TRACK_ID_OFFSET + it }
        } else {
            null
        }
        mediaSessionId = null
        val appTransport = ensureConnectedTransport(device)

        val loadPayload = buildLoadPayload(
            mediaUrl = mediaUrl,
            mimeType = mimeType,
            title = title,
            positionMs = positionMs,
            subtitles = subtitles,
            initialSubtitleIndex = if (initialLiveIdx == null) validInitialSubIndex else null,
            subtitleStyle = subtitleStyle,
        )
        sendJson(SENDER_ID, appTransport, NS_MEDIA, loadPayload)
        if (isUsingCustomReceiver) {
            if (initialLiveIdx != null) {
                runCatching { setLiveSubtitleTrack(initialLiveIdx) }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        CastLog.w("CAF", "initial setLiveSubtitleTrack($initialLiveIdx) failed", err)
                    }
            } else {
                runCatching { setLiveSubtitleTrack(null) }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        CastLog.w("CAF", "initial setLiveSubtitleTrack(null) failed", err)
                    }
                if (validInitialSubIndex != null) {
                    subtitleVttProvider?.invoke(validInitialSubIndex)?.let { (track, vttText) ->
                        runCatching {
                            sendSubtitleBlob(
                                trackId = SUBTITLE_TRACK_ID_OFFSET + validInitialSubIndex,
                                name = track.name,
                                language = track.language,
                                vttText = vttText,
                                active = true,
                            )
                        }.onFailure { err ->
                            if (err is CancellationException) throw err
                            CastLog.w("CAF", "initial sendSubtitleBlob($validInitialSubIndex) failed", err)
                        }
                    }
                }
            }
        }
        onUpdate(
            CastRemoteUpdate(
                subtitleCapabilityOverride = if (subtitles.isNotEmpty()) {
                    CastSubtitleControlCapability.ExternalTrackSelect
                } else {
                    CastSubtitleControlCapability.Unsupported
                },
                modeLabelOverride = currentModeLabel(),
            ),
        )
    }

    internal fun buildLoadPayload(
        mediaUrl: String,
        mimeType: String,
        title: String,
        positionMs: Long,
        subtitles: List<CastSubtitleTrack>,
        initialSubtitleIndex: Int?,
        subtitleStyle: SubtitleStyleConfig,
    ): JsonObject {
        val httpSubtitles = subtitles.filter { it.vttUrl.isNotBlank() }
        val validInitialSubIndex = initialSubtitleIndex?.takeIf { idx -> httpSubtitles.any { it.index == idx } }
        return buildJsonObject {
            put("type", JsonPrimitive("LOAD"))
            put("requestId", JsonPrimitive(nextId()))
            put("autoplay", JsonPrimitive(true))
            if (positionMs > 0L) {
                put("currentTime", JsonPrimitive(positionMs / 1000.0))
            }
            put("media", buildJsonObject {
                put("contentId", JsonPrimitive(mediaUrl))
                put("streamType", JsonPrimitive("BUFFERED"))
                put("contentType", JsonPrimitive(mimeType))
                put("metadata", buildJsonObject {
                    put("metadataType", JsonPrimitive(0))
                    put("title", JsonPrimitive(title))
                })
                if (httpSubtitles.isNotEmpty()) {
                    putJsonArray("tracks") {
                        httpSubtitles.forEach { sub ->
                            add(buildJsonObject {
                                put("trackId", JsonPrimitive(SUBTITLE_TRACK_ID_OFFSET + sub.index))
                                put("type", JsonPrimitive("TEXT"))
                                put("trackContentId", JsonPrimitive(sub.vttUrl))
                                put("trackContentType", JsonPrimitive("text/vtt"))
                                put("name", JsonPrimitive(sub.name))
                                put("language", JsonPrimitive(sub.language ?: "und"))
                                put("subtype", JsonPrimitive("SUBTITLES"))
                            })
                        }
                    }
                }
                put("textTrackStyle", buildTextTrackStyle(subtitleStyle))
            })
            if (validInitialSubIndex != null) {
                putJsonArray("activeTrackIds") {
                    add(JsonPrimitive(SUBTITLE_TRACK_ID_OFFSET + validInitialSubIndex))
                }
            }
        }
    }

    override suspend fun play() = sendMediaCommand("PLAY")
    override suspend fun pause() = sendMediaCommand("PAUSE")
    override suspend fun stop() = sendMediaCommand("STOP")

    override suspend fun seekTo(positionMs: Long) {
        val tId = transportId ?: return
        val mId = mediaSessionId ?: return
        sendJson(SENDER_ID, tId, NS_MEDIA, buildJsonObject {
            put("type", JsonPrimitive("SEEK"))
            put("requestId", JsonPrimitive(nextId()))
            put("mediaSessionId", JsonPrimitive(mId))
            put("currentTime", JsonPrimitive((positionMs.coerceAtLeast(0L)) / 1000.0))
        })
    }

    override suspend fun setVolume(fraction: Float) {
        sendJson(SENDER_ID, RECEIVER_ID, NS_RECEIVER, buildJsonObject {
            put("type", JsonPrimitive("SET_VOLUME"))
            put("requestId", JsonPrimitive(nextId()))
            put("volume", buildJsonObject {
                put("level", JsonPrimitive(fraction.coerceIn(0f, 1f)))
            })
        })
    }

    override suspend fun setMuted(muted: Boolean) {
        sendJson(SENDER_ID, RECEIVER_ID, NS_RECEIVER, buildJsonObject {
            put("type", JsonPrimitive("SET_VOLUME"))
            put("requestId", JsonPrimitive(nextId()))
            put("volume", buildJsonObject {
                put("muted", JsonPrimitive(muted))
            })
        })
    }

    override suspend fun selectSubtitleIndex(index: Int?) {
        val liveIdx = index?.let { liveSubtitleIndexMap[it] }
        activeLiveSubTrackIndex = liveIdx
        activeTextTrackId = if (liveIdx == null) index?.let { SUBTITLE_TRACK_ID_OFFSET + it } else null
        lastSubCommandAtMs = System.currentTimeMillis()
        if (isUsingCustomReceiver) {
            val tId = transportId
            if (tId != null) {
                if (index == null) {
                    sendJson(SENDER_ID, tId, NS_CINITO_CUSTOM, buildJsonObject {
                        put("type", JsonPrimitive("CLEAR_SUBTITLES"))
                    })
                    setLiveSubtitleTrack(null)
                } else if (liveIdx != null) {
                    sendJson(SENDER_ID, tId, NS_CINITO_CUSTOM, buildJsonObject {
                        put("type", JsonPrimitive("CLEAR_SUBTITLES"))
                    })
                    setLiveSubtitleTrack(liveIdx)
                    return
                } else {
                    setLiveSubtitleTrack(null)
                    val vttPair = subtitleVttProvider?.invoke(index)
                    if (vttPair != null) {
                        sendSubtitleBlob(
                            trackId = SUBTITLE_TRACK_ID_OFFSET + index,
                            name = vttPair.first.name,
                            language = vttPair.first.language,
                            vttText = vttPair.second,
                            active = true,
                        )
                    }
                }
            }
        }
        if (mediaSessionId == null) {
            pendingTracksUpdate = true
            return
        }
        sendActiveTracksUpdate()
    }

    override suspend fun updateSubtitleStyle(style: SubtitleStyleConfig) {
        currentSubtitleStyle = style
        if (mediaSessionId == null) {
            pendingTracksUpdate = true
            return
        }
        sendActiveTracksUpdate()
    }

    override suspend fun selectAudioTrack(index: Int) {
        val trackId = remoteAudioTrackIds.getOrNull(index)
        val tId = transportId
        if (isUsingCustomReceiver && tId != null && (trackId != null || remoteAudioTrackIds.isNotEmpty())) {
            val langHint = loadedAudioTracksHint.firstOrNull { it.index == index }?.language
            sendJson(SENDER_ID, tId, NS_CINITO_CUSTOM, buildJsonObject {
                put("type", JsonPrimitive("SELECT_AUDIO_TRACK"))
                if (trackId != null) put("trackId", JsonPrimitive(trackId))
                put("index", JsonPrimitive(index))
                if (!langHint.isNullOrBlank()) put("language", JsonPrimitive(langHint))
            })
        }
        if (trackId == null) {
            CastLog.w("GCast", "selectAudioTrack($index) failed: ${remoteAudioTrackIds.size} remote audio tracks known")
            throw IllegalStateException("La pista de audio $index no está disponible en el TV.")
        }
        activeAudioTrackId = trackId
        lastAudioCommandAtMs = System.currentTimeMillis()
        if (mediaSessionId == null) {
            pendingTracksUpdate = true
            return
        }
        sendActiveTracksUpdate()
    }

    private suspend fun sendActiveTracksUpdate() {
        val tId = transportId ?: return
        val mId = mediaSessionId ?: return
        pendingTracksUpdate = false
        sendJson(SENDER_ID, tId, NS_MEDIA, buildJsonObject {
            put("type", JsonPrimitive("EDIT_TRACKS_INFO"))
            put("requestId", JsonPrimitive(nextId()))
            put("mediaSessionId", JsonPrimitive(mId))
            putJsonArray("activeTrackIds") {
                activeTextTrackId?.let { add(JsonPrimitive(it)) }
                activeAudioTrackId?.let { add(JsonPrimitive(it)) }
            }
            put("textTrackStyle", buildTextTrackStyle(currentSubtitleStyle))
        })
    }

    override fun close() {
        closedByUser = true
        closeTransport(clearCallback = true)
    }

    private fun closeTransport(clearCallback: Boolean) {
        connectedHost = null
        remoteAudioTrackIds = emptyList()
        remoteTextTrackIds = emptyList()
        activeAudioTrackId = null
        activeTextTrackId = null
        hasLoadedExternalSubtitles = false
        liveSubtitleIndexMap = emptyMap()
        activeLiveSubTrackIndex = null
        pendingTracksUpdate = false
        lastSubCommandAtMs = 0L
        lastAudioCommandAtMs = 0L
        lastDurationMs = 0L
        if (clearCallback) {
            statusCallback = null
        }
        keepAliveJob?.cancel()
        keepAliveJob = null
        readerJob?.cancel()
        readerJob = null
        transportReady?.cancel()
        transportReady = null
        transportId = null
        mediaSessionId = null
        runCatching { outputStream?.close() }
        runCatching { socket?.close() }
        outputStream = null
        socket = null
    }

    private suspend fun sendMediaCommand(type: String) {
        val tId = transportId ?: return
        val mId = mediaSessionId ?: return
        sendJson(SENDER_ID, tId, NS_MEDIA, buildJsonObject {
            put("type", JsonPrimitive(type))
            put("requestId", JsonPrimitive(nextId()))
            put("mediaSessionId", JsonPrimitive(mId))
        })
    }

    private fun startReaderLoop(sock: SSLSocket) {
        readerJob?.cancel()
        lastRxAtMs = System.currentTimeMillis()
        readerJob = scope.launch {
            val dis = DataInputStream(sock.inputStream)
            while (isActive && !sock.isClosed) {
                val len = try {
                    dis.readInt()
                } catch (_: SocketTimeoutException) {
                    val silenceMs = System.currentTimeMillis() - lastRxAtMs
                    if (silenceMs > WATCHDOG_TIMEOUT_MS) {
                        CastLog.w("GCast", "reader watchdog timeout after ${silenceMs}ms silence")
                        break
                    }
                    continue
                } catch (err: Throwable) {
                    if (isActive && !closedByUser) {
                        CastLog.w("GCast", "reader header failed", err)
                    }
                    break
                }
                if (len <= 0 || len > 512 * 1024) break

                val frameBytes = try {
                    ByteArray(len).also { dis.readFully(it) }
                } catch (err: Throwable) {
                    if (isActive && !closedByUser) {
                        CastLog.w("GCast", "reader body failed", err)
                    }
                    break
                }

                lastRxAtMs = System.currentTimeMillis()

                val frameOk = try {
                    val msg = CastProtocolUtils.decodeCastMessage(frameBytes)
                    handleIncomingMessage(msg)
                    true
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    CastLog.w("GCast", "reader frame failed: ${err.javaClass.simpleName}", err)
                    false
                }
                if (!frameOk) break
            }
            val isCurrentSocket = socket === sock
            CastLog.w("GCast", "readerLoop exited closedByUser=$closedByUser current=$isCurrentSocket statusCallback=${statusCallback != null}")
            if (isCurrentSocket) {
                keepAliveJob?.cancel()
                keepAliveJob = null
                runCatching { outputStream?.close() }
                runCatching { sock.close() }
                outputStream = null
                socket = null
                transportId = null
                mediaSessionId = null
                connectedHost = null
                transportReady?.completeExceptionally(
                    IllegalStateException("Se cerró la conexión con Chromecast."),
                )
                if (!closedByUser) {
                    statusCallback?.invoke(
                        CastRemoteUpdate(
                            status = CastPlaybackStatus.Error,
                            errorMessage = "Se cerró la conexión con Chromecast.",
                        ),
                    )
                }
            } else {
                runCatching { sock.close() }
            }
        }
    }

    private fun startHeartbeatAndPoller() {
        keepAliveJob?.cancel()
        keepAliveJob = scope.launch {
            while (isActive) {
                CastCommandResult.run {
                    sendJson(SENDER_ID, RECEIVER_ID, NS_HEARTBEAT, buildJsonObject {
                        put("type", JsonPrimitive("PING"))
                    })
                    val tId = transportId
                    if (tId != null && mediaSessionId != null) {
                        sendJson(SENDER_ID, tId, NS_MEDIA, buildJsonObject {
                            put("type", JsonPrimitive("GET_STATUS"))
                            put("requestId", JsonPrimitive(nextId()))
                        })
                    }
                }
                delay(2_000L)
            }
        }
    }

    internal suspend fun handleIncomingMessage(msg: CastWireMessage) {
        val rawJson = msg.payloadUtf8 ?: return
        if (msg.namespace != NS_HEARTBEAT) {
            CastLog.i("GCast", "rx ns=${msg.namespace.substringAfterLast('.')} src=${msg.sourceId} payload=${rawJson.take(260)}")
        }
        val obj = runCatching { json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return
        val type = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()

        when (msg.namespace) {
            NS_CONNECTION -> {
                if (type == "CLOSE" && msg.sourceId == transportId) {
                    transportId = null
                    mediaSessionId = null
                }
            }
            NS_HEARTBEAT -> {
                if (type == "PING") {
                    val replyDest = msg.sourceId.ifBlank { RECEIVER_ID }
                    CastCommandResult.run {
                        sendJson(SENDER_ID, replyDest, NS_HEARTBEAT, buildJsonObject {
                            put("type", JsonPrimitive("PONG"))
                        })
                    }
                }
            }
            NS_RECEIVER -> when (type) {
                "RECEIVER_STATUS" -> {
                    val statusObj = obj["status"] as? JsonObject ?: return
                    val apps = statusObj["applications"] as? JsonArray
                    val app = apps
                        ?.mapNotNull { it as? JsonObject }
                        ?.firstOrNull { appObj ->
                            appObj["appId"]?.jsonPrimitive?.contentOrNull == activeAppId
                        }
                    val tId = app?.get("transportId")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    if (tId != null) {
                        val previousTid = transportId
                        transportId = tId
                        var connectFailed = false
                        if (tId != previousTid) {
                            try {
                                sendJson(SENDER_ID, tId, NS_CONNECTION, buildConnectPayload())
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (err: Throwable) {
                                // Without CONNECT the transport is not usable: fail the pending connect and clear the id so a later status re-sends CONNECT.
                                CastLog.w("GCast", "CONNECT to $tId failed: ${err.javaClass.simpleName}", err)
                                connectFailed = true
                                transportId = null
                                transportReady?.completeExceptionally(
                                    IllegalStateException("No se pudo conectar con el receptor de Cast.", err),
                                )
                            }
                        }
                        if (!connectFailed) transportReady?.complete(tId)
                    } else {
                        transportId = null
                        mediaSessionId = null
                    }
                    val volObj = statusObj["volume"] as? JsonObject
                    val level = volObj?.get("level")?.jsonPrimitive?.doubleOrNull?.toFloat()
                    val muted = volObj?.get("muted")?.jsonPrimitive?.booleanOrNull
                    if (level != null || muted != null) {
                        statusCallback?.invoke(
                            CastRemoteUpdate(
                                status = null,
                                durationMs = lastDurationMs,
                                volume = level,
                                isMuted = muted,
                            ),
                        )
                    }
                }
                "LAUNCH_ERROR" -> {
                    val reason = obj["reason"]?.jsonPrimitive?.contentOrNull ?: "LAUNCH_ERROR"
                    if (activeAppId != DEFAULT_MEDIA_RECEIVER_APP_ID) {
                        val failedAppId = activeAppId
                        connectedHost?.let { host ->
                            failedCafAppIdsByHost.computeIfAbsent(host) { java.util.Collections.synchronizedSet(HashSet()) }
                                .add(failedAppId)
                        }
                        activeAppId = DEFAULT_MEDIA_RECEIVER_APP_ID
                        CastLog.event(
                            "CAF",
                            "launch.fallback",
                            "failedAppId" to failedAppId,
                            "reason" to reason,
                            "fallbackAppId" to DEFAULT_MEDIA_RECEIVER_APP_ID,
                        )
                        try {
                            sendLaunch(DEFAULT_MEDIA_RECEIVER_APP_ID)
                            return
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (err: Throwable) {
                            CastLog.w("CAF", "fallback LAUNCH failed", err)
                        }
                    }
                    val launchError = "No se pudo iniciar Cast receiver ($reason)"
                    transportReady?.completeExceptionally(IllegalStateException(launchError))
                    statusCallback?.invoke(
                        CastRemoteUpdate(
                            status = CastPlaybackStatus.Error,
                            errorMessage = launchError,
                        ),
                    )
                }
            }
            NS_CINITO_CUSTOM -> {
                if (type == "TELEMETRY") {
                    val evName = obj["event"]?.jsonPrimitive?.contentOrNull ?: "UNKNOWN"
                    val payloadObj = obj["payload"] as? JsonObject
                    val payloadText = payloadObj?.toString()?.take(360) ?: "{}"
                    if (evName.contains("ERROR", ignoreCase = true)) {
                        CastLog.w("CAF", "$evName $payloadText")
                        if (evName == "PLAYER_ERROR") {
                            val code = payloadObj?.get("detailedErrorCode")?.jsonPrimitive?.contentOrNull
                            val errMsg = payloadObj?.get("error")?.jsonPrimitive?.contentOrNull
                                ?: "Error de reproducción en CAF"
                            statusCallback?.invoke(
                                CastRemoteUpdate(
                                    status = CastPlaybackStatus.Error,
                                    durationMs = lastDurationMs,
                                    errorMessage = if (code != null) "$errMsg (código $code)" else errMsg,
                                ),
                            )
                        }
                    } else {
                        CastLog.event("CAF", evName, "payload" to payloadText)
                        if (evName == "PLAYER_LOAD_COMPLETE" && payloadObj != null) {
                            handleCafLoadComplete(payloadObj)
                        }
                    }
                }
            }
            NS_MEDIA -> {
                if (type == "MEDIA_STATUS") {
                    val arr = obj["status"] as? JsonArray ?: return
                    val first = arr.firstOrNull() as? JsonObject ?: return
                    val incomingMediaSessionId = first["mediaSessionId"]?.jsonPrimitive?.intOrNull
                    if (incomingMediaSessionId != null) {
                        mediaSessionId = incomingMediaSessionId
                    }
                    val hadPendingUpdate = pendingTracksUpdate
                    if (mediaSessionId != null && hadPendingUpdate) {
                        CastCommandResult.run { sendActiveTracksUpdate() }
                    }

                    val playerState = first["playerState"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val idleReason = first["idleReason"]?.jsonPrimitive?.contentOrNull
                    val currentTimeSec = first["currentTime"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                    val mediaObj = first["media"] as? JsonObject
                    val durSec = mediaObj?.get("duration")?.jsonPrimitive?.doubleOrNull
                    if (durSec != null && durSec > 0) {
                        lastDurationMs = (durSec * 1000.0).toLong()
                    }

                    val tracksList = (mediaObj?.get("tracks") as? JsonArray)
                        ?.mapNotNull { it as? JsonObject }
                        .orEmpty()
                    val textTracksFromCast = tracksList.filter {
                        it["type"]?.jsonPrimitive?.contentOrNull.equals("TEXT", ignoreCase = true)
                    }
                    val audioTracksFromCast = tracksList.filter {
                        it["type"]?.jsonPrimitive?.contentOrNull.equals("AUDIO", ignoreCase = true)
                    }
                    if (tracksList.isNotEmpty()) {
                        remoteTextTrackIds = textTracksFromCast.mapNotNull { it["trackId"]?.jsonPrimitive?.intOrNull }
                        remoteAudioTrackIds = audioTracksFromCast.mapNotNull { it["trackId"]?.jsonPrimitive?.intOrNull }
                    }
                    val audioTracksUpdate = if (audioTracksFromCast.isNotEmpty()) {
                        audioTracksFromCast.mapIndexed { idx, trackObj ->
                            CastAudioTrack(
                                index = idx,
                                name = trackObj["name"]?.jsonPrimitive?.contentOrNull
                                    ?.takeIf { it.isNotBlank() }
                                    ?: "Pista ${idx + 1}",
                                language = trackObj["language"]?.jsonPrimitive?.contentOrNull,
                            )
                        }
                    } else {
                        null
                    }

                    val activeIds = (first["activeTrackIds"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
                    var hasSubtitleOverride = false
                    var subtitleOverrideIndex: Int? = null
                    var hasAudioOverride = false
                    var audioOverrideIndex: Int? = null
                    if (activeIds != null && !hadPendingUpdate) {
                        val now = System.currentTimeMillis()
                        val activeSubTrackId = activeIds.firstOrNull {
                            it >= SUBTITLE_TRACK_ID_OFFSET || it in remoteTextTrackIds
                        }
                        if (activeLiveSubTrackIndex == null &&
                            (now - lastSubCommandAtMs > TRACK_COMMAND_GRACE_MS || activeSubTrackId == activeTextTrackId)
                        ) {
                            hasSubtitleOverride = true
                            subtitleOverrideIndex = activeSubTrackId
                                ?.takeIf { it >= SUBTITLE_TRACK_ID_OFFSET }
                                ?.let { it - SUBTITLE_TRACK_ID_OFFSET }
                        }
                        if (remoteAudioTrackIds.size > 1) {
                            val activeAudTrackId = activeIds.firstOrNull { it in remoteAudioTrackIds }
                            val mappedAudIdx = activeAudTrackId?.let { remoteAudioTrackIds.indexOf(it) }?.takeIf { it >= 0 }
                            if (mappedAudIdx != null &&
                                (now - lastAudioCommandAtMs > TRACK_COMMAND_GRACE_MS || activeAudTrackId == activeAudioTrackId)
                            ) {
                                hasAudioOverride = true
                                audioOverrideIndex = mappedAudIdx
                            }
                        }
                    }

                    val mappedStatus = when (playerState) {
                        "PLAYING" -> CastPlaybackStatus.Playing
                        "PAUSED" -> CastPlaybackStatus.Paused
                        "BUFFERING" -> CastPlaybackStatus.Buffering
                        else -> CastPlaybackStatus.Idle
                    }
                    val finished = isPlaybackFinished(playerState, idleReason)
                    val subCapability = if (hasLoadedExternalSubtitles || liveSubtitleIndexMap.isNotEmpty() || textTracksFromCast.isNotEmpty()) {
                        CastSubtitleControlCapability.ExternalTrackSelect
                    } else {
                        CastSubtitleControlCapability.Unsupported
                    }
                    val audioCapability = when {
                        remoteAudioTrackIds.size > 1 -> CastAudioControlCapability.NativeSwitch
                        remoteAudioTrackIds.size == 1 -> CastAudioControlCapability.SingleTrack
                        mediaObj != null || mappedStatus == CastPlaybackStatus.Playing ->
                            CastAudioControlCapability.None
                        else -> null
                    }
                    statusCallback?.invoke(
                        CastRemoteUpdate(
                            status = mappedStatus,
                            positionMs = (currentTimeSec * 1000.0).toLong().coerceAtLeast(0L),
                            durationMs = lastDurationMs,
                            ended = finished,
                            subtitleOverrideIndex = subtitleOverrideIndex,
                            hasSubtitleOverride = hasSubtitleOverride,
                            audioOverrideIndex = audioOverrideIndex,
                            hasAudioOverride = hasAudioOverride,
                            audioTracksUpdate = audioTracksUpdate,
                            audioCapabilityOverride = audioCapability,
                            subtitleCapabilityOverride = subCapability,
                        ),
                    )
                } else if (type == "LOAD_FAILED" || type == "INVALID_REQUEST") {
                    val reason = obj["reason"]?.jsonPrimitive?.contentOrNull ?: "El TV no pudo abrir el formato del archivo"
                    CastLog.w("GCast", "$type reason=$reason appId=$activeAppId")
                    statusCallback?.invoke(
                        CastRemoteUpdate(
                            status = CastPlaybackStatus.Error,
                            positionMs = 0L,
                            durationMs = lastDurationMs,
                            errorMessage = reason,
                        ),
                    )
                }
            }
        }
    }

    private suspend fun handleCafLoadComplete(payload: JsonObject) {
        val audioArr = (payload["audioTracks"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val textArr = (payload["textTracks"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        if (audioArr.isNotEmpty()) {
            remoteAudioTrackIds = audioArr.mapNotNull { it["trackId"]?.jsonPrimitive?.intOrNull }
        }
        if (textArr.isNotEmpty()) {
            remoteTextTrackIds = textArr.mapNotNull { it["trackId"]?.jsonPrimitive?.intOrNull }
        }
        val audioTracksUpdate = audioArr.takeIf { it.isNotEmpty() }?.mapIndexed { idx, t ->
            CastAudioTrack(
                index = idx,
                name = t["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "Pista ${idx + 1}",
                language = t["language"]?.jsonPrimitive?.contentOrNull,
            )
        }
        val audioCap = when {
            remoteAudioTrackIds.size > 1 -> CastAudioControlCapability.NativeSwitch
            remoteAudioTrackIds.size == 1 -> CastAudioControlCapability.SingleTrack
            else -> CastAudioControlCapability.None
        }
        statusCallback?.invoke(
            CastRemoteUpdate(
                durationMs = lastDurationMs,
                audioTracksUpdate = audioTracksUpdate,
                audioCapabilityOverride = audioCap,
                modeLabelOverride = currentModeLabel(),
            ),
        )
        val initialIdx = pendingInitialAudioIndex
        pendingInitialAudioIndex = null
        if (initialIdx != null && initialIdx > 0 && initialIdx in remoteAudioTrackIds.indices) {
            CastCommandResult.run { selectAudioTrack(initialIdx) }
        }
        val liveSubIdx = activeLiveSubTrackIndex
        if (liveSubIdx != null && isUsingCustomReceiver) {
            CastCommandResult.run { setLiveSubtitleTrack(liveSubIdx) }
        }
    }

    private fun buildConnectPayload(): JsonObject = buildJsonObject {
        put("type", JsonPrimitive("CONNECT"))
        put("origin", buildJsonObject {})
    }

    private suspend fun sendJson(
        source: String,
        destination: String,
        namespace: String,
        payload: JsonObject,
    ) = withContext(Dispatchers.IO) {
        val bytes = CastProtocolUtils.encodeCastMessage(
            CastWireMessage(
                sourceId = source,
                destinationId = destination,
                namespace = namespace,
                payloadUtf8 = payload.toString(),
            ),
        )
        synchronized(writeLock) {
            outputStream?.apply {
                write(bytes)
                flush()
            }
        }
    }

    private fun nextId(): Int = requestId.getAndIncrement()

    internal fun installTestTransportForUnitTest(
        out: OutputStream,
        readySignal: CompletableDeferred<String>? = null,
        onUpdate: ((CastRemoteUpdate) -> Unit)? = null,
    ) {
        outputStream = out
        transportReady = readySignal
        if (onUpdate != null) statusCallback = onUpdate
    }

    internal fun setStatusCallbackForUnitTest(onUpdate: (CastRemoteUpdate) -> Unit) {
        statusCallback = onUpdate
    }

    internal fun closeTransportForUnitTest(clearCallback: Boolean) = closeTransport(clearCallback)

    internal fun hasStatusCallbackForUnitTest(): Boolean = statusCallback != null

    internal fun currentTransportIdForUnitTest(): String? = transportId

    internal fun currentMediaSessionIdForUnitTest(): Int? = mediaSessionId

    internal fun currentAppIdForUnitTest(): String = activeAppId

    companion object {
        internal const val DEFAULT_MEDIA_RECEIVER_APP_ID = "CC1AD845"
        internal const val NS_CINITO_CUSTOM = "urn:x-cast:org.cinito.cast"
        private const val SENDER_ID = "sender-0"
        private const val RECEIVER_ID = "receiver-0"
        private const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        private const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        private const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        private const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
        private const val SUBTITLE_TRACK_ID_OFFSET = 1000
        private const val WATCHDOG_TIMEOUT_MS = 12_000L
        private const val TRACK_COMMAND_GRACE_MS = 1_500L
        private val failedCafAppIdsByHost = java.util.concurrent.ConcurrentHashMap<String, MutableSet<String>>()

        fun isPlaybackFinished(playerState: String, idleReason: String?): Boolean =
            playerState.equals("IDLE", ignoreCase = true) &&
                idleReason.equals("FINISHED", ignoreCase = true)

        internal fun buildTextTrackStyle(style: SubtitleStyleConfig): JsonObject {
            val fontScale = (style.fontSizeSp / 19f).coerceIn(0.6f, 2.0f)
            val bgAlphaByte = (style.backgroundOpacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val bgColor = String.format(Locale.ROOT, "#000000%02X", bgAlphaByte)
            val edgeType = when (style.edgeStyle) {
                SubtitleEdgeStyle.None -> "NONE"
                SubtitleEdgeStyle.DropShadow -> "DROP_SHADOW"
                SubtitleEdgeStyle.Outline -> "OUTLINE"
            }
            return buildJsonObject {
                put("fontScale", JsonPrimitive(fontScale))
                put("foregroundColor", JsonPrimitive("#FFFFFFFF"))
                put("backgroundColor", JsonPrimitive(bgColor))
                put("edgeType", JsonPrimitive(edgeType))
                if (style.edgeStyle != SubtitleEdgeStyle.None) {
                    put("edgeColor", JsonPrimitive("#000000FF"))
                }
            }
        }
    }
}
