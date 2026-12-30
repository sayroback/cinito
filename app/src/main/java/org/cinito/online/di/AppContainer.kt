package org.cinito.online.di

import android.app.Application
import android.util.Log
import android.view.accessibility.AccessibilityManager
import org.cinito.online.cast.CastLog
import org.cinito.online.cast.CastManager
import org.cinito.online.diagnostics.DiagnosticsService
import org.cinito.online.metadata.AudioTrackProbeRepository
import org.cinito.online.metadata.MetadataRepository
import org.cinito.online.network.HardenedNetworkClient
import org.cinito.online.security.KeystoreSecretStorage
import org.cinito.online.search.SearchCategory
import org.cinito.online.search.SearchService
import org.cinito.online.search.SearchTitleResolution
import org.cinito.online.search.TorznabConfigStore
import org.cinito.online.settings.AppSettingsRepository
import org.cinito.online.settings.SharedPrefsStorage
import webtor.app.EngineHost
import webtor.app.LibrarySession
import webtor.app.PinnedSourceStore
import webtor.app.PlaybackLeases
import webtor.app.ThumbnailRepository
import webtor.app.TransferNetworkPolicy
import webtor.app.exitGraceMs
import webtor.app.local.LocalVideoStateStore
import webtor.core.EngineClient

/**
 * Explicit, acyclic service container owning the core application graph.
 * Replaces ad-hoc `lateinit var` wiring in [webtor.app.WebtorApp] so services remain
 * cohesive, ordered, and easier to maintain and test.
 */
class AppContainer(
    appContext: Application,
    playbackLeases: PlaybackLeases,
    isNetworkAllowed: (String?) -> Boolean,
) {
    val diagnosticsService: DiagnosticsService = DiagnosticsService(
        storageDir = appContext.cacheDir.resolve("diagnostics"),
    ).also { diag ->
        CastLog.diagnosticsSink = diag::record
    }

    private val secretStorage = KeystoreSecretStorage(appContext)
    val appSettings: AppSettingsRepository = AppSettingsRepository(
        SharedPrefsStorage(appContext),
        secretStorage,
    )

    private val initialPrefs = appSettings.preferences.value

    val networkClient: HardenedNetworkClient = HardenedNetworkClient(
        initialDoh = initialPrefs.dohProvider,
        initialNetworkGate = isNetworkAllowed,
    )

    val metadataRepository: MetadataRepository = MetadataRepository(
        network = networkClient,
        cacheDir = appContext.cacheDir.resolve("metadata_cache"),
    ).apply {
        lookupEnabled = initialPrefs.metadataLookupEnabled
        catalogRegion = initialPrefs.catalogRegion
        tmdbApiKey = appSettings.getTmdbApiKey()
        canUseNetwork = { isNetworkAllowed(null) }
    }

    val torznabStore: TorznabConfigStore = TorznabConfigStore(secretStorage)

    val searchService: SearchService = SearchService(
        network = networkClient,
        titleResolver = { query, category ->
            val typeHint = when (category) {
                SearchCategory.Movies -> "movie"
                SearchCategory.Series -> "series"
                else -> null
            }
            metadataRepository.resolveSearchQuery(query, typeHint)?.let { meta ->
                SearchTitleResolution(
                    displayTitle = meta.title,
                    originalTitle = meta.originalTitle,
                    year = meta.year,
                    imdbId = meta.id.takeIf { it.startsWith("tt") },
                    mediaType = meta.type,
                )
            }
        },
    )

    val engine: EngineHost = EngineHost(appContext)
    val engineClient: EngineClient = EngineClient(engine)

    val pinnedStore: PinnedSourceStore = PinnedSourceStore(appContext) {
        appSettings.preferences.value.backupPinsEnabled
    }.also { store ->
        runCatching { store.applyBackupPreference() }
            .onFailure { Log.w(EngineHost.TAG, "Could not apply the pinned versions backup preference", it) }
    }

    val localStateStore: LocalVideoStateStore = LocalVideoStateStore(appContext)

    val session: LibrarySession = LibrarySession(
        appContext,
        engineClient,
        engine,
        pinnedStore,
        localStateStore,
    ).also { libSession ->
        libSession.exitGraceMsProvider = {
            val touchExploration = appContext.getSystemService(AccessibilityManager::class.java)
                ?.isTouchExplorationEnabled == true
            exitGraceMs(touchExploration)
        }
        if (!initialPrefs.allowMobileData && libSession.ui.value.networkPolicy == TransferNetworkPolicy.ANY) {
            libSession.setNetworkPolicy(TransferNetworkPolicy.WIFI_ONLY)
        } else if (initialPrefs.allowMobileData && libSession.ui.value.networkPolicy == TransferNetworkPolicy.WIFI_ONLY) {
            appSettings.setAllowMobileData(false)
        }
    }

    val audioProbeRepository: AudioTrackProbeRepository = AudioTrackProbeRepository.createDefault(
        appContext = appContext,
        engine = engine,
        engineClient = engineClient,
        activeInfoHashesProvider = {
            session.ui.value.library
                .mapNotNull { AudioTrackProbeRepository.extractEntryInfoHash(it) }
                .map { it.lowercase() }
                .toSet()
        },
        canUseNetwork = { isNetworkAllowed(null) },
    )

    val thumbnails: ThumbnailRepository = ThumbnailRepository(appContext, engine)

    val castManager: CastManager = CastManager(
        context = appContext,
        networkClient = networkClient,
        playbackLeases = playbackLeases,
        onProgressBookmark = { bookmarkUri, posMs, durMs ->
            session.recordPlaybackPosition(bookmarkUri, posMs, durMs, allowAutoNext = false)
        },
    )
}
