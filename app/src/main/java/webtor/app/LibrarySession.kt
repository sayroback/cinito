package webtor.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import webtor.core.EngineClient
import webtor.core.EngineException
import webtor.core.TorrentStatus
import org.cinito.online.BuildConfig
import webtor.app.local.AddRootResult
import webtor.app.local.LocalController
import webtor.app.local.LocalDeleteBlock
import webtor.app.local.LocalDeleteCopy
import webtor.app.local.LocalDeletePlan
import webtor.app.local.LocalDeleteResult
import webtor.app.local.LocalFolderScanner
import webtor.app.local.LocalItem
import webtor.app.local.LocalLookupAnswer
import webtor.app.local.LocalLookupPlanner
import webtor.app.local.LocalLookupRunner
import webtor.app.local.LocalNotice
import webtor.app.local.LocalPickCopy
import webtor.app.local.LocalRoot
import webtor.app.local.LocalRootsStore
import webtor.app.local.LocalSnapshot
import webtor.app.local.LocalUse
import webtor.app.local.LocalVideoStateStore
import webtor.app.local.PickedFile
import webtor.app.local.SafByteSampler
import webtor.app.local.SafLocalFileDeleter
import webtor.app.local.SafPickedProbe
import webtor.app.local.SafTreeLister
import webtor.app.local.addExtraRoot
import webtor.app.local.buildLocalRoots
import webtor.app.local.describeExtraRoots
import webtor.app.local.isGrantReferenced
import webtor.app.local.parseDocRef
import webtor.app.local.removeExtraRoot
import webtor.app.local.isLocalKey
import webtor.app.local.localClaimsFromLibrary
import webtor.app.local.localKeyFromPlaybackUri
import webtor.app.local.localSizeMatches
import webtor.app.local.nextLocalEpisode

class LibrarySession(
    private val app: Application,
    private val client: EngineClient,
    private val engineHost: EngineHost,
    private val pinStore: PinnedSourceStore = PinnedSourceStore(app),
    private val localStateStore: LocalVideoStateStore = LocalVideoStateStore(app),
    private val localRootsStore: LocalRootsStore = LocalRootsStore(app),
) {
    private val storage = DownloadStorage(app)
    private val savedTitleStore = SavedTitleStore(app)
    private val historyStore = PlaybackHistoryStore(app)
    private val settings = app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val io = Dispatchers.IO
    private val mutex = Mutex()
    private val persistenceMutex = Mutex()
    private val started = AtomicBoolean(false)
    private val initialized = CompletableDeferred<Unit>()
    private val isShuttingDown = AtomicBoolean(false)
    private var serviceSuppressed = false
    @Volatile private var serviceTimedOut = false
    private val recentlyInvalidatedIds = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    )
    private val pendingMaterializations = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    )
    private var lastPersistAt = 0L
    @Volatile private var lastHistoryPersistAtMs = 0L
    private var debounceJob: Job? = null
    private var prefetchJob: Job? = null
    private var selectSyncJob: Job? = null
    private var commitJob: Job? = null
    private var storageStatsJob: Job? = null
    private var eventJob: Job? = null
    private var lastServiceUpdate = 0L
    private var lastServiceSent: List<Any>? = null
    private var lastTrafficAt = 0L

    private var draftGeneration = 0L
    private var commitInProgress = false
    private val retryStates = mutableMapOf<String, RetryState>()
    private val retryJobs = mutableMapOf<String, Job>()
    private val watchAccumulators = mutableMapOf<String, WatchAccumulator>()
    private val removedHistoryTimestamps = mutableMapOf<String, Long>()
    private val exitReasons = mutableMapOf<String, ExitReason>()
    private val exitGraceJobs = mutableMapOf<String, Job>()
    private val nonUserDiscardJobs = mutableMapOf<String, Job>()
    private var lastLeasedKeys: Set<String> = emptySet()
    var exitGraceMsProvider: () -> Long = { 8_000L }
    private var networkSnapshot = NetworkSnapshot()
    private var rawNetworkSnapshot = NetworkSnapshot()
    private var pendingDisconnectedSnapshot: NetworkSnapshot? = null
    private var networkLossGraceJob: Job? = null
    private var hadConnectedNetwork = false
    private val networkUpdates = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var shutdownComplete = false
    private val antiDpiMutex = Mutex()
    private var pendingAntiDpiTarget: Boolean? = null
    private var batteryReceiverRegistered = false
    private var batteryPercent: Int = -1
    private var batteryCharging = false
    private var playNextLatchedUri: String? = null
    private var activeFileOnlyPlayback: Pair<String, String>? = null

    private val _ui = MutableStateFlow(
        UiState(
            networkPolicy = savedNetworkPolicy(),
            networkAllowed = false,
            localExtraRoots = describeExtraRoots(localRootsStore.extraUris(), localRootsStore.acknowledgedIds()),
            pinModeDefault = PinMode.fromWire(settings.getString(PIN_MODE_DEFAULT_KEY, null)),
        ),
    )
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val _notices = Channel<LibraryNotice>(Channel.BUFFERED)

    /** Snackbars of the library (folder scan result, Deshacer). Collect it next to [events]. */
    val notices = _notices.receiveAsFlow()

    // ---- Biblioteca v2 state. All pins (also orphans); `ui.pins` only exposes the effective ones. ----
    private var allPins: List<PinnedSource> = emptyList()
    private val pinStash = PinStash()
    private val undoActions = LinkedHashMap<Long, suspend () -> Unit>()
    private var undoSeq = 0L

    /**
     * Videos found in the user's folder. Own mutex and a CONFLATED trigger: a slow folder scan
     * never waits for, or blocks, [launchCommand]. Locals never enter `library`.
     */
    private val local = LocalController(
        scope = scope,
        store = localStateStore,
        scanner = LocalFolderScanner(SafTreeLister(app.contentResolver)),
        samplerFor = { roots -> SafByteSampler(app.contentResolver, roots) },
        folderUri = { storage.folder },
        volumeAcknowledged = { settings.getBoolean(LOCAL_VOLUME_ACK_KEY, false) },
        claims = { localClaimsFromLibrary(_ui.value.library) },
        extraRoots = ::extraLocalRoots,
        probePicked = { picked -> SafPickedProbe(app.contentResolver).probe(picked) },
        publish = ::publishLocal,
        onNotice = ::onLocalNotice,
    )

    private val localDeleter = SafLocalFileDeleter(app.contentResolver) { authority, reason, error ->
        val fields = mapOf("authority" to authority, "reason" to reason)
        if (error != null) {
            diagError(org.cinito.online.diagnostics.DiagSubsystem.LOCAL_STORAGE, "local_delete", "SAF delete failed", error, fields)
        } else {
            diag(org.cinito.online.diagnostics.DiagSubsystem.LOCAL_STORAGE, org.cinito.online.diagnostics.DiagLevel.WARN, "local_delete", "SAF delete rejected", fields)
        }
    }
    private val localLookup = LocalLookupRunner(
        resolve = { req -> resolveLocalTitle(req) },
        record = { key, title, year -> local.recordLookup(key, title, year) },
    )
    private var lookupJob: Job? = null

    /**
     * Android stopped the transfer service at its daily background limit. Asking
     * for it again before the app is opened fails, so wait for the user.
     */
    fun onServiceTimeout() {
        serviceTimedOut = true
        lastServiceUpdate = 0L
        lastServiceSent = null
    }

    fun onForeground() {
        reopenAfterShutdown()
        if (serviceTimedOut) {
            serviceTimedOut = false
            syncService(force = true)
        }
        scope.launchCommand {
            runCatching { refreshAutoRamCache() }.onFailure {
                if (it is CancellationException) throw it
                Log.w(EngineHost.TAG, "Could not refresh automatic RAM cache", it)
            }
        }
    }

    private fun shutdownInProgress(): Boolean = isShuttingDown.get() && !shutdownComplete

    private fun restartEventsIfNeeded() {
        if (eventJob?.isActive == true) return
        eventJob?.cancel()
        eventJob = scope.launch { eventLoop() }
    }

    private fun reopenAfterShutdown(): Boolean {
        if (isShuttingDown.get()) {
            if (!shutdownComplete) return false
            isShuttingDown.set(false)
            shutdownComplete = false
        }
        restartEventsIfNeeded()
        return true
    }

    private fun beginUserWork(): Boolean {
        if (!reopenAfterShutdown()) return false
        serviceSuppressed = false
        settings.edit().putBoolean("serviceSuppressed", false).apply()
        return true
    }

    private fun CoroutineScope.launchCommand(block: suspend () -> Unit) = launch {
        initialized.await()
        mutex.withLock { block() }
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        registerBatteryMonitor()
        scope.launch { applyNetworkUpdates() }
        serviceSuppressed = settings.getBoolean("serviceSuppressed", false)
        // Reset previous custom connection tuning once; subsequent user changes persist.
        if (!settings.getBoolean("peerDefaultsV2", false)) {
            settings.edit().putInt("maxPeers", 55).putBoolean("peerDefaultsV2", true).apply()
        }
        refreshStorageStats()
        scope.launch {
            try {
                val loadedRaw = withContext(io) { storage.load() }.map {
                    val staysPaused = it.paused || serviceSuppressed || it.directPlay
                    it.copy(
                        engineId = null,
                        paused = staysPaused,
                        lifecycleState = when {
                            it.complete -> EntryLifecycleState.COMPLETED
                            staysPaused -> EntryLifecycleState.PAUSED
                            else -> EntryLifecycleState.PREPARING
                        },
                    )
                }
                val rawSavedTitles = withContext(io) { savedTitleStore.load() }
                val sweepKeys = startupSweepKeys(loadedRaw, savedTorrentHashes(rawSavedTitles))
                val loaded = if (sweepKeys.isNotEmpty()) {
                    val swept = loadedRaw.filter { it.key in sweepKeys }
                    val remaining = loadedRaw.filterNot { it.key in sweepKeys }
                    withContext(io) {
                        swept.forEach { entry ->
                            runCatching { storage.deleteFiles(entry.files) }
                            runCatching { storage.deleteStartupCache(entry.key) }
                            runCatching { (app as? WebtorApp)?.thumbnails?.invalidate(entry) }
                            runCatching { storage.retireTorrent(entry.key, entry.generation + 1) }
                        }
                    }
                    persistenceMutex.withLock {
                        try {
                            withContext(io) { storage.save(remaining) }
                        } catch (t: Exception) {
                            if (t is CancellationException) throw t
                        }
                    }
                    remaining
                } else {
                    loadedRaw
                }
                val loadedSavedTitles = withContext(io) {
                    val current = rawSavedTitles
                    var titles = if (!savedTitleStore.savedTitlesMigrated) {
                        val legacyDownloads = loaded
                            .filter { !it.directPlay }
                            .map { Triple(titleKey(it), it.title, it.addedAt) }
                        val migrated = migrateLegacyDownloads(current, legacyDownloads, System.currentTimeMillis())
                        if (migrated != current) {
                            savedTitleStore.save(migrated)
                        }
                        savedTitleStore.savedTitlesMigrated = true
                        migrated
                    } else {
                        current
                    }
                    if (!savedTitleStore.savedTorrentMetaMigrated) {
                        var changed = false
                        val backfilled = titles.map { saved ->
                            if (saved.kind == SavedKind.TORRENT && saved.torrent == null) {
                                val hash = saved.key.removePrefix(SAVED_TITLE_BT_PREFIX)
                                val entry = loaded.firstOrNull { it.key.equals(hash, ignoreCase = true) }
                                if (entry != null) {
                                    changed = true
                                    saved.copy(
                                        torrent = SavedTorrentMeta(
                                            infohash = entry.key,
                                            magnet = entry.source.takeIf { it.startsWith("magnet:", ignoreCase = true) }.orEmpty(),
                                            releaseName = entry.title,
                                            quality = extractQuality(entry.title),
                                            sizeBytes = entry.total.takeIf { it > 0L },
                                            season = entry.media?.season,
                                            episode = entry.media?.episode,
                                            fileCount = entry.files.size.takeIf { it > 0 },
                                        ),
                                    )
                                } else {
                                    saved
                                }
                            } else {
                                saved
                            }
                        }
                        if (changed) {
                            savedTitleStore.save(backfilled)
                            titles = backfilled
                        }
                        savedTitleStore.savedTorrentMetaMigrated = true
                    }
                    titles
                }
                val loadedHistory = withContext(io) {
                    val current = historyStore.load()
                    if (!historyStore.historyMigrated) {
                        val migrated = migrateLegacyHistory(current, loaded)
                        historyStore.save(migrated)
                        historyStore.historyMigrated = true
                        migrated
                    } else {
                        current
                    }
                }
                allPins = withContext(io) { pinStore.load() }
                val loadedPins = effectivePins(allPins, loadedSavedTitles.mapTo(HashSet()) { it.key })
                // Unsaved settings follow UiState defaults, so a new install has one source of truth.
                val defaults = UiState()
                val pauseOnLowBattery = settings.getBoolean("pauseOnLowBattery", defaults.pauseOnLowBattery)
                _ui.update {
                    it.copy(
                        library = loaded,
                        savedTitles = loadedSavedTitles,
                        history = loadedHistory,
                        pins = loadedPins,
                        loadWarning = storage.loadWarning,
                        maxPeers = settings.getInt("maxPeers", 55).coerceIn(8, 500),
                        ramCacheMiB = settings.getInt("ramCacheMiB", 64).coerceIn(RAM_CACHE_STEPS_MIB.first(), RAM_CACHE_STEPS_MIB.last()),
                        ramCacheAuto = settings.getBoolean("ramCacheAuto", !settings.contains("ramCacheMiB")),
                        seedingEnabled = settings.getBoolean("seedingEnabled", true),
                        seedRatioMilli = settings.getInt("seedRatioMilli", 1000).coerceIn(100, 10000),
                        seedTimeMinutes = settings.getInt("seedTimeMinutes", 60).coerceIn(1, 1440),
                        seedUploadKiB = settings.getInt("seedUploadKiB", 256).coerceIn(16, 4096),
                        seedWiFiOnly = settings.getBoolean("seedWiFiOnly", true),
                        seedChargingOnly = settings.getBoolean("seedChargingOnly", false),
                        restoring = loaded.isNotEmpty(),
                        statusLine = if (loaded.isEmpty()) it.statusLine else "Restaurando descargas…",
                        darkTheme = settings.getBoolean("darkTheme", true),
                        appTheme = parseSavedTheme(settings.getString("appTheme", "AERO")),
                        dynamicColors = settings.getBoolean("dynamicColors", true),
                        reducedEffects = settings.getBoolean("reducedEffects", false),
                        directPlayDefault = settings.getBoolean("directPlayDefault", true),
                        playbackMethod = PlaybackMethod.entries.firstOrNull {
                            it.name == settings.getString("playbackMethod", PlaybackMethod.HTTP.name)
                        } ?: PlaybackMethod.HTTP,
                        antiDpiEnabled = settings.getBoolean("antiDpiEnabled", false),
                        networkPolicy = savedNetworkPolicy(),
                        idleDropMinutes = settings.getInt("idleDropMinutes", defaults.idleDropMinutes).coerceIn(0, 240),
                        pauseOnLowBattery = pauseOnLowBattery,
                        batteryPaused = pauseOnLowBattery && batteryPercent in 0..15 && !batteryCharging,
                        downloadRateKiB = savedDownloadRateKiB(),
                    )
                }
                if (_ui.value.batteryPaused) networkUpdates.trySend(Unit)
                // Publish the local library before slow metadata and descriptor
                // recovery so unrelated commands remain responsive.
                initialized.complete(Unit)
                // Folder videos: own job, own mutex, scan at +2 s. Never inside `launchCommand`.
                local.start()
                startLocalLookupWatcher()
                settings.edit().also { editor ->
                    editor.remove("playerPackage").remove("playerActivity")
                    editor.remove("downloadRateBytesSec").remove("uploadRateBytesSec")
                    editor.remove("nativeEngine")
                    // Playback has one built-in mode; forget the old experiment switches.
                    RETIRED_EXPERIMENT_PREF_KEYS.forEach(editor::remove)
                    LEGACY_DOWNLOAD_QUEUE_PREF_KEYS.forEach(editor::remove)
                }.apply()
                refreshStorageStats()
                waitForEngine()
                if (_ui.value.engineReady) {
                    runCatching { withContext(io) { client.setMaxPeers(_ui.value.maxPeers) } }
                    runCatching { withContext(io) { client.setDownloadRateBytesSec(_ui.value.downloadRateKiB.toLong() * 1024L) } }
                    runCatching {
                        mutex.withLock {
                            withContext(io) { client.setDialRatePerSec(if (_ui.value.fastPeerSearch) 80 else 30) }
                            withContext(io) { client.setPeerExploration(_ui.value.peerExploration) }
                            withContext(io) { client.setGhostMode(_ui.value.ghostMode) }
                            withContext(io) { client.setGhostProMode(_ui.value.ghostProMode) }
                            withContext(io) { client.setClaudeSeekMode(_ui.value.claudeSeekMode) }
                            withContext(io) { client.setHedgeRequests(_ui.value.hedgeRequests) }
                            withContext(io) { client.setSlowPeerYield(_ui.value.slowPeerYield) }
                            withContext(io) { client.setDropChokers(_ui.value.dropChokers) }
                            // Always the released seek method; the A/B toggle was removed.
                            withContext(io) { client.setDeadlineSeek(false) }
                            withContext(io) { client.setIdleDropMinutes(_ui.value.idleDropMinutes) }
                        }
                    }
                    runCatching {
                        if (_ui.value.ramCacheAuto) refreshAutoRamCache()
                        else withContext(io) { client.setRamCacheMiB(_ui.value.ramCacheMiB) }
                    }
                        .onFailure { failure ->
                            if (failure is CancellationException) throw failure
                            _ui.update { it.copy(error = readableError(failure)) }
                        }
                    applySeedingSettings(force = true)
                    runCatching { withContext(io) { client.setPayloadTransfersAllowed(payloadAllowed()) } }
                    setAntiDpi(_ui.value.antiDpiEnabled)
                    val nativeCache = runCatching { withContext(io) { client.getCache() } }.getOrNull()
                    if (nativeCache != null) {
                        _ui.update { it.copy(nativeCacheSummary = nativeCache) }
                    }
                    restoreAll(loaded)
                }
                mutex.withLock { reconcileTransferState() }
                _ui.update { it.copy(restoring = false, statusLine = if (it.engineReady) "Listo" else it.statusLine) }
                persist()
                syncService()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _ui.update { it.copy(error = readableError(t), restoring = false) }
                initialized.complete(Unit)
            }
        }
        eventJob = scope.launch { eventLoop() }
    }

    fun setMagnet(value: String) {
        if (commitInProgress || !reopenAfterShutdown()) return
        draftGeneration++
        prefetchJob?.cancel()
        _ui.update { it.copy(magnetDraft = value, error = null, sourceStatus = null) }
        debounceJob?.cancel()
        debounceJob = scope.launch {
            val src = _ui.value.magnetDraft.trim()
            if (!looksLikeTorrentSource(src)) {
                dropUncommittedPrefetch(exceptSource = src)
                return@launch
            }
            if (_ui.value.prepare?.source == src) return@launch
            prefetchJob?.cancel()
            prefetchJob = scope.launch { addTorrent(src, commit = false) }
        }
    }
    fun openAddSheet() {
        if (!beginUserWork()) return
        _ui.update {
            it.copy(
                addSheetOpen = true,
                prepareMode = PrepareMode.AddSheet,
                quickStreamTarget = null,
                error = null,
            )
        }
    }
    fun closeAddSheet() {
        draftGeneration++
        debounceJob?.cancel()
        prefetchJob?.cancel()
        selectSyncJob?.cancel()
        commitJob?.cancel()
        val draft = _ui.value.prepare
        val id = if (draft != null && !draft.committed) draft.engineId else null
        _ui.update { state ->
            state.copy(
                library = if (id != null) state.library.filterNot { it.engineId == id } else state.library,
                prepare = if (id != null) null else state.prepare,
                addSheetOpen = false,
                prepareMode = PrepareMode.AddSheet,
                quickStreamTarget = null,
                error = null,
                sourceStatus = null,
            )
        }
        if (id != null) {
            scope.launch(NonCancellable) {
                if (_ui.value.library.none { it.engineId == id }) {
                    runCatching { withContext(io) { client.remove(id, true) } }
                }
            }
        }
    }
    fun consumePendingDetails() {
        _ui.update { it.copy(pendingDetailsKey = null) }
    }
    suspend fun awaitInitialization() { initialized.await() }

    fun openSettings() {
        refreshStorageStats()
        _ui.update { it.copy(screen = Screen.Settings, error = null) }
    }

    fun setDarkTheme(dark: Boolean) {
        settings.edit().putBoolean("darkTheme", dark).apply()
        _ui.update { it.copy(darkTheme = dark) }
    }

    fun setDynamicColors(enabled: Boolean) {
        settings.edit().putBoolean("dynamicColors", enabled).apply()
        _ui.update { it.copy(dynamicColors = enabled) }
    }

    fun setAppTheme(theme: AppTheme) {
        settings.edit().putString("appTheme", theme.name).apply()
        _ui.update { it.copy(appTheme = theme) }
    }

    fun setReducedEffects(enabled: Boolean) {
        settings.edit().putBoolean("reducedEffects", enabled).apply()
        _ui.update { it.copy(reducedEffects = enabled) }
    }

    fun setAntiDpi(enabled: Boolean) {
        settings.edit().putBoolean("antiDpiEnabled", enabled).apply()
        _ui.update { it.copy(antiDpiEnabled = enabled) }
        pendingAntiDpiTarget = enabled
        if (_ui.value.engineReady) {
            scope.launch {
                antiDpiMutex.withLock {
                    while (true) {
                        val target = pendingAntiDpiTarget ?: break
                        pendingAntiDpiTarget = null
                        try {
                            val status = withContext(io) { client.setBypass(target) }
                            if (pendingAntiDpiTarget == null) {
                                _ui.update { it.copy(bypassStatus = status, error = null) }
                            }
                        } catch (t: Throwable) {
                            if (t is CancellationException) throw t
                            if (pendingAntiDpiTarget == null) {
                                _ui.update { it.copy(error = readableError(t)) }
                            }
                        }
                    }
                }
            }
        }
    }

    fun clearNativeCache(categories: List<String>) {
        if (!_ui.value.engineReady) return
        scope.launchCommand {
            try {
                val before = withContext(io) { client.getCache() }
                val after = withContext(io) { client.clearCache(categories) }
                val reclaimed = (before.categories.sumOf { it.bytes } - after.categories.sumOf { it.bytes }).coerceAtLeast(0L)
                _ui.update { it.copy(nativeCacheSummary = after,
                    message = "${formatBytes(reclaimed)} liberados. Los datos de reproducción activa se conservan.", error = null) }
            } catch (t: Exception) {
                if (t is CancellationException) throw t
                _ui.update { it.copy(error = readableError(t)) }
            }
        }
    }
    fun setNetworkPolicy(policy: TransferNetworkPolicy) {
        settings.edit()
            .putString("networkPolicy", policy.name)
            .putBoolean("wifiOnlyDefaultV1Migrated", true)
            .apply()
        commitNetworkState(networkSnapshot, policy)
    }

    fun setIdleDropMinutes(minutes: Int) {
        val value = minutes.coerceIn(0, 240)
        scope.launchCommand {
            try {
                if (_ui.value.engineReady) withContext(io) { client.setIdleDropMinutes(value) }
                settings.edit().putInt("idleDropMinutes", value).apply()
                _ui.update { it.copy(idleDropMinutes = value) }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _ui.update { it.copy(error = readableError(t)) }
            }
        }
    }

    /** Engine ids already idle-dropped, so repeated status events drop once. Ids are not reused after removal. */
    private val pendingIdleDrops = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Ends a Direct Play session: peers disconnect and RAM is freed. Play starts it again. */
    fun drop(entry: DownloadEntry, idle: Boolean = false) {
        if (!entry.directPlay) return
        if (idle && isEntryUsedByCast(entry)) return
        if (idle) {
            val id = entry.engineId ?: return
            if (!pendingIdleDrops.add(id)) return
        }
        stop(entry)
        if (idle) _ui.update { it.copy(message = "Reproducción directa inactiva detenida: ${entry.title}") }
    }

    /** A player return or failed launch releases the saved torrent's file filter and records the exit reason. */
    fun finishPlayback(uri: String?, reason: ExitReason = ExitReason.USER) {
        if (localKeyFromPlaybackUri(uri) != null) {
            // Nothing to release (no engine, no lease); write the position held back by the debounce.
            scope.launch { local.flush() }
            return
        }
        scope.launchCommand {
            if (uri != null) {
                val entry = _ui.value.library.find { e ->
                    e.files.any { PlaybackProvider.uriFor(e, it).toString() == uri }
                }
                if (entry != null) {
                    exitReasons[entry.key] = refineExitReason(reason, entry)
                }
            }
            if (uri != null && activeFileOnlyPlayback?.first != uri) return@launchCommand
            try {
                clearFileOnlyPlayback()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _ui.update { it.copy(error = readableError(t)) }
            }
        }
    }

    fun onPlaybackLeasesChanged(activeKeys: Set<String>) {
        val snapshot = activeKeys.toSet()
        scope.launchCommand {
            snapshot.forEach { key ->
                exitGraceJobs.remove(key)?.cancel()
                nonUserDiscardJobs.remove(key)?.cancel()
                exitReasons.remove(key)
            }
            val released = keysReleased(lastLeasedKeys, snapshot)
            lastLeasedKeys = snapshot
            released.forEach { key ->
                exitGraceJobs.remove(key)?.cancel()
                lateinit var job: Job
                job = scope.launch {
                    val graceMs = exitGraceMsProvider().coerceAtLeast(0L)
                    if (graceMs > 0L) delay(graceMs)
                    scope.launchCommand {
                        if (exitGraceJobs[key] !== job) return@launchCommand
                        exitGraceJobs.remove(key)
                        handleExitGraceExpired(key)
                    }
                }
                exitGraceJobs[key] = job
            }
        }
    }

    private fun refineExitReason(reason: ExitReason, entry: DownloadEntry): ExitReason {
        if (reason != ExitReason.USER) return reason
        if (!_ui.value.networkAllowed) return ExitReason.NETWORK
        if (!entry.liveStatus()?.error.isNullOrBlank()) return ExitReason.PLAYER_ERROR
        return ExitReason.USER
    }

    private fun isKeyLeased(key: String): Boolean {
        if (key in lastLeasedKeys) return true
        val webtorApp = app as? WebtorApp ?: return false
        return key in webtorApp.playbackLeases.activeKeys()
    }

    private fun handleExitGraceExpired(key: String) {
        val entry = _ui.value.library.find { it.key == key } ?: run {
            exitReasons.remove(key)
            return
        }
        val leased = isKeyLeased(key)
        if (!shouldDiscardOnExit(entry, leased, isEntryUsedByCast(entry), isSavedTorrent = isSavedTorrentHash(entry.key))) {
            exitReasons.remove(key)
            // Online-only hygiene: qualified History or saved streaming torrents must still disconnect
            // from the P2P swarm once playback/Cast ends, preserving metadata & bookmarks at 0 GB.
            if (entry.directPlay && entry.engineId != null && !leased && !isEntryUsedByCast(entry) && !entry.isDeleting) {
                stop(entry)
            }
            return
        }
        val reason = exitReasons.remove(key) ?: ExitReason.USER
        if (reason == ExitReason.USER) {
            nonUserDiscardJobs.remove(key)?.cancel()
            clearWatchAccumulatorsForEntry(key)
            deleteBatch(setOf(key), eraseFiles = true)
        } else {
            stop(entry)
            nonUserDiscardJobs.remove(key)?.cancel()
            lateinit var discardJob: Job
            discardJob = scope.launch {
                delay(30 * 60_000L)
                scope.launchCommand {
                    if (nonUserDiscardJobs[key] !== discardJob) return@launchCommand
                    nonUserDiscardJobs.remove(key)
                    val current = _ui.value.library.find { it.key == key } ?: return@launchCommand
                    if (shouldDiscardOnExit(current, isKeyLeased(key), isEntryUsedByCast(current), isSavedTorrent = isSavedTorrentHash(current.key))) {
                        clearWatchAccumulatorsForEntry(key)
                        deleteBatch(setOf(key), eraseFiles = true)
                    }
                }
            }
            nonUserDiscardJobs[key] = discardJob
        }
    }

    private suspend fun clearFileOnlyPlayback() {
        val active = activeFileOnlyPlayback ?: return
        if (_ui.value.library.any { it.engineId == active.second }) {
            withContext(io) { client.clearFileOnly(active.second) }
        }
        activeFileOnlyPlayback = null
    }

    fun setPauseOnLowBattery(enabled: Boolean) {
        settings.edit().putBoolean("pauseOnLowBattery", enabled).apply()
        _ui.update { it.copy(pauseOnLowBattery = enabled) }
        publishBatteryPaused()
        networkUpdates.trySend(Unit)
    }

    fun setDownloadRateKiB(value: Int) {
        if (value != 0 && value != 1024 && value != 4096 && value != 8192) return
        settings.edit().putInt("downloadRateKiB", value).apply()
        _ui.update { it.copy(downloadRateKiB = value) }
        if (_ui.value.engineReady) {
            val bytes = value.toLong() * 1024L
            scope.launch {
                runCatching { withContext(io) { client.setDownloadRateBytesSec(bytes) } }
            }
        }
    }

    fun updateNetworkState(snapshot: NetworkSnapshot) {
        rawNetworkSnapshot = snapshot
        if (snapshot.connected) lookupTick.update { it + 1 }
        if (snapshot.connected) {
            networkLossGraceJob?.cancel()
            networkLossGraceJob = null
            pendingDisconnectedSnapshot = null
            hadConnectedNetwork = true
            commitNetworkState(snapshot, _ui.value.networkPolicy)
            return
        }
        if (!hadConnectedNetwork) {
            commitNetworkState(snapshot, _ui.value.networkPolicy)
            return
        }
        // Absorb transient Wi-Fi validation/link drops (~3s) before cutting
        // payload transfers and resetting peers or aborting active Cast streams.
        pendingDisconnectedSnapshot = snapshot
        if (networkLossGraceJob?.isActive != true) {
            networkLossGraceJob = scope.launch {
                delay(NETWORK_LOSS_GRACE_MS)
                networkLossGraceJob = null
                val lost = pendingDisconnectedSnapshot ?: return@launch
                pendingDisconnectedSnapshot = null
                if (!isShuttingDown.get() && !rawNetworkSnapshot.connected) {
                    commitNetworkState(lost, _ui.value.networkPolicy)
                }
            }
        }
    }

    private fun commitNetworkState(snapshot: NetworkSnapshot, policy: TransferNetworkPolicy) {
        val wasAllowed = _ui.value.networkAllowed
        networkSnapshot = snapshot
        val allowed = transferAllowed(policy, snapshot.connected, snapshot.wifi, snapshot.metered)
        val reason = if (allowed) {
            null
        } else {
            when (policy) {
                TransferNetworkPolicy.WIFI_ONLY ->
                    "Solo Wi-Fi activo (conéctate a Wi-Fi o permite datos móviles en Ajustes)"
                TransferNetworkPolicy.UNMETERED ->
                    "Esperando red Wi-Fi sin datos medidos"
                TransferNetworkPolicy.ANY ->
                    "Sin conexión a internet"
            }
        }
        _ui.update { it.copy(networkPolicy = policy, networkAllowed = allowed, networkReason = reason) }
        networkUpdates.trySend(Unit)
        scope.launch {
            mutex.withLock {
                reconcileTransferState()
                if (!wasAllowed && _ui.value.networkAllowed) advanceRetriesForNetworkRecovery()
            }
        }
    }

    private fun payloadAllowed(): Boolean = _ui.value.networkAllowed && !_ui.value.batteryPaused

    private fun registerBatteryMonitor() {
        if (batteryReceiverRegistered) return
        batteryReceiverRegistered = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != Intent.ACTION_BATTERY_CHANGED) return
                onBatteryChanged(intent)
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val sticky = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            app.registerReceiver(receiver, filter)
        }
        if (sticky != null) onBatteryChanged(sticky)
    }

    private fun onBatteryChanged(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level >= 0 && scale > 0) batteryPercent = level * 100 / scale
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        batteryCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        if (publishBatteryPaused()) networkUpdates.trySend(Unit)
    }

    private fun publishBatteryPaused(): Boolean {
        val paused = _ui.value.pauseOnLowBattery && batteryPercent in 0..15 && !batteryCharging
        if (paused == _ui.value.batteryPaused) return false
        _ui.update { it.copy(batteryPaused = paused) }
        return true
    }

    private suspend fun applyNetworkUpdates() {
        for (ignored in networkUpdates) {
            // One worker serializes JNI updates. Bursts collapse to the latest
            // route, including events received while the engine was starting.
            while (!engineHost.awaitReady()) delay(1_000)
            while (networkUpdates.tryReceive().isSuccess) { /* drain superseded events */ }
            val snapshot = networkSnapshot
            val allowed = payloadAllowed()
            try {
                withContext(io) {
                    client.setPayloadTransfersAllowed(allowed)
                    client.networkChanged(snapshot.generation, snapshot.connected)
                }
                applySeedingSettings()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(EngineHost.TAG, "Network recovery request failed; retrying", failure)
                delay(2_000)
                networkUpdates.trySend(Unit)
            }
        }
    }

    fun pickFolder() { _events.trySend(UiEvent.PickFolder) }

    // ---- Biblioteca v2: videos found in the user's folder (docs/LIBRARY_FLOW_V2.md §5) ----

    private fun publishLocal(snapshot: LocalSnapshot) {
        _ui.update {
            if (it.localItems == snapshot.items && it.hiddenLocals == snapshot.hidden && it.localScan == snapshot.scan) it
            else it.copy(localItems = snapshot.items, hiddenLocals = snapshot.hidden, localScan = snapshot.scan)
        }
    }

    private fun onLocalNotice(notice: LocalNotice) {
        when (notice) {
            is LocalNotice.ScanFinished ->
                _notices.trySend(LibraryNotice.Info(LibraryNotices.scanFinished(notice.newCount, notice.unconfirmed)))
            is LocalNotice.Hidden -> {
                val token = registerUndo { local.restore(notice.key) }
                _notices.trySend(LibraryNotice.Undoable(LibraryNotices.LOCAL_REMOVED, token, UNDO_MIN_DURATION_MS))
            }
        }
    }

    /** ⋮ › «Buscar videos en la carpeta». Runs outside the command mutex; shows a Snackbar when done. */
    fun scanLocalFolder() = local.scanNow()

    /** Call when the Biblioteca tab becomes visible: rescans only if the last scan is older than 5 minutes. */
    fun onLibraryVisible() {
        local.onLibraryVisible()
        lookupTick.update { it + 1 }
    }

    /** «N videos aún no están completos · Reconocer»: adopts the doubtful ones the user vouches for. */
    fun confirmUnconfirmed() = local.confirmUnconfirmed()

    /** Dismisses the «aún no están completos» line until more doubtful videos appear. */
    fun dismissUnconfirmedLine() = local.dismissUnconfirmedLine()

    /** The user opened «En este teléfono»: clears the «+N nuevos» chip. */
    fun markLocalsSeen() = local.markNewSeen()

    /**
     * «Quitar de la biblioteca»: hides the video; the file stays. Notice «El archivo sigue en tu teléfono · Deshacer».
     * Deliberately NOT guarded by a lease or Cast session: it only hides, it never touches the file (§7).
     */
    fun hideLocal(key: String) {
        if (!isLocalKey(key)) return
        scope.launch { local.hide(key) }
    }

    /** Ajustes › «Videos quitados (N) · Restaurar». */
    fun restoreLocal(key: String) {
        if (!isLocalKey(key)) return
        scope.launch { local.restore(key) }
    }

    /** The user accepted scanning a whole storage volume (it may include camera and messaging media). */
    fun acknowledgeLocalVolumeRoot() {
        settings.edit().putBoolean(LOCAL_VOLUME_ACK_KEY, true).apply()
        local.onFolderChanged()
    }

    /** Synthetic read-only entry of a folder video (for the UI's playback and Cast helpers). */
    fun localEntry(key: String): DownloadEntry? = local.entry(key)

    /**
     * Folder videos whose title/year may be looked up on the network. Empty unless the user turned
     * on `AppPreferences.localMetadataLookupEnabled` (default off): file names are private (R-SEC-9).
     * Feed the result to the metadata repository and answer with [applyLocalMetadata].
     */
    fun localMetadataCandidates(): List<LocalItem> {
        val allowed = (app as? WebtorApp)?.appSettings?.preferences?.value?.localMetadataLookupEnabled == true
        if (!allowed) return emptyList()
        return _ui.value.localItems.filter { it.entry.title.isNotBlank() }
    }

    fun applyLocalMetadata(key: String, title: String?, year: Int?) {
        if (!isLocalKey(key)) return
        scope.launch { local.setMetadata(key, title, year) }
    }

    // ---- Biblioteca v2 · fase 2: carpetas extra, archivos sueltos, «Borrar archivo», metadatos por red ----

    /** Extra read-only folders as scan roots (main folder is added by the controller). */
    private fun extraLocalRoots(): List<LocalRoot> =
        buildLocalRoots(null, false, localRootsStore.extraUris(), localRootsStore.acknowledgedIds())

    private fun publishExtraRoots() {
        val described = describeExtraRoots(localRootsStore.extraUris(), localRootsStore.acknowledgedIds())
        _ui.update { if (it.localExtraRoots == described) it else it.copy(localExtraRoots = described) }
    }

    private fun info(text: String) {
        _notices.trySend(LibraryNotice.Info(text))
    }

    private fun diag(
        subsystem: org.cinito.online.diagnostics.DiagSubsystem,
        level: org.cinito.online.diagnostics.DiagLevel,
        area: String,
        message: String,
        fields: Map<String, String> = emptyMap(),
    ) {
        (app as? WebtorApp)?.diagnosticsService?.record(subsystem, level, area, message, fields)
    }

    private fun diagError(
        subsystem: org.cinito.online.diagnostics.DiagSubsystem,
        area: String,
        message: String,
        throwable: Throwable,
        fields: Map<String, String> = emptyMap(),
    ) {
        (app as? WebtorApp)?.diagnosticsService?.recordException(subsystem, area, message, throwable, fields)
    }

    /** Persists READ only, never WRITE: what survives a restart is read-only whatever the picker granted for the session. */
    private fun takeReadGrant(uri: Uri): Boolean =
        runCatching {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.onFailure { err ->
            diagError(
                org.cinito.online.diagnostics.DiagSubsystem.LOCAL_STORAGE,
                "saf_grant",
                "Failed to persist read grant",
                err,
                mapOf("authority" to uri.authority.orEmpty()),
            )
        }.isSuccess

    /** Releases the persisted grant of [uri] unless the main folder, an extra folder or a picked file still needs it. */
    private fun releaseGrantIfUnused(uri: String, extras: List<String>) {
        if (isGrantReferenced(uri, storage.folder, extras, local.pickedUris())) return
        runCatching {
            app.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Ajustes › «Agregar carpeta de videos»: one more folder scanned read-only. NO VERIFICADO: whether DocumentsUI
     * withholds write access when the intent has no WRITE flag; the app persists READ only either way.
     */
    fun addExtraFolder(uri: Uri) {
        scope.launch {
            val text = uri.toString()
            when (val result = addExtraRoot(storage.folder, localRootsStore.extraUris(), text)) {
                is AddRootResult.Added -> {
                    if (!takeReadGrant(uri)) {
                        info("No se pudo guardar el acceso a esa carpeta.")
                        return@launch
                    }
                    withContext(io) { localRootsStore.saveExtraUris(result.uris) }
                    publishExtraRoots()
                    local.onRootsChanged()
                    info(
                        if (result.root.isVolumeRoot) "Carpeta agregada. Falta tu confirmación para buscar en todo el almacenamiento."
                        else "Carpeta agregada. CiniTo solo la lee: no mueve ni borra nada ahí.",
                    )
                }
                AddRootResult.Duplicate -> info("Esa carpeta ya está en tu biblioteca.")
                AddRootResult.Invalid -> info("No se pudo usar esa carpeta.")
                AddRootResult.TooMany -> info("Ya agregaste el máximo de carpetas.")
                AddRootResult.UnsupportedProvider ->
                    info("Esa carpeta es de un servicio en la nube y no se puede reproducir ni transmitir. Elige una del teléfono.")
            }
        }
    }

    /** Ajustes › quitar una carpeta extra. The videos stay on the phone; the grant is released when nothing else uses it. */
    fun removeExtraFolder(rootId: String) {
        scope.launch {
            val current = localRootsStore.extraUris()
            val removed = current.filter { webtor.app.local.localExtraRootFromTreeUri(it, false)?.id == rootId }
            if (removed.isEmpty()) return@launch
            val next = removeExtraRoot(current, rootId)
            withContext(io) {
                localRootsStore.saveExtraUris(next)
                localRootsStore.forgetAck(rootId)
            }
            removed.forEach { releaseGrantIfUnused(it, next) }
            publishExtraRoots()
            local.onRootsChanged()
            info("Carpeta quitada. Tus videos no se tocaron.")
        }
    }

    /** The user accepted scanning a whole volume as an extra folder (it may include camera and messaging media). */
    fun acknowledgeExtraVolumeRoot(rootId: String) {
        scope.launch {
            withContext(io) { localRootsStore.acknowledge(rootId) }
            publishExtraRoots()
            local.onRootsChanged()
        }
    }

    /**
     * «Elegir archivos»: videos picked one by one with `OPEN_DOCUMENT`, one persisted READ grant each. They are
     * never rescanned, so a moved or renamed file must be picked again (the result notice says so).
     */
    fun addPickedFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val picked = ArrayList<PickedFile>()
            val granted = ArrayList<String>()
            var withoutGrant = 0
            withContext(io) {
                for (u in uris) {
                    val text = u.toString()
                    val ref = parseDocRef(text) ?: continue
                    if (!takeReadGrant(u)) { withoutGrant++; continue }
                    granted += text
                    var name: String? = null
                    var size = 0L
                    var mime: String? = null
                    try {
                        app.contentResolver.query(
                            u,
                            arrayOf(
                                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                                android.provider.DocumentsContract.Document.COLUMN_SIZE,
                                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
                            ),
                            null, null, null,
                        )?.use { c ->
                            if (c.moveToFirst()) {
                                name = c.getString(0)
                                size = if (c.isNull(1)) 0L else c.getLong(1)
                                mime = c.getString(2)
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        diagError(
                            org.cinito.online.diagnostics.DiagSubsystem.LOCAL_STORAGE,
                            "pick_query",
                            "Failed to query picked document",
                            e,
                            mapOf("authority" to ref.authority),
                        )
                    }
                    picked += PickedFile(text, ref.authority, ref.docId, name.orEmpty(), size, mime)
                }
            }
            val result = local.addPicked(picked)
            val kept = result.keptUris
            granted.filter { it !in kept }.forEach { releaseGrantIfUnused(it, localRootsStore.extraUris()) }
            val summary = LocalPickCopy.summary(result.outcomes)
            info(if (withoutGrant > 0) "$summary No se pudo guardar el acceso a $withoutGrant." else summary)
        }
    }

    /** Which player/Cast is using this folder video right now (a delete or lease check at this instant). */
    private fun localUse(key: String): LocalUse {
        val webtorApp = app as? WebtorApp
        val entry = local.entry(key)
        if (entry != null && isEntryUsedByCastSession(entry, webtorApp?.castManager?.session?.value)) return LocalUse.Cast
        if (isKeyLeased(key)) return LocalUse.Player
        return LocalUse.None
    }

    /**
     * «Borrar archivo», step 1: only from Detalle, never from a card menu or an accessibility action, never in
     * bulk. A blocked delete announces its cause (Snackbar); otherwise the confirmation dialog opens.
     */
    fun requestDeleteLocal(key: String) {
        if (!isLocalKey(key)) return
        scope.launch {
            when (val plan = local.planDelete(key, localUse(key))) {
                is LocalDeletePlan.Blocked -> {
                    diag(
                        org.cinito.online.diagnostics.DiagSubsystem.LOCAL_STORAGE,
                        org.cinito.online.diagnostics.DiagLevel.INFO,
                        "local_delete_plan",
                        "Local delete blocked",
                        mapOf("reason" to plan.reason.name),
                    )
                    _ui.update { it.copy(message = LocalDeleteCopy.blocked(plan.reason)) }
                }
                is LocalDeletePlan.Allowed ->
                    _ui.update { it.copy(localDeleteRequest = LocalDeleteRequest(key, LocalDeleteCopy.dialog(plan.target))) }
            }
        }
    }

    fun dismissDeleteLocal() = _ui.update { it.copy(localDeleteRequest = null) }

    /**
     * Step 2. The guard is evaluated again with the use at this instant; on success the state is gone (clean,
     * not hidden, not stale) and a Snackbar says so. There is no Deshacer: the file is deleted from storage.
     */
    fun confirmDeleteLocal() {
        val req = _ui.value.localDeleteRequest ?: return
        _ui.update { it.copy(localDeleteRequest = null) }
        scope.launch {
            val message = when (val r = local.deleteFile(req.key, { localUse(req.key) }, localDeleter)) {
                is LocalDeleteResult.Blocked -> LocalDeleteCopy.blocked(r.reason)
                is LocalDeleteResult.Done -> {
                    if (r.wasPicked && LocalDeleteCopy.deletedOk(r.outcome)) {
                        releaseGrantIfUnused(r.uri, localRootsStore.extraUris())
                    }
                    LocalDeleteCopy.result(r.outcome, r.name)
                }
            }
            _ui.update { it.copy(message = message) }
        }
    }

    /** Default of «Fijar versión»: this exact release, or its quality and language. */
    fun setDefaultPinMode(mode: PinMode) {
        settings.edit().putString(PIN_MODE_DEFAULT_KEY, mode.wire).apply()
        _ui.update { it.copy(pinModeDefault = mode) }
    }

    /** Switches one pin between «Esta versión» and «Calidad e idioma similares». Deshacer restores it. */
    fun setPinMode(pinScope: PinScope, mode: PinMode) {
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val pin = allPins.firstOrNull { it.scope == pinScope } ?: return@launchCommand
            val title = _ui.value.savedTitles.firstOrNull { it.key == pinScope.titleKey } ?: return@launchCommand
            val next = withPinMode(pin, mode)
            if (mode == PinMode.PREFERENCE && next.mode != PinMode.PREFERENCE) {
                info(PinModeCopy.NOT_USABLE)
                return@launchCommand
            }
            if (next == pin) return@launchCommand
            commitIntent(
                IntentChange(
                    savedTitles = _ui.value.savedTitles,
                    pins = allPins.map { if (it.scope == pinScope) next else it },
                    notice = PinModeCopy.changed(mode),
                    titleKey = title.key,
                    previousTitle = title,
                    pinScope = pinScope,
                    previousPin = pin,
                ),
            )
        }
    }

    private val lookupTick = MutableStateFlow(0)

    /** Network lookups of folder videos: only with `localMetadataLookupEnabled` on and a connection (R-SEC-9/10). */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun startLocalLookupWatcher() {
        if (lookupJob?.isActive == true) return
        val webtorApp = app as? WebtorApp ?: return
        lookupJob = scope.launch {
            kotlinx.coroutines.flow.combine(
                _ui.map { it.localItems }.distinctUntilChanged(),
                webtorApp.appSettings.preferences.map { it.localMetadataLookupEnabled }.distinctUntilChanged(),
                lookupTick,
            ) { items, enabled, _ -> items to enabled }
                .debounce(1_500)
                .collectLatest { (items, enabled) ->
                    if (!enabled || !networkSnapshot.connected) return@collectLatest
                    val requests = LocalLookupPlanner.candidates(items, enabled, System.currentTimeMillis())
                    if (requests.isNotEmpty()) localLookup.run(requests)
                }
        }
    }

    /** Only the parsed title/year of [req] reaches the provider (see [LocalLookupRequest.toParsed]). */
    private suspend fun resolveLocalTitle(req: webtor.app.local.LocalLookupRequest): LocalLookupAnswer? {
        val repo = (app as? WebtorApp)?.metadataRepository ?: return null
        return try {
            val meta = repo.resolveForParsedTitle(req.toParsed()) ?: return null
            LocalLookupAnswer(meta.title, meta.year)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            diagError(
                org.cinito.online.diagnostics.DiagSubsystem.LOCAL_STORAGE,
                "local_lookup",
                "Local metadata lookup failed",
                e,
                mapOf("series" to req.series.toString()),
            )
            null
        }
    }

    fun persistFolder(uri: android.net.Uri) {
        runCatching {
            val displayName = android.provider.DocumentsContract.getTreeDocumentId(uri)
                .substringAfterLast(':').trim().ifBlank { "Carpeta seleccionada" }
            storage.persistFolder(uri, displayName)
        }.onSuccess {
            refreshStorageStats()
            local.onFolderChanged()
            _ui.update { it.copy(message = "Carpeta de descargas actualizada") }
        }.onFailure { err ->
            diagError(
                org.cinito.online.diagnostics.DiagSubsystem.LOCAL_STORAGE,
                "persist_folder",
                "Could not persist downloads folder",
                err,
                mapOf("authority" to uri.authority.orEmpty()),
            )
            showError("No se puede acceder a la carpeta")
        }
    }

    fun clearFolder() {
        storage.clearFolder()
        refreshStorageStats()
        local.onFolderChanged()
        _ui.update { it.copy(message = "Se restauró la carpeta predeterminada Downloads/Webtor") }
    }

    fun requestRepairFile(key: String, fileIndex: Int) {
        _events.trySend(UiEvent.PickFileForRepair(key, fileIndex))
    }

    fun repairFileUri(key: String, fileIndex: Int, newUri: android.net.Uri) {
        cancelRetry(key)
        scope.launchCommand {
            val entry = _ui.value.library.find { it.key == key } ?: return@launchCommand
            if (entry.isDeleting || entry.directPlay) return@launchCommand
            val file = entry.files.find { it.index == fileIndex } ?: return@launchCommand
            try {
                // Write access is requested only when the engine must still write into the file
                // (incomplete data); a verified-complete file is only read (R-SEC: least privilege).
                val needsWrite = repairNeedsWrite(file)
                withContext(io) {
                    app.contentResolver.takePersistableUriPermission(newUri, repairGrantFlags(needsWrite))
                    val size = app.contentResolver.openFileDescriptor(newUri, repairOpenMode(needsWrite))?.use { it.statSize }
                        ?: error(
                            if (needsWrite) "No se puede acceder a este archivo. Elige un documento con permiso de escritura."
                            else "No se puede acceder a este archivo.",
                        )
                    check(size < 0L || size == file.length) { "Elige el archivo original (${formatBytes(file.length)}). Tamaño seleccionado: ${formatBytes(size)}." }
                    entry.engineId?.let { client.remove(it, false) }
                }
                entry.engineId?.let { recentlyInvalidatedIds.add(it) }
                patch(key) { current -> current.copy(
                    generation = current.generation + 1L,
                    engineId = null, status = null, paused = true,
                    lifecycleState = EntryLifecycleState.STOPPED,
                    files = current.files.map { saved ->
                        if (saved.index == fileIndex) saved.copy(uri = newUri.toString(), progress = 0.0, verifiedBytes = 0L) else saved
                    }, error = null,
                ) }
                withContext(io) { (app as? WebtorApp)?.thumbnails?.invalidateEntryKey(key) }
                persist()
                syncService(force = true)
                _ui.update { it.copy(message = "Archivo vinculado. Reanuda para verificar los datos guardados antes de descargar.") }
            } catch (t: Exception) {
                if (t is CancellationException) throw t
                _ui.update { it.copy(error = readableError(t)) }
            }
        }
    }

    fun closeSettings() = _ui.update { it.copy(screen = Screen.Library, clearAllConfirm = false) }
    fun setMaxPeers(value: Int) {
        val n = value.coerceIn(8, 500)
        settings.edit().putInt("maxPeers", n).apply()
        _ui.update { it.copy(maxPeers = n) }
    }

    fun commitMaxPeers() {
        val n = _ui.value.maxPeers
        scope.launch {
            if (_ui.value.engineReady) runCatching { withContext(io) { client.setMaxPeers(n) } }
        }
    }

    fun setRamCacheMiB(value: Int) {
        val size = value.coerceIn(RAM_CACHE_STEPS_MIB.first(), RAM_CACHE_STEPS_MIB.last())
        scope.launchCommand {
            try {
                val applied = if (_ui.value.engineReady) {
                    withContext(io) { client.setRamCacheMiB(size) }
                } else size
                settings.edit().putInt("ramCacheMiB", applied).putBoolean("ramCacheAuto", false).apply()
                _ui.update { it.copy(ramCacheMiB = applied, ramCacheAuto = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _ui.update { it.copy(error = readableError(failure)) }
            }
        }
    }

    fun setAutoRamCache() {
        scope.launchCommand {
            try {
                val applied = applyAutoRamCache()
                settings.edit().putBoolean("ramCacheAuto", true).apply()
                _ui.update { it.copy(ramCacheMiB = applied, ramCacheAuto = true) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _ui.update { it.copy(error = readableError(failure)) }
            }
        }
    }

    private suspend fun refreshAutoRamCache() {
        if (!_ui.value.ramCacheAuto || !_ui.value.engineReady) return
        val applied = applyAutoRamCache()
        _ui.update { it.copy(ramCacheMiB = applied) }
    }

    private suspend fun applyAutoRamCache(): Int {
        val state = _ui.value
        val active = state.library.count {
            !it.paused && !it.isDeleting && (!it.complete || it.liveStatus()?.seeding == true)
        }.coerceAtLeast(1)
        val size = withContext(io) {
            val manager = app.getSystemService(android.app.ActivityManager::class.java)
            val memory = android.app.ActivityManager.MemoryInfo()
            manager.getMemoryInfo(memory)
            autoRamCacheMiB(memory.totalMem, memory.availMem, memory.threshold, manager.isLowRamDevice || memory.lowMemory, active)
        }
        if (!state.engineReady) return size
        return try {
            withContext(io) { client.setRamCacheMiB(size) }
        } catch (failure: EngineException) {
            // An active Direct Play torrent may need larger buffers to verify
            // its pieces. Retain the working limit until that session closes.
            if (size < state.ramCacheMiB && failure.message?.contains("active Direct Play torrent") == true) state.ramCacheMiB
            else throw failure
        }
    }
    private var lastSeedSignature: String? = null

    private suspend fun applySeedingSettings(force: Boolean = false) {
        if (!_ui.value.engineReady) return
        val state = _ui.value
        val battery = app.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val batteryStatus = battery?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
        val charging = batteryStatus == android.os.BatteryManager.BATTERY_STATUS_CHARGING || batteryStatus == android.os.BatteryManager.BATTERY_STATUS_FULL
        val playing = (app as? WebtorApp)?.playbackLeases?.activeKeys().orEmpty().isNotEmpty()
        val allowed = state.networkAllowed && networkSnapshot.connected && (!state.seedWiFiOnly || networkSnapshot.wifi) && (!state.seedChargingOnly || charging) && !playing
        val signature = "${state.seedingEnabled}:$allowed:${state.seedRatioMilli}:${state.seedTimeMinutes}:${state.seedUploadKiB}"
        if (!force && signature == lastSeedSignature) return
        runCatching { withContext(io) { client.setSeeding(state.seedingEnabled, allowed, state.seedRatioMilli, state.seedTimeMinutes, state.seedUploadKiB) } }
            .onSuccess { lastSeedSignature = signature }
            .onFailure { if (it is CancellationException) throw it; _ui.update { s -> s.copy(error = readableError(it)) } }
    }

    fun setSeedingEnabled(value: Boolean) {
        settings.edit().putBoolean("seedingEnabled", value).apply()
        _ui.update { it.copy(seedingEnabled = value) }
        scope.launchCommand {
            applySeedingSettings()
            if (value) for (entry in _ui.value.library.toList()) {
                if (entry.complete && !entry.directPlay && !entry.paused && !entry.isDeleting && entry.engineId == null) restoreEntry(entry, startPaused = false)
            }
            syncService(force = true)
        }
    }
    fun setSeedRatio(value: Int) { settings.edit().putInt("seedRatioMilli", value).apply(); _ui.update { it.copy(seedRatioMilli = value) }; scope.launch { applySeedingSettings() } }
    fun setSeedTime(value: Int) { settings.edit().putInt("seedTimeMinutes", value).apply(); _ui.update { it.copy(seedTimeMinutes = value) }; scope.launch { applySeedingSettings() } }
    fun setSeedUpload(value: Int) { settings.edit().putInt("seedUploadKiB", value).apply(); _ui.update { it.copy(seedUploadKiB = value) }; scope.launch { applySeedingSettings() } }
    fun setSeedWiFi(value: Boolean) { settings.edit().putBoolean("seedWiFiOnly", value).apply(); _ui.update { it.copy(seedWiFiOnly = value) }; scope.launch { applySeedingSettings() } }
    fun setSeedCharging(value: Boolean) { settings.edit().putBoolean("seedChargingOnly", value).apply(); _ui.update { it.copy(seedChargingOnly = value) }; scope.launch { applySeedingSettings() } }
    fun focusEntryFile(key: String, index: Int?) {
        scope.launchCommand {
            val e = _ui.value.library.find { it.key == key } ?: return@launchCommand
            val id = e.engineId ?: return@launchCommand
            runCatching { withContext(io) { client.focus(id, index) } }.onSuccess {
                patch(key) { it.copy(focusedFile = index) }; persist()
            }
        }
    }
    fun consumeMessage() = _ui.update { it.copy(message = null) }
    fun consumeError() = _ui.update { it.copy(error = null) }
    fun showError(message: String) {
        diag(
            org.cinito.online.diagnostics.DiagSubsystem.LIBRARY,
            org.cinito.online.diagnostics.DiagLevel.ERROR,
            "session_error",
            message,
            mapOf("screen" to _ui.value.screen.name),
        )
        _ui.update { state ->
            if (state.screen == Screen.Prepare && state.prepare != null) {
                state.copy(prepare = state.prepare.copy(error = message))
            } else {
                state.copy(error = message)
            }
        }
    }
    fun requestDelete(entry: DownloadEntry) {
        // Folder videos are not ours to erase (MVP: only «Quitar», which hides). See hideLocal.
        if (isLocalKey(entry.key)) return
        // The guard lives here, not in the UI: a lease or Cast session may start after the menu was drawn.
        val current = _ui.value.library.find { it.key == entry.key } ?: entry
        if (isInUse(current)) {
            _ui.update { it.copy(message = inUseNotDeletedMessage(1)) }
            return
        }
        _ui.update { it.copy(deleteRequest = DeleteRequest(current.key, current.title)) }
    }
    fun dismissDelete() = _ui.update { it.copy(deleteRequest = null) }
    fun requestClearAll() = _ui.update { it.copy(clearAllConfirm = true) }
    fun dismissClearAll() = _ui.update { it.copy(clearAllConfirm = false) }
    fun pickTorrent() { _events.trySend(UiEvent.PickTorrent) }
    fun exportDiagnostics() {
        _ui.update { it.copy(diagnosticsPreview = buildDiagnosticsReport(it.library, BuildConfig.VERSION_NAME)) }
        scope.launch {
            val events = withContext(io) { runCatching { client.events() }.getOrNull() } ?: return@launch
            _ui.update { state -> state.copy(diagnosticsPreview = state.diagnosticsPreview?.let { "$it\n\nengine events\n$events" }) }
        }
    }
    fun closeDiagnostics() { _ui.update { it.copy(diagnosticsPreview = null) } }
    fun shareDiagnostics() { _ui.value.diagnosticsPreview?.let { _events.trySend(UiEvent.ShareText(it)) } }

    fun addCurrent() {
        if (!beginUserWork()) return
        debounceJob?.cancel()
        val id = _ui.value.magnetDraft.trim()
        if (id.isEmpty()) {
            _ui.update { it.copy(error = "Pega un enlace magnet o URL de torrent.") }
            return
        }
        val prep = _ui.value.prepare
        if (prep != null && prep.source == id) {
            _ui.update {
                it.copy(
                    prepare = prep.copy(committed = false, error = null),
                    addSheetOpen = true,
                    error = null,
                )
            }
            if (prep.torrent?.ready != true && prefetchJob?.isActive != true) {
                val generation = draftGeneration
                prefetchJob = scope.launch {
                    try {
                        waitReady(prep.engineId)
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        if (generation != draftGeneration || isShuttingDown.get()) return@launch
                        val msg = readableError(t)
                        _ui.update { state ->
                            val currentPrep = state.prepare
                            if (currentPrep != null && currentPrep.engineId == prep.engineId) {
                                state.copy(prepare = currentPrep.copy(error = msg, busy = false), error = msg)
                            } else {
                                state.copy(error = msg)
                            }
                        }
                    }
                }
            }
            return
        }
        add(id)
    }

    fun add(torrentId: String) {
        if (commitInProgress || !beginUserWork()) return
        val id = torrentId.trim()
        if (id.isEmpty()) {
            _ui.update { it.copy(error = "Pega un enlace magnet o URL de torrent.") }
            return
        }
        debounceJob?.cancel()
        prefetchJob?.cancel()
        draftGeneration++
        _ui.update {
            it.copy(
                addSheetOpen = true,
                prepareMode = PrepareMode.AddSheet,
                quickStreamTarget = null,
                magnetDraft = id,
                error = null,
                sourceStatus = null,
            )
        }
        prefetchJob = scope.launch { addTorrent(id, commit = false) }
    }

    /**
     * Prepares a magnet link directly from Discover/Search for 1-tap streaming without
     * mutating the global directPlayDefault preference or showing the manual magnet input sheet.
     */
    fun startQuickStream(
        torrentId: String,
        displayTitle: String? = null,
        season: Int? = null,
        episode: Int? = null,
        reportedSeeders: Int? = null,
        reportedPeers: Int? = null,
        media: LibraryMediaRef? = null,
    ) {
        if (commitInProgress || !beginUserWork()) {
            Log.w(EngineHost.TAG, "startQuickStream ignored: commitInProgress=$commitInProgress")
            return
        }
        Log.i(EngineHost.TAG, "startQuickStream title=${displayTitle?.take(32)}")
        val id = torrentId.trim()
        if (id.isEmpty()) {
            _ui.update { it.copy(error = "El enlace del torrent está vacío.") }
            return
        }
        debounceJob?.cancel()
        prefetchJob?.cancel()
        draftGeneration++
        _ui.update {
            it.copy(
                addSheetOpen = false,
                prepareMode = PrepareMode.QuickStream,
                quickStreamTarget = QuickStreamTarget(
                    displayTitle = displayTitle?.takeIf(String::isNotBlank) ?: id.take(48),
                    season = season,
                    episode = episode,
                    reportedSeeders = reportedSeeders,
                    reportedPeers = reportedPeers,
                    media = media,
                ),
                magnetDraft = id,
                error = null,
                sourceStatus = null,
            )
        }
        prefetchJob = scope.launch { addTorrent(id, commit = false) }
    }

    /**
     * Prepares a magnet link from Discover/Search specifically for choosing files / saving offline
     * in a dedicated Spanish sheet without showing the manual magnet text box.
     */
    fun openFileChooserForMagnet(
        torrentId: String,
        displayTitle: String? = null,
        reportedSeeders: Int? = null,
        reportedPeers: Int? = null,
        media: LibraryMediaRef? = null,
    ) {
        if (commitInProgress || !beginUserWork()) {
            Log.w(EngineHost.TAG, "openFileChooserForMagnet ignored: commitInProgress=$commitInProgress shutdown=${isShuttingDown.get()} shutdownComplete=$shutdownComplete")
            return
        }
        Log.i(EngineHost.TAG, "openFileChooserForMagnet title=${displayTitle?.take(32)}")
        val id = torrentId.trim()
        if (id.isEmpty()) {
            _ui.update { it.copy(error = "El enlace del torrent está vacío.") }
            return
        }
        debounceJob?.cancel()
        prefetchJob?.cancel()
        draftGeneration++
        val oldPrepareId = _ui.value.prepare?.engineId?.takeIf { id ->
            id.isNotBlank() && _ui.value.library.none { it.engineId == id }
        }
        _ui.update {
            it.copy(
                addSheetOpen = false,
                prepare = null,
                prepareMode = PrepareMode.ChooseFiles,
                quickStreamTarget = displayTitle?.takeIf(String::isNotBlank)?.let { title ->
                    QuickStreamTarget(
                        displayTitle = title,
                        reportedSeeders = reportedSeeders,
                        reportedPeers = reportedPeers,
                        media = media,
                    )
                },
                magnetDraft = id,
                error = null,
                sourceStatus = null,
            )
        }
        prefetchJob = scope.launch {
            if (oldPrepareId != null) {
                withContext(io + NonCancellable) { runCatching { client.remove(oldPrepareId, true) } }
            }
            addTorrent(id, commit = false)
        }
    }

    fun switchQuickStreamToFileChooser() {
        val current = _ui.value
        if (current.prepareMode != PrepareMode.QuickStream) return
        val hasError = !current.error.isNullOrBlank() || !current.prepare?.error.isNullOrBlank()
        _ui.update { state ->
            val draft = state.prepare
            val files = draft?.torrent?.files.orEmpty()
            val videos = files.filter { it.name.isVideoName() || it.path.isVideoName() }
            val nextPrepare = if (draft != null && videos.size > 1) draft.copy(selected = emptySet()) else draft
            state.copy(
                prepare = nextPrepare,
                prepareMode = PrepareMode.ChooseFiles,
                addSheetOpen = false,
            )
        }
        if (current.prepare == null && !hasError && prefetchJob?.isActive != true) {
            retryQuickPrepare()
        }
    }

    fun retryQuickPrepare() {
        val current = _ui.value
        val id = current.magnetDraft.trim().ifEmpty { current.prepare?.source?.trim().orEmpty() }
        if (id.isEmpty() || commitInProgress || !beginUserWork()) return
        debounceJob?.cancel()
        prefetchJob?.cancel()
        selectSyncJob?.cancel()
        draftGeneration++
        val oldId = current.prepare?.engineId
        _ui.update { it.copy(prepare = null, error = null, sourceStatus = null) }
        if (oldId != null) {
            scope.launch(NonCancellable) {
                if (_ui.value.library.none { it.engineId == oldId }) {
                    runCatching { withContext(io) { client.remove(oldId, true) } }
                }
            }
        }
        prefetchJob = scope.launch {
            addTorrent(id, commit = false)
        }
    }

    /** Reads a .torrent the user picked or another app sent, and shows its files. */
    fun openTorrent(uri: Uri) {
        if (commitInProgress || !beginUserWork()) return
        debounceJob?.cancel()
        prefetchJob?.cancel()
        selectSyncJob?.cancel()
        val generation = ++draftGeneration
        _ui.update {
            it.copy(
                addSheetOpen = true,
                prepareMode = PrepareMode.AddSheet,
                quickStreamTarget = null,
                magnetDraft = "",
                error = null,
                sourceStatus = "Leyendo archivo torrent…",
            )
        }
        prefetchJob = scope.launch {
            try {
                val (name, bytes) = withContext(io) {
                    val name = runCatching {
                        app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
                    val bytes = app.contentResolver.openInputStream(uri)?.use(::readTorrentBytes)
                        ?: error("No se puede abrir este archivo torrent.")
                    check(looksLikeTorrentFile(bytes)) { "Este no es un archivo torrent. Elige un archivo terminado en .torrent." }
                    name to bytes
                }
                if (generation != draftGeneration) return@launch
                addTorrent(torrentFileSource(name), sourceBytes = bytes, commit = false)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (generation != draftGeneration) return@launch
                val message = when (t) {
                    is SecurityException, is java.io.FileNotFoundException ->
                        "CiniTo no puede leer este archivo. Ábrelo con el botón de archivo torrent."
                    else -> readableError(t)
                }
                _ui.update { it.copy(error = message, addSheetOpen = true) }
            } finally {
                if (generation == draftGeneration) _ui.update { it.copy(sourceStatus = null) }
            }
        }
    }

    fun cancelPrepare() {
        draftGeneration++
        commitInProgress = false
        debounceJob?.cancel()
        prefetchJob?.cancel()
        selectSyncJob?.cancel()
        commitJob?.cancel()
        commitJob = null
        val id = _ui.value.prepare?.engineId
        val matchingKeys = if (id != null) {
            _ui.value.library.filter { it.engineId == id }.map { it.key }.toSet()
        } else {
            emptySet()
        }
        Log.i(EngineHost.TAG, "cancelPrepare id=$id gen=$draftGeneration")
        _ui.update { state ->
            state.copy(
                prepare = null,
                prepareMode = PrepareMode.AddSheet,
                quickStreamTarget = null,
                screen = Screen.Library,
                addSheetOpen = false,
                sourceStatus = null,
                error = null,
            )
        }
        if (matchingKeys.isNotEmpty()) {
            matchingKeys.forEach { key ->
                exitGraceJobs.remove(key)?.cancel()
                nonUserDiscardJobs.remove(key)?.cancel()
                exitReasons.remove(key)
                clearWatchAccumulatorsForEntry(key)
            }
            deleteBatch(matchingKeys, eraseFiles = true)
        } else if (id != null) {
            scope.launch(NonCancellable) {
                if (_ui.value.library.none { it.engineId == id }) {
                    runCatching { withContext(io) { client.remove(id, true) } }
                }
            }
        }
    }

    fun cancelQuickPrepare() {
        _ui.update { it.copy(magnetDraft = "") }
        cancelPrepare()
    }

    fun toggleFile(index: Int) {
        _ui.update { state ->
            val draft = state.prepare ?: return@update state
            val selected = draft.selected.toMutableSet()
            if (!selected.add(index)) selected.remove(index)
            state.copy(prepare = draft.copy(selected = selected, error = null))
        }
        syncPrepareSelection()
    }

    fun selectAllFiles() {
        _ui.update { state ->
            val files = state.prepare?.torrent?.files ?: return@update state
            state.copy(prepare = state.prepare.copy(selected = files.map { it.index }.toSet(), error = null))
        }
        syncPrepareSelection()
    }

    fun selectNoFiles() {
        _ui.update { state ->
            val draft = state.prepare ?: return@update state
            state.copy(prepare = draft.copy(selected = emptySet(), error = null))
        }
        syncPrepareSelection()
    }

    fun selectVideoFiles() {
        _ui.update { state ->
            val files = state.prepare?.torrent?.files ?: return@update state
            state.copy(prepare = state.prepare.copy(selected = defaultVideoSelection(files), error = null))
        }
        syncPrepareSelection()
    }

    /** Change selection for an already committed torrent from its details page. */
    fun toggleDownloadFile(entryKey: String, index: Int) {
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val current = _ui.value.library.find { it.key == entryKey } ?: return@launchCommand
            if (current.isDeleting || current.controlsBusy() || !current.metadataReady) return@launchCommand
            val file = current.files.find { it.index == index } ?: return@launchCommand
            val selecting = index !in current.selected
            val next = if (selecting) current.selected + index else current.selected - index
            val generation = current.generation + 1
            patch(entryKey) { it.copy(generation = generation, error = null) }
            var addedFile: SavedFile? = null
            try {
                val effectiveFiles = if (!current.directPlay && selecting && file.uri.isNullOrBlank()) {
                    // Allocate the destination only when the user requests the
                    // file. The operation is reversible if /select fails.
                    withContext(io) { storage.createAdditionalFile(current, file) }.also { addedFile = it }
                    current.files.map { if (it.index == index) addedFile!! else it }
                } else current.files
                val id = current.engineId
                if (id != null) {
                    val pfds = if (current.directPlay) emptyList() else withContext(io) { storage.openFiles(effectiveFiles, next) }
                    try {
                        val descriptors = if (current.directPlay) null else descriptorsFor(effectiveFiles, pfds, next)
                        withContext(io) { client.select(id, next, descriptors) }
                    } finally {
                        pfds.forEach { runCatching { it?.close() } }
                    }
                }
                patch(entryKey) {
                    if (it.generation != generation) it
                    else {
                        val updated = it.copy(
                            files = if (addedFile == null) it.files else it.files.map { f -> if (f.index == index) addedFile!! else f },
                            selected = next,
                            error = null,
                        )
                        updated.copy(
                            lifecycleState = when {
                                updated.paused -> EntryLifecycleState.PAUSED
                                next.isEmpty() -> EntryLifecycleState.STOPPED
                                updated.complete -> EntryLifecycleState.COMPLETED
                                else -> EntryLifecycleState.DOWNLOADING
                            },
                        )
                    }
                }
                persist()
                syncService(force = true)
                reconcileTransferState()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                addedFile?.let { runCatching { withContext(io) { storage.deleteFiles(listOf(it)) } } }
                patch(entryKey) { it.copy(error = readableError(t)) }
            }
        }
    }

    fun setDirectPlayDefault(enabled: Boolean) {
        settings.edit().putBoolean("directPlayDefault", enabled).apply()
        _ui.update { it.copy(directPlayDefault = enabled) }
    }

    fun setPlaybackMethod(method: PlaybackMethod) {
        settings.edit().putString("playbackMethod", method.name).apply()
        _ui.update { it.copy(playbackMethod = method) }
    }

    private fun directPlayMemoryBytes(): Long {
        return _ui.value.ramCacheMiB.toLong() * 1024 * 1024
    }

    fun startDownload() = commitPreparedDownload()
    fun startDirectPlay() = commitPreparedDownload(directPlay = true)

    fun playPreparedFile(fileIndex: Int) {
        val draft = _ui.value.prepare ?: return
        val files = draft.torrent?.files ?: return
        val chosen = files.find { it.index == fileIndex } ?: return
        val selected = selectVideoWithMatchingSubtitles(files, chosen)
        _ui.update { state ->
            val current = state.prepare ?: return@update state
            if (current.engineId != draft.engineId) state
            else state.copy(prepare = current.copy(selected = selected, error = null))
        }
        commitPreparedDownload(directPlay = true)
    }

    private suspend fun releasePreparedEngine(id: String) {
        if (_ui.value.library.any { it.engineId == id }) return
        withContext(io + NonCancellable) {
            val status = try { client.torrent(id) } catch (e: EngineException) {
                if (e.statusCode == 404) return@withContext
                throw e
            }
            if (!status.configured) client.remove(id, true)
        }
    }

    private fun commitPreparedDownload(directPlay: Boolean = false) {
        if (commitInProgress || !beginUserWork()) {
            Log.w(EngineHost.TAG, "commitPreparedDownload ignored: commitInProgress=$commitInProgress directPlay=$directPlay shutdown=${isShuttingDown.get()}")
            return
        }
        val commitGen = draftGeneration
        Log.i(EngineHost.TAG, "commitPreparedDownload start directPlay=$directPlay gen=$commitGen prepareId=${_ui.value.prepare?.engineId} selected=${_ui.value.prepare?.selected?.size}")
        commitJob = scope.launch {
            val myJob = coroutineContext[Job]
            var committedDirectPlayEntry: DownloadEntry? = null
            var committedKey: String? = null
            try {
                mutex.withLock {
                    if (commitGen != draftGeneration || !beginUserWork()) {
                        Log.w(EngineHost.TAG, "commitPreparedDownload aborted in lock: commitGen=$commitGen draftGen=$draftGeneration")
                        return@withLock
                    }
                    val draft = _ui.value.prepare ?: run {
                        Log.w(EngineHost.TAG, "commitPreparedDownload aborted: prepare is null")
                        return@withLock
                    }
                    val targetMedia = _ui.value.quickStreamTarget?.media
                    val torrent = draft.torrent
                    Log.i(EngineHost.TAG, "commitPreparedDownload locked id=${draft.engineId} ready=${torrent?.ready} selected=${draft.selected.size} directPlay=$directPlay")
                    if (torrent?.ready != true) {
                        if (directPlay) { setPrepareError("Esperando información del archivo. Mientras tanto puedes iniciar la descarga del magnet."); return@withLock }
                        val source = draft.source.trim()
                        if (!isMagnetLink(source)) {
                            setPrepareError("Aún leyendo este torrent. Inténtalo de nuevo en un momento.")
                            return@withLock
                        }
                        val key = infoHashFromMagnet(source) ?: draft.engineId
                        val duplicate = _ui.value.library.firstOrNull { it.key.equals(key, true) || it.engineId == draft.engineId }
                        if (duplicate != null) {
                            if (!directPlay && promoteHiddenSampleFromDraft(duplicate, draft)) return@withLock
                            setPrepareError("Este torrent ya está en tu biblioteca.")
                            return@withLock
                        }
                        val now = System.currentTimeMillis()
                        val pending = DownloadEntry(
                            key = key,
                            generation = withContext(io) { storage.nextGeneration(key) },
                            // The name in a magnet is URL-encoded ("Big+Buck+Bunny").
                            title = source.substringAfter("dn=", "").substringBefore('&')
                                .let { name -> runCatching { java.net.URLDecoder.decode(name, "UTF-8") }.getOrDefault(name) }
                                .trim().ifBlank { key.take(12) },
                            source = source,
                            metadata = "",
                            engineId = draft.engineId,
                            destination = "Downloads/Webtor",
                            files = emptyList(),
                            selected = emptySet(),
                            paused = false,
                            status = torrent,
                            lifecycleState = EntryLifecycleState.DOWNLOADING,
                            metadataReady = false,
                            autoSelect = true,
                            media = targetMedia,
                        )
                        clearWatchAccumulatorsForEntry(pending.key)
                        val updatedTitles = markForDownload(pending, now)
                        withContext(io) { savedTitleStore.save(updatedTitles) }
                        _ui.update {
                            it.copy(
                                library = listOf(pending) + it.library,
                                savedTitles = updatedTitles,
                                prepare = null,
                                addSheetOpen = false,
                                prepareMode = PrepareMode.AddSheet,
                                quickStreamTarget = null,
                                screen = Screen.Library,
                                magnetDraft = "",
                            )
                        }
                        _events.trySend(UiEvent.DownloadStarted(pending.key, pending.title))
                        // The draft prefetch may be in waitReady; it must not own or
                        // remove this now committed engine record.
                        prefetchJob?.cancel()
                        persist()
                        syncService(force = true)
                        reconcileTransferState()
                        evictOverflowHistoryIfNeeded()
                        return@withLock
                    }
                    if (draft.selected.isEmpty()) {
                        setPrepareError("Selecciona al menos un archivo para descargar.")
                        return@withLock
                    }
                    val duplicate = _ui.value.library.firstOrNull { it.key.equals(torrent.infoHash, true) || it.engineId == draft.engineId }
                    if (duplicate != null) {
                        if (!directPlay && promoteHiddenSampleFromDraft(duplicate, draft)) return@withLock
                        setPrepareError("Este torrent ya está en tu biblioteca.")
                        return@withLock
                    }
                    if (!directPlay && Build.VERSION.SDK_INT < 29) {
                        setPrepareError("Se requiere Android 10 o superior para guardar en Descargas.")
                        return@withLock
                    }
                    commitInProgress = true
                    val key = torrent.infoHash ?: draft.engineId
                    committedKey = key
                    val provisional = DownloadEntry(
                        directPlay = directPlay,
                        key = key,
                        generation = withContext(io) { storage.nextGeneration(key) },
                        title = torrent.name ?: key,
                        source = torrent.magnetURI ?: draft.source,
                        metadata = "",
                        engineId = draft.engineId,
                        destination = if (directPlay) "Reproducción directa · caché en RAM" else "Downloads/Webtor",
                        files = torrent.files.map {
                            SavedFile(
                                it.index, it.name, it.path, it.length,
                                progress = it.progress,
                                verifiedBytes = it.verifiedBytes.coerceIn(0L, it.length.coerceAtLeast(0L)),
                            )
                        },
                        selected = draft.selected,
                        paused = false,
                        status = torrent,
                        lifecycleState = EntryLifecycleState.PREPARING,
                        metadataReady = true,
                        media = targetMedia,
                    )
                    // Render the accepted download before any storage or engine I/O. The
                    // provisional entry is not persisted until configuration succeeds.
                    _ui.update {
                        it.copy(
                            library = listOf(provisional) + it.library,
                            prepare = draft.copy(busy = true, error = null),
                            sourceStatus = if (directPlay) "Iniciando reproducción…" else it.sourceStatus,
                        )
                    }
                    _events.trySend(UiEvent.RequestNotifications)
                    try {
                        val needed = torrent.files.filter { it.index in draft.selected }.sumOf { it.length }
                        val free = withContext(io) { storage.freeBytes }
                        check(directPlay || needed <= free) {
                            "Espacio insuficiente. Esta descarga requiere ${formatBytes(needed)}; hay ${formatBytes(free)} disponible."
                        }

                        val metadata = withContext(io) { client.metadata(draft.engineId) }
                        val skeleton = provisional.copy(metadata = metadata)
                        val createdResult = if (directPlay) CreatedDownloadFiles(skeleton.files) else withContext(io) { storage.createFiles(skeleton, storage.folder) }
                        val created = createdResult.files
                        try {
                            val pfds = if (directPlay) emptyList() else withContext(io) { storage.openFiles(created, draft.selected) }
                            try {
                                val descriptors = if (directPlay) List<Int?>(created.size) { null } else descriptorsFor(created, pfds, draft.selected)
                                refreshAutoRamCache()
                                withContext(io) { client.configure(draft.engineId, descriptors, draft.selected, if (directPlay) "stream" else "download", directPlayMemoryBytes()) }
                            } finally {
                                pfds.forEach { runCatching { it?.close() } }
                            }
                        } catch (t: Throwable) {
                            runCatching { withContext(io + NonCancellable) { storage.deleteFiles(created) } }
                            throw t
                        }
                        val now = System.currentTimeMillis()
                        val entry = skeleton.copy(
                            files = created,
                            downloadGroupUri = createdResult.groupUri,
                            lifecycleState = EntryLifecycleState.DOWNLOADING,
                        )
                        serviceSuppressed = false
                        settings.edit().putBoolean("serviceSuppressed", false).apply()
                        if (directPlay) {
                            committedDirectPlayEntry = entry
                            _ui.update {
                                it.copy(
                                    library = listOf(entry) + it.library.filter { e -> e.key != key },
                                    screen = Screen.Library,
                                    addSheetOpen = false,
                                    magnetDraft = "",
                                    sourceStatus = "Iniciando reproducción…",
                                )
                            }
                        } else {
                            clearWatchAccumulatorsForEntry(entry.key)
                            val updatedTitles = markForDownload(entry, now)
                            withContext(io) { savedTitleStore.save(updatedTitles) }
                            _ui.update {
                                it.copy(
                                    library = listOf(entry) + it.library.filter { e -> e.key != key },
                                    savedTitles = updatedTitles,
                                    prepare = null,
                                    screen = Screen.Library,
                                    addSheetOpen = false,
                                    prepareMode = PrepareMode.AddSheet,
                                    quickStreamTarget = null,
                                    magnetDraft = "",
                                    sourceStatus = null,
                                )
                            }
                            _events.trySend(UiEvent.DownloadStarted(entry.key, entry.title))
                        }
                        persist()
                        refreshStorageStats()
                        syncService(force = true)
                        reconcileTransferState()
                        evictOverflowHistoryIfNeeded()
                    } catch (t: Throwable) {
                        if (t is CancellationException) {
                            _ui.update { state ->
                                state.copy(library = state.library.filterNot { entry -> entry.key == key })
                            }
                            throw t
                        }
                        Log.e(EngineHost.TAG, "commitPreparedDownload inner error key=$key directPlay=$directPlay", t)
                        _ui.update {
                            it.copy(
                                library = it.library.filterNot { entry -> entry.key == key },
                                addSheetOpen = it.prepareMode == PrepareMode.AddSheet,
                                prepare = draft.copy(busy = false, error = readableError(t)),
                                sourceStatus = null,
                            )
                        }
                    }
                }
                val entryToPlay = committedDirectPlayEntry
                if (entryToPlay != null && commitGen == draftGeneration) {
                    val content = runPreparePlay(entryToPlay, fileIndex = null, fromStart = false)
                    if (commitGen == draftGeneration) {
                        _ui.update {
                            it.copy(
                                prepare = null,
                                prepareMode = PrepareMode.AddSheet,
                                quickStreamTarget = null,
                                sourceStatus = null,
                            )
                        }
                        if (content != null) _events.send(content)
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) {
                    val k = committedKey
                    if (k != null) {
                        val orphanId = _ui.value.library.find { it.key == k }?.engineId
                        _ui.update { state ->
                            state.copy(library = state.library.filterNot { entry -> entry.key == k })
                        }
                        if (orphanId != null) {
                            withContext(io + NonCancellable) { runCatching { client.remove(orphanId, true) } }
                        }
                    }
                    throw t
                }
                Log.e(EngineHost.TAG, "commitPreparedDownload outer error key=$committedKey directPlay=$directPlay", t)
                val msg = readableError(t)
                _ui.update { state ->
                    val k = committedKey
                    state.copy(
                        library = if (k != null) state.library.filterNot { it.key == k } else state.library,
                        prepare = state.prepare?.copy(busy = false, error = msg),
                        error = msg,
                        sourceStatus = null,
                    )
                }
            } finally {
                withContext(NonCancellable) {
                    if (commitJob == myJob) commitInProgress = false
                }
            }
        }
    }

    /**
     * "Ya está en tu biblioteca" must not trap the user when the match is a hidden sample
     * (Direct Play not yet in History): a download request promotes it instead. Returns false
     * when [existing] is a real library entry, so the caller keeps the duplicate error.
     */
    private fun promoteHiddenSampleFromDraft(existing: DownloadEntry, draft: PrepareDraft): Boolean {
        if (!isHiddenSample(existing, isSavedTorrent = isSavedTorrentHash(existing.key))) return false
        prefetchJob?.cancel()
        _ui.update {
            it.copy(
                library = it.library.map { e ->
                    if (e.key == existing.key && draft.selected.isNotEmpty() && draft.selected.all { i -> e.files.any { f -> f.index == i } }) {
                        e.copy(selected = draft.selected)
                    } else e
                },
                prepare = null,
                prepareMode = PrepareMode.AddSheet,
                quickStreamTarget = null,
                screen = Screen.Library,
                addSheetOpen = false,
                magnetDraft = "",
                sourceStatus = null,
                error = null,
            )
        }
        val draftId = draft.engineId
        if (draftId != existing.engineId) {
            // The draft opened its own engine record for the same torrent: release it.
            scope.launch(NonCancellable) {
                if (_ui.value.library.none { it.engineId == draftId }) {
                    runCatching { withContext(io) { client.remove(draftId, true) } }
                }
            }
        }
        promoteDirectPlayToDownload(existing)
        return true
    }

    /**
     * Promotes an active or paused Direct Play entry into a persistent Library download
     * without interrupting active video playback or dropping connected peers.
     */
    fun promoteDirectPlayToDownload(entry: DownloadEntry) {
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val current = _ui.value.library.find { it.key == entry.key } ?: return@launchCommand
            if (!current.directPlay || current.isDeleting) return@launchCommand
            if (Build.VERSION.SDK_INT < 29) {
                showError("Se requiere Android 10 o superior para guardar descargas.")
                return@launchCommand
            }
            try {
                val needed = current.files.filter { it.index in current.selected }.sumOf { it.length }
                val free = withContext(io) { storage.freeBytes }
                if (needed > free) {
                    showError("Espacio insuficiente: requiere ${formatBytes(needed)} (${formatBytes(free)} libre).")
                    return@launchCommand
                }
                _events.trySend(UiEvent.RequestNotifications)
                val id = current.engineId
                if (id != null) {
                    val fetchedMeta = if (current.metadata.isNotBlank()) {
                        current.metadata
                    } else {
                        runCatching { withContext(io) { client.metadata(id) } }.getOrDefault("")
                    }
                    val skeleton = current.copy(
                        directPlay = false,
                        destination = "Downloads/Webtor",
                        metadata = fetchedMeta,
                    )
                    val createdResult = withContext(io) { storage.createFiles(skeleton, storage.folder) }
                    val created = createdResult.files
                    try {
                        val pfds = withContext(io) { storage.openFiles(created, current.selected) }
                        try {
                            val descriptors = descriptorsFor(created, pfds, current.selected)
                            refreshAutoRamCache()
                            withContext(io) {
                                client.configure(id, descriptors, current.selected, "download", directPlayMemoryBytes())
                            }
                        } finally {
                            pfds.forEach { runCatching { it?.close() } }
                        }
                    } catch (t: Throwable) {
                        runCatching { withContext(io) { storage.deleteFiles(created) } }
                        throw t
                    }
                    serviceSuppressed = false
                    settings.edit().putBoolean("serviceSuppressed", false).apply()
                    val now = System.currentTimeMillis()
                    clearWatchAccumulatorsForEntry(current.key)
                    patch(current.key) {
                        it.copy(
                            directPlay = false,
                            destination = "Downloads/Webtor",
                            metadata = fetchedMeta,
                            files = created,
                            downloadGroupUri = createdResult.groupUri,
                            paused = false,
                            lifecycleState = EntryLifecycleState.DOWNLOADING,
                            error = null,
                        )
                    }
                    val updatedTitles = markForDownload(current, now)
                    withContext(io) { savedTitleStore.save(updatedTitles) }
                    _ui.update { it.copy(savedTitles = updatedTitles) }
                    _events.trySend(UiEvent.DownloadStarted(current.key, current.title))
                    persist()
                    refreshStorageStats()
                    syncService(force = true)
                    reconcileTransferState()
                } else {
                    val now = System.currentTimeMillis()
                    val promoted = current.copy(
                        directPlay = false,
                        destination = "Downloads/Webtor",
                        paused = false,
                    )
                    clearWatchAccumulatorsForEntry(current.key)
                    patch(current.key) { promoted }
                    val updatedTitles = markForDownload(promoted, now)
                    withContext(io) { savedTitleStore.save(updatedTitles) }
                    _ui.update { it.copy(savedTitles = updatedTitles) }
                    _events.trySend(UiEvent.DownloadStarted(promoted.key, promoted.title))
                    persist()
                    restoreEntry(promoted, startPaused = false)
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                showError(readableError(t))
            }
        }
    }

    private fun savedTorrentHashes(saved: List<SavedTitle> = _ui.value.savedTitles): Set<String> =
        saved.asSequence()
            .filter { it.kind == SavedKind.TORRENT }
            .map { it.key.removePrefix(SAVED_TITLE_BT_PREFIX).lowercase() }
            .filter { it.isNotBlank() }
            .toSet()

    private fun isSavedTorrentHash(key: String): Boolean = key.lowercase() in savedTorrentHashes()

    private fun extractHexInfoHash(infoHash: String?, source: String): String? {
        val candidates = listOfNotNull(
            infoHash?.trim()?.takeIf { it.isNotEmpty() },
            infoHashFromMagnet(source),
            normalizeTorrentIdLocal(source).second,
        )
        return candidates
            .map { it.trim().lowercase() }
            .firstOrNull { it.length in 40..64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }

    fun saveTitle(title: SavedTitle) {
        // Marking is not watching: it never touches History. A sample stays a sample and is
        // discarded on exit unless 60 s of playback qualify it (§3 of LIBRARY_FLOW_V2).
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val updatedTitles = upsertSavedTitle(_ui.value.savedTitles, title)
            withContext(io) { savedTitleStore.save(updatedTitles) }
            // Deshacer of "Quitar de Mi lista" calls saveTitle again: the pins removed with the title come back.
            val stashed = pinStash.take(title.key, System.currentTimeMillis())
            if (stashed.isNotEmpty()) savePins(restorePins(allPins, stashed))
            _ui.update { it.copy(savedTitles = updatedTitles) }
            publishPins(updatedTitles)
        }
    }

    fun saveTorrentEntry(entry: DownloadEntry) {
        saveTitle(savedTorrentFromEntry(entry, System.currentTimeMillis()))
    }

    fun saveTorrentForStreaming(
        magnet: String,
        infoHash: String?,
        title: String,
        media: LibraryMediaRef? = null,
        quality: String? = null,
        audioLang: String? = null,
        sizeBytes: Long? = null,
        sourceName: String? = null,
    ): Boolean {
        val hash = extractHexInfoHash(infoHash, magnet) ?: return false
        val now = System.currentTimeMillis()
        val effectiveMagnet = magnet.trim().ifBlank { "magnet:?xt=urn:btih:$hash" }
        val cleanTitle = title.trim().ifBlank { media?.title?.takeIf { it.isNotBlank() } ?: hash.take(12) }
        val saved = SavedTitle(
            key = savedTorrentKey(hash),
            mediaId = media?.id?.takeIf { it.isNotBlank() },
            type = media?.type,
            title = media?.title?.takeIf { it.isNotBlank() } ?: cleanTitle,
            year = media?.year,
            posterUrl = media?.posterUrl,
            savedAt = now,
            kind = SavedKind.TORRENT,
            torrent = SavedTorrentMeta(
                infohash = hash,
                magnet = effectiveMagnet,
                releaseName = title.trim().ifBlank { sourceName?.trim().orEmpty() },
                quality = quality?.trim()?.takeIf { it.isNotEmpty() } ?: extractQuality(cleanTitle),
                languages = audioLang?.trim()?.takeIf { it.isNotEmpty() }?.let { listOf(it) } ?: emptyList(),
                sizeBytes = sizeBytes?.takeIf { it > 0L },
                season = media?.season,
                episode = media?.episode,
            ),
        )
        saveTitle(saved)
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val existing = _ui.value.library.firstOrNull { it.key.equals(hash, ignoreCase = true) }
            if (existing == null) {
                val entry = DownloadEntry(
                    key = hash,
                    title = cleanTitle,
                    source = effectiveMagnet,
                    metadata = "",
                    engineId = null,
                    destination = STREAMING_DESTINATION_LABEL,
                    files = emptyList(),
                    selected = emptySet(),
                    paused = true,
                    addedAt = now,
                    generation = withContext(io) { storage.nextGeneration(hash) },
                    lifecycleState = EntryLifecycleState.PAUSED,
                    metadataReady = false,
                    autoSelect = true,
                    directPlay = true,
                    media = media,
                )
                _ui.update { it.copy(library = listOf(entry) + it.library) }
                persist()
            } else if (existing.media == null && media != null) {
                patch(existing.key) { it.copy(media = media) }
                persist()
            }
            _notices.trySend(LibraryNotice.Info(SAVED_FOR_STREAMING_NOTICE))
        }
        return true
    }

    fun savePreparedTorrentForStreaming() {
        val draft = _ui.value.prepare ?: return
        val torrent = draft.torrent
        val source = (torrent?.magnetURI?.takeIf { it.isNotBlank() } ?: draft.source).trim()
        val hash = extractHexInfoHash(torrent?.infoHash, source)
            ?: extractHexInfoHash(null, _ui.value.magnetDraft)
            ?: draft.engineId.trim().lowercase().takeIf { it.isNotBlank() }
            ?: return
        val targetMedia = _ui.value.quickStreamTarget?.media
        val ready = torrent?.ready == true
        val savedFiles = if (ready && torrent != null) {
            torrent.files.map {
                SavedFile(
                    index = it.index,
                    name = it.name,
                    path = it.path,
                    length = it.length,
                    progress = 0.0,
                    verifiedBytes = 0L,
                )
            }
        } else {
            emptyList()
        }
        val selected = if (ready && torrent != null) {
            draft.selected.ifEmpty { defaultVideoSelection(torrent.files) }
        } else {
            emptySet()
        }
        val entryTitle = torrent?.name?.takeIf { it.isNotBlank() }
            ?: _ui.value.quickStreamTarget?.displayTitle?.takeIf { it.isNotBlank() }
            ?: source.substringAfter("dn=", "").substringBefore('&')
                .let { name -> runCatching { java.net.URLDecoder.decode(name, "UTF-8") }.getOrDefault(name) }
                .trim()
                .ifBlank { hash.take(12) }

        draftGeneration++
        debounceJob?.cancel()
        prefetchJob?.cancel()
        selectSyncJob?.cancel()

        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val now = System.currentTimeMillis()
            val fetchedMetadata = if (ready) {
                try {
                    withContext(io) { client.metadata(draft.engineId) }
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    ""
                }
            } else {
                ""
            }
            val existing = _ui.value.library.firstOrNull { it.key.equals(hash, ignoreCase = true) }
            val nextEntry = if (existing == null) {
                DownloadEntry(
                    key = hash,
                    title = entryTitle,
                    source = source,
                    metadata = fetchedMetadata,
                    engineId = null,
                    destination = STREAMING_DESTINATION_LABEL,
                    files = savedFiles,
                    selected = selected,
                    paused = true,
                    addedAt = now,
                    generation = withContext(io) { storage.nextGeneration(hash) },
                    lifecycleState = EntryLifecycleState.PAUSED,
                    metadataReady = ready,
                    autoSelect = !ready,
                    directPlay = true,
                    media = targetMedia,
                )
            } else if (existing.directPlay) {
                val existingFilesByIndex = existing.files.associateBy { it.index }
                val mergedFiles = if (ready && savedFiles.isNotEmpty()) {
                    savedFiles.map { f ->
                        val prev = existingFilesByIndex[f.index]
                        if (prev != null) {
                            f.copy(
                                playbackPositionMs = prev.playbackPositionMs,
                                playbackDurationMs = prev.playbackDurationMs,
                                bookmarkUpdatedAt = prev.bookmarkUpdatedAt,
                                completedAt = prev.completedAt,
                            )
                        } else f
                    }
                } else existing.files
                existing.copy(
                    title = entryTitle.ifBlank { existing.title },
                    source = source.ifBlank { existing.source },
                    metadata = fetchedMetadata.ifBlank { existing.metadata },
                    engineId = existing.engineId,
                    destination = STREAMING_DESTINATION_LABEL,
                    files = mergedFiles,
                    selected = if (ready && selected.isNotEmpty()) selected else existing.selected,
                    paused = if (existing.engineId != null) existing.paused else true,
                    lifecycleState = if (existing.engineId != null) existing.lifecycleState else EntryLifecycleState.PAUSED,
                    metadataReady = ready || existing.metadataReady,
                    autoSelect = !(ready || existing.metadataReady),
                    media = existing.media ?: targetMedia,
                )
            } else {
                existing
            }
            val saved = SavedTitle(
                key = savedTorrentKey(hash),
                mediaId = (nextEntry.media ?: targetMedia)?.id?.takeIf { it.isNotBlank() },
                type = (nextEntry.media ?: targetMedia)?.type,
                title = (nextEntry.media ?: targetMedia)?.title?.takeIf { it.isNotBlank() } ?: nextEntry.title,
                year = (nextEntry.media ?: targetMedia)?.year,
                posterUrl = (nextEntry.media ?: targetMedia)?.posterUrl,
                savedAt = now,
                kind = SavedKind.TORRENT,
                torrent = SavedTorrentMeta(
                    infohash = hash,
                    magnet = source.takeIf { it.startsWith("magnet:", ignoreCase = true) }.orEmpty(),
                    releaseName = nextEntry.title,
                    quality = extractQuality(nextEntry.title),
                    sizeBytes = nextEntry.total.takeIf { it > 0L } ?: torrent?.length?.takeIf { it > 0L },
                    season = (nextEntry.media ?: targetMedia)?.season,
                    episode = (nextEntry.media ?: targetMedia)?.episode,
                    fileCount = nextEntry.files.size.takeIf { it > 0 },
                ),
            )
            val updatedTitles = upsertSavedTitle(_ui.value.savedTitles, saved)
            withContext(io) { savedTitleStore.save(updatedTitles) }
            _ui.update { state ->
                val updatedLibrary = if (existing == null) {
                    listOf(nextEntry) + state.library
                } else {
                    state.library.map { if (it.key.equals(hash, ignoreCase = true)) nextEntry else it }
                }
                state.copy(
                    library = updatedLibrary,
                    savedTitles = updatedTitles,
                    prepare = null,
                    addSheetOpen = false,
                    prepareMode = PrepareMode.AddSheet,
                    quickStreamTarget = null,
                    magnetDraft = "",
                    sourceStatus = null,
                    error = null,
                    screen = if (state.screen == Screen.Prepare) Screen.Library else state.screen,
                )
            }
            publishPins(updatedTitles)
            persist()
            try {
                releasePreparedEngine(draft.engineId)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
            }
            _notices.trySend(LibraryNotice.Info(SAVED_FOR_STREAMING_NOTICE))
        }
    }

    fun toggleSaveTorrentEntry(entryKey: String) {
        if (isSavedTorrentHash(entryKey)) {
            unsaveTorrent(entryKey)
        } else {
            val entry = _ui.value.library.find { it.key.equals(entryKey, ignoreCase = true) } ?: return
            saveTorrentEntry(entry)
            _notices.trySend(LibraryNotice.Info(SAVED_FOR_STREAMING_NOTICE))
        }
    }

    fun unsaveTorrent(infoHash: String) {
        val hash = infoHash.trim().lowercase()
        if (hash.isEmpty()) return
        unsaveTitle(savedTorrentKey(hash))
        _notices.trySend(LibraryNotice.Info("Torrent quitado de Mi lista"))
    }

    private val hydratingKeys = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun hydrateSavedTorrentMetadata(entryKey: String) {
        val normalizedKey = entryKey.trim().lowercase()
        val candidate = _ui.value.library.find { it.key.equals(normalizedKey, ignoreCase = true) } ?: return
        if (!candidate.directPlay || candidate.metadataReady || candidate.source.isBlank() || candidate.isDeleting) return
        if (candidate.engineId != null || shutdownInProgress() || !payloadAllowed()) return
        if (!hydratingKeys.add(normalizedKey)) return
        scope.launch {
            var addedId: String? = null
            try {
                initialized.await()
                val current = _ui.value.library.find { it.key.equals(normalizedKey, ignoreCase = true) } ?: return@launch
                if (!current.directPlay || current.metadataReady || current.source.isBlank() || current.isDeleting) return@launch
                if (current.engineId != null || shutdownInProgress() || !payloadAllowed()) return@launch
                if (!_ui.value.engineReady) waitForEngine()
                if (!_ui.value.engineReady) return@launch
                val added = withContext(io + NonCancellable) {
                    client.addSavedDownload(current).also { addedId = it.id }
                }
                val status = waitReady(added.id, timeoutMs = 20_000L, forPrepare = false)
                if (status.ready && status.files.isNotEmpty()) {
                    val fetchedMeta = try {
                        withContext(io) { client.metadata(added.id) }
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        ""
                    }
                    val savedFiles = status.files.map {
                        SavedFile(
                            index = it.index,
                            name = it.name,
                            path = it.path,
                            length = it.length,
                            progress = 0.0,
                            verifiedBytes = 0L,
                        )
                    }
                    val selected = defaultVideoSelection(status.files)
                    mutex.withLock {
                        patch(current.key) { entry ->
                            if (entry.metadataReady || entry.isDeleting || !entry.directPlay) {
                                entry
                            } else {
                                entry.copy(
                                    title = status.name?.takeIf { it.isNotBlank() } ?: entry.title,
                                    source = status.magnetURI?.takeIf { it.isNotBlank() } ?: entry.source,
                                    metadata = fetchedMeta,
                                    metadataReady = true,
                                    files = savedFiles,
                                    selected = selected,
                                    paused = true,
                                    engineId = null,
                                    lifecycleState = EntryLifecycleState.PAUSED,
                                    error = null,
                                )
                            }
                        }
                        persist()
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
            } finally {
                hydratingKeys.remove(normalizedKey)
                val id = addedId
                if (id != null && _ui.value.library.none { it.engineId == id }) {
                    withContext(io + NonCancellable) {
                        runCatching { client.remove(id, true) }
                    }
                }
            }
        }
    }

    fun unsaveTitle(key: String) {
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val updatedTitles = removeSavedTitle(_ui.value.savedTitles, key)
            withContext(io) { savedTitleStore.save(updatedTitles) }
            // The title's pins go with it; saveTitle (Deshacer) restores them from the stash.
            val (kept, removed) = removePinsForTitle(allPins, key)
            if (removed.isNotEmpty()) {
                pinStash.hold(key, removed, System.currentTimeMillis())
                savePins(kept)
            }
            _ui.update { it.copy(savedTitles = updatedTitles) }
            publishPins(updatedTitles)
        }
    }

    // ---- Biblioteca v2: Mi lista / Fijar versión / Descargar (docs/LIBRARY_FLOW_V2.md §3) ----

    private fun publishPins(titles: List<SavedTitle> = _ui.value.savedTitles) {
        val effective = effectivePins(allPins, titles.mapTo(HashSet()) { it.key })
        _ui.update { if (it.pins == effective) it else it.copy(pins = effective) }
    }

    private suspend fun savePins(next: List<PinnedSource>) {
        allPins = next
        try {
            withContext(io) { pinStore.save(next) }
        } catch (t: Exception) {
            if (t is CancellationException) throw t
            _ui.update { it.copy(loadWarning = "No se pudieron guardar las versiones fijadas.") }
        }
    }

    /** Descargar ⇒ Mi lista + versión fijada de esa release. It never creates History. */
    private suspend fun markForDownload(entry: DownloadEntry, now: Long): List<SavedTitle> {
        val titles = upsertSavedTitle(_ui.value.savedTitles, savedTitleFromEntry(entry, now))
        pinFromEntry(entry, now)?.let { pin -> savePins(pinSource(allPins, pin).pins) }
        publishPins(titles)
        return titles
    }

    private fun registerUndo(action: suspend () -> Unit): Long {
        val token = ++undoSeq
        undoActions[token] = action
        while (undoActions.size > MAX_UNDO_ACTIONS) undoActions.remove(undoActions.keys.first())
        return token
    }

    /** Persists [change] atomically (titles + pins) and offers Deshacer through [notices]. */
    private suspend fun commitIntent(change: IntentChange) {
        withContext(io) { savedTitleStore.save(change.savedTitles) }
        savePins(change.pins)
        _ui.update { it.copy(savedTitles = change.savedTitles) }
        publishPins(change.savedTitles)
        val token = registerUndo {
            val (titles, pins) = revertIntent(_ui.value.savedTitles, allPins, change)
            withContext(io) { savedTitleStore.save(titles) }
            savePins(pins)
            _ui.update { it.copy(savedTitles = titles) }
            publishPins(titles)
        }
        _notices.trySend(LibraryNotice.Undoable(change.notice, token))
    }

    /**
     * «Fijar versión»: pins the exact release for its scope. It implies Mi lista and replaces any
     * previous pin of the scope. Notice: «Agregado a Mi lista con esta versión · Deshacer».
     * It never downloads and never creates a `DownloadEntry`.
     */
    fun pinVersion(title: SavedTitle, pin: PinnedSource) {
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val base = normalizePin(pin) ?: return@launchCommand
            val clean = if (_ui.value.pinModeDefault == PinMode.PREFERENCE && base.mode == PinMode.EXACT) {
                withPinMode(base, PinMode.PREFERENCE)
            } else base
            val change = applyPinVersion(_ui.value.savedTitles, allPins, title, clean)
            commitIntent(PinModeCopy.suffix(clean)?.let { change.copy(notice = change.notice + it) } ?: change)
        }
    }

    /** Quita la versión fijada de [scope]; Mi lista no cambia. Offers Deshacer. */
    fun unpinVersion(scope: PinScope) {
        this.scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            if (allPins.none { it.scope == scope }) return@launchCommand
            commitIntent(applyUnpinVersion(_ui.value.savedTitles, allPins, scope))
        }
    }

    /**
     * ＋ while a sample plays: keeps the title in Mi lista and pins the release in use. The sample
     * is still discarded on exit before 60 s (History is untouched).
     */
    fun markWithCurrentVersion(entryKey: String) {
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val entry = _ui.value.library.find { it.key == entryKey && !it.isDeleting } ?: return@launchCommand
            val now = System.currentTimeMillis()
            val pin = pinFromEntry(entry, now)
            val title = savedTitleFromEntry(entry, now)
            if (pin == null) {
                saveTitleNow(title)
                return@launchCommand
            }
            commitIntent(applyPinVersion(_ui.value.savedTitles, allPins, title, pin))
        }
    }

    private suspend fun saveTitleNow(title: SavedTitle) {
        val updatedTitles = upsertSavedTitle(_ui.value.savedTitles, title)
        withContext(io) { savedTitleStore.save(updatedTitles) }
        _ui.update { it.copy(savedTitles = updatedTitles) }
        publishPins(updatedTitles)
    }

    /** Deshacer of a [LibraryNotice.Undoable]. Unknown or expired tokens do nothing. */
    fun undo(token: Long) {
        scope.launchCommand {
            val action = undoActions.remove(token) ?: return@launchCommand
            action()
        }
    }

    /**
     * Destination of the primary «Reproducir» button of a title (copy on the phone > pinned version >
     * last version > search; copies: progress > pin > most recent). Pure over the current state.
     */
    fun resolvePlay(
        titleKey: String,
        titleName: String?,
        year: Int?,
        season: Int? = null,
        episode: Int? = null,
        pinDead: Boolean = false,
        castActive: Boolean = false,
    ): TitlePlayResolution {
        val state = _ui.value
        return resolveTitlePlay(
            wantedKey = titleKey, titleName = titleName, year = year,
            library = state.library, locals = state.localItems, pins = state.pins,
            season = season, episode = episode, pinDead = pinDead, castActive = castActive,
        )
    }

    /**
     * Persists resolved catalog metadata on a library entry and rekeys any `"bt:<key>"`
     * entry in [SavedTitleStore] to `media.id` so it merges with catalog-saved titles.
     */
    fun attachMedia(entryKey: String, media: LibraryMediaRef) {
        if (isLocalKey(entryKey)) {
            // Folder videos keep their own metadata store and never rekey Mi lista.
            scope.launch { local.setMetadata(entryKey, media.title, media.year) }
            return
        }
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val entry = _ui.value.library.find { it.key == entryKey } ?: return@launchCommand
            if (entry.isDeleting) return@launchCommand
            if (entry.media != media) {
                patch(entryKey) { it.copy(media = media) }
                persist()
            }
            val currentHistory = _ui.value.history
            val enrichedHistory = enrichHistoryMetadata(currentHistory, entryKey, media)
            if (enrichedHistory !== currentHistory && enrichedHistory != currentHistory) {
                _ui.update { it.copy(history = enrichedHistory) }
                persistHistory(enrichedHistory)
            }
            val mediaId = media.id?.takeIf { it.isNotBlank() } ?: return@launchCommand
            val oldKey = SAVED_TITLE_BT_PREFIX + entry.key
            val torrentKey = savedTorrentKey(entry.key)
            val currentTitles = _ui.value.savedTitles
            // Pins follow the title key (copy, change, delete) so they survive the move to `media.id`.
            if (allPins.any { it.titleKey == oldKey }) {
                savePins(rekeyPins(allPins, oldKey, mediaId))
            }
            val matchingTorrent = currentTitles.firstOrNull {
                (it.key == torrentKey || it.key == oldKey) && it.kind == SavedKind.TORRENT
            }
            if (matchingTorrent != null) {
                val enriched = enrichSavedTorrentMetadata(currentTitles, matchingTorrent.key, media)
                if (enriched != currentTitles) {
                    withContext(io) { savedTitleStore.save(enriched) }
                    _ui.update { it.copy(savedTitles = enriched) }
                }
            } else if (currentTitles.any { it.key == oldKey }) {
                val rekeyed = rekeySavedTitle(
                    list = currentTitles,
                    oldKey = oldKey,
                    newKey = mediaId,
                    mediaId = mediaId,
                )
                if (rekeyed != currentTitles) {
                    withContext(io) { savedTitleStore.save(rekeyed) }
                    _ui.update { it.copy(savedTitles = rekeyed) }
                }
            }
            publishPins()
        }
    }

    fun markWatched(key: String, fileIndex: Int, watched: Boolean) {
        if (isLocalKey(key)) {
            scope.launch { local.setWatched(key, watched) }
            return
        }
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val current = _ui.value.library.find { it.key == key } ?: return@launchCommand
            if (current.isDeleting || current.files.none { it.index == fileIndex }) return@launchCommand
            val completedAt = if (watched) System.currentTimeMillis() else 0L
            patch(key) { entry ->
                entry.copy(
                    files = entry.files.map { file ->
                        if (file.index == fileIndex) {
                            if (watched) {
                                file.copy(completedAt = completedAt)
                            } else {
                                file.copy(completedAt = 0L, playbackPositionMs = 0L)
                            }
                        } else {
                            file
                        }
                    }
                )
            }
            persist()
            if (watched) {
                val updatedEntry = _ui.value.library.find { it.key == key }
                val updatedFile = updatedEntry?.files?.find { it.index == fileIndex }
                if (updatedEntry != null && updatedFile != null) {
                    val item = buildHistoryItemFromEntry(updatedEntry, updatedFile, completedAt).copy(
                        completed = true,
                        positionMs = 0L,
                    )
                    val nextHistory = upsertHistoryItem(_ui.value.history, item)
                    _ui.update { it.copy(history = nextHistory) }
                    lastHistoryPersistAtMs = completedAt
                    persistHistory(nextHistory)
                }
            }
        }
    }

    fun removeFromContinue(key: String, fileIndex: Int) {
        if (isLocalKey(key)) {
            scope.launch { local.clearPosition(key) }
            return
        }
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val current = _ui.value.library.find { it.key == key } ?: return@launchCommand
            if (current.isDeleting || current.files.none { it.index == fileIndex }) return@launchCommand
            patch(key) { entry ->
                entry.copy(
                    files = entry.files.map { file ->
                        if (file.index == fileIndex) {
                            file.copy(playbackPositionMs = 0L, bookmarkUpdatedAt = 0L)
                        } else file
                    }
                )
            }
            persist()
        }
    }

    fun removeHistoryItem(id: String) {
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val removed = _ui.value.history.firstOrNull { it.id == id } ?: return@launchCommand
            val nextHistory = removeHistoryItemById(_ui.value.history, id)
            _ui.update { it.copy(history = nextHistory) }
            persistHistory(nextHistory)
            val token = registerUndo {
                val restored = upsertHistoryItem(_ui.value.history, removed)
                _ui.update { it.copy(history = restored) }
                persistHistory(restored)
            }
            _notices.trySend(LibraryNotice.Undoable("Quitado del historial", token))
        }
    }

    fun playHistoryItem(item: HistoryItem) {
        val entry = _ui.value.library.find { !it.isDeleting && it.key == item.entryKey }
        if (entry != null) {
            play(entry, item.fileIndex)
        } else if (!item.sourceMagnet.isNullOrBlank()) {
            startQuickStream(
                torrentId = item.sourceMagnet,
                displayTitle = item.title,
                season = item.season,
                episode = item.episode,
                media = item.mediaId?.let { mid ->
                    LibraryMediaRef(
                        id = mid,
                        type = item.type ?: "movie",
                        title = item.title,
                        year = item.year,
                        posterUrl = item.posterUrl,
                        season = item.season,
                        episode = item.episode,
                    )
                },
            )
        }
    }

    private fun clearWatchAccumulatorsForEntry(entryKey: String) {
        val prefix = "$entryKey:"
        watchAccumulators.keys.removeAll { it == entryKey || it.startsWith(prefix) }
    }

    private suspend fun persistHistory(items: List<HistoryItem>) {
        try {
            withContext(io) { historyStore.save(items) }
        } catch (t: Exception) {
            if (t is CancellationException) throw t
            Log.w(EngineHost.TAG, "Could not save playback history", t)
        }
    }

    fun removeFromHistory(key: String) {
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val current = _ui.value.library.find { it.key == key } ?: return@launchCommand
            if (current.isDeleting || isKeyLeased(key) || isEntryUsedByCast(current)) return@launchCommand
            val previousLastPlayedAt = current.lastPlayedAt ?: return@launchCommand
            removedHistoryTimestamps[key] = previousLastPlayedAt
            clearWatchAccumulatorsForEntry(key)
            patch(key) { it.copy(lastPlayedAt = null) }
            persist()
            _events.trySend(UiEvent.HistoryRemoved(setOf(key)))
        }
    }

    fun undoRemoveFromHistory(key: String, previousLastPlayedAt: Long) {
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val restoredAt = removedHistoryTimestamps.remove(key)?.takeIf { previousLastPlayedAt <= 0L } ?: previousLastPlayedAt
            if (restoredAt <= 0L) return@launchCommand
            val current = _ui.value.library.find { it.key == key } ?: return@launchCommand
            if (current.isDeleting) return@launchCommand
            clearWatchAccumulatorsForEntry(key)
            patch(key) { it.copy(lastPlayedAt = restoredAt) }
            persist()
        }
    }

    fun finalizeRemoveFromHistory(key: String) {
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            removedHistoryTimestamps.remove(key)
            val current = _ui.value.library.find { it.key == key } ?: return@launchCommand
            if (current.isDeleting || isKeyLeased(key) || isEntryUsedByCast(current)) return@launchCommand
            if (current.directPlay && current.lastPlayedAt == null && !isSavedTorrentHash(key)) {
                deleteBatch(setOf(key), eraseFiles = true)
            }
        }
    }

    fun clearHistory() {
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val targets = _ui.value.library.filter { entry ->
                entry.lastPlayedAt != null && !entry.isDeleting && !isKeyLeased(entry.key) && !isEntryUsedByCast(entry)
            }
            if (targets.isEmpty()) return@launchCommand
            val affectedKeys = targets.mapTo(mutableSetOf()) { it.key }
            val directPlayKeys = targets
                .filter { it.directPlay && !isSavedTorrentHash(it.key) }
                .mapTo(mutableSetOf()) { it.key }
            affectedKeys.forEach {
                clearWatchAccumulatorsForEntry(it)
                removedHistoryTimestamps.remove(it)
            }
            _ui.update { state ->
                state.copy(
                    library = state.library.map { entry ->
                        if (entry.key in affectedKeys) entry.copy(lastPlayedAt = null) else entry
                    }
                )
            }
            persist()
            if (directPlayKeys.isNotEmpty()) {
                deleteBatch(directPlayKeys, eraseFiles = true)
            }
        }
    }

    private fun savedTitleFromEntry(entry: DownloadEntry, now: Long): SavedTitle {
        val media = entry.media
        return SavedTitle(
            key = titleKey(entry),
            mediaId = media?.id?.takeIf { it.isNotBlank() },
            type = media?.type,
            title = media?.title?.takeIf { it.isNotBlank() } ?: entry.title,
            year = media?.year,
            posterUrl = media?.posterUrl,
            savedAt = now,
        )
    }

    fun pause(entry: DownloadEntry) {
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val current = _ui.value.library.find { it.key == entry.key } ?: return@launchCommand
            if (current.isDeleting) return@launchCommand
            cancelRetry(current.key)
            val id = current.engineId ?: return@launchCommand
            val prevLifecycle = current.lifecycleState
            val prevPaused = current.paused
            val nextGen = current.generation + 1

            patch(current.key) {
                it.copy(
                    generation = nextGen,
                    lifecycleState = EntryLifecycleState.PAUSING,
                    error = null,
                )
            }

            try {
                withContext(io) { client.pause(id) }
                patch(current.key) {
                    if (it.generation == nextGen) {
                        it.copy(paused = true, lifecycleState = EntryLifecycleState.PAUSED, error = null)
                    } else it
                }
                persist()
                syncService(force = true)
                reconcileTransferState()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                patch(current.key) {
                    if (it.generation == nextGen) {
                        it.copy(paused = prevPaused, lifecycleState = prevLifecycle, error = readableError(t))
                    } else it
                }
                syncService(force = true)
            }
        }
    }

    /** Applies a batch command independently so one bad entry does not block the rest. */
    fun pauseAll(entries: List<DownloadEntry>) = entries.forEach { pause(it) }

    fun pauseBatch(keys: Set<String>) {
        keys.forEach { key ->
            _ui.value.library.find { it.key == key }?.let { pause(it) }
        }
    }

    fun resumeBatch(keys: Set<String>) {
        keys.forEach { key ->
            _ui.value.library.find { it.key == key }?.let { resume(it) }
        }
    }

    private fun evictOverflowHistoryIfNeeded() {
        val library = _ui.value.library
        val leasedKeys = library.filter { isKeyLeased(it.key) }.mapTo(mutableSetOf()) { it.key }
        val castKeys = library.filter { isEntryUsedByCast(it) }.mapTo(mutableSetOf()) { it.key }
        val evictKeys = historyEvictionKeys(
            entries = library,
            leasedKeys = leasedKeys,
            castProtectedKeys = castKeys,
            protectedTorrentHashes = savedTorrentHashes(),
        )
        if (evictKeys.isEmpty()) return
        evictKeys.forEach { clearWatchAccumulatorsForEntry(it) }
        deleteBatch(evictKeys, eraseFiles = true)
    }

    fun deleteBatch(keys: Set<String>, eraseFiles: Boolean) {
        if (isShuttingDown.get()) return
        val guarded = guardDeletion(_ui.value.library.filter { it.key in keys }, ::isInUse)
        inUseNotDeletedMessage(guarded.blocked.size)?.let { msg -> _ui.update { it.copy(message = msg) } }
        val targets = guarded.allowed
        if (targets.isEmpty()) return
        targets.forEach { cancelRetry(it.key) }
        val nextGens = targets.associate { it.key to (it.generation + 1) }

        _ui.update { state ->
            state.copy(
                library = state.library.map { entry ->
                    val nextGen = nextGens[entry.key]
                    if (nextGen != null) {
                        entry.copy(
                            isDeleting = true,
                            lifecycleState = EntryLifecycleState.DELETING,
                            generation = nextGen,
                        )
                    } else entry
                }
            )
        }
        syncService()

        scope.launchCommand {
            var failureCount = 0
            targets.forEach { target ->
                val current = _ui.value.library.find { it.key == target.key } ?: return@forEach
                val targetGen = nextGens[target.key] ?: (target.generation + 1)
                if (current.generation != targetGen) return@forEach

                var engineRemoved = current.engineId == null
                val id = current.engineId
                val shouldDemote = eraseFiles && !current.directPlay && isSavedTorrentHash(current.key)
                try {
                    if (id != null) {
                        recentlyInvalidatedIds.add(id)
                        withContext(io) { client.remove(id, destroyStore = eraseFiles) }
                        engineRemoved = true
                    }
                    if (eraseFiles) {
                        withContext(io) {
                            storage.deleteFiles(current.files)
                            if (current.directPlay) runCatching { storage.deleteStartupCache(current.key) }
                        }
                    }
                    if (shouldDemote) {
                        _ui.update { state ->
                            val latest = state.library.find { it.key == current.key }
                            if (latest?.generation == targetGen) {
                                state.copy(
                                    library = state.library.map { entry ->
                                        if (entry.key == current.key) {
                                            entry.copy(
                                                directPlay = true,
                                                engineId = null,
                                                paused = true,
                                                isDeleting = false,
                                                status = null,
                                                error = null,
                                                lifecycleState = EntryLifecycleState.PAUSED,
                                                destination = STREAMING_DESTINATION_LABEL,
                                                downloadGroupUri = null,
                                                files = entry.files.map { f ->
                                                    f.copy(
                                                        uri = null,
                                                        relativePath = null,
                                                        progress = 0.0,
                                                        verifiedBytes = 0L,
                                                    )
                                                },
                                            )
                                        } else entry
                                    },
                                )
                            } else state
                        }
                    } else {
                        val removeSavedKey = eraseFiles && current.directPlay && isSavedTorrentHash(current.key)
                        withContext(io) { (app as? WebtorApp)?.thumbnails?.invalidate(current) }
                        withContext(io) { storage.retireTorrent(current.key, targetGen) }
                        if (removeSavedKey) {
                            unsaveTitle(savedTorrentKey(current.key))
                        }
                        _ui.update { state ->
                            val latest = state.library.find { it.key == current.key }
                            if (latest?.generation == targetGen) {
                                state.copy(
                                    library = state.library.filter { it.key != current.key },
                                    screen = if (state.openTorrentKey == current.key) Screen.Library else state.screen,
                                    openTorrentKey = state.openTorrentKey.takeUnless { it == current.key },
                                )
                            } else state
                        }
                    }
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    failureCount++
                    if (!engineRemoved && id != null) {
                        recentlyInvalidatedIds.remove(id)
                    }
                    patch(current.key) { e ->
                        if (e.generation == targetGen) {
                            e.copy(
                                isDeleting = false,
                                lifecycleState = EntryLifecycleState.ERROR,
                                engineId = if (engineRemoved) null else e.engineId,
                                paused = if (engineRemoved) true else e.paused,
                                status = if (engineRemoved) null else e.status,
                                error = readableError(t),
                            )
                        } else e
                    }
                }
            }
            persist()
            refreshStorageStats()
            syncService()
            if (failureCount > 0) {
                _ui.update { it.copy(message = "No se pudieron quitar $failureCount elemento(s)") }
            }
        }
    }

    fun resume(entry: DownloadEntry) {
        scope.launchCommand {
            if (!beginUserWork()) return@launchCommand

            val current = _ui.value.library.find { it.key == entry.key } ?: return@launchCommand
            if (current.isDeleting || current.complete) return@launchCommand
            if (requiresFileSelectionForResume(current)) {
                _ui.update { it.copy(message = "Selecciona al menos un archivo para reanudar esta descarga.") }
                return@launchCommand
            }
            cancelRetry(current.key)

            val prevLifecycle = current.lifecycleState
            val prevPaused = current.paused
            val nextGen = current.generation + 1
            val restoring = current.engineId == null

            patch(current.key) {
                it.copy(
                    generation = nextGen,
                    lifecycleState = if (restoring) EntryLifecycleState.PREPARING else EntryLifecycleState.DOWNLOADING,
                    error = null,
                )
            }

            try {
                if (current.engineId != null) {
                    withContext(io) { client.resume(current.engineId) }
                    patch(current.key) {
                        if (it.generation == nextGen) {
                            it.copy(paused = false, lifecycleState = EntryLifecycleState.DOWNLOADING, error = null)
                        } else it
                    }
                } else {
                    restoreEntry(current, startPaused = false, commandGeneration = nextGen)
                }
                persist()
                refreshStorageStats()
                syncService()
                reconcileTransferState()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                patch(current.key) {
                    if (it.generation != nextGen) it
                    else if (restoring) {
                        it.copy(
                            paused = true,
                            engineId = null,
                            status = null,
                            lifecycleState = EntryLifecycleState.STOPPED,
                            error = readableError(t),
                        )
                    } else {
                        it.copy(paused = prevPaused, lifecycleState = prevLifecycle, error = readableError(t))
                    }
                }
            }
        }
    }

    /** Applies resume independently to each selected entry; failures remain on that row. */
    fun resumeAll(entries: List<DownloadEntry>) = entries.forEach { resume(it) }

    fun stop(entry: DownloadEntry) {
        scope.launchCommand {
            val current = _ui.value.library.find { it.key == entry.key } ?: return@launchCommand
            if (current.isDeleting || isShuttingDown.get()) return@launchCommand
            cancelRetry(current.key)
            val id = current.engineId
            val nextGen = current.generation + 1

            if (id == null) {
                // Cancel a queued/in-flight restore as a user intent. The
                // generation prevents its eventual native add from reviving
                // this entry after the pause command has returned.
                patch(current.key) {
                    if (it.generation != current.generation) it
                    else it.copy(
                        generation = nextGen,
                        paused = true,
                        lifecycleState = EntryLifecycleState.PAUSED,
                        error = null,
                    )
                }
                persist()
                syncService(force = true)
                return@launchCommand
            }

            patch(current.key) {
                it.copy(
                    generation = nextGen,
                    lifecycleState = EntryLifecycleState.STOPPING,
                    error = null,
                )
            }

            recentlyInvalidatedIds.add(id)
            try {
                withContext(io) { client.remove(id, false) }
            } catch (t: Exception) {
                recentlyInvalidatedIds.remove(id)
                if (t is CancellationException) throw t
                patch(current.key) { it.copy(lifecycleState = current.lifecycleState, error = readableError(t)) }
                syncService(force = true)
                return@launchCommand
            }

            patch(current.key) {
                if (it.generation == nextGen) {
                    it.copy(
                        engineId = null,
                        paused = true,
                        status = null,
                        lifecycleState = if (it.complete) EntryLifecycleState.COMPLETED else EntryLifecycleState.STOPPED,
                    )
                } else it
            }
            persist()
            syncService(force = true)
        }
    }

    fun recordPlaybackPosition(uri: String, positionMs: Long, durationMs: Long, allowAutoNext: Boolean = true) {
        if (positionMs < 0) return
        localKeyFromPlaybackUri(uri)?.let { key ->
            // Folder videos: own sink (debounced writes), no engine, no History, outside the command mutex.
            scope.launch { recordLocalPosition(key, uri, positionMs, durationMs, allowAutoNext) }
            return
        }
        scope.launchCommand {
            val entry = _ui.value.library.find { e -> e.files.any { PlaybackProvider.uriFor(e, it).toString() == uri } } ?: return@launchCommand
            val ended = entry.files.find { PlaybackProvider.uriFor(entry, it).toString() == uri } ?: return@launchCommand
            val now = System.currentTimeMillis()
            val itemId = historyItemId(entry.key, ended.index)
            val alreadyInHistory = _ui.value.history.any { it.id == itemId }
            val updatedFilePreview = ended.withPlaybackPosition(positionMs, durationMs, updatedAt = now)
            val justCompleted = updatedFilePreview.completedAt > 0L && ended.completedAt == 0L

            var newlyQualified = false
            if (!alreadyInHistory) {
                if (updatedFilePreview.completedAt > 0L) {
                    newlyQualified = true
                    watchAccumulators.remove(itemId)
                } else {
                    val acc = accumulateWatch(watchAccumulators[itemId], uri, positionMs)
                    if (qualifiesForHistory(acc)) {
                        newlyQualified = true
                        watchAccumulators.remove(itemId)
                    } else {
                        watchAccumulators[itemId] = acc
                    }
                }
            } else {
                watchAccumulators.remove(itemId)
            }

            val qualifiedNow = newlyQualified || alreadyInHistory
            patch(entry.key) { e ->
                e.copy(
                    files = e.files.map { f ->
                        if (PlaybackProvider.uriFor(e, f).toString() != uri) f else f.withPlaybackPosition(positionMs, durationMs, updatedAt = now)
                    },
                    lastPlayedAt = if (qualifiedNow) maxOf(e.lastPlayedAt ?: 0L, now) else e.lastPlayedAt,
                )
            }
            persist()
            if (qualifiedNow) {
                val updatedEntry = _ui.value.library.find { it.key == entry.key }
                val updatedFile = updatedEntry?.files?.find { it.index == ended.index }
                if (updatedEntry != null && updatedFile != null) {
                    val historyItem = buildHistoryItemFromEntry(updatedEntry, updatedFile, now)
                    val nextHistory = upsertHistoryItem(_ui.value.history, historyItem)
                    _ui.update { it.copy(history = nextHistory) }
                    val shouldPersistNow = newlyQualified || justCompleted ||
                        (now - lastHistoryPersistAtMs) >= HISTORY_PERSIST_INTERVAL_MS
                    if (shouldPersistNow) {
                        lastHistoryPersistAtMs = now
                        persistHistory(nextHistory)
                    }
                }
            }
            if (newlyQualified) {
                evictOverflowHistoryIfNeeded()
            }
            if (allowAutoNext) {
                maybePlayNext(uri, entry.key, ended, positionMs, durationMs)
            }
        }
    }

    fun qualifyExternalPlayback(uri: String?) {
        if (uri.isNullOrBlank()) return
        if (localKeyFromPlaybackUri(uri) != null) return // folder videos have no History
        scope.launchCommand {
            val entry = _ui.value.library.find { e ->
                e.files.any { PlaybackProvider.uriFor(e, it).toString() == uri }
            } ?: return@launchCommand
            val file = entry.files.find { PlaybackProvider.uriFor(entry, it).toString() == uri }
            val qualifiedAt = System.currentTimeMillis()
            if (file != null) {
                watchAccumulators.remove(historyItemId(entry.key, file.index))
            } else {
                clearWatchAccumulatorsForEntry(entry.key)
            }
            patch(entry.key) { e -> e.copy(lastPlayedAt = maxOf(e.lastPlayedAt ?: 0L, qualifiedAt)) }
            persist()
            val updatedEntry = _ui.value.library.find { it.key == entry.key }
            val updatedFile = if (file != null) updatedEntry?.files?.find { it.index == file.index } else null
            if (updatedEntry != null && updatedFile != null) {
                val nextHistory = upsertHistoryItem(
                    _ui.value.history,
                    buildHistoryItemFromEntry(updatedEntry, updatedFile, qualifiedAt),
                )
                _ui.update { it.copy(history = nextHistory) }
                lastHistoryPersistAtMs = qualifiedAt
                persistHistory(nextHistory)
            }
            evictOverflowHistoryIfNeeded()
        }
    }

    private suspend fun recordLocalPosition(key: String, uri: String, positionMs: Long, durationMs: Long, allowAutoNext: Boolean) {
        val before = local.item(key)
        local.recordPosition(key, positionMs, durationMs) ?: return
        val atEnd = durationMs > 0L && positionMs >= durationMs - 3_000L
        if (!atEnd) {
            if (playNextLatchedUri == uri) playNextLatchedUri = null
            return
        }
        if (!allowAutoNext || !_ui.value.playNext || playNextLatchedUri == uri || before == null) return
        val next = nextLocalEpisode(before, local.currentItems()) ?: return
        playNextLatchedUri = uri
        val content = runPrepareLocalPlay(next.key, fromStart = false) ?: return
        _events.send(content)
    }

    /** Builds the player event of a folder video, checking that the file still has the recorded size. */
    private suspend fun runPrepareLocalPlay(key: String, fromStart: Boolean): UiEvent.OpenContent? {
        if (shutdownInProgress()) return null
        val entry = local.entry(key)
        val file = entry?.files?.firstOrNull()
        val fileUri = file?.uri
        if (entry == null || file == null || fileUri == null) {
            _ui.update { it.copy(error = "Este video ya no está en tu carpeta.") }
            return null
        }
        val actual = try {
            withContext(io) { app.contentResolver.openFileDescriptor(Uri.parse(fileUri), "r")?.use { it.statSize } }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            null
        }
        if (actual == null || !localSizeMatches(actual, file.length)) {
            _ui.update { it.copy(error = "El archivo cambió o ya no se puede abrir. Revisa tu carpeta.") }
            return null
        }
        return playbackEvent(entry, file, if (fromStart) 0L else file.playbackPositionMs)
    }

    private fun maybePlayNext(uri: String, entryKey: String, ended: SavedFile?, positionMs: Long, durationMs: Long) {
        val atEnd = durationMs > 0L && positionMs >= durationMs - 3_000L
        if (!atEnd) {
            if (playNextLatchedUri == uri) playNextLatchedUri = null
            return
        }
        if (!_ui.value.playNext || ended == null || playNextLatchedUri == uri) return
        if (!ended.name.isVideoName() && !ended.path.isVideoName()) return
        val current = _ui.value.library.find { it.key == entryKey } ?: return
        val next = nextVideoAfter(current, ended) ?: return
        playNextLatchedUri = uri
        play(current, next.index)
    }

    fun play(entry: DownloadEntry, fileIndex: Int? = null, fromStart: Boolean = false) {
        scope.launchCommand {
            val content = runPreparePlay(entry, fileIndex, fromStart) ?: return@launchCommand
            _events.send(content)
        }
    }

    suspend fun prepareEpisodeForCast(entry: DownloadEntry, fileIndex: Int): UiEvent.OpenContent? {
        val result = CompletableDeferred<UiEvent.OpenContent?>()
        scope.launchCommand {
            val prepared = try {
                runPreparePlay(entry, fileIndex, fromStart = false)
            } finally {
                // Ensure awaiters never block even if cancelled cleanly
            }
            result.complete(prepared)
        }.invokeOnCompletion {
            result.complete(null)
        }
        return result.await()
    }

    /**
     * Auto-selects [targetIndex] when the user taps Play on an episode/file that was not yet
     * checked in the raw file picker, so playback (local or Cast) works in one tap.
     */
    private suspend fun ensureFileSelectedForPlay(
        current: DownloadEntry,
        targetIndex: Int,
    ): DownloadEntry {
        val file = current.files.first { it.index == targetIndex }
        val next = current.selected + targetIndex
        val generation = current.generation + 1
        patch(current.key) { it.copy(generation = generation, error = null) }
        var addedFile: SavedFile? = null
        try {
            val effectiveFiles = if (!current.directPlay && file.uri.isNullOrBlank()) {
                withContext(io) { storage.createAdditionalFile(current, file) }.also { addedFile = it }
                current.files.map { if (it.index == targetIndex) addedFile!! else it }
            } else current.files
            val id = current.engineId
            if (id != null) {
                val pfds = if (current.directPlay) emptyList() else withContext(io) { storage.openFiles(effectiveFiles, next) }
                try {
                    val descriptors = if (current.directPlay) null else descriptorsFor(effectiveFiles, pfds, next)
                    withContext(io) { client.select(id, next, descriptors) }
                } finally {
                    pfds.forEach { runCatching { it?.close() } }
                }
            }
            patch(current.key) {
                if (it.generation != generation) it
                else {
                    val updated = it.copy(
                        files = if (addedFile == null) it.files else it.files.map { f -> if (f.index == targetIndex) addedFile!! else f },
                        selected = next,
                        error = null,
                    )
                    updated.copy(
                        lifecycleState = when {
                            updated.paused -> EntryLifecycleState.PAUSED
                            updated.complete -> EntryLifecycleState.COMPLETED
                            else -> EntryLifecycleState.DOWNLOADING
                        },
                    )
                }
            }
            diag(
                org.cinito.online.diagnostics.DiagSubsystem.LIBRARY,
                org.cinito.online.diagnostics.DiagLevel.INFO,
                "auto_select_play",
                "Auto-selected file for playback",
                mapOf(
                    "directPlay" to current.directPlay.toString(),
                    "fileIndex" to targetIndex.toString(),
                    "selectedCount" to next.size.toString(),
                ),
            )
            persist()
            syncService(force = true)
            return _ui.value.library.find { it.key == current.key } ?: current.copy(
                files = effectiveFiles,
                selected = next,
                error = null,
            )
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            addedFile?.let { runCatching { withContext(io) { storage.deleteFiles(listOf(it)) } } }
            diagError(
                org.cinito.online.diagnostics.DiagSubsystem.LIBRARY,
                "auto_select_play",
                "Failed to auto-select file for playback",
                t,
                mapOf("directPlay" to current.directPlay.toString(), "fileIndex" to targetIndex.toString()),
            )
            throw t
        }
    }

    private suspend fun runPreparePlay(
        entry: DownloadEntry,
        fileIndex: Int?,
        fromStart: Boolean,
    ): UiEvent.OpenContent? {
        if (isLocalKey(entry.key)) return runPrepareLocalPlay(entry.key, fromStart)
        if (!beginUserWork()) return null
        return try {
            var current = _ui.value.library.find { it.key == entry.key } ?: return null
            if (current.isDeleting) {
                withTimeoutOrNull(10_000) {
                    _ui.first { state -> state.library.none { it.isDeleting && it.key.equals(entry.key, true) } }
                }
                current = _ui.value.library.find { it.key == entry.key } ?: return null
                if (current.isDeleting) return null
            }
            val targetIndex = fileIndex ?: pickPlayIndex(current)
            check(targetIndex != null && current.files.any { it.index == targetIndex }) {
                "No se encontró el archivo para reproducir."
            }
            if (targetIndex !in current.selected && completedPlayFile(current, targetIndex) == null) {
                current = ensureFileSelectedForPlay(current, targetIndex)
            }
            if (fromStart) {
                patch(current.key) { e -> e.copy(files = e.files.map { if (it.index == targetIndex) it.copy(playbackPositionMs = 0) else it }) }
                current = _ui.value.library.find { it.key == entry.key } ?: current
            }
            clearFileOnlyPlayback()
            completedPlayFile(current, targetIndex)?.let { file ->
                withContext(io) { storage.prepareForPlayback(file) }
                val content = playbackEvent(current, file)
                val id = current.engineId
                if (_ui.value.fileOnlyPlayback && !current.directPlay && !current.paused &&
                    targetIndex in current.selected && current.status?.checking != true && id != null) {
                    withContext(io) { client.play(id, targetIndex, fileOnly = true) }
                    activeFileOnlyPlayback = content.uri to id
                }
                if (fromStart) persist()
                return content
            }
            if (!current.directPlay && current.files.none { it.index in current.selected && it.uri != null }) {
                error("Inicia esta descarga antes de reproducir.")
            }
            // Refuse before restore. Starting a dropped session and then
            // showing the battery or network message left that session
            // downloading on its own once the block lifted.
            playbackDataBlock(_ui.value.batteryPaused, _ui.value.networkAllowed, _ui.value.networkReason)?.let { error(it) }
            if (current.engineId == null) {
                val nextGen = current.generation + 1
                patch(current.key) {
                    it.copy(generation = nextGen, lifecycleState = EntryLifecycleState.PREPARING, error = null)
                }
                restoreEntry(current, startPaused = false, commandGeneration = nextGen)
                current = _ui.value.library.find { it.key == entry.key } ?: current
            }
            val id = current.engineId ?: error(current.error ?: "No se pudo iniciar este torrent.")
            // The engine refuses unfinished files while torrent data is paused.
            playbackDataBlock(_ui.value.batteryPaused, _ui.value.networkAllowed, _ui.value.networkReason)?.let { error(it) }
            val status = withContext(io) { client.torrent(id) }
            applyStatus(status, current.key, current.generation)
            if (status.checking) {
                persist()
                syncService()
                _ui.update { it.copy(message = "Verificando datos guardados. Podrás reproducir cuando termine la verificación.") }
                return null
            }
            if (status.paused || current.paused) {
                withContext(io) { client.resume(id) }
                patch(current.key) { it.copy(paused = false) }
            }
            val file = current.files.first { it.index == targetIndex }
            val content = playbackEvent(current, file)
            val fileOnly = _ui.value.fileOnlyPlayback && !current.directPlay
            val info = withContext(io) {
                client.play(
                    id, targetIndex, if (fromStart) 0L else file.resumeByteHint(),
                    boost = _ui.value.playBoost, fileOnly = fileOnly, adaptiveBuffer = _ui.value.adaptiveBuffer,
                    burstAwareBuffer = _ui.value.burstAwareBuffer,
                    nextFileIndex = nextEpisodeToWarm(current, file, _ui.value.playNext)?.index,
                )
            }
            if (fileOnly) activeFileOnlyPlayback = content.uri to id
            if (_ui.value.preloadStart) awaitPlaybackPreload(id, targetIndex, file.length)
            val finalEvent = if (_ui.value.playbackMethod == PlaybackMethod.HTTP) {
                httpPlaybackEvent(content, current, file, info.streamUrl)
            } else content
            persist()
            syncService()
            finalEvent
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            runCatching { clearFileOnlyPlayback() }
            val msg = readableError(t)
            patch(entry.key) { it.copy(error = msg) }
            _ui.update { it.copy(error = msg) }
            null
        }
    }

    fun open(entry: DownloadEntry) {
        if (entry.selected.size > 1) showFiles(entry) else play(entry)
    }

    fun showFiles(entry: DownloadEntry) {
        _ui.update {
            it.copy(
                screen = Screen.Files,
                openTorrentKey = entry.key,
                prepareMode = PrepareMode.AddSheet,
                quickStreamTarget = null,
                error = null,
            )
        }
        warmDirectPlay(entry.key)
    }

    fun openDetails(key: String) {
        closeAddSheet()
        _ui.update { it.copy(screen = Screen.Files, openTorrentKey = key, error = null) }
        warmDirectPlay(key)
    }

    /**
     * Online-only hygiene: passive Details/Files browsing must NOT open live P2P swarm connections
     * before the user explicitly taps Play.
     */
    private fun warmDirectPlay(@Suppress("UNUSED_PARAMETER") key: String) = Unit

    fun openDetails(entry: DownloadEntry) = openDetails(entry.key)

    fun closeFiles() {
        _ui.update { it.copy(screen = Screen.Library, openTorrentKey = null, error = null) }
    }

    fun retry(entry: DownloadEntry) {
        scope.launchCommand {
            if (!beginUserWork()) return@launchCommand
            val current = _ui.value.library.find { it.key == entry.key } ?: return@launchCommand
            if (current.isDeleting) return@launchCommand
            cancelRetry(current.key)
            val nextGen = current.generation + 1
            patch(current.key) {
                it.copy(generation = nextGen, error = null, lifecycleState = EntryLifecycleState.PREPARING)
            }
            try {
                val startPaused = if (current.files.none { it.uri != null }) false else current.paused
                restoreEntry(current, startPaused = startPaused, commandGeneration = nextGen)
                persist()
                refreshStorageStats()
                syncService()
                reconcileTransferState()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                failRestore(current.key, nextGen, readableError(t))
            }
        }
    }

    fun deleteErase() {
        if (isShuttingDown.get()) return
        val req = _ui.value.deleteRequest ?: return
        val target = _ui.value.library.find { it.key == req.key } ?: run {
            _ui.update { it.copy(deleteRequest = null) }
            return
        }
        if (isInUse(target)) {
            _ui.update { it.copy(deleteRequest = null, message = inUseNotDeletedMessage(1)) }
            return
        }
        cancelRetry(target.key)
        val nextGen = target.generation + 1
        // Immediately dismiss dialog and render Removing... state synchronously
        _ui.update { state ->
            state.copy(
                deleteRequest = null,
                library = state.library.map {
                    if (it.key == req.key) {
                        it.copy(
                            isDeleting = true,
                            lifecycleState = EntryLifecycleState.DELETING,
                            generation = nextGen,
                        )
                    } else it
                },
            )
        }
        syncService()

        scope.launchCommand {
            var engineRemoved = target.engineId == null
            try {
                val id = target.engineId
                if (id != null) {
                    recentlyInvalidatedIds.add(id)
                    withContext(io) { client.remove(id, destroyStore = true) }
                    engineRemoved = true
                }
                torrentInfoHash(target)?.let { hash ->
                    withContext(io) { runCatching { client.forgetPeerHints(hash) } }
                }
                withContext(io) { storage.deleteFiles(target.files); if (target.directPlay) storage.deleteStartupCache(target.key) }
                withContext(io) { (app as? WebtorApp)?.thumbnails?.invalidate(target) }
                // Before the entry leaves the list: a re-add from then on takes a newer
                // generation, which a later tombstone would wrongly erase on restart.
                withContext(io) { storage.retireTorrent(target.key, nextGen) }
                _ui.update { state ->
                    state.copy(library = state.library.filter { it.key != target.key },
                        screen = if (state.openTorrentKey == target.key) Screen.Library else state.screen,
                        openTorrentKey = state.openTorrentKey.takeUnless { it == target.key })
                }
                persist()
                refreshStorageStats()
                syncService()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (!engineRemoved) target.engineId?.let { recentlyInvalidatedIds.remove(it) }
                patch(target.key) {
                    it.copy(
                        isDeleting = false,
                        lifecycleState = EntryLifecycleState.ERROR,
                        engineId = if (engineRemoved) null else target.engineId,
                        paused = if (engineRemoved) true else target.paused,
                        status = if (engineRemoved) null else target.status,
                        error = readableError(t),
                    )
                }
                persist()
                syncService()
            }
        }
    }

    fun confirmClearAll() {
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val plan = planClearAll(_ui.value.library, ::isInUse)
            // "Borrar todo" also forgets the pinned versions (magnets); folder videos are untouched by construction.
            runCatching { withContext(io) { pinStore.clearAll() } }.onFailure { if (it is CancellationException) throw it }
            allPins = emptyList()
            pinStash.clear()
            undoActions.clear()
            publishPins()
            val ghostKeys = plan.wipeKeepGhost.mapTo(mutableSetOf()) { it.key }
            // Entries that never downloaded anything have nothing to show as "Sin archivos": drop them.
            val removeKeys = plan.remove.mapTo(mutableSetOf()) { it.key }
            // The dialog closes now and the in-use notice replaces the success text: it must not lie.
            val inUseNote = inUseNotDeletedMessage(plan.blocked.size)
            _ui.update {
                it.copy(
                    clearAllConfirm = false,
                    message = listOfNotNull("Se borraron los archivos descargados.", inUseNote).joinToString(" "),
                )
            }
            if (removeKeys.isNotEmpty()) deleteBatch(removeKeys, eraseFiles = true)
            val outcomes = HashMap<String, DownloadEntry>()
            plan.wipeKeepGhost.forEach { entry ->
                try {
                    entry.engineId?.let { id ->
                        recentlyInvalidatedIds.add(id)
                        withContext(io) { client.remove(id, false) }
                    }
                    withContext(io) { storage.deleteFiles(entry.files) }
                    withContext(io) { (app as? WebtorApp)?.thumbnails?.invalidate(entry) }
                    outcomes[entry.key] = ghostAfterClearAll(entry)
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    outcomes[entry.key] = entry.copy(
                        error = "No se pudieron borrar algunos archivos. Revisa el acceso a la carpeta o bórralos desde tu gestor de archivos.",
                    )
                }
            }
            if (ghostKeys.isNotEmpty()) {
                _ui.update { state ->
                    state.copy(library = state.library.map { outcomes[it.key] ?: it })
                }
            }
            persist()
            refreshStorageStats()
            syncService()
        }
    }

    fun cleanupCache() {
        scope.launchCommand {
            try {
                var reclaimedNative = 0L
                withContext(io) {
                    storage.clearCache()
                    (app as? WebtorApp)?.thumbnails?.clearDiskCache()
                    if (_ui.value.engineReady) {
                        val before = client.getCache().categories.sumOf { it.bytes }
                        val after = client.clearCache(listOf("startup", "resume", "peers", "dht"))
                        reclaimedNative = (before - after.categories.sumOf { it.bytes }).coerceAtLeast(0L)
                    }
                }
                refreshStorageStats()
                if (_ui.value.engineReady) {
                    val summary = withContext(io) { client.getCache() }
                    _ui.update { it.copy(nativeCacheSummary = summary) }
                }
                _ui.update {
                    val msg = if (reclaimedNative > 0L) {
                        "Caché limpiada: ${formatBytes(reclaimedNative)} liberados."
                    } else {
                        "Se borraron los archivos temporales."
                    }
                    it.copy(message = msg, error = null)
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _ui.update { it.copy(error = readableError(t)) }
            }
        }
    }

    fun refreshTransferNotification() {
        scope.launchCommand { syncService(force = true) }
    }

    fun pauseFromNotification() {
        scope.launchCommand {
            if (isShuttingDown.get()) return@launchCommand
            val targets = _ui.value.library.filter {
                it.engineId != null && !it.paused && (!it.complete || it.liveStatus()?.seeding == true) && !it.isDeleting
            }
            if (targets.isEmpty()) {
                syncService(force = true)
                return@launchCommand
            }

            val genMap = targets.associate { it.key to (it.generation + 1) }

            _ui.update { state ->
                state.copy(
                    library = state.library.map { entry ->
                        val nextGen = genMap[entry.key]
                        if (nextGen != null) {
                            entry.copy(
                                generation = nextGen,
                                lifecycleState = EntryLifecycleState.PAUSING,
                                error = null,
                            )
                        } else entry
                    },
                )
            }

            var failedCount = 0
            for (target in targets) {
                val id = target.engineId ?: continue
                val nextGen = genMap[target.key] ?: continue
                try {
                    withContext(io) { client.pause(id) }
                    patch(target.key) {
                        if (it.generation == nextGen) {
                            it.copy(paused = true, lifecycleState = EntryLifecycleState.PAUSED, error = null)
                        } else it
                    }
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    failedCount++
                    patch(target.key) {
                        if (it.generation == nextGen) {
                            it.copy(paused = target.paused, lifecycleState = target.lifecycleState, error = readableError(t))
                        } else it
                    }
                }
            }

            if (failedCount > 0) {
                _ui.update {
                    it.copy(error = "No se pudieron pausar $failedCount descarga(s). Revisa tu conexión e inténtalo de nuevo.")
                }
            }
            persist()
            syncService(force = true)
        }
    }

    fun resumeFromNotification() {
        scope.launchCommand {
            if (!beginUserWork()) return@launchCommand

            val targets = _ui.value.library.filter { it.files.any { f -> f.index in it.selected && f.uri != null } && it.paused && !it.complete && !it.isDeleting }
            for (entry in targets) {
                val live = _ui.value.library.find { it.key == entry.key } ?: continue
                if (live.isDeleting || live.complete || live.files.none { f -> f.index in live.selected && f.uri != null }) continue
                val nextGen = live.generation + 1
                val restoring = live.engineId == null
                patch(live.key) {
                    it.copy(
                        generation = nextGen,
                        lifecycleState = if (restoring) EntryLifecycleState.PREPARING else EntryLifecycleState.DOWNLOADING,
                        error = null,
                    )
                }
                try {
                    if (live.engineId != null) {
                        withContext(io) { client.resume(live.engineId) }
                        patch(live.key) {
                            if (it.generation == nextGen) {
                                it.copy(paused = false, lifecycleState = EntryLifecycleState.DOWNLOADING, error = null)
                            } else it
                        }
                    } else {
                        restoreEntry(live, startPaused = false, commandGeneration = nextGen)
                    }
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    if (restoring) failRestore(live.key, nextGen, readableError(t))
                    else patch(live.key) {
                        if (it.generation == nextGen) {
                            it.copy(paused = true, lifecycleState = EntryLifecycleState.PAUSED, error = readableError(t))
                        } else it
                    }
                }
            }
            persist()
            syncService(force = true)
        }
    }

    fun stopAll(onFinished: (() -> Unit)? = null) {
        (app as? WebtorApp)?.httpPlaybackLease?.clear()
        debounceJob?.cancel()
        prefetchJob?.cancel()
        draftGeneration++
        serviceSuppressed = true
        settings.edit().putBoolean("serviceSuppressed", true).apply()
        scope.launch {
            initialized.await()
            mutex.withLock {
                val uncommittedPrepareId = _ui.value.prepare?.engineId?.takeIf { id ->
                    id.isNotBlank() && _ui.value.library.none { it.engineId == id }
                }
                if (uncommittedPrepareId != null) {
                    withContext(io + NonCancellable) { runCatching { client.remove(uncommittedPrepareId, true) } }
                }
                if (_ui.value.prepare != null) {
                    _ui.update { it.copy(prepare = null, prepareMode = PrepareMode.AddSheet, quickStreamTarget = null, sourceStatus = null) }
                }
                val targets = _ui.value.library.filter { it.engineId != null && !it.isDeleting }
                val genMap = targets.associate { it.key to (it.generation + 1) }
                _ui.update { state ->
                    state.copy(
                        library = state.library.map { entry ->
                            val nextGen = genMap[entry.key]
                            if (nextGen != null) {
                                entry.copy(
                                    generation = nextGen,
                                    lifecycleState = EntryLifecycleState.STOPPING,
                                    error = null,
                                )
                            } else entry
                        },
                    )
                }
                val stopped = mutableSetOf<String>()
                for (target in targets) {
                    val id = target.engineId ?: continue
                    recentlyInvalidatedIds.add(id)
                    try {
                        withContext(io) { client.remove(id, false) }
                        stopped += target.key
                    } catch (t: Exception) {
                        if (t is CancellationException) throw t
                        recentlyInvalidatedIds.remove(id)
                        patch(target.key) { it.copy(lifecycleState = target.lifecycleState, error = readableError(t)) }
                    }
                }
                _ui.update { state ->
                    state.copy(
                        library = state.library.map { entry ->
                            if (entry.key in stopped) {
                                entry.copy(
                                    engineId = null,
                                    paused = true,
                                    status = null,
                                    lifecycleState = if (entry.complete) EntryLifecycleState.COMPLETED else EntryLifecycleState.STOPPED,
                                )
                            } else entry
                        },
                    )
                }
                persist()
                if (stopped.size != targets.size) {
                    serviceSuppressed = false
                    settings.edit().putBoolean("serviceSuppressed", false).apply()
                    _ui.update { it.copy(error = "No se pudieron detener algunas transferencias. Inténtalo de nuevo.") }
                    syncService(force = true)
                    return@withLock
                }
                if ((app as? WebtorApp)?.castManager?.session?.value?.isConnected == true) {
                    syncService(force = true)
                } else {
                    PlayService.stop(app)
                }
                onFinished?.invoke()
            }
        }
    }

    fun stopAllAndExit(onFinished: (() -> Unit)? = null) {
        (app as? WebtorApp)?.httpPlaybackLease?.clear()
        if (isShuttingDown.getAndSet(true)) return
        serviceSuppressed = true
        settings.edit().putBoolean("serviceSuppressed", true).apply()

        debounceJob?.cancel()
        prefetchJob?.cancel()
        selectSyncJob?.cancel()
        commitJob?.cancel()
        storageStatsJob?.cancel()
        eventJob?.cancel()

        scope.launch {
            initialized.await()
            mutex.withLock {
                var failed = false
                val prepId = _ui.value.prepare?.engineId
                commitInProgress = false
                _ui.update { it.copy(prepare = null, addSheetOpen = false) }
                if (prepId != null) {
                    recentlyInvalidatedIds.add(prepId)
                    try {
                        withContext(io) { client.remove(prepId, true) }
                    } catch (t: Exception) {
                        if (t is CancellationException) throw t
                        failed = true
                    }
                }

                val allLive = _ui.value.library.filter { it.engineId != null }
                val genMap = allLive.associate { it.key to (it.generation + 1) }
                _ui.update { state ->
                    state.copy(
                        library = state.library.map { entry ->
                            val nextGen = genMap[entry.key]
                            if (nextGen != null) {
                                entry.copy(
                                    generation = nextGen,
                                    lifecycleState = EntryLifecycleState.STOPPING,
                                )
                            } else entry
                        },
                    )
                }

                // Stop all torrent network activity and seeding by removing active torrents from engine
                // WITHOUT calling client.shutdown() or /shutdown endpoint
                val stopped = mutableSetOf<String>()
                for (entry in allLive) {
                    val id = entry.engineId ?: continue
                    recentlyInvalidatedIds.add(id)
                    try {
                        withContext(io) { client.remove(id, false) }
                        stopped += entry.key
                    } catch (t: Exception) {
                        if (t is CancellationException) throw t
                        failed = true
                        recentlyInvalidatedIds.remove(id)
                        patch(entry.key) { it.copy(lifecycleState = entry.lifecycleState, error = readableError(t)) }
                    }
                }

                _ui.update { state ->
                    state.copy(
                        library = state.library.map { entry ->
                            if (entry.key in stopped) {
                                entry.copy(
                                    engineId = null,
                                    paused = true,
                                    status = null,
                                    lifecycleState = if (entry.complete) EntryLifecycleState.COMPLETED else EntryLifecycleState.STOPPED,
                                )
                            } else entry
                        },
                    )
                }
                persist()
                if (failed) {
                    isShuttingDown.set(false)
                    serviceSuppressed = false
                    settings.edit().putBoolean("serviceSuppressed", false).apply()
                    _ui.update { it.copy(error = "No se pudieron detener algunas transferencias. Reintenta cerrar.") }
                    eventJob?.cancel()
                    eventJob = scope.launch { eventLoop() }
                    syncService()
                    return@withLock
                }
                PlayService.stop(app)
                shutdownComplete = true
                (app as? WebtorApp)?.currentActivity()?.finish()
                onFinished?.invoke()
            }
        }
    }

    fun refreshStorageStats() {
        if (storageStatsJob?.isActive == true) return
        storageStatsJob = scope.launch {
            val free = withContext(io) { storage.freeBytes }
            val cache = withContext(io) { storage.cacheBytes }
            val engine = withContext(io) { storage.engineBytes }
            val folderName = withContext(io) { if (storage.folder == null) "Downloads/Webtor" else storage.folderName }
            val hasCustom = withContext(io) { storage.folder != null }
            val warning = withContext(io) { storage.storageAccessWarning() }
            _ui.update {
                it.copy(
                    freeBytes = free,
                    managedBytes = storage.managedBytes(it.library),
                    cacheBytes = cache,
                    engineBytes = engine,
                    storageFolderName = folderName,
                    hasCustomFolder = hasCustom,
                    storageAccessWarning = warning,
                )
            }
        }
    }

    /**
     * Downloads the .torrent behind an http(s) link off the main thread. Returns the
     * source and raw torrent bytes to add, or null when the draft was replaced or it failed.
     */
    private suspend fun fetchLinkedTorrent(link: String, generation: Long): Pair<String, ByteArray?>? {
        _ui.update { it.copy(sourceStatus = "Descargando archivo torrent…", error = null) }
        try {
            val fetched = withContext(io) {
                fetchTorrentLink(link, "CiniTo/${BuildConfig.VERSION_NAME}")
            }
            if (generation != draftGeneration) return null
            return when (fetched) {
                is FetchedTorrent.File -> link to fetched.bytes
                is FetchedTorrent.Magnet -> {
                    // The magnet is what gets saved and restored, so show it.
                    _ui.update { if (it.magnetDraft.trim() == link) it.copy(magnetDraft = fetched.link) else it }
                    fetched.link to null
                }
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (generation != draftGeneration) return null
            val message = when (t) {
                is java.net.UnknownHostException -> "No se puede acceder a este sitio. Revisa el enlace y tu conexión."
                is java.net.SocketTimeoutException -> "El sitio tardó demasiado en enviar el archivo torrent. Inténtalo de nuevo."
                is javax.net.ssl.SSLException -> "Este sitio no tiene conexión segura (https), por lo que no se descargó el archivo torrent. Descarga el .torrent en tu navegador y ábrelo aquí."
                is java.io.IOException -> "No se pudo descargar el archivo torrent. Revisa tu conexión e inténtalo de nuevo."
                else -> t.message ?: "No se pudo descargar el archivo torrent."
            }
            _ui.update { it.copy(error = message) }
            return null
        } finally {
            if (generation == draftGeneration) _ui.update { it.copy(sourceStatus = null) }
        }
    }

    private suspend fun resolveLibraryHash(torrentId: String): String? {
        if (_ui.value.engineReady) {
            runCatching {
                withContext(io) { client.normalize(torrentId).infoHash }
            }.getOrNull()?.let { return libraryKeyForInfoHash(it) }
        }
        return normalizeTorrentIdLocal(torrentId).second ?: infoHashFromMagnet(torrentId)
    }

    private fun handleExistingInPrepare(existing: DownloadEntry, source: String) {
        val state = _ui.value
        when (state.prepareMode) {
            PrepareMode.QuickStream -> {
                val target = state.quickStreamTarget
                val matchedIdx = findMatchingEpisodeFileIndex(existing, target?.season, target?.episode)
                val openDetailsInstead = matchedIdx == null && existing.hasMultipleVideos()
                _ui.update {
                    it.copy(
                        prepare = null,
                        addSheetOpen = false,
                        prepareMode = PrepareMode.AddSheet,
                        quickStreamTarget = null,
                        magnetDraft = "",
                        sourceStatus = null,
                        error = null,
                        pendingDetailsKey = if (openDetailsInstead) existing.key else it.pendingDetailsKey,
                    )
                }
                if (!openDetailsInstead) {
                    play(existing, matchedIdx)
                }
            }
            PrepareMode.ChooseFiles -> {
                _ui.update {
                    it.copy(
                        prepare = null,
                        addSheetOpen = false,
                        prepareMode = PrepareMode.AddSheet,
                        quickStreamTarget = null,
                        magnetDraft = "",
                        sourceStatus = null,
                        error = null,
                        pendingDetailsKey = existing.key,
                    )
                }
            }
            PrepareMode.AddSheet -> {
                if (isMagnetLink(source)) {
                    _ui.update { it.copy(prepare = null, addSheetOpen = true, error = null) }
                } else {
                    _ui.update {
                        it.copy(
                            prepare = null, addSheetOpen = false, magnetDraft = "", error = null,
                            screen = Screen.Files, openTorrentKey = existing.key,
                        )
                    }
                    warmDirectPlay(existing.key)
                }
            }
        }
    }

    private suspend fun addTorrent(source: String, sourceBytes: ByteArray? = null, commit: Boolean = true) {
        val generation = draftGeneration
        Log.i(EngineHost.TAG, "addTorrent enter gen=$generation commit=$commit engineReady=${_ui.value.engineReady} net=${_ui.value.networkAllowed}")
        var torrentId = source
        var torrentBytes = sourceBytes
        if (torrentBytes == null && isHttpTorrentLink(source) && _ui.value.prepare?.source != source) {
            val fetched = fetchLinkedTorrent(source, generation) ?: return
            torrentId = fetched.first
            torrentBytes = fetched.second
        }
        // Adding a torrent back right after deleting it waits for that delete,
        // instead of being taken for a duplicate of the entry on its way out.
        resolveLibraryHash(torrentId)?.let { hash ->
            withTimeoutOrNull(10_000) {
                _ui.first { state -> state.library.none { it.isDeleting && it.key.equals(hash, true) } }
            }
        }
        var createdId: String? = null
        try {
            if (!_ui.value.engineReady) waitForEngine()
            if (isShuttingDown.get() || generation != draftGeneration) {
                Log.w(EngineHost.TAG, "addTorrent aborted before lock: shutdown=${isShuttingDown.get()} gen=$generation/${draftGeneration}")
                return
            }
            if (!_ui.value.engineReady) {
                Log.w(EngineHost.TAG, "addTorrent aborted: engineReady=false")
                _ui.update {
                    it.copy(
                        error = "El motor de descargas no está activo. Cierra CiniTo y ábrelo de nuevo.",
                        addSheetOpen = if (commit) false else it.addSheetOpen,
                    )
                }
                return
            }
            val hash = resolveLibraryHash(torrentId)
            if (isShuttingDown.get() || generation != draftGeneration) {
                Log.w(EngineHost.TAG, "addTorrent aborted after hash: shutdown=${isShuttingDown.get()} gen=$generation/${draftGeneration}")
                return
            }
            Log.d(EngineHost.TAG, "addTorrent waiting mutex hash=$hash")
            val addedId = mutex.withLock {
                if (isShuttingDown.get() || generation != draftGeneration) {
                    Log.w(EngineHost.TAG, "addTorrent aborted inside lock: shutdown=${isShuttingDown.get()} gen=$generation/${draftGeneration}")
                    return
                }
                val prev = _ui.value.prepare
                if (prev != null && prev.source == torrentId && torrentBytes == null) {
                    Log.i(EngineHost.TAG, "addTorrent reusing prev=${prev.engineId} commit=$commit")
                    if (commit) {
                        _ui.update {
                            it.copy(
                                prepare = prev.copy(committed = true, error = null),
                                screen = Screen.Prepare,
                                addSheetOpen = false,
                                error = null,
                            )
                        }
                    }
                    return@withLock prev.engineId
                }
                if (prev != null) {
                    runCatching { withContext(io) { client.remove(prev.engineId, true) } }
                    _ui.update { it.copy(prepare = null) }
                }
                val existingByHash = hash?.let { h -> _ui.value.library.find { it.key.equals(h, true) } }
                if (existingByHash != null) {
                    Log.i(EngineHost.TAG, "addTorrent existingByHash=${existingByHash.key} isDeleting=${existingByHash.isDeleting} mode=${_ui.value.prepareMode}")
                    handleExistingInPrepare(existingByHash, torrentId)
                    return
                }
                if (torrentBytes == null && !_ui.value.networkAllowed) {
                    val blockMsg = _ui.value.networkReason ?: "Solo Wi-Fi activo (datos móviles bloqueados)"
                    Log.w(EngineHost.TAG, "addTorrent blocked by network: $blockMsg")
                    _ui.update {
                        it.copy(
                            error = blockMsg,
                            addSheetOpen = if (commit) false else it.addSheetOpen,
                        )
                    }
                    return
                }
                // Capture the returned ID even when cancellation arrives during blocking HTTP.
                val added = withContext(io + NonCancellable) {
                    if (torrentBytes != null) {
                        client.addBytes(torrentBytes, prepare = true)
                    } else {
                        client.add(torrentId, prepare = true)
                    }.also { createdId = it.id }
                }
                Log.i(EngineHost.TAG, "addTorrent added id=${added.id} hash=${added.infoHash} net=${_ui.value.networkAllowed}")
                if (generation != draftGeneration || isShuttingDown.get()) throw CancellationException("Draft replaced")
                val existing = _ui.value.library.find { it.engineId == added.id || it.key.equals(added.infoHash, true) }
                if (existing != null) {
                    runCatching { releasePreparedEngine(added.id) }
                    createdId = null
                    handleExistingInPrepare(existing, torrentId)
                    return
                }
                _ui.update {
                    it.copy(
                        prepare = newDraft(added.id, torrentId, null, committed = commit),
                        screen = if (commit) Screen.Prepare else it.screen,
                        addSheetOpen = if (commit) false else it.addSheetOpen,
                        error = null,
                        magnetDraft = if (commit) "" else it.magnetDraft,
                    )
                }
                added.id
            }
            val readyStatus = waitReady(addedId)
            val currentState = _ui.value
            if (generation == draftGeneration &&
                !isShuttingDown.get() &&
                currentState.prepareMode == PrepareMode.QuickStream &&
                currentState.prepare?.engineId == addedId
            ) {
                when (val plan = resolveQuickStreamSelection(readyStatus.files, currentState.quickStreamTarget)) {
                    is QuickStreamPlan.AutoPlay -> {
                        _ui.update { state ->
                            val d = state.prepare ?: return@update state
                            if (d.engineId != addedId) state
                            else state.copy(prepare = d.copy(selected = plan.selectedIndices, error = null))
                        }
                        commitPreparedDownload(directPlay = true)
                    }
                    QuickStreamPlan.NeedsFileSelection -> {
                        _ui.update { state ->
                            val draft = state.prepare
                            if (draft?.engineId == addedId && state.prepareMode == PrepareMode.QuickStream) {
                                state.copy(
                                    prepare = draft.copy(selected = emptySet()),
                                    prepareMode = PrepareMode.ChooseFiles,
                                    error = null,
                                )
                            } else state
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            if (t is CancellationException) {
                Log.d(EngineHost.TAG, "addTorrent cancelled gen=$generation createdId=$createdId")
                createdId?.let { id ->
                    if (_ui.value.library.none { it.engineId == id }) {
                        withContext(io + NonCancellable) { runCatching { client.remove(id, true) } }
                    }
                }
                throw t
            }
            Log.e(EngineHost.TAG, "addTorrent failed gen=$generation", t)
            createdId?.let { id ->
                if (_ui.value.library.none { it.engineId == id }) {
                    withContext(io + NonCancellable) { runCatching { client.remove(id, true) } }
                }
            }
            if (generation != draftGeneration || isShuttingDown.get()) return
            val msg = readableError(t)
            _ui.update { state ->
                if (state.prepare != null && (state.screen == Screen.Prepare || state.prepare.committed || state.prepareMode != PrepareMode.AddSheet)) {
                    state.copy(prepare = state.prepare.copy(error = msg, busy = false), error = msg)
                } else {
                    state.copy(error = msg)
                }
            }
        }
    }

    private fun newDraft(engineId: String, source: String, torrent: TorrentStatus?, committed: Boolean = false): PrepareDraft {
        return PrepareDraft(
            engineId = engineId,
            source = source,
            torrent = torrent,
            selected = torrent?.files?.let { defaultVideoSelection(it) } ?: emptySet(),
            committed = committed,
        )
    }

    private suspend fun waitReady(id: String, timeoutMs: Long = 90_000, forPrepare: Boolean = true): TorrentStatus {
        val start = android.os.SystemClock.elapsedRealtime()
        var last: TorrentStatus? = null
        var version = -1L
        var zeroPeersSinceMs: Long? = null
        while (android.os.SystemClock.elapsedRealtime() - start < timeoutMs) {
            if (forPrepare && _ui.value.prepare?.engineId != id) throw CancellationException("prefetch cleared")
            val t = withContext(io) { client.torrent(id) }
            last = t
            if (t.error != null) error(readableError(t.error))
            if (forPrepare) applyPrepareStatus(t)
            if (t.ready) {
                if (forPrepare) {
                    val selected = _ui.value.prepare?.takeIf { it.engineId == id }?.selected
                    if (selected != null) runCatching { withContext(io) { client.select(id, selected) } }
                }
                return t
            }
            val now = android.os.SystemClock.elapsedRealtime()
            if (t.numPeers == 0) {
                val since = zeroPeersSinceMs ?: now.also { zeroPeersSinceMs = it }
                if (forPrepare && now - since >= 22_000L) {
                    error("Sin fuentes disponibles tras 22s. Prueba otro resultado.")
                }
            } else {
                zeroPeersSinceMs = null
            }
            val remaining = timeoutMs - (now - start)
            if (remaining <= 0) break
            val waitMs = if (forPrepare && zeroPeersSinceMs != null) {
                minOf(remaining, (22_000L - (now - zeroPeersSinceMs!!)).coerceAtLeast(1L))
            } else {
                remaining
            }
            version = engineHost.awaitChange(version, waitMs)
        }
        val peers = last?.numPeers ?: 0
        error(
            if (peers == 0) "No se encontraron pares. Es posible que el torrent no tenga semillas ahora. Inténtalo más tarde."
            else "Se agotó el tiempo esperando los metadatos del torrent. Revisa tu conexión o inténtalo de nuevo.",
        )
    }

    private fun dropUncommittedPrefetch(exceptSource: String? = null) {
        val draft = _ui.value.prepare ?: return
        if (draft.committed) return
        if (exceptSource != null && draft.source == exceptSource) return
        prefetchJob?.cancel()
        selectSyncJob?.cancel()
        val id = draft.engineId
        _ui.update { it.copy(prepare = null) }
        scope.launch(NonCancellable) {
            if (_ui.value.library.none { it.engineId == id }) {
                runCatching { withContext(io) { client.remove(id, true) } }
            }
        }
    }

    private fun syncPrepareSelection() {
        val draft = _ui.value.prepare ?: return
        if (draft.torrent?.ready != true) return
        val id = draft.engineId
        val selected = draft.selected
        selectSyncJob?.cancel()
        selectSyncJob = scope.launch {
            runCatching { withContext(io) { client.select(id, selected) } }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    private fun applyPrepareStatus(t: TorrentStatus) {
        _ui.update { state ->
            val draft = state.prepare ?: return@update state
            if (draft.engineId != t.id) return@update state
            val selected = when {
                draft.torrent?.ready == true -> draft.selected
                state.prepareMode == PrepareMode.QuickStream -> emptySet()
                t.files.isNotEmpty() -> {
                    val videos = t.files.filter { it.name.isVideoName() || it.path.isVideoName() }
                    if (state.prepareMode == PrepareMode.ChooseFiles && videos.size > 1) emptySet()
                    else defaultVideoSelection(t.files)
                }
                else -> emptySet()
            }
            state.copy(prepare = draft.copy(torrent = t, selected = selected))
        }
    }

    private suspend fun restoreAll(entries: List<DownloadEntry>) {
        for (entry in entries) {
            // Commands are already enabled while startup runs. Re-read intent
            // under the same lock so pause/resume cannot race an old snapshot.
            mutex.withLock {
                val live = _ui.value.library.find { it.key == entry.key } ?: return@withLock
                if (shouldRestoreAtStartup(live) || (_ui.value.seedingEnabled && live.complete && !live.directPlay && !live.paused && !live.isDeleting && live.engineId == null)) restoreEntry(live, startPaused = false)
            }
        }
    }

    private fun failRestore(key: String, commandGeneration: Long, message: String, retryable: Boolean = false) {
        patch(key) {
            if (it.generation != commandGeneration || it.isDeleting) it
            else it.copy(
                engineId = null,
                // Retain RUN intent so a bounded transient retry can recover.
                // The error state remains visible and is never presented as a
                // user pause.
                paused = false,
                status = null,
                lifecycleState = EntryLifecycleState.ERROR,
                error = message,
            )
        }
        if (retryable) scheduleTransientRestoreRetry(key, commandGeneration)
    }

    private fun schedulePendingMaterialization(entry: DownloadEntry, torrent: TorrentStatus) {
        if (!pendingMaterializations.add(entry.key)) return
        scope.launch {
            var created: List<SavedFile>? = null
            var createdGroupUri: String? = null
            try {
                val live = _ui.value.library.find { it.key == entry.key } ?: return@launch
                if (live.engineId != entry.engineId || live.metadataReady || live.isDeleting || live.paused) return@launch
                val selected = if (live.autoSelect) defaultVideoSelection(torrent.files) else live.selected
                if (selected.isEmpty()) throw IllegalStateException("El torrent no contiene archivos descargables.")
                val metadata = withContext(io) { runCatching { client.metadata(entry.engineId!!) }.getOrDefault("") }
                val skeleton = live.copy(
                    metadata = metadata,
                    metadataReady = true,
                    files = torrent.files.map {
                        SavedFile(
                            it.index, it.name, it.path, it.length,
                            progress = if (live.directPlay) 0.0 else it.progress,
                            verifiedBytes = if (live.directPlay) 0L else it.verifiedBytes.coerceIn(0L, it.length.coerceAtLeast(0L)),
                        )
                    },
                    selected = selected,
                )
                val createdResult = if (live.directPlay) {
                    CreatedDownloadFiles(skeleton.files)
                } else {
                    val free = withContext(io) { storage.freeBytes }
                    val needed = selected.sumOf { index -> skeleton.files.first { it.index == index }.length }
                    check(needed <= free) {
                        "Espacio insuficiente. Esta descarga requiere ${formatBytes(needed)}; hay ${formatBytes(free)} disponible."
                    }
                    withContext(io) { storage.createFiles(skeleton, storage.folder) }
                }
                created = if (live.directPlay) null else createdResult.files
                createdGroupUri = createdResult.groupUri
                val materializedFiles = createdResult.files
                val pfds = if (live.directPlay) emptyList() else withContext(io) { storage.openFiles(materializedFiles, selected) }
                var accepted = false
                try {
                    val descriptors = if (live.directPlay) List<Int?>(materializedFiles.size) { null } else descriptorsFor(materializedFiles, pfds, selected)
                    mutex.withLock {
                        val beforeConfigure = _ui.value.library.find { it.key == entry.key }
                        if (beforeConfigure != null && restoreStillApplies(
                                beforeConfigure.generation,
                                entry.generation,
                                beforeConfigure.isDeleting,
                                shutdownInProgress(),
                            )) {
                            // Pause/delete commands take this same mutex. The
                            // generation check and native configure are thus a
                            // single serialized state transition.
                            withContext(io) {
                                if (live.directPlay) {
                                    client.configure(entry.engineId!!, descriptors, selected, "stream", directPlayMemoryBytes())
                                } else {
                                    client.configure(entry.engineId!!, descriptors, selected)
                                }
                            }
                            val latest = _ui.value.library.find { it.key == entry.key }
                            if (latest != null && restoreStillApplies(
                                    latest.generation,
                                    entry.generation,
                                    latest.isDeleting,
                                    shutdownInProgress(),
                                )) {
                                if (latest.paused) withContext(io) { client.pause(entry.engineId!!) }
                                else withContext(io) { client.resume(entry.engineId!!) }
                                patch(entry.key) {
                                    if (it.generation != entry.generation || it.isDeleting) it
                                    else it.copy(
                                        metadata = metadata,
                                        metadataReady = true,
                                        files = materializedFiles,
                                        downloadGroupUri = createdGroupUri,
                                        selected = selected,
                                        error = null,
                                        lifecycleState = if (it.paused) EntryLifecycleState.PAUSED else EntryLifecycleState.DOWNLOADING,
                                    )
                                }
                                accepted = true
                            }
                        }
                    }
                } finally {
                    pfds.forEach { runCatching { it?.close() } }
                }
                if (!accepted) {
                    withContext(io + NonCancellable) { runCatching { client.remove(entry.engineId!!, false) } }
                    created?.let { withContext(io) { storage.deleteFiles(it) } }
                    created = null
                    val latest = _ui.value.library.find { it.key == entry.key }
                    if (latest?.let { it.engineId == entry.engineId && it.paused } == true) {
                        patch(entry.key) {
                            if (it.engineId == entry.engineId && it.paused) {
                                it.copy(engineId = null, status = null, lifecycleState = EntryLifecycleState.PAUSED)
                            } else it
                        }
                    }
                    return@launch
                }
                created = null
                persist()
                refreshStorageStats()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                created?.let { runCatching { withContext(io) { storage.deleteFiles(it) } } }
                patch(entry.key) {
                    if (it.engineId != entry.engineId || it.isDeleting) it else it.copy(error = readableError(t))
                }
            } finally {
                pendingMaterializations.remove(entry.key)
            }
        }
    }

    private suspend fun restoreEntry(entry: DownloadEntry, startPaused: Boolean, commandGeneration: Long? = null) {
        val current = _ui.value.library.find { it.key == entry.key } ?: return
        if (current.isDeleting) return
        val expectedGen = commandGeneration ?: current.generation
        if (commandGeneration != null && current.generation != commandGeneration) return
        if (shutdownInProgress()) {
            failRestore(current.key, expectedGen, "Las transferencias se detuvieron. Intenta Reanudar de nuevo.")
            return
        }
        val validationError = restoreValidationError(current)
        if (validationError != null) {
            failRestore(current.key, expectedGen, validationError)
            return
        }
        val hasAnyUri = current.files.any { it.uri != null }
        if (!current.directPlay && !hasAnyUri && (current.metadataReady || current.files.isNotEmpty())) {
            if (Build.VERSION.SDK_INT < 29) {
                failRestore(current.key, expectedGen, "Se requiere Android 10 o superior para guardar en Descargas.")
                return
            }
            val needed = current.files.filter { it.index in current.selected }.sumOf { it.length }
            val free = withContext(io) { storage.freeBytes }
            if (needed > free) {
                failRestore(
                    current.key,
                    expectedGen,
                    "Espacio insuficiente. Esta descarga requiere ${formatBytes(needed)}; hay ${formatBytes(free)} disponible.",
                )
                return
            }
        }
        if (!_ui.value.engineReady) waitForEngine()
        if (!_ui.value.engineReady) {
            failRestore(current.key, expectedGen, "El motor de descargas no está activo. Cierra CiniTo y ábrelo de nuevo.")
            return
        }
        var addedId: String? = null
        var createdFiles: List<SavedFile>? = null
        var createdGroupUri: String? = null
        try {
            val added = withContext(io + NonCancellable) {
                client.addSavedDownload(current).also { addedId = it.id }
            }
            recentlyInvalidatedIds.remove(added.id)

            if (!current.metadataReady && current.files.isEmpty()) {
                // Metadata may require a peer and can take an arbitrary amount
                // of time. Keep the native magnet alive and let the event loop
                // materialize files when the metadata-ready bit changes.
                val latest = _ui.value.library.find { it.key == current.key }
                if (latest == null || !restoreStillApplies(latest.generation, expectedGen, latest.isDeleting, shutdownInProgress())) {
                    withContext(io + NonCancellable) { runCatching { client.remove(added.id, false) } }
                    return
                }
                // /add may return an existing paused record during Retry.
                withContext(io) {
                    if (startPaused) client.pause(added.id) else client.resume(added.id)
                }
                val status = runCatching { withContext(io) { client.torrent(added.id) } }.getOrNull()
                patch(current.key) {
                    if (it.generation != expectedGen || it.isDeleting) it
                    else restoredPendingDiscovery(it, added.id, status, startPaused)
                }
                val restored = _ui.value.library.find { it.key == current.key }
                if (!startPaused && restored?.engineId == added.id && status?.ready == true && status.files.isNotEmpty()) {
                    schedulePendingMaterialization(restored, status)
                }
                persist()
                syncService(force = true)
                return
            }
            waitReady(added.id, timeoutMs = 30_000, forPrepare = false)

            val fetchedMetadata = if (current.metadata.isNotBlank()) current.metadata else {
                runCatching { withContext(io) { client.metadata(added.id) } }.getOrDefault("")
            }

            val effectiveFiles = if (!current.directPlay && !hasAnyUri) {
                val skeleton = current.copy(metadata = fetchedMetadata)
                val createdResult = withContext(io) { storage.createFiles(skeleton, storage.folder) }
                createdFiles = createdResult.files
                createdGroupUri = createdResult.groupUri
                createdResult.files
            } else {
                current.files
            }

            // Opening once both validates access and supplies configuration.
            val pfds = if (current.directPlay) emptyList() else withContext(io) { storage.openFiles(effectiveFiles, current.selected) }
            try {
                val descriptors = if (current.directPlay) List<Int?>(effectiveFiles.size) { null } else descriptorsFor(effectiveFiles, pfds, current.selected)
                refreshAutoRamCache()
                withContext(io) { client.configure(added.id, descriptors, current.selected, if (current.directPlay) "stream" else "download", directPlayMemoryBytes()) }
            } catch (e: EngineException) {
                if (e.message?.contains("already configured", ignoreCase = true) != true) throw e
            } finally {
                pfds.forEach { runCatching { it?.close() } }
            }
            if (startPaused) {
                withContext(io) { client.pause(added.id) }
            } else {
                withContext(io) { client.resume(added.id) }
            }
            val latest = _ui.value.library.find { it.key == current.key }
            if (latest == null) {
                createdFiles?.let { runCatching { withContext(io) { storage.deleteFiles(it) } } }
                withContext(io + NonCancellable) { client.remove(added.id, false) }
                return
            }
            if (!restoreStillApplies(latest.generation, expectedGen, latest.isDeleting, shutdownInProgress())) {
                createdFiles?.let { runCatching { withContext(io) { storage.deleteFiles(it) } } }
                withContext(io + NonCancellable) { client.remove(added.id, false) }
                if (latest.isDeleting || latest.generation != expectedGen) return
                failRestore(current.key, expectedGen, "Las transferencias se detuvieron. Intenta Reanudar de nuevo.")
                return
            }
            if (!current.directPlay && !hasAnyUri) {
                _events.trySend(UiEvent.RequestNotifications)
            }
            val status = runCatching { withContext(io) { client.torrent(added.id) } }.getOrNull()
            patch(current.key) {
                if (it.generation != expectedGen || it.isDeleting) it
                else it.copy(
                    engineId = added.id,
                    files = effectiveFiles,
                    downloadGroupUri = createdGroupUri ?: it.downloadGroupUri,
                    status = status ?: it.status,
                    metadata = if (it.metadata.isNotBlank()) it.metadata else fetchedMetadata,
                    paused = startPaused,
                    error = null,
                    lifecycleState = when {
                        current.selected.isEmpty() -> EntryLifecycleState.STOPPED
                        startPaused -> EntryLifecycleState.PAUSED
                        else -> EntryLifecycleState.DOWNLOADING
                    },
                )
            }
        } catch (t: Throwable) {
            createdFiles?.let { runCatching { withContext(io) { storage.deleteFiles(it) } } }
            addedId?.let { id -> withContext(io + NonCancellable) { runCatching { client.remove(id, false) } } }
            if (t is CancellationException) {
                failRestore(current.key, expectedGen, "No se pudo reanudar esta descarga.")
                throw t
            }
            failRestore(current.key, expectedGen, readableError(t), retryable = isTransientRestoreFailure(t))
        }
    }

    private fun isTransientRestoreFailure(error: Throwable): Boolean {
        if (error is CancellationException) return false
        val message = error.message.orEmpty().lowercase()
        return listOf(
            "not enough storage", "folder access", "file is unavailable",
            "no torrent metadata", "select at least one", "android 10",
        ).none { permanent -> permanent in message }
    }

    private fun cancelRetry(key: String) {
        retryJobs.remove(key)?.cancel()
        retryStates.remove(key)
    }

    private fun scheduleTransientRestoreRetry(key: String, generation: Long) {
        val live = _ui.value.library.find { it.key == key } ?: return
        if (live.paused || live.isDeleting || live.generation != generation) return
        val episode = RetryEpisode(key.hashCode().toLong(), generation)
        when (val directive = RetryPolicy.onTransientFailure(retryStates[key], episode, TransferIntent.RUN)) {
            is RetryDirective.Schedule -> scheduleRetry(key, directive)
            RetryDirective.Cancel -> cancelRetry(key)
            else -> Unit
        }
    }

    private fun scheduleRetry(key: String, directive: RetryDirective.Schedule) {
        retryJobs.remove(key)?.cancel()
        retryStates[key] = directive.state
        patch(key) { entry ->
            if (entry.generation == directive.state.episode.generation && !entry.isDeleting) {
                entry.copy(transferStage = TransferStage.RETRYING, transferReason = "Reintentará en breve")
            } else entry
        }
        retryJobs[key] = scope.launch {
            delay(directive.afterMillis)
            mutex.withLock {
                val currentState = retryStates[key] ?: return@withLock
                val started = RetryPolicy.markAttemptStarted(currentState, directive.state.episode) ?: return@withLock
                retryStates[key] = started
                val live = _ui.value.library.find { it.key == key } ?: return@withLock
                if (live.paused || live.isDeleting || live.generation != started.episode.generation) {
                    cancelRetry(key)
                    return@withLock
                }
                patch(key) { it.copy(error = null, lifecycleState = EntryLifecycleState.PREPARING) }
                restoreEntry(live, startPaused = false, commandGeneration = live.generation)
                reconcileTransferState()
            }
        }
    }

    private fun advanceRetriesForNetworkRecovery() {
        retryStates.toMap().forEach { (key, state) ->
            val live = _ui.value.library.find { it.key == key } ?: return@forEach
            when (val directive = RetryPolicy.onNetworkRecovered(state, state.episode, if (live.paused) TransferIntent.PAUSED else TransferIntent.RUN)) {
                is RetryDirective.Schedule -> scheduleRetry(key, directive)
                RetryDirective.Cancel -> cancelRetry(key)
                else -> Unit
            }
        }
    }

    private data class StatusTarget(val key: String, val engineId: String, val generation: Long)

    private suspend fun eventLoop() {
        initialized.await()
        var eventVersion = -1L
        while (true) {
            if (isShuttingDown.get()) break
            val hasLiveWork = _ui.value.prepare != null || _ui.value.library.any { it.hasActiveTransfer() }
            val nextVersion = try {
                // Bound recovery reads for newly attached/missing status and
                // metadata-pending records; ordinary idle rows stay event-driven.
                withContext(io) { engineHost.awaitChange(eventVersion, if (hasLiveWork) 1_000L else 5_000L) }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                delay(500)
                continue
            }
            if (isShuttingDown.get()) break
            val engineChanged = nextVersion != eventVersion
            eventVersion = nextVersion
            val state = _ui.value
            if (!state.engineReady) continue
            if (state.seedingEnabled || lastSeedSignature == null) applySeedingSettings()

            val targets = state.library.mapNotNull { e ->
                val id = e.engineId ?: return@mapNotNull null
                if (!engineChanged && !needsDiscoveryStatusRefresh(e) && !e.hasActiveTransfer()) return@mapNotNull null
                if (e.isDeleting || e.lifecycleState == EntryLifecycleState.PREPARING || e.lifecycleState == EntryLifecycleState.DELETING || e.lifecycleState == EntryLifecycleState.STOPPING || e.lifecycleState == EntryLifecycleState.PAUSING) {
                    return@mapNotNull null
                }
                StatusTarget(e.key, id, e.generation)
            }
            val prepareTarget = if (prefetchJob?.isActive != true) state.prepare?.engineId else null

            var changed = false
            var completed = false
            for (target in targets) {
                if (isShuttingDown.get()) break
                try {
                    val t = withContext(io) { client.torrent(target.engineId) }
                    val current = _ui.value.library.find { it.key == target.key }
                    if (current != null && current.engineId == target.engineId && current.generation == target.generation && !current.isDeleting) {
                        val beforeDownloaded = current.downloaded
                        applyStatus(t, target.key, target.generation)
                        val after = _ui.value.library.find { it.key == target.key }
                        if (after != null && shouldDropIdleDirectPlay(after, t, _ui.value.idleDropMinutes, isEntryUsedByCast(after))) {
                            drop(after, idle = true)
                        }
                        if (after != null && !after.metadataReady && t.ready && t.files.isNotEmpty()) {
                            schedulePendingMaterialization(after, t)
                        }
                        if (after != null && after.downloaded != beforeDownloaded) changed = true
                        if (after?.complete == true && current.complete != true) completed = true
                    }
                } catch (e: EngineException) {
                    val current = _ui.value.library.find { it.key == target.key }
                    val isIntentional = current == null ||
                        current.engineId != target.engineId ||
                        current.generation != target.generation ||
                        current.isDeleting ||
                        current.lifecycleState == EntryLifecycleState.DELETING ||
                        current.lifecycleState == EntryLifecycleState.STOPPING ||
                        recentlyInvalidatedIds.contains(target.engineId)

                    val is404 = e.statusCode == 404

                    if (is404 && isIntentional) {
                        // Silent expected lifecycle 404 suppression
                    } else if (is404 && !state.restoring && current != null && current.generation == target.generation && !current.isDeleting) {
                        markMissingEngine(target.engineId, e)
                    }
                } catch (_: Throwable) {
                }
            }
            if (prepareTarget != null && !isShuttingDown.get()) {
                try {
                    val t = withContext(io) { client.torrent(prepareTarget) }
                    applyPrepareStatus(t)
                } catch (_: Throwable) {}
            }
            val now = System.currentTimeMillis()
            if ((changed && now - lastPersistAt > 10_000) || completed) {
                persist()
                lastPersistAt = now
            }
            if (state.screen == Screen.Settings) refreshStorageStats()
            val castConnected = (app as? WebtorApp)?.castManager?.session?.value?.isConnected == true
            if ((!serviceSuppressed || castConnected) && !isShuttingDown.get()) {
                syncService()
            }
        }
    }

    private fun applyStatus(t: TorrentStatus, key: String, generation: Long) {
        var completed: DownloadEntry? = null
        _ui.update { state ->
            val idx = state.library.indexOfFirst { it.key == key }
            if (idx < 0) return@update state
            val entry = state.library[idx]
            if (entry.generation != generation || entry.isDeleting) return@update state
            val files = entry.files.map { f ->
                val tf = t.files.find { it.index == f.index }
                // Keep the saved progress visible while rechecking. Only the
                // final verified result may correct it (e.g. after corruption).
                if (tf != null && !t.checking) {
                    f.copy(
                        progress = tf.progress,
                        verifiedBytes = tf.verifiedBytes.coerceIn(0L, f.length.coerceAtLeast(0L)),
                    )
                } else {
                    f
                }
            }
            val lifecycleState = when {
                t.error != null -> EntryLifecycleState.ERROR
                !entry.metadataReady -> if (t.paused) EntryLifecycleState.PAUSED else EntryLifecycleState.DOWNLOADING
                entry.selected.isEmpty() -> EntryLifecycleState.STOPPED
                !entry.directPlay && !t.checking && files.filter { it.index in entry.selected }.all { it.isVerifiedComplete } -> EntryLifecycleState.COMPLETED
                t.paused -> EntryLifecycleState.PAUSED
                else -> EntryLifecycleState.DOWNLOADING
            }
            val next = entry.copy(
                files = files,
                status = t,
                paused = entry.paused,
                lifecycleState = lifecycleState,
                error = t.error?.let { readableError(it) },
                title = t.name?.takeIf { it.isNotBlank() } ?: entry.title,
            )
            if (shouldNotifyCompletion(entry, next)) completed = next.copy(completionAck = next.generation)
            state.copy(library = state.library.toMutableList().also { it[idx] = next })
        }
        completed?.let { done ->
            patch(key) { if (it.generation == done.generation) done else it }
            scope.launch { persist(); PlayService.notifyCompleted(app, done) }
        }
        scope.launch { mutex.withLock { reconcileTransferState() } }
    }

    private fun savedNetworkPolicy(): TransferNetworkPolicy {
        if (!settings.getBoolean("wifiOnlyDefaultV1Migrated", false)) {
            settings.edit()
                .putString("networkPolicy", TransferNetworkPolicy.WIFI_ONLY.name)
                .putBoolean("wifiOnlyDefaultV1Migrated", true)
                .apply()
            return TransferNetworkPolicy.WIFI_ONLY
        }
        return settings
            .getString("networkPolicy", TransferNetworkPolicy.WIFI_ONLY.name)
            ?.let { name -> TransferNetworkPolicy.entries.find { it.name == name } }
            ?: TransferNetworkPolicy.WIFI_ONLY
    }

    private fun savedDownloadRateKiB(): Int {
        val value = settings.getInt("downloadRateKiB", 0)
        return if (value == 0 || value == 1024 || value == 4096 || value == 8192) value else 0
    }

    /**
     * Refresh visible transfer reasons from shared policy. Eligible torrents run
     * simultaneously with no slot limits; native selection follows the saved
     * selected intent via restore/configure and manual toggle paths.
     */
    private fun reconcileTransferState() {
        _ui.update { current ->
            current.copy(
                library = current.library.map { entry ->
                    val decision = decideTransfer(entry.asTransferInput(current))
                    entry.copy(
                        transferStage = decision.stage,
                        transferReason = decision.visibleReason,
                    )
                },
            )
        }
    }

    private fun DownloadEntry.asTransferInput(state: UiState) = TransferDecisionInput(
        intent = when {
            isDeleting -> TransferIntent.DELETED
            paused -> TransferIntent.PAUSED
            else -> TransferIntent.RUN
        },
        engineReady = state.engineReady,
        metadataReady = metadataReady,
        hasSelection = selected.isNotEmpty(),
        storage = storageReadiness(this),
        networkAllowed = state.networkAllowed,
        verificationActive = checking,
    )

    private fun storageReadiness(entry: DownloadEntry): StorageReadiness = when {
        entry.error?.contains("folder access", ignoreCase = true) == true ||
            entry.error?.contains("file is unavailable", ignoreCase = true) == true -> StorageReadiness.ACCESS_REQUIRED
        entry.error?.contains("not enough storage", ignoreCase = true) == true -> StorageReadiness.FATAL_ERROR
        else -> StorageReadiness.READY
    }

    private fun markMissingEngine(id: String, error: EngineException) {
        if (recentlyInvalidatedIds.contains(id)) return
        val msg = readableError(error)
        _ui.update { state ->
            state.copy(
                library = state.library.map { entry ->
                    if (entry.engineId != id || entry.isDeleting) entry
                    else entry.copy(
                        engineId = null,
                        paused = true,
                        status = null,
                        lifecycleState = if (entry.complete) EntryLifecycleState.COMPLETED else EntryLifecycleState.ERROR,
                        error = if (entry.complete) null else msg,
                    )
                },
            )
        }
    }

    private fun descriptorsFor(
        files: List<SavedFile>,
        pfds: List<ParcelFileDescriptor?>,
        selected: Set<Int>,
    ): List<Int?> {
        val max = files.maxOfOrNull { it.index } ?: -1
        val fds = arrayOfNulls<Int>(max + 1)
        files.forEachIndexed { i, file ->
            // A descriptor represents a durable Android destination, not just
            // current download demand. Preserve descriptors for deselected
            // files so a later reselect can reuse their saved bytes.
            fds[file.index] = pfds.getOrNull(i)?.fd
        }
        return fds.toList()
    }


    private fun patch(key: String, transform: (DownloadEntry) -> DownloadEntry) {
        _ui.update { state ->
            state.copy(library = state.library.map { if (it.key == key) transform(it) else it })
        }
    }

    private fun setPrepareError(message: String) {
        _ui.update { it.copy(prepare = it.prepare?.copy(busy = false, error = message)) }
    }

    private suspend fun persist() {
        persistenceMutex.withLock {
            val snapshot = _ui.value.library
            try {
                withContext(io) { storage.save(snapshot) }
            } catch (t: Exception) {
                if (t is CancellationException) throw t
                _ui.update { it.copy(loadWarning = "No se pudieron guardar los cambios de descargas. Libera algo de espacio antes de cerrar la app.") }
            }
        }
    }

    /** Leased by a player or served to a Cast session: never deleted, wiped or discarded. */
    private fun isInUse(entry: DownloadEntry): Boolean = isKeyLeased(entry.key) || isEntryUsedByCast(entry)

    private fun isEntryUsedByCast(entry: DownloadEntry): Boolean {
        val webtorApp = app as? WebtorApp ?: return false
        if (entry.key in webtorApp.playbackLeases.activeKeys()) return true
        return isEntryUsedByCastSession(entry, webtorApp.castManager.session.value)
    }

    private fun syncService(force: Boolean = false) {
        val webtorApp = app as? WebtorApp
        val castSession = webtorApp?.castManager?.session?.value
        val castConnected = castSession?.isConnected == true
        if (isShuttingDown.get() || (serviceSuppressed && !castConnected) || (serviceTimedOut && !castConnected)) {
            PlayService.stop(app)
            lastServiceUpdate = 0L
            lastServiceSent = null
            return
        }
        val library = _ui.value.library
        val playbackKeys = webtorApp?.playbackLeases?.activeKeys().orEmpty()
        val baseNotification = if (serviceSuppressed || serviceTimedOut) null else downloadNotification(library, playbackKeys)
        val notification = if (castConnected) {
            val deviceName = castSession?.connectedDevice?.name?.takeIf { it.isNotBlank() } ?: "TV"
            val castTitle = castSession?.mediaTitle?.takeIf { it.isNotBlank() }
            when {
                baseNotification == null -> DownloadNotification(
                    title = castTitle ?: "Transmitiendo a $deviceName",
                    text = if (castTitle != null) "Transmitiendo a $deviceName" else "Sesión Cast activa",
                    progress = 100,
                    multiple = false,
                    playbackOnly = true,
                )
                baseNotification.playbackOnly -> baseNotification.copy(
                    title = castTitle ?: baseNotification.title,
                    text = "Transmitiendo a $deviceName",
                )
                else -> baseNotification.copy(
                    text = "Transmitiendo a $deviceName · ${baseNotification.text}",
                )
            }
        } else {
            baseNotification
        }
        if (notification == null) {
            PlayService.stop(app)
            lastServiceUpdate = 0L
            lastServiceSent = null
            return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        // The wake and Wi-Fi locks are for data that is moving. A download with no
        // peers would otherwise keep the CPU and radio up all night for nothing.
        // Active Cast sessions always hold locks so standby/completed/local Cast
        // keeps Wi-Fi and CPU alive while the screen is off.
        val moving = lastServiceSent == null || playbackKeys.isNotEmpty() || castConnected || library.any {
            it.checking || (it.liveDownloadSpeed() ?: 0L) > 0L || (it.liveUploadSpeed() ?: 0L) > 0L
        }
        if (moving) lastTrafficAt = now
        val holdLocks = castConnected || (now - lastTrafficAt < TRANSFER_LOCK_GRACE_MS)
        val sent = listOf<Any>(
            notification.title, notification.progress, notification.text, notification.multiple,
            notification.playbackOnly, playbackStatsLine(_ui.value), holdLocks, castConnected,
        )
        // An unchanged notification is not redrawn every second, which costs the
        // system more than the app. The slow refresh restores one lost to a restart.
        val due = now - lastServiceUpdate >= if (sent == lastServiceSent) SERVICE_REFRESH_MS else 1000L
        if (force || due) {
            PlayService.start(
                app,
                notification.title,
                notification.progress,
                paused = false,
                text = notification.text,
                multiple = notification.multiple,
                playbackOnly = notification.playbackOnly,
                stats = playbackStatsLine(_ui.value),
                holdLocks = holdLocks,
                castActive = castConnected,
            )
            lastServiceUpdate = now
            lastServiceSent = sent
        }
    }

    private suspend fun awaitPlaybackPreload(id: String, fileIndex: Int, length: Long) {
        val deadline = android.os.SystemClock.elapsedRealtime() + 8_000L
        val needed = minOf(2L * 1024 * 1024, length.coerceAtLeast(0L))
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            val snapshot = withContext(io) { client.torrent(id) }
            _ui.value.library.find { it.engineId == id }?.let { entry ->
                applyStatus(snapshot, entry.key, entry.generation)
            }
            if (_ui.value.prepare?.engineId == id) {
                _ui.update { state ->
                    val draft = state.prepare
                    if (draft != null && draft.engineId == id) {
                        state.copy(prepare = draft.copy(torrent = snapshot))
                    } else {
                        state
                    }
                }
            }
            val target = snapshot.files.find { it.index == fileIndex }
            if (target != null && (target.verifiedBytes >= needed || target.progress >= 1.0)) return
            val remaining = deadline - android.os.SystemClock.elapsedRealtime()
            if (remaining <= 0L) return
            delay(minOf(400L, remaining))
        }
    }

    private suspend fun waitForEngine() {
        val ready = withContext(io) { engineHost.awaitReady() }
        val stats = if (ready) runCatching { withContext(io) { client.stats() } }.getOrNull() else null
        if (stats != null) {
            _ui.update { it.copy(engineReady = true, statusLine = "Listo", listenPort = stats.listenPort) }
            return
        }
        _ui.update {
            it.copy(
                engineReady = false,
                error = "El motor de descargas no está activo. Cierra CiniTo y ábrelo de nuevo.",
                statusLine = "Motor inactivo",
            )
        }
    }
}

internal fun parseSavedTheme(name: String?): AppTheme = when (name?.uppercase()) {
    "ANTIQUITY" -> AppTheme.ANTIQUITY
    "RETRO" -> AppTheme.RETRO
    "WADA" -> AppTheme.WADA
    else -> AppTheme.AERO
}

/** The video Play next opens after [ended], in natural episode order. */
internal fun nextVideoAfter(entry: DownloadEntry, ended: SavedFile): SavedFile? {
    val order = compareBy<SavedFile> { naturalMediaKey(it.path) }.thenBy { it.index }
    val next = entry.files
        .filter { file ->
            (file.name.isVideoName() || file.path.isVideoName()) &&
                file.index != ended.index &&
                (file.index in entry.selected || file.isVerifiedComplete) &&
                order.compare(ended, file) < 0
        }
        .minWithOrNull(order)
        ?: return null
    if (next.completedAt > 0L) return null
    return next
}

/** The episode to warm near the end of [playing] when Play next is on; null when nothing needs fetching. */
internal fun nextEpisodeToWarm(entry: DownloadEntry, playing: SavedFile, playNext: Boolean): SavedFile? {
    if (!playNext || !(playing.name.isVideoName() || playing.path.isVideoName())) return null
    return nextVideoAfter(entry, playing)?.takeIf { it.index in entry.selected && !it.isVerifiedComplete }
}

/** The engine signals readiness only after a rest with no player open; the app still checks its own state. */
private const val LOCAL_VOLUME_ACK_KEY = "localVolumeRootAck"
private const val PIN_MODE_DEFAULT_KEY = "pinModeDefault"
private const val MAX_UNDO_ACTIONS = 8
private const val HISTORY_PERSIST_INTERVAL_MS = 10_000L
private const val TRANSFER_LOCK_GRACE_MS = 180_000L
private const val SERVICE_REFRESH_MS = 60_000L
private const val NETWORK_LOSS_GRACE_MS = 3_000L
private const val STREAMING_DESTINATION_LABEL = "En vivo · 0 GB"
private const val SAVED_FOR_STREAMING_NOTICE = "Torrent guardado para ver en vivo · 0 GB"

internal fun isEntryUsedByCastSession(
    entry: DownloadEntry,
    cast: org.cinito.online.cast.CastSessionState?,
): Boolean {
    if (cast == null || !cast.isConnected) return false
    val sourceUri = cast.activeSourceUri ?: return false
    val engineId = entry.engineId
    if (engineId != null) {
        val path = runCatching { java.net.URI(sourceUri).path }.getOrNull()
        if (path == "/torrent/$engineId" || path?.startsWith("/torrent/$engineId/") == true) return true
    }
    val parsed = runCatching { java.net.URI(sourceUri) }.getOrNull()
    if (parsed?.scheme == "content" && parsed.authority == "${BuildConfig.APPLICATION_ID}.playback") {
        val firstSegment = parsed.path?.trimStart('/')?.substringBefore('/')
        if (firstSegment == entry.key) return true
    }
    return false
}

internal fun shouldDropIdleDirectPlay(
    entry: DownloadEntry,
    status: TorrentStatus,
    idleMinutes: Int,
    protectedByCast: Boolean = false,
): Boolean =
    !protectedByCast && idleMinutes > 0 && entry.directPlay && status.idleDropReady &&
        status.playbackReaders == 0 && entry.engineId == status.id && !entry.paused && !entry.controlsBusy()

/** Result of [guardDeletion]: [blocked] entries are leased by a player or served to Cast. */
internal data class DeletionGuard(val allowed: List<DownloadEntry>, val blocked: List<DownloadEntry>)

/** Splits [entries] into deletable and in-use. The session applies it to every delete path. */
internal fun guardDeletion(entries: List<DownloadEntry>, inUse: (DownloadEntry) -> Boolean): DeletionGuard {
    val (blocked, allowed) = entries.partition(inUse)
    return DeletionGuard(allowed = allowed, blocked = blocked)
}

/** «N en uso no se borraron»; null when nothing was blocked. */
internal fun inUseNotDeletedMessage(count: Int): String? = when {
    count <= 0 -> null
    count == 1 -> "1 en uso no se borró"
    else -> "$count en uso no se borraron"
}

/** What "Borrar todas las descargas" does with each entry. */
internal data class ClearAllPlan(
    /** Had progress or History: files go, the row stays as «Sin archivos». */
    val wipeKeepGhost: List<DownloadEntry>,
    /** Nothing downloaded and not in History: the row is removed, no ghost. */
    val remove: List<DownloadEntry>,
    /** Leased or served to Cast: untouched. */
    val blocked: List<DownloadEntry>,
)

internal fun planClearAll(library: List<DownloadEntry>, inUse: (DownloadEntry) -> Boolean): ClearAllPlan {
    val candidates = library.filter { !it.directPlay && !it.isDeleting }
    val guarded = guardDeletion(candidates, inUse)
    val (keep, remove) = guarded.allowed.partition(::hasDownloadProgressOrHistory)
    return ClearAllPlan(wipeKeepGhost = keep, remove = remove, blocked = guarded.blocked)
}

/** Progress worth showing after the files are gone: bytes received, or a place in History. */
internal fun hasDownloadProgressOrHistory(entry: DownloadEntry): Boolean =
    entry.lastPlayedAt != null || entry.files.any { it.progress > 0.0 || it.verifiedBytes > 0L }

/** The row left behind by "Borrar todo": no files, no error, reads «Sin archivos». */
internal fun ghostAfterClearAll(entry: DownloadEntry): DownloadEntry = entry.copy(
    files = entry.files.map { it.copy(uri = null, progress = 0.0, verifiedBytes = 0L) },
    downloadGroupUri = null,
    engineId = null,
    paused = true,
    status = null,
    error = null,
    lifecycleState = EntryLifecycleState.PAUSED,
)

/** A repaired file needs write access only while the engine still has to write into it. */
internal fun repairNeedsWrite(file: SavedFile): Boolean = !file.isVerifiedComplete

internal fun repairOpenMode(needsWrite: Boolean): String = if (needsWrite) "rw" else "r"

internal fun repairGrantFlags(needsWrite: Boolean): Int =
    if (needsWrite) Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    else Intent.FLAG_GRANT_READ_URI_PERMISSION
