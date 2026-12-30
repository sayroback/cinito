package org.cinito.online.cast

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.cinito.online.network.HardenedNetworkClient
import org.cinito.online.player.TrackLanguageFormatter
import org.cinito.online.settings.AppPreferences
import org.cinito.online.settings.SubtitleStyleConfig
import webtor.app.PlaybackItem
import webtor.app.PlaybackLeases
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private class InMemorySsapKeyStore : SsapKeyStore {
    private val map = ConcurrentHashMap<String, String>()
    override fun getKey(deviceKey: String): String? = map[deviceKey]
    override fun putKey(deviceKey: String, clientKey: String) {
        map[deviceKey] = clientKey
    }
}

class CastManager(
    private val context: Context?,
    networkClient: HardenedNetworkClient,
    private val playbackLeases: PlaybackLeases,
    private val onProgressBookmark: (bookmarkUri: String, positionMs: Long, durationMs: Long) -> Unit,
    hostIpProvider: () -> String? = { CastMediaServer.findLocalLanIpv4Address() },
    private val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    private val clientFactory: ((CastDevice, WebOsCastMode, (WebOsCastMode, String, String?) -> Unit) -> CastSessionClient)? = null,
    private val preferencesProvider: () -> AppPreferences = {
        (context?.applicationContext as? webtor.app.WebtorApp)?.appSettings?.preferences?.value ?: AppPreferences()
    },
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mediaServer = CastMediaServer(context, hostIpProvider = hostIpProvider)
    private val mediaPublisher = CastMediaPublisher(context, mediaServer, ioDispatcher)
    private val remuxService: CastAudioRemuxService? = context?.let(::CastAudioRemuxService)
    private val discovery: CastDiscoveryManager? = context?.let { CastDiscoveryManager(it, networkClient) }
    private val ssapKeyStore: SsapKeyStore = context?.let(::SharedPrefsSsapKeyStore) ?: InMemorySsapKeyStore()
    private val driverRegistry = CastDriverRegistry(
        mediaServer = mediaServer,
        ssapKeyStore = ssapKeyStore,
        customFactory = clientFactory,
    )

    private val _session = MutableStateFlow(CastSessionState())
    val session: StateFlow<CastSessionState> = _session.asStateFlow()

    private val _autoNextEpisodeRequests = MutableSharedFlow<Int>(extraBufferCapacity = 1)
    val autoNextEpisodeRequests: SharedFlow<Int> = _autoNextEpisodeRequests.asSharedFlow()

    private var activeClient: CastSessionClient? = null
    private var activeDeviceId: String? = null
    private var activeLease: AutoCloseable? = null
    private var activeBookmarkUri: String? = null
    private var currentSource: CastMediaSource? = null
    private var connectJob: Job? = null
    private var teardownJob: Job? = null
    private val sessionGeneration = AtomicLong(0L)
    private val connectionGeneration = AtomicLong(0L)
    private var lastPersistedAtMs: Long = 0L

    // Optimistic-command guards: while a window is open, TV polls that disagree must not undo the user's action.
    @Volatile private var optimisticPositionTargetMs: Long = 0L
    @Volatile private var optimisticPositionUntilMs: Long = 0L
    @Volatile private var optimisticVolumeUntilMs: Long = 0L
    private var commandNoticeClearJob: Job? = null
    private val autoAdvancedFromEnded = AtomicBoolean(false)

    init {
        discovery?.let { disc ->
            scope.launch {
                combine(disc.isDiscovering, disc.devices) { scanning, devs ->
                    scanning to devs
                }.collect { (scanning, devs) ->
                    _session.update { it.copy(isDiscovering = scanning, devices = devs) }
                }
            }
        }
    }

    fun startDiscovery() {
        val disc = discovery ?: run {
            CastLog.w("Manager", "startDiscovery ignored: discovery unavailable")
            return
        }
        disc.startDiscovery()
    }

    fun refreshDiscovery() {
        val disc = discovery ?: run {
            CastLog.w("Manager", "refreshDiscovery ignored: discovery unavailable")
            return
        }
        disc.refreshDiscovery()
    }

    fun stopDiscovery() {
        val disc = discovery ?: run {
            CastLog.w("Manager", "stopDiscovery ignored: discovery unavailable")
            return
        }
        disc.stopDiscovery()
    }

    fun connectByIp(rawIp: String, onNotFound: (String) -> Unit = {}, onFound: (CastDevice) -> Unit = {}) {
        val disc = discovery ?: run {
            CastLog.w("Manager", "connectByIp($rawIp) failed: discovery unavailable")
            onNotFound("Descubrimiento de red no disponible.")
            return
        }
        scope.launch {
            val found = try {
                disc.probeHost(rawIp)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                CastLog.w("Manager", "connectByIp($rawIp) probe failed", err)
                onNotFound("Error al buscar «$rawIp»: ${err.message ?: err.javaClass.simpleName}")
                return@launch
            }
            if (found != null) {
                onFound(found)
            } else {
                CastLog.w("Manager", "connectByIp($rawIp) found no supported TV")
                onNotFound("No se encontró TV LG, Chromecast ni DLNA en «$rawIp».")
            }
        }
    }

    fun connectDevice(device: CastDevice, preferredMode: WebOsCastMode = WebOsCastMode.Auto) {
        val gen = sessionGeneration.incrementAndGet()
        connectJob?.cancel()
        val prevTeardown = teardownJob
        teardownJob = null

        connectJob = scope.launch {
            val existingClient = activeClient
            val canReuse = existingClient != null && existingClient.canReuseConnection && activeDeviceId == device.id
            val connGen = if (canReuse) {
                connectionGeneration.get()
            } else {
                connectionGeneration.incrementAndGet()
            }
            if (!canReuse) {
                stopQuietly(existingClient)
                disconnectCurrentClientOnly(closeClient = true)
            } else {
                releaseMediaLeasesOnly()
            }
            currentSource = null
            autoAdvancedFromEnded.set(false)

            _session.update { cur ->
                cur.copy(
                    connectedDevice = device,
                    isConnectingDevice = true,
                    status = CastPlaybackStatus.Idle,
                    mediaTitle = "",
                    activeSourceUri = null,
                    positionMs = 0L,
                    durationMs = 0L,
                    subtitles = emptyList(),
                    embeddedSubtitleLabels = emptyList(),
                    activeSubtitleIndex = null,
                    subtitleControlCapability = CastSubtitleControlCapability.Unsupported,
                    subtitlesEnabledOnTv = null,
                    audioTracks = emptyList(),
                    activeAudioIndex = null,
                    audioControlCapability = CastAudioControlCapability.None,
                    playlist = emptyList(),
                    currentPlaylistIndex = 0,
                    activeWebOsMode = preferredMode,
                    canSwitchWebOsMode = device.protocol == CastProtocol.WebOs,
                    hasSsapControl = if (canReuse) cur.hasSsapControl else false,
                    hasCiniToTvApp = if (canReuse) (cur.hasCiniToTvApp || device.hasCiniToTvApp) else device.hasCiniToTvApp,
                    activeModeLabel = "Conectando con ${device.name}…",
                    pairingPromptDeviceName = null,
                    errorMessage = null,
                )
            }
            prevTeardown?.cancel()

            val idleSession = withContext(ioDispatcher) {
                mediaServer.prepareIdle(device.name)
            }
            if (sessionGeneration.get() != gen) return@launch

            val client = if (canReuse) {
                existingClient?.setPreferredTransportMode(preferredMode)
                existingClient
            } else {
                createClientFor(device, preferredMode, connGen)
            }
            activeClient = client
            activeDeviceId = device.id
            mediaServer.setLiveSubtitleCuesListener(0L, null)

            var failError: String? = null
            val ok = try {
                client.connectIdle(device, idleSession?.baseUrl) { update ->
                    if (connectionGeneration.get() == connGen) handleRemoteUpdate(update)
                }
            } catch (err: Throwable) {
                // A client-side withTimeout expiring is a connect failure, not a cancellation of this job.
                if (err is CancellationException && (err !is TimeoutCancellationException || !isActive)) {
                    if (activeClient === client) {
                        disconnectCurrentClientOnly(closeClient = true)
                    } else {
                        scope.launch(ioDispatcher + NonCancellable) { runCatching { client.close() } }
                    }
                    throw err
                }
                CastLog.e("Manager", "connectDevice(${device.name}) failed", err)
                failError = if (err is TimeoutCancellationException) {
                    "Tiempo de espera agotado al conectar con ${device.name}."
                } else {
                    err.message ?: "No se pudo conectar con ${device.name}"
                }
                false
            }
            if (sessionGeneration.get() != gen) return@launch

            if (!ok) {
                if (activeClient === client) {
                    disconnectCurrentClientOnly(closeClient = true)
                } else {
                    scope.launch(ioDispatcher + NonCancellable) { runCatching { client.close() } }
                }
                val stopToken = mediaServer.currentSessionToken()
                if (stopToken.isNotEmpty()) {
                    mediaServer.stop(stopToken)
                }
                _session.update { cur ->
                    CastSessionState(
                        isDiscovering = cur.isDiscovering,
                        devices = cur.devices,
                        status = CastPlaybackStatus.Error,
                        errorMessage = failError ?: "No se pudo conectar con ${device.name}.",
                    )
                }
                return@launch
            }

            _session.update { cur ->
                val resolvedModeLabel = when {
                    cur.activeModeLabel.isNullOrBlank() || cur.activeModeLabel.startsWith("Conectando") ->
                        "${device.protocol.label} · Listo"
                    else -> cur.activeModeLabel
                }
                cur.copy(
                    isConnectingDevice = false,
                    status = CastPlaybackStatus.Idle,
                    activeModeLabel = resolvedModeLabel,
                    lanUrl = idleSession?.baseUrl ?: cur.lanUrl,
                )
            }
        }
    }

    fun castMedia(device: CastDevice, media: CastMediaSource) {
        val gen = sessionGeneration.incrementAndGet()
        connectJob?.cancel()
        val prevTeardown = teardownJob
        teardownJob = null

        connectJob = scope.launch {
            val existingClient = activeClient
            val sameDevice = activeDeviceId == device.id
            val canReuse = existingClient != null &&
                existingClient.canReuseConnection &&
                sameDevice &&
                (device.protocol != CastProtocol.WebOs ||
                    media.preferredWebOsMode == WebOsCastMode.Auto ||
                    media.preferredWebOsMode == _session.value.activeWebOsMode)
            val connGen = if (canReuse) {
                connectionGeneration.get()
            } else {
                connectionGeneration.incrementAndGet()
            }

            if (!canReuse) {
                stopQuietly(existingClient)
                mediaServer.clearMediaKeepSession(device.name)
                disconnectCurrentClientOnly(closeClient = true)
            } else {
                releaseMediaLeasesOnly()
            }

            currentSource = media
            autoAdvancedFromEnded.set(false)

            val prefs = preferencesProvider()
            val requestedAudioIdx = media.initialAudioIndex?.takeIf { idx ->
                media.audioTracks.any { it.index == idx }
            } ?: media.audioTracks.firstOrNull()?.index
            val compat = CastMediaCompatibilityService.evaluate(
                device = device,
                media = media,
                requestedAudioIndex = requestedAudioIdx,
            )
            val defaultAudioIdx = compat.recommendedAudioIndex
            CastLog.event(
                "Manager",
                "compat.check",
                "profile" to compat.capabilities.profile.name,
                "switchedAudio" to compat.audioSwitchedToCompatibleTrack,
                "needsAac" to compat.needsAudioTranscodeToAac,
                "hevcUnsupported" to compat.videoUnsupportedHevc,
            )
            compat.warningNotice?.let { showCommandNotice(it) }

            _session.update { cur ->
                cur.copy(
                    connectedDevice = device,
                    isConnectingDevice = false,
                    status = CastPlaybackStatus.Connecting,
                    mediaTitle = media.title,
                    activeSourceUri = media.sourceUri,
                    positionMs = media.positionMs,
                    durationMs = media.durationMs,
                    embeddedSubtitleLabels = media.embeddedSubtitleLabels,
                    subtitleControlCapability = CastSubtitleControlCapability.Unsupported,
                    subtitlesEnabledOnTv = null,
                    audioTracks = media.audioTracks,
                    activeAudioIndex = defaultAudioIdx,
                    audioControlCapability = CastCapabilityPolicy.audioCapability(
                        device = device,
                        webOsMode = media.preferredWebOsMode,
                        trackCount = media.audioTracks.size,
                    ),
                    playlist = media.playlist,
                    currentPlaylistIndex = media.currentPlaylistIndex,
                    activeWebOsMode = media.preferredWebOsMode,
                    canSwitchWebOsMode = device.protocol == CastProtocol.WebOs,
                    hasSsapControl = if (canReuse) cur.hasSsapControl else false,
                    hasCiniToTvApp = if (canReuse) (cur.hasCiniToTvApp || device.hasCiniToTvApp) else device.hasCiniToTvApp,
                    activeModeLabel = if (canReuse) cur.activeModeLabel else device.protocol.label,
                    pairingPromptDeviceName = null,
                    errorMessage = null,
                )
            }
            prevTeardown?.cancel()

            val deliveryPlan = CastRemuxPlanner.plan(
                device = device,
                media = media,
                requestedAudioIndex = defaultAudioIdx,
                advice = compat,
            )
            val effectiveMedia = if (deliveryPlan is CastDeliveryPlan.RemuxSelectedAudio && remuxService != null) {
                CastLog.event(
                    "Remux",
                    "plan.execute",
                    "audioIndex" to deliveryPlan.audioTrackIndex,
                    "aac" to deliveryPlan.transcodeAudioToAac,
                    "reason" to deliveryPlan.reason,
                )
                showCommandNotice("Preparando pista de audio compatible para ${device.name}…")
                val remuxedFile = withContext(ioDispatcher) {
                    remuxService.remux(
                        sourceUri = media.sourceUri,
                        audioTrackIndex = deliveryPlan.audioTrackIndex,
                        transcodeAudioToAac = deliveryPlan.transcodeAudioToAac,
                    )
                }
                if (sessionGeneration.get() != gen) return@launch
                if (remuxedFile != null) {
                    media.copy(
                        sourceUri = android.net.Uri.fromFile(remuxedFile).toString(),
                        mimeType = "video/mp4",
                    )
                } else {
                    CastLog.w("Remux", "falling back to direct stream after remux returned null")
                    media
                }
            } else {
                media
            }

            val prepared = mediaPublisher.prepareAndPublish(
                device = device,
                media = effectiveMedia,
                prefs = prefs,
                defaultAudioIndex = defaultAudioIdx,
                isStillCurrent = { sessionGeneration.get() == gen },
            )
            if (sessionGeneration.get() != gen) return@launch
            if (prepared == null) {
                _session.update {
                    it.copy(
                        connectedDevice = device,
                        status = CastPlaybackStatus.Error,
                        activeModeLabel = "Sin red Wi-Fi",
                        errorMessage = "Conecta el teléfono a la red Wi-Fi para transmitir al TV.",
                    )
                }
                return@launch
            }
            val published = prepared.published
            val defaultSubIdx = prepared.defaultSubtitleIndex

            activeLease = media.leaseKey?.let { playbackLeases.acquire(it) }
            activeBookmarkUri = media.bookmarkUri

            val client: CastSessionClient = if (canReuse) {
                existingClient?.setPreferredTransportMode(media.preferredWebOsMode)
                existingClient
            } else {
                createClientFor(device, media.preferredWebOsMode, connGen)
            }
            activeClient = client
            activeDeviceId = device.id
            if (client is GoogleCastClient && published.mkvSubtitleTracks.isNotEmpty()) {
                val expectedMediaId = published.mediaId
                mediaServer.setLiveSubtitleCuesListener(expectedMediaId) { cues ->
                    if (connectionGeneration.get() == connGen && activeClient === client) {
                        scope.launch(ioDispatcher) {
                            CastCommandResult.run { client.sendLiveSubtitleCues(cues) }
                        }
                    }
                }
            } else {
                mediaServer.setLiveSubtitleCuesListener(published.mediaId, null)
            }

            val initialSubtitleCap = CastCapabilityPolicy.subtitleCapability(
                device = device,
                webOsMode = media.preferredWebOsMode,
                hasExternalSubtitles = published.subtitles.isNotEmpty(),
            )

            _session.update {
                it.copy(
                    subtitles = published.subtitles,
                    activeSubtitleIndex = defaultSubIdx,
                    subtitleControlCapability = initialSubtitleCap,
                    subtitlesEnabledOnTv = null,
                    lanUrl = published.mediaUrl,
                )
            }
            CastLog.event(
                "Manager", "track_catalog_write",
                "source" to "probe",
                "count_audio" to media.audioTracks.size,
                "count_subs" to published.subtitles.size,
                "media" to mediaTag(media.sourceUri),
            )

            try {
                CastLog.i("Manager", "castMedia device=${device.name}(${device.protocol}) title=${media.title} subs=${published.subtitles.size} audio=${media.audioTracks.size} defSub=$defaultSubIdx defAud=$defaultAudioIdx")
                client.connectAndLoad(
                    device = device,
                    mediaUrl = published.mediaUrl,
                    mimeType = effectiveMedia.mimeType,
                    title = media.title,
                    positionMs = media.positionMs,
                    subtitles = published.subtitles,
                    audioTracks = media.audioTracks,
                    initialAudioIndex = defaultAudioIdx,
                    initialSubtitleIndex = defaultSubIdx,
                    subtitleStyle = media.subtitleStyle,
                ) { update ->
                    if (connectionGeneration.get() == connGen) {
                        handleRemoteUpdate(update)
                    }
                }
            } catch (err: Throwable) {
                // A client-side withTimeout expiring is a load failure, not a cancellation of this job.
                if (err is CancellationException && (err !is TimeoutCancellationException || !isActive)) {
                    if (activeClient === client) {
                        disconnectCurrentClientOnly(closeClient = true)
                    } else {
                        scope.launch(ioDispatcher + NonCancellable) { runCatching { client.close() } }
                    }
                    throw err
                }
                CastLog.e("Manager", "castMedia(${device.name}) failed", err)
                if (sessionGeneration.get() != gen) return@launch
                // A failed load must not leave a live client behind; the next retry creates a fresh one.
                if (activeClient === client) {
                    disconnectCurrentClientOnly(closeClient = true)
                } else {
                    scope.launch(ioDispatcher + NonCancellable) { runCatching { client.close() } }
                }
                mediaServer.clearMediaKeepSession(device.name)
                _session.update {
                    it.copy(
                        connectedDevice = device,
                        pairingPromptDeviceName = null,
                        activeModeLabel = "Error de conexión",
                        status = CastPlaybackStatus.Error,
                        errorMessage = if (err is TimeoutCancellationException) {
                            "Tiempo de espera agotado al conectar con ${device.name}."
                        } else {
                            err.message ?: "No se pudo conectar con ${device.name}"
                        },
                    )
                }
            }
        }
    }

    private fun createClientFor(
        device: CastDevice,
        preferredMode: WebOsCastMode,
        connGen: Long,
    ): CastSessionClient {
        val onModeResolved: (WebOsCastMode, String, String?) -> Unit = { resolvedMode, modeLabel, pairingName ->
            if (connectionGeneration.get() == connGen) {
                _session.update { cur ->
                    cur.copy(
                        activeWebOsMode = resolvedMode,
                        activeModeLabel = modeLabel,
                        pairingPromptDeviceName = pairingName,
                        audioControlCapability = CastCapabilityPolicy.audioCapability(
                            device = device,
                            webOsMode = resolvedMode,
                            trackCount = cur.audioTracks.size,
                        ),
                    )
                }
            }
        }
        return driverRegistry.createClient(
            device = device,
            preferredMode = preferredMode,
            onModeResolved = onModeResolved,
        )
    }

    fun switchWebOsMode(mode: WebOsCastMode) {
        val dev = _session.value.connectedDevice ?: run {
            val noSession = CastCommandResult.Failed(IllegalStateException("no connected TV"))
            CastLog.w("Manager", "switchWebOsMode($mode) ignored: no connected TV")
            reportCommandFailure("switchWebOsMode($mode)", noSession, "No hay una sesión de TV activa.")
            return
        }
        if (dev.protocol != CastProtocol.WebOs) {
            CastLog.w("Manager", "switchWebOsMode($mode) ignored: device protocol=${dev.protocol}")
            return
        }
        val src = currentSource
        if (src == null) {
            connectDevice(dev, preferredMode = mode)
            return
        }
        castMedia(
            device = dev,
            media = src.copy(
                positionMs = _session.value.positionMs,
                preferredWebOsMode = mode,
                initialSubtitleIndex = _session.value.activeSubtitleIndex,
                initialAudioIndex = _session.value.activeAudioIndex,
                preserveInitialSubtitle = true,
            ),
        )
    }

    fun retryCast() {
        val dev = _session.value.connectedDevice ?: run {
            val noSession = CastCommandResult.Failed(IllegalStateException("no connected TV"))
            CastLog.w("Manager", "retryCast ignored: no connected TV")
            reportCommandFailure("retryCast", noSession, "No hay una sesión de TV activa.")
            return
        }
        val src = currentSource ?: return connectDevice(dev, _session.value.activeWebOsMode)
        castMedia(
            device = dev,
            media = src.copy(
                positionMs = _session.value.positionMs,
                initialSubtitleIndex = _session.value.activeSubtitleIndex,
                initialAudioIndex = _session.value.activeAudioIndex,
                preserveInitialSubtitle = true,
            ),
        )
    }

    fun togglePlayPause() {
        val playing = _session.value.status == CastPlaybackStatus.Playing
        val client = activeClient
        scope.launch {
            val result = CastCommandResult.run {
                val c = checkNotNull(client) { "no active TV session" }
                if (playing) c.pause() else c.play()
            }
            logCommandOutcome("togglePlayPause", result as? CastCommandResult.Failed)
            if (result is CastCommandResult.Failed) {
                reportCommandFailure("togglePlayPause", result, "El TV no respondió al comando de reproducción.")
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val durationMs = _session.value.durationMs
        val targetMs = positionMs.coerceAtLeast(0L).let { if (durationMs > 0L) it.coerceAtMost(durationMs) else it }
        val previousMs = _session.value.positionMs
        optimisticPositionTargetMs = targetMs
        optimisticPositionUntilMs = nowMs() + OPTIMISTIC_WINDOW_MS
        _session.update { it.copy(positionMs = targetMs) }
        val client = activeClient
        scope.launch {
            val result = CastCommandResult.run { checkNotNull(client) { "no active TV session" }.seekTo(targetMs) }
            logCommandOutcome("seekTo", result as? CastCommandResult.Failed)
            if (result is CastCommandResult.Failed) {
                optimisticPositionUntilMs = 0L
                _session.update { if (it.positionMs == targetMs) it.copy(positionMs = previousMs) else it }
                reportCommandFailure("seekTo($targetMs)", result, "No se pudo mover la reproducción en el TV.")
            }
        }
    }

    fun seekBy(deltaMs: Long) = seekTo(_session.value.positionMs + deltaMs)

    fun setVolume(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        val previous = _session.value.volume
        optimisticVolumeUntilMs = nowMs() + OPTIMISTIC_VOLUME_WINDOW_MS
        _session.update { it.copy(volume = clamped) }
        val client = activeClient
        CastLog.i("Manager", "setVolume(${(clamped * 100).toInt()}) client=${client?.javaClass?.simpleName}")
        scope.launch {
            val result = CastCommandResult.run { checkNotNull(client) { "no active TV session" }.setVolume(clamped) }
            logCommandOutcome("setVolume", result as? CastCommandResult.Failed)
            if (result is CastCommandResult.Failed) {
                optimisticVolumeUntilMs = 0L
                _session.update { if (it.volume == clamped) it.copy(volume = previous) else it }
                reportCommandFailure("setVolume($clamped)", result, "No se pudo cambiar el volumen del TV.")
            }
        }
    }

    fun setMuted(muted: Boolean) {
        val previous = _session.value.isMuted
        optimisticVolumeUntilMs = nowMs() + OPTIMISTIC_VOLUME_WINDOW_MS
        CastLog.i("Manager", "setMuted($muted)")
        _session.update { it.copy(isMuted = muted) }
        val client = activeClient
        scope.launch {
            val result = CastCommandResult.run { checkNotNull(client) { "no active TV session" }.setMuted(muted) }
            logCommandOutcome("setMuted", result as? CastCommandResult.Failed)
            if (result is CastCommandResult.Failed) {
                optimisticVolumeUntilMs = 0L
                _session.update { if (it.isMuted == muted) it.copy(isMuted = previous) else it }
                reportCommandFailure("setMuted($muted)", result, "No se pudo cambiar el volumen del TV.")
            }
        }
    }

    /**
     * Logs a failed TV command and, when [userMessage] is set, shows it as a transient notice. The notice lives
     * apart from `errorMessage` because polls clear that one as soon as the TV reports Playing again.
     */
    private fun reportCommandFailure(name: String, failure: CastCommandResult.Failed, userMessage: String?) {
        CastLog.w("Manager", "$name failed", failure.cause)
        if (userMessage == null) return
        showCommandNotice(userMessage)
    }

    private fun showCommandNotice(userMessage: String) {
        _session.update { it.copy(commandNotice = userMessage) }
        commandNoticeClearJob?.cancel()
        commandNoticeClearJob = scope.launch {
            delay(COMMAND_NOTICE_DURATION_MS)
            _session.update { if (it.commandNotice == userMessage) it.copy(commandNotice = null) else it }
        }
    }

    /** Structured outcome of a user command; [failure] null means the command was accepted. */
    private fun logCommandOutcome(cmd: String, failure: CastCommandResult.Failed?) {
        if (failure == null) {
            CastLog.event("Manager", "command_result", "cmd" to cmd, "outcome" to "ok")
        } else {
            CastLog.event(
                "Manager", "command_result",
                "cmd" to cmd,
                "outcome" to "failed",
                "error_class" to failure.cause.javaClass.simpleName,
            )
        }
    }

    /** Short, non-secret media tag for logs: the source URI may carry tokens, so only a hash prefix is printed. */
    private fun mediaTag(sourceUri: String?): String? =
        sourceUri?.let { Integer.toHexString(it.hashCode()).take(8) }

    fun selectSubtitleIndex(index: Int?) {
        CastLog.i("Manager", "selectSubtitleIndex=$index")
        val previousIndex = _session.value.activeSubtitleIndex
        val client = activeClient
        val expectedConnGen = connectionGeneration.get()
        mediaServer.updateSubtitleSelection(index)
        _session.update { it.copy(activeSubtitleIndex = index) }
        scope.launch {
            val result = CastCommandResult.run { checkNotNull(client) { "no active TV session" }.selectSubtitleIndex(index) }
            if (connectionGeneration.get() != expectedConnGen) return@launch
            logCommandOutcome("selectSubtitleIndex", result as? CastCommandResult.Failed)
            if (result is CastCommandResult.Failed) {
                mediaServer.updateSubtitleSelection(previousIndex)
                _session.update { it.copy(activeSubtitleIndex = previousIndex) }
                reportCommandFailure("selectSubtitleIndex($index)", result, "No se pudo cambiar el subtítulo.")
            }
        }
    }

    fun setTvSubtitlesEnabled(enabled: Boolean) {
        val prev = _session.value.subtitlesEnabledOnTv
        val client = activeClient ?: run {
            _session.update { it.copy(subtitlesEnabledOnTv = prev) }
            val noSession = CastCommandResult.Failed(IllegalStateException("no active TV session"))
            logCommandOutcome("setTvSubtitlesEnabled", noSession)
            reportCommandFailure(
                "setTvSubtitlesEnabled($enabled)",
                noSession,
                "No hay una sesión de TV activa.",
            )
            return
        }
        val expectedConnGen = connectionGeneration.get()
        _session.update { it.copy(subtitlesEnabledOnTv = enabled) }
        scope.launch(ioDispatcher) {
            var accepted = false
            val result = CastCommandResult.run { accepted = client.setNativeSubtitlesEnabled(enabled) }
            if (connectionGeneration.get() != expectedConnGen) return@launch
            val failure = (result as? CastCommandResult.Failed)
                ?: if (!accepted) {
                    CastCommandResult.Failed(IllegalStateException("setNativeSubtitlesEnabled($enabled) returned false"))
                } else {
                    null
                }
            logCommandOutcome("setTvSubtitlesEnabled", failure)
            if (failure != null) {
                _session.update { cur -> cur.copy(subtitlesEnabledOnTv = prev) }
                reportCommandFailure(
                    "setTvSubtitlesEnabled($enabled)",
                    failure,
                    "El TV no permite cambiar los subtítulos desde la app.",
                )
            }
        }
    }

    fun addLocalSubtitle(item: PlaybackItem) {
        val addedTrack = mediaServer.addLocalSubtitle(item) ?: run {
            val noMedia = CastCommandResult.Failed(IllegalStateException("no active mediaServer snapshot"))
            CastLog.w("Manager", "addLocalSubtitle(${item.name}) failed: no active mediaServer snapshot")
            reportCommandFailure(
                "addLocalSubtitle(${item.name})",
                noMedia,
                "No hay una reproducción activa en el TV para cargar subtítulos.",
            )
            return
        }
        currentSource = currentSource?.let { src ->
            src.copy(subtitles = (src.subtitles + item).distinctBy { it.uri })
        }
        _session.update { cur ->
            val updated = cur.subtitles.filterNot { it.index == addedTrack.index } + addedTrack
            val isDlna = cur.connectedDevice?.protocol == CastProtocol.Dlna ||
                (cur.connectedDevice?.protocol == CastProtocol.WebOs && cur.activeWebOsMode == WebOsCastMode.Dlna)
            val nextSubCap = if (isDlna) {
                CastSubtitleControlCapability.MixedExternalAndNative
            } else {
                CastSubtitleControlCapability.ExternalTrackSelect
            }
            cur.copy(
                subtitles = updated.sortedBy { it.index },
                subtitleControlCapability = nextSubCap,
            )
        }
        selectSubtitleIndex(addedTrack.index)
    }

    fun selectAudioIndex(index: Int) {
        val snapshot = _session.value
        val dev = snapshot.connectedDevice
        val src = currentSource
        if (snapshot.audioControlCapability != CastAudioControlCapability.NativeSwitch &&
            dev != null &&
            dev.protocol == CastProtocol.GoogleCast &&
            snapshot.audioTracks.size > 1
        ) {
            if (src != null && mediaServer.canPatchMkvAudio()) {
                CastLog.i("Manager", "selectAudioIndex($index): reloading Chromecast via in-place MKV track patch at ${snapshot.positionMs}ms")
                showCommandNotice("Cambiando pista de audio…")
                castMedia(
                    device = dev,
                    media = src.copy(
                        positionMs = snapshot.positionMs,
                        initialAudioIndex = index,
                        initialSubtitleIndex = snapshot.activeSubtitleIndex,
                        preserveInitialSubtitle = true,
                    ),
                )
            } else if (src != null && src.isSourceFileComplete && remuxService != null) {
                CastLog.i("Manager", "selectAudioIndex($index): reloading via phone-side remux at ${snapshot.positionMs}ms")
                castMedia(
                    device = dev,
                    media = src.copy(
                        positionMs = snapshot.positionMs,
                        initialAudioIndex = index,
                        initialSubtitleIndex = snapshot.activeSubtitleIndex,
                        preserveInitialSubtitle = true,
                    ),
                )
            } else {
                showCommandNotice("Para cambiar la pista de audio en Chromecast, descarga el video completo.")
            }
            return
        }
        when (snapshot.audioControlCapability) {
            CastAudioControlCapability.SingleTrack,
            CastAudioControlCapability.None,
            CastAudioControlCapability.AssistedRemoteMenu -> {
                CastLog.i("Manager", "selectAudioIndex($index) ignored: capability=${snapshot.audioControlCapability}")
                return
            }
            CastAudioControlCapability.NativeSwitch -> Unit
        }
        CastLog.i("Manager", "selectAudioIndex=$index")
        val previousIndex = snapshot.activeAudioIndex
        val client = activeClient
        val expectedConnGen = connectionGeneration.get()
        _session.update { it.copy(activeAudioIndex = index) }
        scope.launch {
            val result = CastCommandResult.run { checkNotNull(client) { "no active TV session" }.selectAudioTrack(index) }
            if (connectionGeneration.get() != expectedConnGen) return@launch
            logCommandOutcome("selectAudioIndex", result as? CastCommandResult.Failed)
            if (result is CastCommandResult.Failed) {
                _session.update { it.copy(activeAudioIndex = previousIndex) }
                reportCommandFailure("selectAudioIndex($index)", result, "No se pudo cambiar la pista de audio.")
            }
        }
    }

    /**
     * Pushes the phone's track lists into the cast session when the TV snapshot has none. Playback is not touched,
     * and lists already reported by the probe or the TV are kept (see [CastSessionReducer.applyTrackCatalog]).
     */
    fun updateTrackCatalog(
        sourceUri: String,
        audioTracks: List<CastAudioTrack>,
        preferredAudioIndex: Int?,
        embeddedSubtitleLabels: List<String>,
    ) {
        if (audioTracks.isEmpty() && embeddedSubtitleLabels.isEmpty()) return
        var audioFilled = false
        var subtitlesFilled = false
        var written = _session.value
        _session.update { cur ->
            val next = CastSessionReducer.applyTrackCatalog(
                current = cur,
                sourceUri = sourceUri,
                audioTracks = audioTracks,
                preferredAudioIndex = preferredAudioIndex,
                embeddedSubtitleLabels = embeddedSubtitleLabels,
            )
            audioFilled = cur.audioTracks.isEmpty() && next.audioTracks.isNotEmpty()
            subtitlesFilled = cur.embeddedSubtitleLabels.isEmpty() && next.embeddedSubtitleLabels.isNotEmpty()
            written = next
            next
        }
        if (audioFilled) mediaServer.updateAudioTracks(sourceUri, audioTracks)
        if (audioFilled || subtitlesFilled) {
            CastLog.event(
                "Manager", "track_catalog_write",
                "source" to "phone",
                "count_audio" to written.audioTracks.size,
                "count_subs" to written.embeddedSubtitleLabels.size,
                "media" to mediaTag(sourceUri),
            )
        }
    }

    fun sendTvRemoteKey(key: WebOsRemoteKey) {
        val client = activeClient
        scope.launch {
            var accepted = true
            val result = CastCommandResult.run {
                accepted = checkNotNull(client) { "no active TV session" }.sendTvRemoteKey(key) != false
            }
            val failure = (result as? CastCommandResult.Failed)
                ?: if (!accepted) {
                    CastCommandResult.Failed(IllegalStateException("sendTvRemoteKey($key) not accepted by TV"))
                } else {
                    null
                }
            logCommandOutcome("sendTvRemoteKey", failure)
            if (failure != null) {
                reportCommandFailure("sendTvRemoteKey($key)", failure, "El TV no respondió al control remoto.")
            }
        }
    }

    fun updateSubtitleStyle(style: SubtitleStyleConfig) {
        currentSource = currentSource?.copy(subtitleStyle = style)
        mediaServer.updateSubtitleStyle(style)
        val client = activeClient ?: return
        val expectedConnGen = connectionGeneration.get()
        scope.launch(ioDispatcher) {
            val result = CastCommandResult.run { client.updateSubtitleStyle(style) }
            if (connectionGeneration.get() != expectedConnGen) return@launch
            logCommandOutcome("updateSubtitleStyle", result as? CastCommandResult.Failed)
            if (result is CastCommandResult.Failed) {
                reportCommandFailure(
                    "updateSubtitleStyle",
                    result,
                    "No se pudo actualizar el estilo de subtítulos en el TV.",
                )
            }
        }
    }

    /** Stops the currently playing video on TV while keeping the TV session connected in standby. */
    fun stopPlaybackKeepConnection(): Long {
        val dev = _session.value.connectedDevice ?: return 0L
        CastLog.i("Manager", "stopPlaybackKeepConnection device=${dev.name}")
        val stopGen = sessionGeneration.incrementAndGet()
        connectJob?.cancel()
        connectJob = null

        val pos = _session.value.positionMs
        val dur = _session.value.durationMs
        saveBookmark(activeBookmarkUri, pos, dur)

        val client = activeClient
        releaseMediaLeasesOnly()
        currentSource = null

        scope.launch(ioDispatcher) {
            stopQuietly(client)
            if (client != null) delay(350L)
            if (sessionGeneration.get() == stopGen) {
                mediaServer.clearMediaKeepSession(dev.name)
            }
        }
        _session.update { cur ->
            cur.copy(
                isConnectingDevice = false,
                status = CastPlaybackStatus.Idle,
                mediaTitle = "",
                activeSourceUri = null,
                positionMs = 0L,
                durationMs = 0L,
                subtitles = emptyList(),
                embeddedSubtitleLabels = emptyList(),
                activeSubtitleIndex = null,
                subtitleControlCapability = CastSubtitleControlCapability.Unsupported,
                subtitlesEnabledOnTv = null,
                audioTracks = emptyList(),
                activeAudioIndex = null,
                audioControlCapability = CastAudioControlCapability.None,
                playlist = emptyList(),
                currentPlaylistIndex = 0,
                errorMessage = null,
            )
        }
        return pos
    }

    /** Fully disconnects from the TV and stops the local HTTP bridge. */
    fun disconnectDevice(): Long {
        CastLog.i("Manager", "disconnectDevice device=${_session.value.connectedDevice?.name}")
        sessionGeneration.incrementAndGet()
        connectionGeneration.incrementAndGet()
        connectJob?.cancel()
        connectJob = null
        val prevTeardown = teardownJob

        val pos = _session.value.positionMs
        val dur = _session.value.durationMs
        saveBookmark(activeBookmarkUri, pos, dur)

        val clientToStop = activeClient
        val stopToken = mediaServer.currentSessionToken()
        activeClient = null
        activeDeviceId = null
        releaseMediaLeasesOnly()
        currentSource = null
        _session.update {
            CastSessionState(
                isDiscovering = it.isDiscovering,
                devices = it.devices,
            )
        }
        prevTeardown?.cancel()

        teardownJob = scope.launch(ioDispatcher) {
            try {
                stopQuietly(clientToStop)
                if (clientToStop != null) delay(500L)
            } finally {
                withContext(NonCancellable) {
                    runCatching { clientToStop?.close() }
                        .onFailure { CastLog.w("Manager", "client close failed during disconnect", it) }
                    if (stopToken.isNotEmpty() && _session.value.connectedDevice == null) {
                        mediaServer.stop(stopToken)
                    }
                }
            }
        }
        return pos
    }

    fun stopCasting(): Long = disconnectDevice()

    fun clearError() {
        _session.update { it.copy(errorMessage = null) }
    }

    fun shutdown() {
        discovery?.shutdown()
        disconnectDevice()
    }

    private fun handleRemoteUpdate(update: CastRemoteUpdate) {
        if (update.errorMessage != null || update.status == CastPlaybackStatus.Error || update.ended) {
            CastLog.w("Manager", "remoteUpdate status=${update.status} ended=${update.ended} err=${update.errorMessage}")
        }
        val now = nowMs()
        val guards = OptimisticGuards(
            position = now < optimisticPositionUntilMs,
            positionTargetMs = optimisticPositionTargetMs,
            volume = now < optimisticVolumeUntilMs,
        )
        val audioBefore = _session.value.audioTracks
        _session.update { current -> CastSessionReducer.applyRemoteUpdate(current, update, guards) }
        val snapshot = _session.value
        if (snapshot.audioTracks !== audioBefore) {
            CastLog.event(
                "Manager", "track_catalog_write",
                "source" to "tv_report",
                "count_audio" to snapshot.audioTracks.size,
                "count_subs" to snapshot.subtitles.size,
                "media" to mediaTag(snapshot.activeSourceUri),
            )
        }
        if (snapshot.activeSourceUri == null) return
        if (now - lastPersistedAtMs >= 3_000L && update.positionMs > 0L) {
            lastPersistedAtMs = now
            saveBookmark(activeBookmarkUri, update.positionMs, update.durationMs)
        }
        if (update.ended && snapshot.hasNextEpisode && autoAdvancedFromEnded.compareAndSet(false, true)) {
            val nextIdx = snapshot.currentPlaylistIndex + 1
            _autoNextEpisodeRequests.tryEmit(nextIdx)
        }
    }

    /**
     * Persisting progress is best-effort: it runs inside teardown and inside protocol-client callbacks, where a
     * thrown exception would abort the disconnect or kill the client's reader/poll thread.
     */
    private fun saveBookmark(bookmarkUri: String?, positionMs: Long, durationMs: Long) {
        if (bookmarkUri == null) return
        try {
            onProgressBookmark(bookmarkUri, positionMs, durationMs)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            CastLog.w("Manager", "bookmark save failed", err)
        }
    }

    /**
     * Best-effort `stop()` of a client that is being replaced or torn down. A failing TV is only logged, but
     * cancellation must propagate: swallowing it lets a superseded job keep writing session state after the
     * user already disconnected.
     */
    private suspend fun stopQuietly(client: CastSessionClient?) {
        try {
            client?.stop()
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            CastLog.w("Manager", "client stop failed", err)
        }
    }

    private fun releaseMediaLeasesOnly() {
        try {
            activeLease?.close()
        } catch (err: Throwable) {
            CastLog.w("Manager", "activeLease close failed", err)
        } finally {
            activeLease = null
            activeBookmarkUri = null
        }
    }

    private fun disconnectCurrentClientOnly(closeClient: Boolean) {
        if (closeClient) {
            val clientToClose = activeClient
            activeClient = null
            activeDeviceId = null
            if (clientToClose != null) {
                scope.launch(ioDispatcher + NonCancellable) {
                    runCatching { clientToClose.close() }
                        .onFailure { CastLog.w("Manager", "client close failed during replace", it) }
                }
            }
        }
        releaseMediaLeasesOnly()
    }
}

/** How long TV polls that contradict a just-issued seek are ignored. */
private const val OPTIMISTIC_WINDOW_MS = 1_500L

/**
 * How long TV polls that contradict a just-issued volume/mute are ignored.
 * Must exceed the SSAP audio poll interval (4.5 s), or a stale poll snaps the slider back.
 */
private const val OPTIMISTIC_VOLUME_WINDOW_MS = 5_000L

/** How long a failed-command notice stays on screen. */
private const val COMMAND_NOTICE_DURATION_MS = 4_000L
