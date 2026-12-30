package webtor.app

import android.app.Activity
import android.app.Application
import android.net.ConnectivityManager
import android.os.Build
import android.util.Log
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.cinito.online.BuildConfig
import org.cinito.online.cast.CastDevice
import org.cinito.online.cast.CastManager
import org.cinito.online.di.AppContainer
import org.cinito.online.diagnostics.DeviceFingerprint
import org.cinito.online.diagnostics.DiagLevel
import org.cinito.online.diagnostics.DiagSubsystem
import org.cinito.online.diagnostics.DiagnosticsService
import org.cinito.online.metadata.AudioTrackProbeRepository
import org.cinito.online.metadata.MetadataRepository
import org.cinito.online.network.HardenedNetworkClient
import org.cinito.online.network.NetworkSafety
import org.cinito.online.search.SearchService
import org.cinito.online.search.TorznabConfigStore
import org.cinito.online.settings.AppSettingsRepository
import webtor.app.local.LocalVideoStateStore
import webtor.core.EngineClient
import java.lang.ref.WeakReference

class WebtorApp : Application(), SingletonImageLoader.Factory {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val playbackLeases: PlaybackLeases = PlaybackLeases {
        if (::container.isInitialized) {
            session.refreshTransferNotification()
            session.onPlaybackLeasesChanged(playbackLeases.activeKeys())
        }
    }
    val httpPlaybackLease = HttpPlaybackLease(playbackLeases)
    private var networkMonitor: NetworkMonitor? = null

    private val _networkSnapshotState = MutableStateFlow(NetworkSnapshot())
    val networkSnapshotState: StateFlow<NetworkSnapshot> = _networkSnapshotState.asStateFlow()

    @Volatile
    var latestNetworkSnapshot: NetworkSnapshot = NetworkSnapshot()
        private set

    fun isAppNetworkAllowed(host: String? = null): Boolean {
        if (!host.isNullOrBlank() && NetworkSafety.isCleartextPermittedHost(host)) {
            return true
        }
        val snap = latestNetworkSnapshot
        if (!snap.connected) return false
        val prefs = if (::container.isInitialized) appSettings.preferences.value else null
        val allowMobile = prefs?.allowMobileData ?: false
        val policy = if (::container.isInitialized) {
            session.ui.value.networkPolicy
        } else if (allowMobile) {
            TransferNetworkPolicy.ANY
        } else {
            TransferNetworkPolicy.WIFI_ONLY
        }
        val effectivePolicy = if (!allowMobile && policy == TransferNetworkPolicy.ANY) {
            TransferNetworkPolicy.WIFI_ONLY
        } else {
            policy
        }
        return transferAllowed(effectivePolicy, snap.connected, snap.wifi, snap.metered)
    }

    fun setAllowMobileDataEnabled(allow: Boolean) {
        appSettings.setAllowMobileData(allow)
        val targetPolicy = if (allow) TransferNetworkPolicy.ANY else TransferNetworkPolicy.WIFI_ONLY
        if (::container.isInitialized) {
            session.setNetworkPolicy(targetPolicy)
        }
    }

    /** Ajustes › «Incluir versiones fijadas en la copia de seguridad». Moves the stored pins to the matching file. */
    fun setBackupPinsEnabled(enabled: Boolean) {
        appSettings.setBackupPinsEnabled(enabled)
        if (::container.isInitialized) {
            runCatching { pinnedStore.applyBackupPreference() }
                .onFailure {
                    Log.w(EngineHost.TAG, "Could not move pinned versions between backup files", it)
                    diagnosticsService.recordException(
                        DiagSubsystem.LIBRARY,
                        "backup_pins",
                        "Could not move pinned versions between backup files",
                        it,
                        mapOf("enabled" to enabled.toString()),
                    )
                }
        }
    }

    fun setTransferNetworkPolicySynced(policy: TransferNetworkPolicy) {
        if (::container.isInitialized) {
            appSettings.setAllowMobileData(policy == TransferNetworkPolicy.ANY)
            session.setNetworkPolicy(policy)
        }
    }

    lateinit var container: AppContainer
        private set

    val engine: EngineHost get() = container.engine
    val engineClient: EngineClient get() = container.engineClient
    val session: LibrarySession get() = container.session

    /** Pinned versions (magnets). Backup membership follows `AppPreferences.backupPinsEnabled`. */
    val pinnedStore: PinnedSourceStore get() = container.pinnedStore

    /** Persisted facts about videos found in the user's folder (position, watched, hidden). Never backed up. */
    val localStateStore: LocalVideoStateStore get() = container.localStateStore
    val thumbnails: ThumbnailRepository get() = container.thumbnails

    val appSettings: AppSettingsRepository get() = container.appSettings
    val networkClient: HardenedNetworkClient get() = container.networkClient
    val metadataRepository: MetadataRepository get() = container.metadataRepository
    val torznabStore: TorznabConfigStore get() = container.torznabStore
    val searchService: SearchService get() = container.searchService
    val castManager: CastManager get() = container.castManager
    val diagnosticsService: DiagnosticsService get() = container.diagnosticsService
    val audioProbeRepository: AudioTrackProbeRepository get() = container.audioProbeRepository

    fun exportBetaDiagnosticsJson(): String {
        val castState = if (::container.isInitialized) castManager.session.value else null
        fun CastDevice.toFingerprint() = DeviceFingerprint(
            id = id,
            name = name,
            protocol = protocol.name,
            host = host,
            port = port,
            model = model,
            manufacturer = vendor.name,
            extra = buildMap {
                put("hasDlna", hasDlna.toString())
                put("hasSsap", hasSsap.toString())
                put("hasCiniToTvApp", hasCiniToTvApp.toString())
            },
        )
        val exported = diagnosticsService.exportJson(
            appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            androidSdk = Build.VERSION.SDK_INT,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            activeCastDevice = castState?.connectedDevice?.toFingerprint(),
            discoveredDevices = castState?.devices.orEmpty().map { it.toFingerprint() },
        )
        runCatching {
            val outFile = cacheDir.resolve("diagnostics/latest_export.json")
            outFile.parentFile?.mkdirs()
            outFile.writeText(exported)
        }
        return exported
    }

    @Volatile private var activityRef: WeakReference<Activity>? = null

    fun setCurrentActivity(activity: Activity) {
        activityRef = WeakReference(activity)
    }

    fun clearCurrentActivity(activity: Activity) {
        if (activityRef?.get() === activity) activityRef = null
    }

    fun currentActivity(): Activity? = activityRef?.get()

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(
            appContext = this,
            playbackLeases = playbackLeases,
            isNetworkAllowed = { host -> isAppNetworkAllowed(host) },
        )
        installCrashDiagnosticsHandler()
        engine.start()
        session.start()
        observeCastForService()
        val cm = getSystemService(ConnectivityManager::class.java)
        networkMonitor = NetworkMonitor(cm) { snapshot ->
            latestNetworkSnapshot = snapshot
            _networkSnapshotState.value = snapshot
            session.updateNetworkState(snapshot)
        }
        runCatching { networkMonitor!!.start() }
            .onFailure {
                Log.e(EngineHost.TAG, "Could not monitor network changes", it)
                diagnosticsService.recordException(
                    DiagSubsystem.APP,
                    "network_monitor",
                    "Could not monitor network changes",
                    it,
                )
            }
    }

    private fun installCrashDiagnosticsHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                diagnosticsService.recordException(
                    subsystem = DiagSubsystem.APP,
                    area = "uncaught_crash",
                    message = "Uncaught exception on thread ${thread.name}",
                    throwable = throwable,
                    fields = mapOf("thread" to thread.name),
                )
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun observeCastForService() {
        appScope.launch {
            data class CastServiceKey(
                val isConnected: Boolean,
                val deviceName: String?,
                val activeSourceUri: String?,
                val mediaTitle: String,
            )
            var previous: CastServiceKey? = null
            castManager.session.collect { cast ->
                val current = CastServiceKey(
                    isConnected = cast.isConnected,
                    deviceName = cast.connectedDevice?.name,
                    activeSourceUri = cast.activeSourceUri,
                    mediaTitle = cast.mediaTitle,
                )
                if (current != previous) {
                    val shouldNotify = previous != null || current.isConnected
                    previous = current
                    if (shouldNotify) {
                        session.refreshTransferNotification()
                    }
                }
            }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { networkClient.okHttpClient }))
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("poster_cache"))
                    .maxSizeBytes(96L * 1024L * 1024L)
                    .build()
            }
            .crossfade(true)
            .build()
    }
}
