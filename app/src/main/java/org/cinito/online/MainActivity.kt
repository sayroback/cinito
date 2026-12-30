package org.cinito.online

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.accessibility.AccessibilityManager
import android.graphics.drawable.Icon as AndroidIcon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Rational
import androidx.annotation.RequiresApi
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.rememberUpdatedState
import org.cinito.online.search.TvCodecProfile
import org.cinito.online.cast.CastDevice
import org.cinito.online.cast.CastLog
import org.cinito.online.cast.CastMediaBuildRequest
import org.cinito.online.cast.CastMediaSource
import org.cinito.online.cast.CastRoutingHelper
import org.cinito.online.cast.CastSessionState
import org.cinito.online.cast.TrackCatalog
import org.cinito.online.metadata.AudioTrackProbeRepository
import org.cinito.online.metadata.EnginePreviewByteSource
import org.cinito.online.metadata.MediaContainerProbe
import org.cinito.online.metadata.AudioLanguageTag
import org.cinito.online.metadata.MediaKind
import org.cinito.online.metadata.MediaMetadata
import org.cinito.online.metadata.MediaTitleParser
import org.cinito.online.player.CinemaPlaybackRequest
import org.cinito.online.player.CinemaPlayerController
import org.cinito.online.player.CinemaPlayerState
import org.cinito.online.player.CinemaPlayerUiLogic
import org.cinito.online.player.SubtitleSource
import org.cinito.online.search.SearchCategory
import org.cinito.online.search.SearchLanguageFilter
import org.cinito.online.search.SearchUtils
import org.cinito.online.search.SwarmDiagnosticsCoordinator
import org.cinito.online.search.TorrentSearchResult
import org.cinito.online.settings.AppPreferences
import org.cinito.online.settings.SubtitleStyleConfig
import org.cinito.online.ui.discover.DiscoverScreen
import org.cinito.online.ui.explore.CatalogDetailsScreen
import org.cinito.online.ui.explore.ChooseFilesOverlay
import org.cinito.online.ui.explore.ExploreCoordinator
import org.cinito.online.ui.explore.QuickStreamSheet
import org.cinito.online.ui.library.GalleryLibraryScreen
import org.cinito.online.ui.library.LibraryGalleryBuilder
import org.cinito.online.ui.library.LibrarySection
import org.cinito.online.ui.library.LocalItemCallbacks
import org.cinito.online.ui.library.LocalShelfState
import org.cinito.online.ui.library.LibrarySeeAllScreen
import org.cinito.online.ui.library.MediaDetailsScreen
import org.cinito.online.player.EpisodeFileResolver
import org.cinito.online.player.PlaybackSessionHelpers
import org.cinito.online.ui.player.CastDeviceSheetContent
import org.cinito.online.ui.player.CastMiniControlBar
import org.cinito.online.ui.player.CastRemoteOverlay
import org.cinito.online.ui.player.CinemaPlayerScreen
import org.cinito.online.ui.player.remote.CastDiscoveryEffect
import org.cinito.online.ui.player.remote.CastMediaOverlayState
import org.cinito.online.ui.player.remote.CastUiActions
import org.cinito.online.ui.search.SearchScreen
import org.cinito.online.ui.settings.CineSettingsScreen
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CiniToTheme
import webtor.app.AddSheet
import webtor.app.ClearAllDialog
import webtor.app.DeleteDialog
import webtor.app.CopyChoice
import webtor.app.DuplicateOption
import webtor.app.buildDuplicateOptions
import webtor.app.DownloadEntry
import webtor.app.ExitReason
import webtor.app.LibraryFilter
import webtor.app.LibraryNotice
import webtor.app.LibraryNotices
import webtor.app.UNDO_ACCESSIBLE_DURATION_MS
import webtor.app.PrimaryKind
import webtor.app.local.LocalItem
import webtor.app.local.metadataEligibleEntries
import webtor.app.repairGrantFlags
import webtor.app.repairNeedsWrite
import webtor.app.LibraryMediaRef
import webtor.app.LibrarySession
import webtor.app.LibrarySort
import webtor.app.PlaybackItem
import webtor.app.PlaybackProvider
import webtor.app.PinScope
import webtor.app.PinnedSource
import webtor.app.PrepareMode
import webtor.app.PrepareScreen
import webtor.app.SavedTitle
import webtor.app.SavedTitleStore
import webtor.app.Screen
import webtor.app.SettingsScreen
import webtor.app.TorrentFilesScreen
import webtor.app.UiEvent
import webtor.app.UiState
import webtor.app.pinFor
import webtor.app.WebtorApp
import org.cinito.online.ui.explore.pinFromResult
import org.cinito.online.ui.explore.releaseInfoHash
import org.cinito.online.ui.explore.releaseTitleKey
import webtor.app.DownloadShelfState
import webtor.app.applyFilter
import webtor.app.downloadRows
import webtor.app.downloadShelfState
import webtor.app.resumeFile
import webtor.app.externalPlaybackQualifies
import webtor.app.extractQuality
import webtor.app.extractTorrentLink
import webtor.app.normalizePin
import webtor.app.filterLibrary
import webtor.app.findMatchingEpisodeFileIndex
import webtor.app.formatBytes
import webtor.app.hasMultipleVideos
import webtor.app.historyRows
import webtor.app.infoHashFromMagnet
import webtor.app.isAdultEntry
import webtor.app.isTorrentFileSource
import webtor.app.isVideoName
import webtor.app.mimeFor
import webtor.app.myList
import webtor.app.SAVED_TITLE_BT_PREFIX
import webtor.app.SavedKind
import webtor.app.savedTitleKey
import webtor.app.savedTorrentKey
import webtor.app.titleKey
import webtor.app.playbackFiles
import webtor.app.prefetchStatus
import webtor.app.returnedPlaybackUri
import webtor.app.stableLibrarySort
import webtor.app.torrentFileName

private enum class MainTab(val label: String) {
    Library("Biblioteca"),
    Discover("Descubrir"),
    Search("Buscar"),
    Settings("Ajustes"),
}

class CineViewModel(application: Application) : AndroidViewModel(application) {
    val app: WebtorApp = application as WebtorApp
    val session: LibrarySession = app.session

    private val _activeEvent = MutableStateFlow<UiEvent.OpenContent?>(null)
    val activePlaybackEvent: StateFlow<UiEvent.OpenContent?> = _activeEvent.asStateFlow()

    private val _playerMinimized = MutableStateFlow(false)
    val playerMinimized: StateFlow<Boolean> = _playerMinimized.asStateFlow()

    private val _libraryMetadata = MutableStateFlow<Map<String, MediaMetadata>>(emptyMap())
    val libraryMetadata: StateFlow<Map<String, MediaMetadata>> = _libraryMetadata.asStateFlow()
    /** «Transmitir a TV» tapped with no TV connected: play it as soon as one connects (≤ 60 s). */
    data class PendingCast(val entry: DownloadEntry, val fileIndex: Int?, val requestedAt: Long)

    private val _pendingCast = MutableStateFlow<PendingCast?>(null)
    val pendingCast: StateFlow<PendingCast?> = _pendingCast.asStateFlow()

    fun requestPendingCast(entry: DownloadEntry, fileIndex: Int?) {
        _pendingCast.value = PendingCast(entry, fileIndex, System.currentTimeMillis())
    }

    fun clearPendingCast() {
        _pendingCast.value = null
    }

    private val _infoMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val infoMessages: SharedFlow<String> = _infoMessages.asSharedFlow()

    /** Plain Snackbar line (no action) from outside composition. */
    fun postInfo(text: String) {
        _infoMessages.tryEmit(text)
    }

    /**
     * «Buscar datos» of a folder video. Explicit user action, so its name may be looked up
     * (the automatic enrichment never sends folder names: R-SEC-9). Stores title/year only.
     */
    fun searchLocalData(item: LocalItem) {
        if (!app.appSettings.preferences.value.metadataLookupEnabled) {
            _infoMessages.tryEmit(app.getString(R.string.library_find_data_disabled))
            return
        }
        viewModelScope.launch {
            _infoMessages.tryEmit(app.getString(R.string.library_find_data_searching))
            val parsed = MediaTitleParser.parse(item.name)
            val resolved = app.metadataRepository.resolveForParsedTitle(parsed)
            if (resolved == null) {
                _infoMessages.tryEmit(app.getString(R.string.library_find_data_none))
            } else {
                session.attachMedia(
                    item.key,
                    resolved.toLibraryMediaRef(
                        season = parsed.season ?: item.season,
                        episode = parsed.episode ?: item.episode,
                    ),
                )
                _infoMessages.tryEmit(app.getString(R.string.library_find_data_done))
            }
        }
    }

    private val _openTvRemoteRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val openTvRemoteRequests: SharedFlow<Unit> = _openTvRemoteRequests.asSharedFlow()
    private var castEpisodeSwitchJob: kotlinx.coroutines.Job? = null

    private val previewProbeExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "swarm-preview-probe").apply { isDaemon = true }
    }

    private val swarmDiagnostics: SwarmDiagnosticsCoordinator = SwarmDiagnosticsCoordinator(
        engineClient = app.engineClient,
        activeEngineIdByHash = { hash ->
            val uiSnap = app.session.ui.value
            val inLibrary = uiSnap.library.firstOrNull { entry ->
                entry.key.equals(hash, ignoreCase = true) ||
                    entry.status?.infoHash?.equals(hash, ignoreCase = true) == true
            }?.engineId
            inLibrary ?: uiSnap.prepare?.takeIf { draft ->
                infoHashFromMagnet(draft.source).equals(hash, ignoreCase = true) ||
                    draft.torrent?.infoHash?.equals(hash, ignoreCase = true) == true
            }?.engineId
        },
        containerProbeFn = { engineId, fileIndex, fileLength ->
            withTimeoutOrNull(2_500L) {
                suspendCancellableCoroutine { cont ->
                    val source = EnginePreviewByteSource(app.engine, engineId, fileIndex, fileLength)
                    val closed = java.util.concurrent.atomic.AtomicBoolean(false)
                    val closeSource = {
                        if (closed.compareAndSet(false, true)) {
                            runCatching { source.close() }
                        }
                    }
                    val future = previewProbeExecutor.submit {
                        val probed = try {
                            if (source.isOpen) {
                                // Diferido = desconocido: no debe penalizar el ítem como "no faststart".
                                MediaContainerProbe.probe(source)?.takeUnless { it.isDeferred }
                            } else {
                                null
                            }
                        } finally {
                            closeSource()
                        }
                        if (cont.isActive) {
                            cont.resumeWith(Result.success(probed))
                        }
                    }
                    cont.invokeOnCancellation {
                        closeSource()
                        future.cancel(true)
                    }
                }
            }
        },
        canUseNetwork = { app.isAppNetworkAllowed(null) },
    )

    val explore: ExploreCoordinator = ExploreCoordinator(
        scope = viewModelScope,
        metadataRepository = app.metadataRepository,
        searchService = app.searchService,
        preferencesFlow = app.appSettings.preferences,
        torznabFlow = app.torznabStore.configs,
        onRecordRecentSearch = app.appSettings::addRecentSearchQuery,
        udpScraper = org.cinito.online.search.UdpTrackerScraper(
            dnsResolver = { host ->
                app.networkClient.lookupHost(host).firstOrNull() ?: java.net.InetAddress.getByName(host)
            },
            canUseNetwork = { app.isAppNetworkAllowed(null) },
        ),
        swarmDiagnostics = swarmDiagnostics,
        canAutoActiveProbe = {
            val net = app.latestNetworkSnapshot
            app.isAppNetworkAllowed(null) && net.wifi && !net.metered && !app.session.ui.value.batteryPaused
        },
    )

    val playerController: CinemaPlayerController = CinemaPlayerController(
        context = application,
        onProgressBookmark = { mediaUri, posMs, durMs ->
            val current = _activeEvent.value
            val bookmarkUri = current?.bookmarkUris?.get(mediaUri) ?: mediaUri
            session.recordPlaybackPosition(bookmarkUri, posMs, durMs, allowAutoNext = false)
        },
    )

    fun startIntegratedPlayback(event: UiEvent.OpenContent) {
        if (app.castManager.session.value.isConnected) {
            castEventToConnectedTv(event, openRemote = true)
            return
        }
        _playerMinimized.value = false
        _activeEvent.value?.let { previous ->
            app.httpPlaybackLease.finish(previous.uri)
            session.finishPlayback(previous.bookmarkUris[previous.uri] ?: previous.uri)
        }
        _activeEvent.value = event
        event.playbackLeaseKey?.let { app.httpPlaybackLease.begin(event.uri, it) }
        playerController.load(
            request = CinemaPlaybackRequest(
                mediaUri = event.uri,
                title = event.name,
                mimeType = event.mime,
                playlist = event.playlist,
                sidecarSubtitles = event.subtitles,
                startPositionMs = event.positionMs,
                playbackLeaseKey = event.playbackLeaseKey,
            ),
            prefs = app.appSettings.preferences.value,
        )
    }

    fun castEventToConnectedTv(
        event: UiEvent.OpenContent,
        explicitDevice: CastDevice? = null,
        openRemote: Boolean = false,
        overridePositionMs: Long? = null,
        overrideDurationMs: Long? = null,
        overrideSubtitleStyle: SubtitleStyleConfig? = null,
    ) {
        val castSnapshot = app.castManager.session.value
        val dev = explicitDevice ?: castSnapshot.connectedDevice ?: run {
            CastLog.w("CineViewModel", "castEventToConnectedTv ignored: no target TV connected")
            return
        }
        castEpisodeSwitchJob?.cancel()
        castEpisodeSwitchJob = null

        playerController.pause()
        _playerMinimized.value = true
        _activeEvent.value?.let { previous ->
            if (previous.uri != event.uri) {
                app.httpPlaybackLease.finish(previous.uri)
                session.finishPlayback(previous.bookmarkUris[previous.uri] ?: previous.uri)
            }
        }
        _activeEvent.value = event
        event.playbackLeaseKey?.let { app.httpPlaybackLease.begin(event.uri, it) }

        val activeEntry = findMatchingEntry(session.ui.value.libraryWithLocals(), event)
        val playlistIdx = event.playlist.indexOfFirst { it.uri == event.uri }.takeIf { it >= 0 } ?: 0
        val prevPlayerState = playerController.state.value
        playerController.syncCastEpisodeState(
            title = event.name,
            mediaUri = event.uri,
            playlist = event.playlist,
            currentPlaylistIndex = playlistIdx,
            sidecarSubtitles = event.subtitles,
        )

        val prefs = app.appSettings.preferences.value
        val media = CastRoutingHelper.buildMediaSourceForPlayback(
            CastMediaBuildRequest(
                probeRepo = app.audioProbeRepository,
                entry = activeEntry,
                title = event.name,
                sourceUri = event.uri,
                mimeType = mimeFor(event.name).ifBlank { event.mime.ifBlank { "video/mp4" } },
                positionMs = overridePositionMs ?: event.positionMs,
                durationMs = overrideDurationMs ?: 0L,
                sidecarSubtitles = event.subtitles,
                playerState = prevPlayerState,
                castSnapshot = castSnapshot,
                targetDevice = dev,
                preferredAudioLanguage = prefs.preferredAudioLanguage,
                prioritizeLatino = prefs.searchLanguageFilter == SearchLanguageFilter.PrioritizeLatino,
                playlist = event.playlist,
                currentPlaylistIndex = playlistIdx,
                subtitleStyle = overrideSubtitleStyle ?: prefs.subtitleStyle,
                leaseKey = event.playbackLeaseKey,
                bookmarkUri = event.bookmarkUris[event.uri] ?: event.uri,
            ),
        )
        app.castManager.castMedia(device = dev, media = media)
        if (openRemote) {
            _openTvRemoteRequests.tryEmit(Unit)
        }
    }

    fun updateSubtitleStyle(style: SubtitleStyleConfig) {
        app.appSettings.updateSubtitleStyle(style)
        playerController.updateSubtitleStyle(style)
        app.castManager.updateSubtitleStyle(style)
    }

    fun attachLocalSubtitle(uri: Uri, name: String) {
        val item = PlaybackItem(uri = uri.toString(), name = name)
        _activeEvent.update { current ->
            if (current == null) current
            else current.copy(subtitles = PlaybackSessionHelpers.withAttachedSubtitle(current.subtitles, item))
        }
        if (app.castManager.session.value.isConnected) {
            app.castManager.addLocalSubtitle(item)
        } else {
            playerController.attachLocalSubtitle(uri, name)
        }
    }

    fun stopTvPlaybackOnly() {
        app.castManager.stopPlaybackKeepConnection()
        closeIntegratedPlayback(reportLocalPlayer = false)
    }

    fun disconnectTvAndClearPlayback() {
        app.castManager.disconnectDevice()
        closeIntegratedPlayback(reportLocalPlayer = false)
    }

    fun switchActiveCastToPhone(prefs: AppPreferences) {
        val current = _activeEvent.value ?: run {
            CastLog.w("CineViewModel", "switchActiveCastToPhone ignored: no active playback event")
            return
        }
        val resumePos = app.castManager.disconnectDevice()
        _playerMinimized.value = false
        playerController.load(
            request = CinemaPlaybackRequest(
                mediaUri = current.uri,
                title = current.name,
                mimeType = current.mime,
                playlist = current.playlist,
                sidecarSubtitles = current.subtitles,
                startPositionMs = resumePos,
                playbackLeaseKey = current.playbackLeaseKey,
            ),
            prefs = prefs,
        )
    }

    fun minimizePlayer() {
        _playerMinimized.value = true
    }

    fun restorePlayer() {
        _playerMinimized.value = false
    }

    fun switchPlaylistIndex(index: Int, activeEntry: DownloadEntry?) {
        val currentEvent = _activeEvent.value ?: run {
            android.util.Log.w("CineViewModel", "switchPlaylistIndex($index) ignored: no active event")
            return
        }
        val item = currentEvent.playlist.getOrNull(index) ?: run {
            android.util.Log.w("CineViewModel", "switchPlaylistIndex($index) ignored: out of bounds (size=${currentEvent.playlist.size})")
            return
        }
        val matchedFile = EpisodeFileResolver.findFile(activeEntry, item, currentEvent.bookmarkUris)

        if (activeEntry != null && matchedFile != null) {
            // Re-enter via LibrarySession.play so engine file_only priority, next-episode prewarm,
            // HTTP lease, subtitles, and bookmark URIs all transition atomically to the new episode.
            session.play(activeEntry, matchedFile.index)
            return
        }

        val targetMime = mimeFor(item.name)
        val sidecarSubs = if (activeEntry != null && matchedFile != null) {
            playbackFiles(activeEntry, matchedFile).subtitles.map { sub ->
                PlaybackItem(PlaybackProvider.uriFor(activeEntry, sub).toString(), sub.name)
            }
        } else emptyList()
        currentEvent.playbackLeaseKey?.let { app.httpPlaybackLease.begin(item.uri, it) }
        playerController.playPlaylistItem(
            index = index,
            sidecarProvider = { sidecarSubs },
            prefs = app.appSettings.preferences.value,
            startPositionMsProvider = { matchedFile?.playbackPositionMs ?: 0L },
            mimeTypeProvider = { targetMime },
        )
        _activeEvent.value = currentEvent.copy(
            uri = item.uri,
            mime = targetMime,
            name = item.name,
            subtitles = sidecarSubs,
            positionMs = matchedFile?.playbackPositionMs ?: 0L,
        )
    }

    fun castPlaylistIndex(
        index: Int,
        activeEntry: DownloadEntry?,
        subtitleStyle: SubtitleStyleConfig,
    ) {
        val dev = app.castManager.session.value.connectedDevice ?: run {
            CastLog.w("CineViewModel", "castPlaylistIndex($index) ignored: no connected TV")
            return
        }
        val currentEvent = _activeEvent.value
        val playlist = currentEvent?.playlist ?: app.castManager.session.value.playlist
        val item = playlist.getOrNull(index) ?: run {
            CastLog.w("CineViewModel", "castPlaylistIndex($index) ignored: out of bounds (size=${playlist.size})")
            return
        }
        val targetBookmarkUri = currentEvent?.bookmarkUris?.get(item.uri) ?: item.uri
        val matchedFile = EpisodeFileResolver.findFile(activeEntry, item, currentEvent?.bookmarkUris.orEmpty())

        castEpisodeSwitchJob?.cancel()
        castEpisodeSwitchJob = viewModelScope.launch {
            val resolvedEvent: UiEvent.OpenContent? = if (activeEntry != null && matchedFile != null) {
                session.prepareEpisodeForCast(activeEntry, matchedFile.index) ?: run {
                    CastLog.w("CineViewModel", "castPlaylistIndex($index) aborted: prepareEpisodeForCast returned null for ${matchedFile.name}")
                    if (session.ui.value.error == null) {
                        postInfo("No se pudo preparar el episodio para enviar al TV.")
                    }
                    return@launch
                }
            } else null

            val resolvedUri = resolvedEvent?.uri ?: item.uri
            val resolvedTitle = resolvedEvent?.name ?: item.name
            val resolvedMime = mimeFor(resolvedTitle).ifBlank { resolvedEvent?.mime ?: "video/mp4" }
            val resolvedPlaylist = resolvedEvent?.playlist ?: playlist
            val resolvedSubs = resolvedEvent?.subtitles ?: emptyList()
            val startPosMs = resolvedEvent?.positionMs ?: (matchedFile?.playbackPositionMs ?: 0L)
            val leaseKey = resolvedEvent?.playbackLeaseKey ?: currentEvent?.playbackLeaseKey ?: activeEntry?.key
            val bookmarkUri = resolvedEvent?.bookmarkUris?.get(resolvedUri) ?: targetBookmarkUri

            if (currentEvent != null && currentEvent.uri != resolvedUri) {
                app.httpPlaybackLease.finish(currentEvent.uri)
            }
            leaseKey?.let { app.httpPlaybackLease.begin(resolvedUri, it) }

            val nextActiveEvent = resolvedEvent ?: currentEvent?.copy(
                uri = resolvedUri,
                mime = resolvedMime,
                name = resolvedTitle,
                subtitles = resolvedSubs,
                positionMs = startPosMs,
            )
            if (nextActiveEvent != null) {
                _activeEvent.value = nextActiveEvent
            }

            val prevPlayerState = playerController.state.value
            playerController.syncCastEpisodeState(
                title = resolvedTitle,
                mediaUri = resolvedUri,
                playlist = resolvedPlaylist,
                currentPlaylistIndex = index,
                sidecarSubtitles = resolvedSubs,
            )

            val prefs = app.appSettings.preferences.value
            val castSnapshot = app.castManager.session.value
            app.castManager.castMedia(
                device = dev,
                media = CastRoutingHelper.buildMediaSourceForPlayback(
                    CastMediaBuildRequest(
                        probeRepo = app.audioProbeRepository,
                        entry = activeEntry,
                        title = resolvedTitle,
                        sourceUri = resolvedUri,
                        mimeType = resolvedMime,
                        positionMs = startPosMs,
                        durationMs = 0L,
                        sidecarSubtitles = resolvedSubs,
                        playerState = prevPlayerState,
                        castSnapshot = castSnapshot,
                        targetDevice = dev,
                        preferredAudioLanguage = prefs.preferredAudioLanguage,
                        prioritizeLatino = prefs.searchLanguageFilter == SearchLanguageFilter.PrioritizeLatino,
                        playlist = resolvedPlaylist,
                        currentPlaylistIndex = index,
                        subtitleStyle = subtitleStyle,
                        leaseKey = leaseKey,
                        bookmarkUri = bookmarkUri,
                    ),
                ),
            )
        }
    }

    fun closeIntegratedPlayback(reportLocalPlayer: Boolean = true) {
        castEpisodeSwitchJob?.cancel()
        castEpisodeSwitchJob = null
        val current = _activeEvent.value ?: return
        val playerState = playerController.state.value
        val castError = app.castManager.session.value.errorMessage
        val exitReason = when {
            playerState.errorMessage != null -> ExitReason.PLAYER_ERROR
            !reportLocalPlayer && !castError.isNullOrBlank() -> ExitReason.CAST_ERROR
            playerState.isBuffering -> ExitReason.STALL
            else -> ExitReason.USER
        }
        if (reportLocalPlayer) {
            playerController.stopAndReport()
        } else {
            playerController.stopWithoutReporting()
        }
        app.httpPlaybackLease.finish(current.uri)
        session.finishPlayback(current.bookmarkUris[current.uri] ?: current.uri, exitReason)
        _playerMinimized.value = false
        _activeEvent.value = null
    }

    fun enrichLibraryMetadata(entries: List<DownloadEntry>, enabled: Boolean) {
        if (!enabled) return
        viewModelScope.launch {
            val eligible = entries
                .filter { !webtor.app.isTorrentFileSource(it.source) }
                .map { it to MediaTitleParser.parse(it.title) }
                .filter { (_, parsed) ->
                    parsed.kind == org.cinito.online.metadata.MediaKind.MOVIE ||
                        parsed.kind == org.cinito.online.metadata.MediaKind.SERIES ||
                        parsed.kind == org.cinito.online.metadata.MediaKind.ANIME
                }
            if (eligible.isEmpty()) return@launch
            val missing = eligible
                .map { (_, parsed) -> parsed }
                .distinctBy { it.lookupKey }
                .filter { !_libraryMetadata.value.containsKey(it.lookupKey) }
            val additions = if (missing.isEmpty()) {
                emptyMap()
            } else {
                val semaphore = Semaphore(4)
                coroutineScope {
                    val fetched = missing.map { parsed ->
                        async {
                            semaphore.withPermit {
                                parsed.lookupKey to app.metadataRepository.resolveForParsedTitle(parsed)
                            }
                        }
                    }.awaitAll()
                    fetched.mapNotNull { (k, v) -> if (v != null) k to v else null }.toMap()
                }
            }
            if (additions.isNotEmpty()) {
                _libraryMetadata.update { it + additions }
            }
            val currentMetadata = _libraryMetadata.value
            for ((entry, parsed) in eligible) {
                if (!entry.media.isMissingOrIncomplete()) continue
                val resolved = additions[parsed.lookupKey] ?: currentMetadata[parsed.lookupKey] ?: continue
                val resolvedMediaRef = resolved.toLibraryMediaRef(
                    season = parsed.season ?: entry.media?.season,
                    episode = parsed.episode ?: entry.media?.episode,
                )
                if (resolvedMediaRef != entry.media &&
                    (!resolvedMediaRef.id.isNullOrBlank() || !resolvedMediaRef.posterUrl.isNullOrBlank())
                ) {
                    session.attachMedia(entry.key, resolvedMediaRef)
                }
            }
        }
    }

    override fun onCleared() {
        castEpisodeSwitchJob?.cancel()
        castEpisodeSwitchJob = null
        if (!app.castManager.session.value.isConnected) {
            closeIntegratedPlayback()
        }
        playerController.release()
        previewProbeExecutor.shutdownNow()
        super.onCleared()
    }
}

class MainActivity : ComponentActivity() {
    /** Magnet of the release whose «Descargar» is being prepared invisibly; null when none. */
    private var pendingAutoDownloadSource by mutableStateOf<String?>(null)

    private val vm: CineViewModel by viewModels()
    private val app get() = vm.app
    private val session get() = vm.session

    private var launchedPlaybackUri: String? = null
    private var launchedPlaybackItems: Set<String> = emptySet()
    private var launchedBookmarkUris: Map<String, String> = emptyMap()
    private var launchedExternalAtMs: Long = 0L
    private val pendingHistoryRemovalKeys = mutableSetOf<String>()

    private val externalViewer = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        @Suppress("DEPRECATION")
        fun number(key: String): Long? = (data?.extras?.get(key) as? Number)?.toLong()
        val returnedAtMs = System.currentTimeMillis()
        val position = number("extra_position") ?: number("position")
        val uri = returnedPlaybackUri(data?.data?.toString(), launchedPlaybackUri, launchedPlaybackItems)
        if (position != null && uri != null) {
            val bookmarkUri = launchedBookmarkUris[uri] ?: uri
            val duration = number("extra_duration") ?: number("duration") ?: 0L
            session.recordPlaybackPosition(bookmarkUri, position, duration)
            if (launchedExternalAtMs > 0L && externalPlaybackQualifies(launchedExternalAtMs, returnedAtMs, position)) {
                session.qualifyExternalPlayback(bookmarkUri)
            }
        }
        app.httpPlaybackLease.finish(launchedPlaybackUri)
        session.finishPlayback(launchedBookmarkUris[launchedPlaybackUri] ?: launchedPlaybackUri)
        launchedPlaybackUri = null
        launchedPlaybackItems = emptySet()
        launchedBookmarkUris = emptyMap()
        launchedExternalAtMs = 0L
    }

    private var resumeAfterSubtitlePicker: Boolean = false

    private val subtitlePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val shouldResume = resumeAfterSubtitlePicker
        resumeAfterSubtitlePicker = false
        if (uri != null) {
            val name = resolveDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "subtitulo.srt"
            vm.attachLocalSubtitle(uri, name)
        }
        if (shouldResume && !app.castManager.session.value.isConnected) {
            vm.playerController.play()
        }
    }

    private fun launchSubtitlePicker() {
        val localPlaying = !app.castManager.session.value.isConnected && vm.playerController.state.value.isPlaying
        resumeAfterSubtitlePicker = localPlaying
        if (localPlaying) {
            vm.playerController.pause()
        }
        try {
            subtitlePicker.launch(
                arrayOf(
                    "application/x-subrip",
                    "text/vtt",
                    "text/plain",
                    "application/octet-stream",
                    "*/*",
                ),
            )
        } catch (err: Exception) {
            resumeAfterSubtitlePicker = false
            app.diagnosticsService.recordException(
                org.cinito.online.diagnostics.DiagSubsystem.PLAYER,
                "saf_pick_subtitle",
                "Failed to launch subtitle picker",
                err,
            )
            vm.postInfo("No se pudo abrir el selector de subtítulos.")
            if (localPlaying) vm.playerController.play()
        }
    }

    private val torrentPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(session::openTorrent)
    }

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { session.persistFolder(it) }
    }

    /** Extra folders are read-only; NO VERIFICADO whether DocumentsUI omits WRITE when not requested. */
    private val extraFolderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { session.addExtraFolder(it) }
    }

    /** «Elegir archivos» sueltos: persisted read-only grant per file, no rescan. */
    private val pickedFilesPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) session.addPickedFiles(uris)
    }

    private var pendingRepairTarget: Pair<String, Int>? = null

    /** A complete file is repaired read-only; write access is requested only while bytes are still missing. */
    private var pendingRepairNeedsWrite: Boolean = false

    private inner class RepairOpenDocument : ActivityResultContracts.OpenDocument() {
        override fun createIntent(context: Context, input: Array<String>): Intent =
            super.createIntent(context, input).addFlags(
                repairGrantFlags(pendingRepairNeedsWrite) or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
    }

    private val fileRepairPicker = registerForActivityResult(RepairOpenDocument()) { uri ->
        uri?.let { pickedUri ->
            pendingRepairTarget?.let { (k, idx) -> session.repairFileUri(k, idx, pickedUri) }
        }
        pendingRepairTarget = null
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("playbackUri", launchedPlaybackUri)
        outState.putStringArrayList("playbackItems", ArrayList(launchedPlaybackItems))
        outState.putStringArrayList("bookmarkUrisFrom", ArrayList(launchedBookmarkUris.keys))
        outState.putStringArrayList("bookmarkUrisTo", ArrayList(launchedBookmarkUris.values))
        outState.putLong("launchedExternalAtMs", launchedExternalAtMs)
        super.onSaveInstanceState(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.registerReceiver(
                this,
                pipActionReceiver,
                IntentFilter().apply {
                    addAction(ACTION_PIP_PLAY_PAUSE)
                    addAction(ACTION_PIP_SEEK_BACK)
                    addAction(ACTION_PIP_SEEK_FORWARD)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            lifecycleScope.launch {
                vm.playerController.state
                    .map { Triple(it.isInPipMode, it.isPlaying, it.videoWidth to it.videoHeight) }
                    .distinctUntilChanged()
                    .collect { (inPip, _, _) ->
                        if (inPip) {
                            runCatching { setPictureInPictureParams(buildPipParams()) }
                        }
                    }
            }
        }
        launchedPlaybackUri = savedInstanceState?.getString("playbackUri")
        launchedPlaybackItems = savedInstanceState?.getStringArrayList("playbackItems")?.toSet().orEmpty()
        launchedBookmarkUris = savedInstanceState?.getStringArrayList("bookmarkUrisFrom").orEmpty()
            .zip(savedInstanceState?.getStringArrayList("bookmarkUrisTo").orEmpty()).toMap()
        launchedExternalAtMs = savedInstanceState?.getLong("launchedExternalAtMs", 0L) ?: 0L

        lifecycleScope.launch {
            session.awaitInitialization()
            intent.getStringExtra("open_key")?.let { key ->
                if (session.ui.value.library.any { it.key == key }) {
                    session.openDetails(key)
                }
            }
        }
        if (savedInstanceState == null) handleIncoming(intent)

        setContent {
            val engineState by session.ui.collectAsState()
            val prefs by app.appSettings.preferences.collectAsState()
            val netSnapshot by app.networkSnapshotState.collectAsState()
            val torznabConfigs by app.torznabStore.configs.collectAsState()
            val metadataMap by vm.libraryMetadata.collectAsState()
            val discoverState by vm.explore.discover.collectAsState()
            val searchState by vm.explore.search.collectAsState()
            val activePlayback by vm.activePlaybackEvent.collectAsState()
            val playerMinimized by vm.playerMinimized.collectAsState()
            val castState by app.castManager.session.collectAsState()

            val mobileDataBlocked = netSnapshot.connected && !netSnapshot.wifi && !prefs.allowMobileData

            var currentTab by rememberSaveable { mutableStateOf(MainTab.Library) }
            var selectedDetailsKey by rememberSaveable { mutableStateOf<String?>(null) }
            var selectedLibrarySection by rememberSaveable { mutableStateOf<LibrarySection?>(null) }
            var showAdvancedEngineSettings by rememberSaveable { mutableStateOf(false) }
            var showAllowMobileConfirmDialog by rememberSaveable { mutableStateOf(false) }
            var libraryFilter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
            var librarySort by rememberSaveable { mutableStateOf(LibrarySort.RECENT) }
            var librarySearchQuery by rememberSaveable { mutableStateOf("") }
            var showGlobalCastDevices by rememberSaveable { mutableStateOf(false) }
            var showGlobalCastRemote by rememberSaveable { mutableStateOf(false) }

            val snackbarHostState = remember { SnackbarHostState() }
            // R-ID-12: every entry to the SAF picker first explains what the folder is for.
            var showFolderExplainer by remember { mutableStateOf(false) }
            val requestFolder: () -> Unit = { showFolderExplainer = true }
            if (showFolderExplainer) {
                org.cinito.online.ui.library.FolderExplainerDialog(
                    onConfirm = {
                        showFolderExplainer = false
                        session.pickFolder()
                    },
                    onDismiss = { showFolderExplainer = false },
                )
            }
            val uiScope = rememberCoroutineScope()

            val savedTitleKeys = remember(engineState.savedTitles) {
                engineState.savedTitles.mapTo(HashSet()) { it.key }
            }
            val migrationPrefs = remember(app) {
                app.getSharedPreferences(SavedTitleStore.PREFS_NAME, Context.MODE_PRIVATE)
            }
            var migrationBannerDismissed by remember {
                mutableStateOf(migrationPrefs.getBoolean("migrationBannerDismissed", false))
            }
            var migrationBannerEligible by remember { mutableStateOf(false) }
            LaunchedEffect(migrationBannerDismissed, engineState.savedTitles, engineState.library) {
                if (!migrationBannerDismissed && !migrationBannerEligible) {
                    val hasMigratedOrPriorData = engineState.savedTitles.isNotEmpty() ||
                        engineState.library.any { it.lastPlayedAt != null }
                    if (hasMigratedOrPriorData) {
                        migrationBannerEligible = true
                    }
                }
            }
            val showMigrationBanner = migrationBannerEligible && !migrationBannerDismissed
            val dismissMigrationBanner: () -> Unit = {
                migrationBannerDismissed = true
                migrationPrefs.edit().putBoolean("migrationBannerDismissed", true).apply()
            }

            fun unsaveWithUndo(saved: SavedTitle) {
                val keepsDownload = engineState.library.any {
                    titleKey(it) == saved.key && !it.directPlay
                }
                session.unsaveTitle(saved.key)
                uiScope.launch {
                    val messageRes = if (keepsDownload) {
                        R.string.snackbar_removed_my_list_kept_download
                    } else {
                        R.string.snackbar_removed_my_list
                    }
                    val res = snackbarHostState.showSnackbar(
                        message = getString(messageRes),
                        actionLabel = getString(R.string.snackbar_action_undo),
                        duration = SnackbarDuration.Short,
                    )
                    if (res == SnackbarResult.ActionPerformed) {
                        session.saveTitle(saved)
                    }
                }
            }

            val toggleMyListForSavedTitle: (SavedTitle) -> Unit = { saved ->
                if (saved.key in savedTitleKeys) {
                    unsaveWithUndo(saved)
                } else {
                    session.saveTitle(saved)
                }
            }

            val savedTorrentHashes = remember(engineState.savedTitles) {
                engineState.savedTitles
                    .asSequence()
                    .filter { it.kind == SavedKind.TORRENT }
                    .map { it.key.removePrefix(SAVED_TITLE_BT_PREFIX).lowercase(java.util.Locale.ROOT) }
                    .toSet()
            }

            val toggleSaveTorrentResult: (TorrentSearchResult, MediaMetadata?, Int?, Int?) -> Unit = { res, media, season, episode ->
                val hash = (res.normalizedInfoHash ?: res.infoHash ?: infoHashFromMagnet(res.magnetUri))
                    ?.lowercase(java.util.Locale.ROOT)
                if (hash != null && hash in savedTorrentHashes) {
                    session.unsaveTorrent(hash)
                } else {
                    session.saveTorrentForStreaming(
                        magnet = res.magnetUri,
                        infoHash = hash,
                        title = res.title,
                        media = media?.toLibraryMediaRef(season = season, episode = episode),
                        quality = res.parsed.qualityBadges.firstOrNull(),
                        audioLang = res.languageTag
                            .takeUnless { it == AudioLanguageTag.Other || it == AudioLanguageTag.Unknown }
                            ?.shortLabel,
                        sizeBytes = res.sizeBytes,
                        sourceName = res.providerName,
                    )
                }
            }

            val toggleMyListForEntry: (DownloadEntry) -> Unit = { entry ->
                val torrentKey = savedTorrentKey(entry.key)
                val existing = engineState.savedTitles.firstOrNull { it.key == torrentKey }
                if (existing != null) {
                    unsaveWithUndo(existing)
                } else {
                    session.saveTorrentEntry(entry)
                }
            }

            // ＋ in the player: during a sample it keeps the title in Mi lista AND pins the release in use
            // (the session notice says so, with Deshacer); otherwise it is the plain Mi lista toggle.
            val toggleMyListFromPlayer: (DownloadEntry) -> Unit = { entry ->
                if (entry.directPlay && titleKey(entry) !in savedTitleKeys) {
                    session.markWithCurrentVersion(entry.key)
                } else {
                    toggleMyListForEntry(entry)
                }
            }

            val toggleWatchedForEntry: (DownloadEntry) -> Unit = { entry ->
                val videoFiles = entry.files.filter { it.name.isVideoName() || it.path.isVideoName() }
                val targetWatched = !(videoFiles.isNotEmpty() && videoFiles.all { it.completedAt > 0L })
                videoFiles.forEach { file ->
                    session.markWatched(entry.key, file.index, targetWatched)
                }
            }

            // «Transmitir a TV»: with a TV connected it plays there; otherwise the device sheet opens
            // and the play starts when a TV connects. Tapping a card itself never casts.
            val castLibraryEntry: (DownloadEntry, Int?) -> Unit = { entry, fileIndex ->
                if (castState.isConnected) {
                    session.play(entry, fileIndex)
                } else {
                    vm.requestPendingCast(entry, fileIndex)
                    showGlobalCastDevices = true
                }
            }
            val pinnedScopes = remember(engineState.pins) {
                engineState.pins.mapTo(HashSet()) { it.scope }
            }
            val localCallbacks = LocalItemCallbacks(
                onPlay = { item -> session.play(item.entry) },
                onCast = { item -> castLibraryEntry(item.entry, null) },
                onSearchData = vm::searchLocalData,
                onToggleMyList = { item -> toggleMyListForEntry(item.entry) },
                onOpenDetails = { item -> selectedDetailsKey = item.key },
                // The «El archivo sigue en tu teléfono · Deshacer» Snackbar arrives through session.notices.
                onRemove = { item -> session.hideLocal(item.key) },
                onCastEntry = { entry, file -> castLibraryEntry(entry, file?.index) },
                onGrantFolderAccess = requestFolder,
                onAcknowledgeVolume = session::acknowledgeLocalVolumeRoot,
                onRecognize = session::confirmUnconfirmed,
                onDismissUnconfirmed = session::dismissUnconfirmedLine,
                onMarkLocalsSeen = session::markLocalsSeen,
                onRestoreLocal = { item -> session.restoreLocal(item.key) },
            )

            val openSavedTitle: (SavedTitle) -> Unit = { saved ->
                when (saved.kind) {
                    SavedKind.CATALOG -> {
                        if (!saved.mediaId.isNullOrBlank()) {
                            selectedLibrarySection = null
                            vm.explore.openCatalogMedia(saved.toMediaMetadata())
                        } else {
                            selectedLibrarySection = null
                            vm.explore.onSearchQueryChange(saved.title)
                            vm.explore.submitSearch()
                            currentTab = MainTab.Search
                        }
                    }
                    SavedKind.TORRENT -> {
                        val targetHash = saved.torrent?.infohash?.takeIf { it.isNotBlank() }
                            ?: saved.key.removePrefix(SAVED_TITLE_BT_PREFIX)
                        val exactEntry = engineState.library.firstOrNull {
                            !it.isDeleting && it.key.equals(targetHash, ignoreCase = true)
                        }
                        if (exactEntry != null) {
                            if (exactEntry.directPlay && !exactEntry.metadataReady) {
                                session.hydrateSavedTorrentMetadata(exactEntry.key)
                            }
                            selectedDetailsKey = exactEntry.key
                        } else if (!saved.torrent?.magnet.isNullOrBlank()) {
                            session.openFileChooserForMagnet(
                                torrentId = saved.torrent!!.magnet,
                                displayTitle = saved.title,
                            )
                        } else if (!saved.mediaId.isNullOrBlank()) {
                            selectedLibrarySection = null
                            vm.explore.openCatalogMedia(saved.toMediaMetadata())
                        } else {
                            selectedLibrarySection = null
                            vm.explore.onSearchQueryChange(saved.title)
                            vm.explore.submitSearch()
                            currentTab = MainTab.Search
                        }
                    }
                }
            }

            LaunchedEffect(vm) {
                vm.openTvRemoteRequests.collect {
                    showGlobalCastRemote = true
                }
            }
            LaunchedEffect(castState.isConnected) {
                if (!castState.isConnected) {
                    showGlobalCastRemote = false
                }
            }
            LaunchedEffect(castState.errorMessage, showGlobalCastDevices, showGlobalCastRemote) {
                val err = castState.errorMessage ?: return@LaunchedEffect
                if (!showGlobalCastDevices && !showGlobalCastRemote && !castState.isConnected) {
                    snackbarHostState.showSnackbar(err, duration = SnackbarDuration.Long)
                    app.castManager.clearError()
                }
            }
            CastDiscoveryEffect(
                active = showGlobalCastDevices,
                onStart = app.castManager::startDiscovery,
                onStop = app.castManager::stopDiscovery,
            )

            LaunchedEffect(engineState.library, prefs.metadataLookupEnabled) {
                vm.enrichLibraryMetadata(metadataEligibleEntries(engineState.library), prefs.metadataLookupEnabled)
            }
            LaunchedEffect(currentTab, prefs.metadataLookupEnabled, netSnapshot.wifi, prefs.allowMobileData) {
                val netReady = netSnapshot.wifi || (netSnapshot.connected && prefs.allowMobileData)
                if (currentTab == MainTab.Discover && prefs.metadataLookupEnabled && netReady) {
                    vm.explore.loadDiscover(force = false)
                }
            }
            LaunchedEffect(engineState.pendingDetailsKey) {
                val pendingKey = engineState.pendingDetailsKey
                if (pendingKey != null) {
                    selectedDetailsKey = pendingKey
                    session.consumePendingDetails()
                }
            }
            LaunchedEffect(engineState.message) {
                val msg = engineState.message
                if (!msg.isNullOrBlank()) {
                    session.consumeMessage()
                    snackbarHostState.showSnackbar(msg)
                }
            }
            LaunchedEffect(
                engineState.error,
                engineState.addSheetOpen,
                engineState.prepareMode,
                engineState.screen,
            ) {
                val err = engineState.error
                val handledByModal = engineState.addSheetOpen ||
                    engineState.prepareMode != PrepareMode.AddSheet ||
                    engineState.screen == Screen.Files ||
                    engineState.screen == Screen.Prepare
                if (!err.isNullOrBlank() && !handledByModal) {
                    snackbarHostState.showSnackbar(err)
                    session.consumeError()
                }
            }

            // «Descargar» from a release row: open the prepare flow invisibly, then commit as soon as the
            // file list is known. Any error, no-video torrent or timeout falls back to the visible selector.
            val pendingAuto = pendingAutoDownloadSource
            LaunchedEffect(pendingAuto) {
                if (pendingAuto == null) return@LaunchedEffect
                kotlinx.coroutines.delay(AUTO_DOWNLOAD_TIMEOUT_MS)
                if (pendingAutoDownloadSource == pendingAuto) pendingAutoDownloadSource = null
            }
            LaunchedEffect(
                pendingAuto,
                engineState.prepare?.engineId,
                engineState.prepare?.source,
                engineState.prepare?.torrent?.ready,
                engineState.prepare?.torrent?.files?.size,
                engineState.prepare?.busy,
                engineState.prepare?.error,
                engineState.error,
            ) {
                if (pendingAuto == null) return@LaunchedEffect
                if (engineState.error != null || engineState.prepare?.error != null) {
                    pendingAutoDownloadSource = null
                    return@LaunchedEffect
                }
                val draft = engineState.prepare ?: return@LaunchedEffect
                if (draft.source.trim() != pendingAuto.trim()) return@LaunchedEffect
                val torrent = draft.torrent
                if (draft.busy || torrent == null || !torrent.ready || torrent.files.isEmpty()) return@LaunchedEffect
                session.selectVideoFiles()
                if (session.ui.value.prepare?.selected.isNullOrEmpty()) {
                    pendingAutoDownloadSource = null
                    return@LaunchedEffect
                }
                pendingAutoDownloadSource = null
                session.startDownload()
            }

            LaunchedEffect(Unit) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    session.events.collect { event ->
                        when (event) {
                            is UiEvent.DownloadStarted -> launch {
                                val res = snackbarHostState.showSnackbar(
                                    message = getString(R.string.snackbar_download_started_in_list),
                                    actionLabel = if (currentTab != MainTab.Library) {
                                        getString(R.string.snackbar_action_view)
                                    } else {
                                        null
                                    },
                                    duration = SnackbarDuration.Short,
                                )
                                if (res == SnackbarResult.ActionPerformed) {
                                    vm.explore.closeCatalogMedia()
                                    currentTab = MainTab.Library
                                }
                            }
                            is UiEvent.HistoryRemoved -> {
                                pendingHistoryRemovalKeys.addAll(event.keys)
                                launch {
                                    val res = snackbarHostState.showSnackbar(
                                        message = getString(R.string.snackbar_removed_history),
                                        actionLabel = getString(R.string.snackbar_action_undo),
                                        duration = SnackbarDuration.Long,
                                    )
                                    pendingHistoryRemovalKeys.removeAll(event.keys)
                                    when (res) {
                                        SnackbarResult.ActionPerformed -> {
                                            event.keys.forEach { key ->
                                                session.undoRemoveFromHistory(key, 0L)
                                            }
                                        }
                                        SnackbarResult.Dismissed -> {
                                            event.keys.forEach { key ->
                                                session.finalizeRemoveFromHistory(key)
                                            }
                                        }
                                    }
                                }
                            }
                            else -> handleEvent(event)
                        }
                    }
                }
            }
            // Library notices (§7): result of a scan, «Quitar de la biblioteca» and every Deshacer.
            LaunchedEffect(Unit) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    launch {
                        vm.infoMessages.collect { text -> launch { snackbarHostState.showSnackbar(text) } }
                    }
                    session.notices.collect { notice ->
                        when (notice) {
                            is LibraryNotice.Info -> launch { snackbarHostState.showSnackbar(notice.text) }
                            is LibraryNotice.Undoable -> launch {
                                val touchExploration = getSystemService(AccessibilityManager::class.java)
                                    ?.isTouchExplorationEnabled == true
                                val visibleMs = if (touchExploration) {
                                    maxOf(notice.durationMs, UNDO_ACCESSIBLE_DURATION_MS)
                                } else {
                                    notice.durationMs
                                }
                                // The clock starts when this Snackbar is on screen, not while it waits in the queue.
                                val timer = launch {
                                    snapshotFlow { snackbarHostState.currentSnackbarData }
                                        .first { it?.visuals?.message == notice.text }
                                    delay(visibleMs)
                                    snackbarHostState.currentSnackbarData?.dismiss()
                                }
                                val result = snackbarHostState.showSnackbar(
                                    message = notice.text,
                                    actionLabel = LibraryNotices.UNDO,
                                    duration = SnackbarDuration.Indefinite,
                                )
                                timer.cancel()
                                if (result == SnackbarResult.ActionPerformed) session.undo(notice.token)
                            }
                        }
                    }
                }
            }
            // Folder videos are re-checked every time the Library is shown (cheap, throttled by the session).
            LaunchedEffect(currentTab) {
                if (currentTab == MainTab.Library) session.onLibraryVisible()
            }
            // «Transmitir a TV» before a TV was connected: play it once the TV connects.
            val pendingCast by vm.pendingCast.collectAsState()
            LaunchedEffect(pendingCast, castState.isConnected) {
                val pending = pendingCast ?: return@LaunchedEffect
                if (System.currentTimeMillis() - pending.requestedAt > 60_000L) {
                    vm.clearPendingCast()
                } else if (castState.isConnected) {
                    vm.clearPendingCast()
                    session.play(pending.entry, pending.fileIndex)
                }
            }
            LaunchedEffect(app.castManager) {
                app.castManager.autoNextEpisodeRequests.collect { nextIdx ->
                    val playbackNow = vm.activePlaybackEvent.value
                    val entryNow = playbackNow?.let { findMatchingEntry(session.ui.value.libraryWithLocals(), it) }
                    vm.castPlaylistIndex(nextIdx, entryNow, app.appSettings.preferences.value.subtitleStyle)
                }
            }
            LaunchedEffect(app.castManager) {
                // Phone tracks can arrive after castMedia ran; CastManager fills only the lists the TV left empty.
                vm.playerController.state
                    .map { st -> Triple(st.mediaUri, st.audioTracks, st.subtitleTracks) }
                    .distinctUntilChanged()
                    .collect { (mediaUri, audio, subs) ->
                        app.castManager.updateTrackCatalog(
                            sourceUri = mediaUri,
                            audioTracks = TrackCatalog.phoneAudioTracks(audio),
                            preferredAudioIndex = TrackCatalog.phoneSelectedAudioIndex(audio),
                            embeddedSubtitleLabels = TrackCatalog.phoneEmbeddedSubtitleLabels(subs),
                        )
                    }
            }

            CiniToTheme {
                val saveableStateHolder = rememberSaveableStateHolder()
                val stopOrDisconnectCast: () -> Unit = {
                    if (castState.hasActiveMedia) {
                        vm.stopTvPlaybackOnly()
                    } else {
                        vm.disconnectTvAndClearPlayback()
                    }
                }
                val nextCastEpisodeFn: (() -> Unit)? = if (castState.hasNextEpisode) {
                    {
                        val entryNow = vm.activePlaybackEvent.value?.let { findMatchingEntry(engineState.libraryWithLocals(), it) }
                        vm.castPlaylistIndex(castState.currentPlaylistIndex + 1, entryNow, prefs.subtitleStyle)
                    }
                } else {
                    null
                }
                // Fullscreen integrated Cinema Video Player overlay
                val playback = activePlayback
                val playerState by vm.playerController.state.collectAsState()
                val activePlaybackEntry = playback?.let { findMatchingEntry(engineState.libraryWithLocals(), it) }
                val latestCastState by rememberUpdatedState(castState)
                val latestPlayerState by rememberUpdatedState(playerState)
                val latestPlayback by rememberUpdatedState(playback)
                val latestActiveEntry by rememberUpdatedState(activePlaybackEntry)
                val latestPrefs by rememberUpdatedState(prefs)
                val hasPlayback = playback != null
                val castUiActions = remember(vm, app.castManager, hasPlayback) {
                    val connectDeviceForPlayback: (CastDevice) -> Unit = { dev ->
                        val activeNow = vm.activePlaybackEvent.value ?: latestPlayback
                        val castNow = latestCastState
                        val playerNow = latestPlayerState
                        if (activeNow != null) {
                            val currentPos = if (castNow.hasActiveMedia) castNow.positionMs else playerNow.positionMs.takeIf { it > 0L }
                            val currentDur = if (castNow.hasActiveMedia && castNow.durationMs > 0L) castNow.durationMs else playerNow.durationMs
                            vm.castEventToConnectedTv(
                                event = activeNow,
                                explicitDevice = dev,
                                openRemote = true,
                                overridePositionMs = currentPos,
                                overrideDurationMs = currentDur,
                                overrideSubtitleStyle = playerNow.subtitleStyle,
                            )
                        } else {
                            app.castManager.connectDevice(dev)
                        }
                    }
                    CastUiActions(
                        onStartDiscovery = app.castManager::startDiscovery,
                        onRefreshDiscovery = app.castManager::refreshDiscovery,
                        onStopDiscovery = app.castManager::stopDiscovery,
                        onSelectDevice = connectDeviceForPlayback,
                        onConnectByIp = { rawIp, onError, onSuccess ->
                            app.castManager.connectByIp(
                                rawIp = rawIp,
                                onNotFound = onError,
                                onFound = { found ->
                                    onSuccess()
                                    connectDeviceForPlayback(found)
                                },
                            )
                        },
                        onSelectWebOsMode = app.castManager::switchWebOsMode,
                        onTogglePlayPause = app.castManager::togglePlayPause,
                        onSeekTo = app.castManager::seekTo,
                        onVolumeChange = app.castManager::setVolume,
                        onToggleMute = app.castManager::setMuted,
                        onSelectAudio = app.castManager::selectAudioIndex,
                        onSelectSubtitle = app.castManager::selectSubtitleIndex,
                        onToggleTvSubtitles = app.castManager::setTvSubtitlesEnabled,
                        onPickLocalSubtitle = ::launchSubtitlePicker,
                        onUpdateSubtitleStyle = vm::updateSubtitleStyle,
                        onSelectPlaylistIndex = { idx ->
                            vm.castPlaylistIndex(idx, latestActiveEntry, latestPrefs.subtitleStyle)
                        },
                        onSendRemoteKey = app.castManager::sendTvRemoteKey,
                        onRetryCast = app.castManager::retryCast,
                        onStopPlaybackKeepTv = { vm.stopTvPlaybackOnly() },
                        onWatchOnPhone = if (hasPlayback) {
                            {
                                showGlobalCastRemote = false
                                vm.switchActiveCastToPhone(latestPrefs)
                            }
                        } else {
                            null
                        },
                        onDisconnectTv = {
                            showGlobalCastRemote = false
                            vm.disconnectTvAndClearPlayback()
                        },
                        onOpenExternalFallback = if (hasPlayback) {
                            {
                                val activeNow = latestPlayback
                                if (activeNow != null) {
                                    showGlobalCastDevices = false
                                    showGlobalCastRemote = false
                                    vm.disconnectTvAndClearPlayback()
                                    openExternalContent(activeNow)
                                }
                            }
                        } else {
                            null
                        },
                        onOpenDevices = { showGlobalCastDevices = true },
                        onOpenRemote = { showGlobalCastRemote = true },
                    )
                }
                val castOverlayState = CastMediaOverlayState(
                    title = castState.mediaTitle.ifBlank { playback?.name.orEmpty() },
                    subtitleStyle = prefs.subtitleStyle,
                    isSavedInLibrary = activePlaybackEntry != null && !activePlaybackEntry.directPlay,
                    onSaveToLibrary = activePlaybackEntry?.takeIf { it.directPlay }?.let { entry ->
                        { session.promoteDirectPlayToDownload(entry) }
                    },
                    isInMyList = activePlaybackEntry != null && titleKey(activePlaybackEntry) in savedTitleKeys,
                    onToggleMyList = activePlaybackEntry?.let { entry -> { toggleMyListFromPlayer(entry) } },
                    downloadProgressPercent = activePlaybackEntry
                        ?.takeIf { !it.directPlay && !it.complete }
                        ?.let { (it.progress * 100f).toInt().coerceIn(0, 99) },
                )

                val showFullscreenLocalPlayer = playback != null && !playerMinimized && (!castState.isConnected || playerState.isInPipMode)
                if (showFullscreenLocalPlayer) {
                    val activeEntry = activePlaybackEntry
                    Box(modifier = Modifier.fillMaxSize()) {
                    CinemaPlayerScreen(
                        controller = vm.playerController,
                        activeEntry = activeEntry,
                        castState = castState,
                        bookmarkUris = playback.bookmarkUris,
                        showRawFilenames = prefs.showRawFilenames,
                        onUpdateSubtitleStyle = vm::updateSubtitleStyle,
                        onBack = {
                            if (castState.isConnected) vm.minimizePlayer()
                            else vm.closeIntegratedPlayback()
                        },
                        onRequestPip = ::enterPipIfSupported,
                        onPickLocalSubtitle = ::launchSubtitlePicker,
                        onSelectPlaylistIndex = { idx ->
                            if (castState.isConnected) {
                                vm.castPlaylistIndex(idx, activeEntry, prefs.subtitleStyle)
                            } else {
                                vm.switchPlaylistIndex(idx, activeEntry)
                            }
                        },
                        onOpenCastDevices = { showGlobalCastDevices = true },
                        onSaveDirectPlay = session::promoteDirectPlayToDownload,
                        isInMyList = activeEntry != null && titleKey(activeEntry) in savedTitleKeys,
                        onToggleMyList = activeEntry?.let { entry -> { toggleMyListFromPlayer(entry) } },
                        isSavedTorrent = activeEntry != null && activeEntry.key.lowercase(java.util.Locale.ROOT) in savedTorrentHashes,
                        onToggleSaveTorrent = activeEntry?.let { entry -> { session.toggleSaveTorrentEntry(entry.key) } },
                        downloadProgressPercent = activeEntry
                            ?.takeIf { !it.directPlay && !it.complete }
                            ?.let { (it.progress * 100f).toInt().coerceIn(0, 99) },
                        onOpenExternalCast = {
                            val currentPlayback = vm.activePlaybackEvent.value ?: playback
                            val wasConnected = castState.isConnected
                            if (wasConnected) app.castManager.stopCasting()
                            vm.closeIntegratedPlayback(reportLocalPlayer = !wasConnected)
                            openExternalContent(currentPlayback)
                        },
                    )
                    // Notices (Deshacer, scan result) must stay reachable while the player is up.
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                    }
                } else {

                // Engine legacy or detail overlays and main 4-tab CiniTo Shell
                var pendingDuplicateChoices by remember { mutableStateOf<Pair<String, List<DuplicateOption>>?>(null) }
                val detailsLocal = selectedDetailsKey?.let { key -> engineState.localItems.find { it.key == key } }
                val detailsEntry = selectedDetailsKey?.let { key -> engineState.library.find { it.key == key } } ?: detailsLocal?.entry
                val filesEntry = if (engineState.screen == Screen.Files) {
                    engineState.library.find { it.key == engineState.openTorrentKey }
                } else null
                val activeCatalogDetail = discoverState.activeDetail

                if (engineState.screen == Screen.Prepare && engineState.prepare != null) {
                    val draft = engineState.prepare!!
                    PrepareScreen(
                        draft = draft,
                        freeBytes = engineState.freeBytes,
                        onToggle = session::toggleFile,
                        onSelectAll = session::selectAllFiles,
                        onSelectNone = session::selectNoFiles,
                        onStart = session::startDownload,
                        onDirectPlay = session::startDirectPlay,
                        onSaveTorrent = session::savePreparedTorrentForStreaming,
                        directPlayDefault = engineState.directPlayDefault,
                        onCancel = session::cancelPrepare,
                        onPlayFile = session::playPreparedFile,
                    )
                } else if (engineState.prepareMode == PrepareMode.ChooseFiles && pendingAutoDownloadSource == null) {
                    // Host secundario: consume el inset inferior de navigationBars (LIBRARY_REDESIGN §6.5).
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                            .consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
                    ) {
                        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                            val prepareHash = engineState.prepare?.torrent?.infoHash?.trim()?.lowercase()
                            val cachedPrepareProbe = prepareHash?.let { searchState.probeResultsByHash[it] }
                            ChooseFilesOverlay(
                                targetTitle = engineState.quickStreamTarget?.displayTitle,
                                target = engineState.quickStreamTarget,
                                draft = engineState.prepare,
                                error = engineState.error,
                                sourceStatus = engineState.sourceStatus,
                                freeBytes = engineState.freeBytes,
                                destination = engineState.storageFolderName,
                                directPlayDefault = engineState.directPlayDefault,
                                onToggle = session::toggleFile,
                                onSelectAll = session::selectAllFiles,
                                onSelectNone = session::selectNoFiles,
                                onSelectVideos = session::selectVideoFiles,
                                onDirectPlay = session::startDirectPlay,
                                onDownload = session::startDownload,
                                onSaveTorrent = session::savePreparedTorrentForStreaming,
                                onPlayFile = session::playPreparedFile,
                                onRetry = session::retryQuickPrepare,
                                onCancel = {
                                    // Closing the selector with a chosen version must not lose it: pin it (Deshacer offered).
                                    pinPreparedVersionOnClose(engineState)
                                    session.cancelQuickPrepare()
                                },
                                cachedProbe = cachedPrepareProbe,
                                onMeasureSwarm = {
                                    val d = engineState.prepare
                                    if (d != null) {
                                        vm.explore.measurePreparedSwarm(d.engineId, d.torrent?.infoHash ?: d.source)
                                    }
                                },
                            )
                        }
                        ActiveCastMiniBar(
                            castState = castState,
                            onOpenRemote = { showGlobalCastRemote = true },
                            onTogglePlayPause = app.castManager::togglePlayPause,
                            onNextEpisode = nextCastEpisodeFn,
                            onStopCasting = stopOrDisconnectCast,
                        )
                    }
                } else if (filesEntry != null) {
                    // Host secundario: consume el inset inferior de navigationBars (LIBRARY_REDESIGN §6.5).
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                            .consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
                    ) {
                        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                            TorrentFilesScreen(
                                entry = filesEntry,
                                error = engineState.error,
                                onBack = session::closeFiles,
                                onPlay = { index -> session.play(filesEntry, index) },
                                onToggleFile = { index -> session.toggleDownloadFile(filesEntry.key, index) },
                                onPause = { session.pause(filesEntry) },
                                onResume = { session.resume(filesEntry) },
                                onDrop = { session.drop(filesEntry) },
                                onDelete = { session.requestDelete(filesEntry) },
                            )
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                        ActiveCastMiniBar(
                            castState = castState,
                            onOpenRemote = { showGlobalCastRemote = true },
                            onTogglePlayPause = app.castManager::togglePlayPause,
                            onNextEpisode = nextCastEpisodeFn,
                            onStopCasting = stopOrDisconnectCast,
                        )
                    }
                } else if (showAdvancedEngineSettings || engineState.screen == Screen.Settings) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        SettingsScreen(
                            state = engineState,
                            onBack = {
                                showAdvancedEngineSettings = false
                                session.closeSettings()
                            },
                            onMaxPeers = session::setMaxPeers,
                            onMaxPeersCommit = session::commitMaxPeers,
                            onRamCache = session::setRamCacheMiB,
                            onAutoRamCache = session::setAutoRamCache,
                            onSeeding = session::setSeedingEnabled,
                            onSeedRatio = session::setSeedRatio,
                            onSeedTime = session::setSeedTime,
                            onSeedUpload = session::setSeedUpload,
                            onSeedWiFi = session::setSeedWiFi,
                            onSeedCharging = session::setSeedCharging,
                            onDarkTheme = session::setDarkTheme,
                            onAppTheme = session::setAppTheme,
                            onDynamicColors = session::setDynamicColors,
                            onReducedEffects = session::setReducedEffects,
                            onDirectPlayDefault = session::setDirectPlayDefault,
                            onPlaybackMethod = session::setPlaybackMethod,
                            onAntiDpi = session::setAntiDpi,
                            onCleanup = session::cleanupCache,
                            onClearAll = session::requestClearAll,
                            onStopAll = session::stopAll,
                            onStopAllAndExit = { session.stopAllAndExit() },
                            onClearNativeCategory = { session.clearNativeCache(listOf(it)) },
                            onPickFolder = requestFolder,
                            onClearFolder = session::clearFolder,
                            onIdleDropMinutes = session::setIdleDropMinutes,
                            onNetworkPolicy = app::setTransferNetworkPolicySynced,
                            onDownloadRateKiB = session::setDownloadRateKiB,
                            onPauseOnLowBattery = session::setPauseOnLowBattery,
                        )
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                } else if (detailsEntry != null) {
                    val parsed = remember(detailsEntry.title) { MediaTitleParser.parse(detailsEntry.title) }
                    val card = remember(detailsEntry, metadataMap[parsed.lookupKey]) {
                        LibraryGalleryBuilder.buildCardModel(detailsEntry, metadataMap[parsed.lookupKey])
                    }
                    // Host secundario: consume el inset inferior de navigationBars (LIBRARY_REDESIGN §6.5).
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                            .consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
                    ) {
                        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                            val detailsPlay = session.resolvePlay(
                                titleKey = titleKey(detailsEntry),
                                titleName = card.displayTitle,
                                year = detailsEntry.media?.year,
                                season = detailsEntry.media?.season,
                                episode = detailsEntry.media?.episode,
                                castActive = castState.isConnected,
                            )
                            // Pinned / last version over the internet; never the file of an entry that has one.
                            val onlineSource = when (detailsPlay.primary.kind) {
                                PrimaryKind.PlayPinned -> detailsPlay.pin?.magnet
                                PrimaryKind.PlayLast -> detailsEntry.source.takeIf {
                                    it.startsWith("magnet:") && !isTorrentFileSource(it)
                                }
                                else -> null
                            }
                            MediaDetailsScreen(
                                card = card,
                                showRawFilenames = prefs.showRawFilenames,
                                castState = castState,
                                onOpenCast = { showGlobalCastDevices = true },
                                onBack = { selectedDetailsKey = null },
                                onPlayFile = { entry, file, fromStart ->
                                    session.play(entry, file.index, fromStart)
                                },
                                onPauseResume = { entry ->
                                    when {
                                        entry.downloadShelfState() == DownloadShelfState.ERROR -> session.retry(entry)
                                        entry.paused || entry.engineId == null -> session.resume(entry)
                                        else -> session.pause(entry)
                                    }
                                },
                                onOpenFiles = { entry ->
                                    session.showFiles(entry)
                                },
                                onDelete = { entry ->
                                    session.requestDelete(entry)
                                },
                                isInMyList = savedTorrentKey(detailsEntry.key) in savedTitleKeys,
                                onToggleMyList = { toggleMyListForEntry(detailsEntry) },
                                isSavedTorrent = detailsEntry.key.lowercase(java.util.Locale.ROOT) in savedTorrentHashes,
                                onToggleSaveTorrent = if (detailsLocal == null) {
                                    { session.toggleSaveTorrentEntry(detailsEntry.key) }
                                } else null,
                                onDownloadOffline = if (detailsLocal == null && detailsEntry.directPlay) {
                                    { session.promoteDirectPlayToDownload(detailsEntry) }
                                } else null,
                                primaryAction = detailsPlay.primary,
                                onPlayOnline = onlineSource?.let { magnet ->
                                    {
                                        session.startQuickStream(
                                            torrentId = magnet,
                                            displayTitle = card.displayTitle,
                                            season = detailsPlay.pin?.season ?: detailsEntry.media?.season,
                                            episode = detailsPlay.pin?.episode ?: detailsEntry.media?.episode,
                                            media = detailsEntry.media,
                                        )
                                    }
                                },
                                onFindSource = {
                                    val lib = detailsEntry.media
                                    val parsed = card.parsedTitle
                                    val media = card.metadata ?: MediaMetadata(
                                        id = lib?.id.orEmpty(),
                                        type = lib?.type ?: if (parsed.kind == MediaKind.SERIES || parsed.kind == MediaKind.ANIME || parsed.season != null) "series" else "movie",
                                        title = lib?.title ?: parsed.cleanTitle.ifBlank { detailsEntry.title },
                                        year = lib?.year ?: parsed.year,
                                        posterUrl = lib?.posterUrl,
                                    )
                                    selectedDetailsKey = null
                                    selectedLibrarySection = null
                                    vm.explore.searchSourcesForLibraryMedia(
                                        media = media,
                                        season = lib?.season ?: parsed.season,
                                        episode = lib?.episode ?: parsed.episode,
                                    )
                                    currentTab = MainTab.Search
                                },
                                localItem = detailsLocal,
                                onHideLocal = detailsLocal?.let { local ->
                                    {
                                        session.hideLocal(local.key)
                                        selectedDetailsKey = null
                                    }
                                },
                                onDeleteLocalFile = detailsLocal?.let { local ->
                                    { session.requestDeleteLocal(local.key) }
                                },
                            )
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                        ActiveCastMiniBar(
                            castState = castState,
                            onOpenRemote = { showGlobalCastRemote = true },
                            onTogglePlayPause = app.castManager::togglePlayPause,
                            onNextEpisode = nextCastEpisodeFn,
                            onStopCasting = stopOrDisconnectCast,
                        )
                    }
                } else if (activeCatalogDetail != null && (currentTab == MainTab.Discover || currentTab == MainTab.Library)) {
                    // Host secundario: consume el inset inferior de navigationBars (LIBRARY_REDESIGN §6.5).
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                            .consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
                    ) {
                        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                            CatalogDetailsScreen(
                                detail = activeCatalogDetail,
                                library = engineState.library,
                                isCastingToTv = castState.isConnected,
                                tvCodecProfile = when {
                                    castState.isBrowserConstrainedTarget -> TvCodecProfile.BrowserConstrained
                                    castState.isConnected -> TvCodecProfile.StandardTv
                                    else -> TvCodecProfile.None
                                },
                                castState = castState,
                                onOpenCast = { showGlobalCastDevices = true },
                                onBack = vm.explore::closeCatalogMedia,
                                onSelectSeason = vm.explore::selectDetailSeason,
                                onSelectEpisode = vm.explore::selectDetailEpisode,
                                onLanguageFilterChange = vm.explore::setDetailLanguageFilter,
                                onSortOrderChange = vm.explore::setDetailSortOrder,
                                onToggleShowAll = vm.explore::toggleDetailShowAll,
                                onRetrySearch = vm.explore::retryDetailSearch,
                                onInspectResult = vm.explore::enrichDetailResult,
                                onDiagnoseTop = { ordered -> vm.explore.diagnoseDetailTop(orderedResults = ordered) },
                                onDiagnoseResult = vm.explore::diagnoseDetailCandidate,
                                onStartScan = { n, ordered -> vm.explore.startProgressiveDetailScan(batchSize = n, orderedResults = ordered) },
                                onPauseScan = vm.explore::pauseDetailScan,
                                onResumeScan = vm.explore::resumeDetailScan,
                                onStreamResult = { res, season, ep, titleLabel ->
                                    openSearchResult(
                                        result = res,
                                        directPlay = true,
                                        season = season,
                                        episode = ep,
                                        displayTitle = titleLabel,
                                        media = activeCatalogDetail.media,
                                        onOpenExistingDetails = { key -> selectedDetailsKey = key },
                                    )
                                },
                                onChooseFilesResult = { res, titleLabel ->
                                    openSearchResult(
                                        result = res,
                                        directPlay = false,
                                        displayTitle = titleLabel,
                                        media = activeCatalogDetail.media,
                                        onOpenExistingDetails = { key -> selectedDetailsKey = key },
                                    )
                                },
                                onOpenLibraryEntry = { entry -> selectedDetailsKey = entry.key },
                                onPlayLibraryEntry = { entry, season, ep ->
                                    val epIdx = findMatchingEpisodeFileIndex(entry, season, ep)
                                    val wantsSpecificEpisode = season != null && ep != null
                                    if (epIdx != null || (!wantsSpecificEpisode && !entry.hasMultipleVideos())) {
                                        session.play(entry, epIdx)
                                    } else {
                                        selectedDetailsKey = entry.key
                                    }
                                },
                                onSearchMoreInTab = {
                                    vm.explore.openSearchFromCatalogDetail()
                                    currentTab = MainTab.Search
                                },
                                onScrollChanged = vm.explore::saveDetailScroll,
                                pins = engineState.pins,
                                savedTorrentHashes = savedTorrentHashes,
                                onToggleSaveTorrent = { res ->
                                    toggleSaveTorrentResult(
                                        res,
                                        activeCatalogDetail.media,
                                        activeCatalogDetail.selectedSeason,
                                        activeCatalogDetail.selectedEpisode,
                                    )
                                },
                                onTogglePin = { res, season, ep ->
                                    toggleReleasePin(
                                        result = res,
                                        media = activeCatalogDetail.media,
                                        season = season,
                                        episode = ep,
                                    )
                                },
                                onPlayPinned = { pin, titleLabel ->
                                    val detailMedia = activeCatalogDetail.media
                                    val isSeries = detailMedia.type == "series"
                                    val seasonArg = if (isSeries) activeCatalogDetail.selectedSeason else null
                                    val epArg = if (isSeries) activeCatalogDetail.selectedEpisode else null
                                    // Streams exactly the pinned release (by its magnet), as a sample: nothing is downloaded.
                                    val existing = engineState.library.find { !it.isDeleting && it.key.equals(pin.infohash, true) }
                                    if (existing != null) {
                                        val epIdx = findMatchingEpisodeFileIndex(existing, seasonArg, epArg)
                                        if (epIdx != null || !existing.hasMultipleVideos()) session.play(existing, epIdx)
                                        else selectedDetailsKey = existing.key
                                    } else {
                                        session.startQuickStream(
                                            torrentId = pin.magnet,
                                            displayTitle = titleLabel,
                                            season = seasonArg,
                                            episode = epArg,
                                            media = detailMedia.toLibraryMediaRef(season = seasonArg, episode = epArg),
                                        )
                                    }
                                },
                                onSetPinMode = session::setPinMode,
                                onDownloadResult = { res, titleLabel ->
                                    openSearchResult(
                                        result = res,
                                        directPlay = false,
                                        autoDownload = true,
                                        season = if (activeCatalogDetail.media.type == "series") activeCatalogDetail.selectedSeason else null,
                                        episode = if (activeCatalogDetail.media.type == "series") activeCatalogDetail.selectedEpisode else null,
                                        displayTitle = titleLabel,
                                        media = activeCatalogDetail.media,
                                        onOpenExistingDetails = { key -> selectedDetailsKey = key },
                                    )
                                },
                                isInMyList = activeCatalogDetail.media.id in savedTitleKeys,
                                onToggleMyList = {
                                    val m = activeCatalogDetail.media
                                    val existing = engineState.savedTitles.firstOrNull { it.key == m.id }
                                    if (existing != null) {
                                        unsaveWithUndo(existing)
                                    } else {
                                        session.saveTitle(
                                            SavedTitle(
                                                key = m.id,
                                                mediaId = m.id,
                                                type = m.type,
                                                title = m.title,
                                                year = m.year,
                                                posterUrl = m.posterUrl,
                                                savedAt = System.currentTimeMillis(),
                                            ),
                                        )
                                    }
                                },
                            )
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter),
                            )
                        }
                        ActiveCastMiniBar(
                            castState = castState,
                            onOpenRemote = { showGlobalCastRemote = true },
                            onTogglePlayPause = app.castManager::togglePlayPause,
                            onNextEpisode = nextCastEpisodeFn,
                            onStopCasting = stopOrDisconnectCast,
                        )
                    }
                } else if (selectedLibrarySection != null && currentTab == MainTab.Library) {
                    val activeSection = selectedLibrarySection!!
                    BackHandler { selectedLibrarySection = null }
                    val myListItems = remember(engineState.savedTitles, prefs.hideAdultContent) {
                        engineState.savedTitles.myList(hideAdult = prefs.hideAdultContent)
                    }
                    val historyEntries = remember(engineState.library, prefs.hideAdultContent) {
                        engineState.library.historyRows(hideAdult = prefs.hideAdultContent)
                    }
                    val downloadEntries = remember(engineState.library, prefs.hideAdultContent) {
                        engineState.library.downloadRows(hideAdult = prefs.hideAdultContent)
                    }
                    val freeSpaceText = remember(engineState.freeBytes) {
                        if (engineState.freeBytes > 0L) formatBytes(engineState.freeBytes) else null
                    }
                    // Host secundario: consume el inset inferior de navigationBars (LIBRARY_REDESIGN §6.5).
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                            .consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
                    ) {
                        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                            LibrarySeeAllScreen(
                                section = activeSection,
                                myListItems = myListItems,
                                historyEntries = historyEntries,
                                historyItems = engineState.history,
                                downloadEntries = downloadEntries,
                                allEntries = engineState.library,
                                savedTitleKeys = savedTitleKeys,
                                engineStatusLine = engineState.statusLine,
                                freeSpaceText = freeSpaceText,
                                onBack = { selectedLibrarySection = null },
                                onOpenSavedTitle = openSavedTitle,
                                onOpenEntry = { entry -> selectedDetailsKey = entry.key },
                                onQuickPlayEntry = { entry, file -> session.play(entry, file.index) },
                                onPlayHistoryItem = session::playHistoryItem,
                                onOpenHistoryItem = { item ->
                                    if (engineState.library.any { !it.isDeleting && it.key == item.entryKey }) {
                                        selectedDetailsKey = item.entryKey
                                    } else {
                                        session.playHistoryItem(item)
                                    }
                                },
                                onRemoveHistoryItem = { item -> session.removeHistoryItem(item.id) },
                                onPauseResumeDownload = { entry ->
                                    when {
                                        entry.downloadShelfState() == DownloadShelfState.ERROR -> session.retry(entry)
                                        entry.paused || entry.engineId == null -> session.resume(entry)
                                        else -> session.pause(entry)
                                    }
                                },
                                onToggleMyListForSaved = toggleMyListForSavedTitle,
                                onToggleMyListForEntry = toggleMyListForEntry,
                                onToggleWatched = toggleWatchedForEntry,
                                onRemoveFromHistory = { entry -> session.removeFromHistory(entry.key) },
                                onDeleteDownload = session::requestDelete,
                                onDownloadEntry = session::promoteDirectPlayToDownload,
                                onCastEntry = { entry, file -> castLibraryEntry(entry, file?.index) },
                                pinnedScopes = pinnedScopes,
                                castActive = castState.isConnected,
                                inUseKey = activePlayback?.playbackLeaseKey,
                                onExplore = {
                                    selectedLibrarySection = null
                                    currentTab = MainTab.Discover
                                },
                            )
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                        ActiveCastMiniBar(
                            castState = castState,
                            onOpenRemote = { showGlobalCastRemote = true },
                            onTogglePlayPause = app.castManager::togglePlayPause,
                            onNextEpisode = nextCastEpisodeFn,
                            onStopCasting = stopOrDisconnectCast,
                        )
                    }
                } else {
                    // Main 4-tab CiniTo Shell
                    Scaffold(
                        containerColor = CinemaColors.Background,
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        bottomBar = {
                            Column {
                                ActiveCastMiniBar(
                                    castState = castState,
                                    onOpenRemote = { showGlobalCastRemote = true },
                                    onTogglePlayPause = app.castManager::togglePlayPause,
                                    onNextEpisode = nextCastEpisodeFn,
                                    onStopCasting = stopOrDisconnectCast,
                                )
                                HorizontalDivider(thickness = 0.5.dp, color = CinemaColors.HairlineBorder)
                                NavigationBar(
                                    containerColor = CinemaColors.Surface,
                                    contentColor = CinemaColors.TextPrimary,
                                    tonalElevation = 0.dp,
                                ) {
                                    MainTab.entries.forEach { tab ->
                                        val selected = currentTab == tab
                                        val icon = when (tab) {
                                            MainTab.Library -> if (selected) Icons.Default.VideoLibrary else Icons.Outlined.VideoLibrary
                                            MainTab.Discover -> if (selected) Icons.Default.Explore else Icons.Outlined.Explore
                                            MainTab.Search -> if (selected) Icons.Default.Search else Icons.Outlined.Search
                                            MainTab.Settings -> if (selected) Icons.Default.Settings else Icons.Outlined.Settings
                                        }
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = {
                                                if (tab == MainTab.Library) {
                                                    vm.explore.closeCatalogMedia()
                                                }
                                                currentTab = tab
                                            },
                                            icon = { Icon(icon, contentDescription = tab.label) },
                                            label = { Text(tab.label) },
                                            colors = NavigationBarItemDefaults.colors(
                                                selectedIconColor = CinemaColors.PrimarySoft,
                                                selectedTextColor = CinemaColors.TextPrimary,
                                                indicatorColor = CinemaColors.Primary.copy(alpha = 0.14f),
                                                unselectedIconColor = CinemaColors.TextTertiary,
                                                unselectedTextColor = CinemaColors.TextTertiary,
                                            ),
                                        )
                                    }
                                }
                            }
                        },
                    ) { padding ->
                        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                            if (mobileDataBlocked) {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    color = CinemaColors.Gold.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, CinemaColors.Gold.copy(alpha = 0.45f)),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.WifiOff,
                                            contentDescription = null,
                                            tint = CinemaColors.Gold,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            text = "Solo Wi-Fi activo · Datos móviles bloqueados",
                                            style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                                            color = CinemaColors.TextPrimary,
                                            modifier = Modifier.weight(1f),
                                        )
                                        TextButton(onClick = { currentTab = MainTab.Settings }) {
                                            Text("Ajustes", color = CinemaColors.Gold)
                                        }
                                        TextButton(onClick = { showAllowMobileConfirmDialog = true }) {
                                            Text("Permitir", color = CinemaColors.PrimarySoft)
                                        }
                                    }
                                }
                            }
                            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                                saveableStateHolder.SaveableStateProvider(currentTab.name) {
                                when (currentTab) {
                                    MainTab.Library -> {
                                        val hiddenAdultCount = remember(engineState.library, prefs.hideAdultContent) {
                                            if (prefs.hideAdultContent) {
                                                engineState.library.count(::isAdultEntry)
                                            } else {
                                                0
                                            }
                                        }
                                        GalleryLibraryScreen(
                                            cards = emptyList(),
                                            rawEntries = engineState.library,
                                            metadataMap = metadataMap,
                                            viewMode = prefs.libraryViewMode,
                                            filter = libraryFilter,
                                            sort = librarySort,
                                            searchQuery = librarySearchQuery,
                                            engineStatusLine = engineState.statusLine,
                                            onSearchQueryChange = { librarySearchQuery = it },
                                            onFilterChange = { libraryFilter = it },
                                            onSortChange = { librarySort = it },
                                            onViewModeChange = app.appSettings::setLibraryViewMode,
                                            onOpenDetails = { card -> selectedDetailsKey = card.entry.key },
                                            onQuickPlay = { entry, file -> session.play(entry, file.index) },
                                            onPauseResume = { entry ->
                                                if (entry.paused) session.resume(entry) else session.pause(entry)
                                            },
                                            onOpenAddSheet = session::openAddSheet,
                                            onNavigateDiscover = { currentTab = MainTab.Discover },
                                            onNavigateSearch = { currentTab = MainTab.Search },
                                            castState = castState,
                                            onOpenCast = { showGlobalCastDevices = true },
                                            hiddenAdultCount = hiddenAdultCount,
                                            savedTitles = engineState.savedTitles,
                                            historyItems = engineState.history,
                                            hideAdult = prefs.hideAdultContent,
                                            showMigrationBanner = showMigrationBanner,
                                            onDismissMigrationBanner = dismissMigrationBanner,
                                            onOpenSavedTitle = openSavedTitle,
                                            onOpenEntry = { entry -> selectedDetailsKey = entry.key },
                                            onPlayHistoryItem = session::playHistoryItem,
                                            onOpenHistoryItem = { item ->
                                                if (engineState.library.any { !it.isDeleting && it.key == item.entryKey }) {
                                                    selectedDetailsKey = item.entryKey
                                                } else {
                                                    session.playHistoryItem(item)
                                                }
                                            },
                                            onRemoveHistoryItem = { item -> session.removeHistoryItem(item.id) },
                                            onSeeAllMyList = { selectedLibrarySection = LibrarySection.MY_LIST },
                                            onSeeAllHistory = { selectedLibrarySection = LibrarySection.HISTORY },
                                            onSeeAllDownloads = { selectedLibrarySection = LibrarySection.DOWNLOADS },
                                            onRemoveFromContinue = { entry, file ->
                                                session.removeFromContinue(entry.key, file.index)
                                            },
                                            onToggleMyListForEntry = toggleMyListForEntry,
                                            onToggleMyListForSavedTitle = toggleMyListForSavedTitle,
                                            onToggleWatchedForEntry = toggleWatchedForEntry,
                                            onDownloadEntry = session::promoteDirectPlayToDownload,
                                            onRemoveFromHistory = { entry -> session.removeFromHistory(entry.key) },
                                            onDeleteDownload = session::requestDelete,
                                            localShelf = LocalShelfState(
                                                items = engineState.localItems,
                                                hidden = engineState.hiddenLocals,
                                                scan = engineState.localScan,
                                            ),
                                            localCallbacks = localCallbacks,
                                            pinnedScopes = pinnedScopes,
                                            onScanLocalFolder = session::scanLocalFolder,
                                            inUseKey = activePlayback?.playbackLeaseKey,
                                            onPlaySavedTitle = { saved ->
                                                if (saved.kind == SavedKind.CATALOG) {
                                                    openSavedTitle(saved)
                                                } else {
                                                    val targetHash = saved.torrent?.infohash?.takeIf { it.isNotBlank() }
                                                        ?: saved.key.removePrefix(SAVED_TITLE_BT_PREFIX)
                                                    val matchingEntry = engineState.library.firstOrNull {
                                                        !it.isDeleting && it.key.equals(targetHash, ignoreCase = true)
                                                    }
                                                    val playFile = matchingEntry?.let { entry ->
                                                        entry.resumeFile()
                                                            ?: entry.files.firstOrNull { (it.name.isVideoName() || it.path.isVideoName()) && (it.index in entry.selected || it.isVerifiedComplete) }
                                                            ?: entry.files.firstOrNull { it.name.isVideoName() || it.path.isVideoName() }
                                                    }
                                                    if (matchingEntry != null && playFile != null) {
                                                        session.play(matchingEntry, playFile.index)
                                                    } else if (!saved.torrent?.magnet.isNullOrBlank()) {
                                                        session.startQuickStream(
                                                            torrentId = saved.torrent!!.magnet,
                                                            displayTitle = saved.title,
                                                            season = saved.torrent.season,
                                                            episode = saved.torrent.episode,
                                                        )
                                                    } else {
                                                        openSavedTitle(saved)
                                                    }
                                                }
                                            },
                                        )
                                    }

                                    MainTab.Discover -> DiscoverScreen(
                                        state = discoverState,
                                        metadataEnabled = prefs.metadataLookupEnabled,
                                        catalogRegion = prefs.catalogRegion,
                                        savedTitles = engineState.savedTitles,
                                        onRefresh = { vm.explore.loadDiscover(force = true) },
                                        onSelectCategoryTab = vm.explore::selectDiscoverTab,
                                        onSelectFeed = vm.explore::selectDiscoverFeed,
                                        onSelectGenre = vm.explore::selectDiscoverGenre,
                                        onLoadMore = vm.explore::loadMoreDiscover,
                                        onCatalogQueryChange = vm.explore::onCatalogQueryChange,
                                        onSubmitCatalogSearch = { vm.explore.submitCatalogSearch() },
                                        onClearCatalogSearch = vm.explore::clearCatalogSearch,
                                        onOpenMedia = vm.explore::openCatalogMedia,
                                        onGridScrollChanged = vm.explore::saveDiscoverGridScroll,
                                        onOpenSettings = { currentTab = MainTab.Settings },
                                        onFallbackDirectSearch = { q, cat ->
                                            vm.explore.searchDirectFromDiscover(q, cat)
                                            currentTab = MainTab.Search
                                        },
                                        castState = castState,
                                        onOpenCast = { showGlobalCastDevices = true },
                                        library = engineState.library,
                                        pins = engineState.pins,
                                        primaryActionFor = { meta ->
                                            session.resolvePlay(
                                                titleKey = meta.id,
                                                titleName = meta.title,
                                                year = meta.year,
                                                castActive = castState.isConnected,
                                            ).primary
                                        },
                                        onPlayPrimary = { meta ->
                                            val res = session.resolvePlay(
                                                titleKey = meta.id,
                                                titleName = meta.title,
                                                year = meta.year,
                                                castActive = castState.isConnected,
                                            )
                                            val copyKey = (res.copyChoice as? CopyChoice.Winner)?.copy?.key
                                            val copyEntry = copyKey?.let { k ->
                                                engineState.library.find { it.key == k && !it.isDeleting }
                                                    ?: engineState.localItems.find { it.key == k }?.entry
                                            }
                                            val ambiguous = res.copyChoice as? CopyChoice.Ambiguous
                                            when {
                                                ambiguous != null -> {
                                                    val opts = buildDuplicateOptions(ambiguous.tied, engineState.library, engineState.localItems)
                                                    when {
                                                        opts.size == 1 -> {
                                                            val only = opts.first()
                                                            val entry = engineState.library.find { it.key == only.key && !it.isDeleting }
                                                                ?: engineState.localItems.find { it.key == only.key }?.entry
                                                            if (entry != null) session.play(entry) else vm.explore.openCatalogMedia(meta)
                                                        }
                                                        opts.size > 1 -> pendingDuplicateChoices = meta.title to opts
                                                        else -> vm.explore.openCatalogMedia(meta)
                                                    }
                                                }
                                                res.primary.kind == PrimaryKind.PlayOnPhone && copyEntry != null ->
                                                    session.play(copyEntry)
                                                res.primary.kind == PrimaryKind.PlayPinned && res.pin != null ->
                                                    session.startQuickStream(
                                                        torrentId = res.pin.magnet,
                                                        displayTitle = meta.title,
                                                        season = res.pin.season,
                                                        episode = res.pin.episode,
                                                        media = meta.toLibraryMediaRef(res.pin.season, res.pin.episode),
                                                    )
                                                else -> vm.explore.openCatalogMedia(meta)
                                            }
                                        },
                                    )

                                    MainTab.Search -> SearchScreen(
                                        state = searchState,
                                        recentQueries = prefs.recentSearchQueries,
                                        enabledProviderIds = prefs.enabledProviderIds,
                                        disabledAdultProviderIds = prefs.disabledAdultProviderIds,
                                        torznabConfigs = torznabConfigs,
                                        builtinProviderInfos = app.searchService.allBuiltinInfos(),
                                        library = engineState.library,
                                        hideAdultContent = prefs.hideAdultContent,
                                        adultOnlySearch = prefs.adultOnlySearch,
                                        onDisableAdultOnlySearch = { app.appSettings.setAdultOnlySearch(false) },
                                        onToggleHideDeadResults = vm.explore::setHideDeadSearchResults,
                                        isCastingToTv = castState.isConnected,
                                        tvCodecProfile = when {
                                            castState.isBrowserConstrainedTarget -> TvCodecProfile.BrowserConstrained
                                            castState.isConnected -> TvCodecProfile.StandardTv
                                            else -> TvCodecProfile.None
                                        },
                                        castState = castState,
                                        onOpenCast = { showGlobalCastDevices = true },
                                        onQueryChange = vm.explore::onSearchQueryChange,
                                        onSubmitSearch = { override -> vm.explore.submitSearch(override) },
                                        onClearSearch = vm.explore::clearSearch,
                                        onCategoryChange = vm.explore::setSearchCategory,
                                        onSortOrderChange = vm.explore::setSearchSortOrder,
                                        onLanguageFilterChange = vm.explore::setSearchLanguageFilter,
                                        onRawServerQueryChange = vm.explore::setRawServerQuery,
                                        onRetrySearch = vm.explore::retrySearch,
                                        onInspectResult = vm.explore::enrichSearchResult,
                                        onDiagnoseTop = { ordered -> vm.explore.diagnoseSearchTop(orderedResults = ordered) },
                                        onDiagnoseResult = vm.explore::diagnoseSearchCandidate,
                                        onStartScan = { n, ordered -> vm.explore.startProgressiveSearchScan(batchSize = n, orderedResults = ordered) },
                                        onPauseScan = vm.explore::pauseSearchScan,
                                        onResumeScan = vm.explore::resumeSearchScan,
                                        onStreamResult = { res, season, ep ->
                                            openSearchResult(
                                                result = res,
                                                directPlay = true,
                                                season = season,
                                                episode = ep,
                                                displayTitle = res.parsed.cleanTitle,
                                                media = vm.explore.currentSearchMedia(),
                                                onOpenExistingDetails = { key -> selectedDetailsKey = key },
                                            )
                                        },
                                        onChooseFilesResult = { res ->
                                            openSearchResult(
                                                result = res,
                                                directPlay = false,
                                                displayTitle = res.parsed.cleanTitle,
                                                media = vm.explore.currentSearchMedia(),
                                                onOpenExistingDetails = { key -> selectedDetailsKey = key },
                                            )
                                        },
                                        pins = engineState.pins,
                                        savedTorrentHashes = savedTorrentHashes,
                                        onToggleSaveTorrent = { res ->
                                            toggleSaveTorrentResult(
                                                res,
                                                vm.explore.currentSearchMedia(),
                                                searchState.activeSeasonHint,
                                                searchState.activeEpisodeHint,
                                            )
                                        },
                                        activeMediaId = vm.explore.currentSearchMedia()?.id,
                                        onTogglePin = { res ->
                                            toggleReleasePin(
                                                result = res,
                                                media = vm.explore.currentSearchMedia(),
                                                season = searchState.activeSeasonHint,
                                                episode = searchState.activeEpisodeHint,
                                            )
                                        },
                                        onDownloadResult = { res ->
                                            openSearchResult(
                                                result = res,
                                                directPlay = false,
                                                autoDownload = true,
                                                displayTitle = res.parsed.cleanTitle,
                                                media = vm.explore.currentSearchMedia(),
                                                onOpenExistingDetails = { key -> selectedDetailsKey = key },
                                            )
                                        },
                                        onRemoveRecentQuery = app.appSettings::removeRecentSearchQuery,
                                        onClearRecentQueries = app.appSettings::clearRecentSearchQueries,
                                        onReturnToCatalog = {
                                            if (vm.explore.returnFromSearchToCatalog()) {
                                                currentTab = MainTab.Discover
                                            }
                                        },
                                        onOpenMagnetSheet = session::openAddSheet,
                                        onScrollChanged = vm.explore::saveSearchScroll,
                                    )

                                    MainTab.Settings -> CineSettingsScreen(
                                        prefs = prefs,
                                        engineState = engineState,
                                        builtinProviders = app.searchService.allBuiltinInfos(),
                                        torznabConfigs = torznabConfigs,
                                        onPreferredAudioLang = app.appSettings::setPreferredAudioLanguage,
                                        onPreferredSubtitleLang = app.appSettings::setPreferredSubtitleLanguage,
                                        onSubtitlesDefault = app.appSettings::setSubtitlesEnabledByDefault,
                                        onSubtitleStyle = vm::updateSubtitleStyle,
                                        onUseExternalPlayer = app.appSettings::setUseExternalPlayer,
                                        onDohProvider = { provider ->
                                            app.appSettings.setDohProvider(provider)
                                            app.networkClient.setDohProvider(provider)
                                        },
                                        onMetadataLookup = { enabled ->
                                            app.appSettings.setMetadataLookupEnabled(enabled)
                                            app.metadataRepository.lookupEnabled = enabled
                                        },
                                        onCatalogRegion = { region ->
                                            app.appSettings.setCatalogRegion(region)
                                            app.metadataRepository.catalogRegion = region
                                            vm.explore.clearMetadataCacheAndReload(reloadDiscover = true)
                                        },
                                        onSearchLanguageFilter = app.appSettings::setSearchLanguageFilter,
                                        onPlayabilityDiagnosticsMode = app.appSettings::setPlayabilityDiagnosticsMode,
                                        onSaveTmdbApiKey = { key ->
                                            app.appSettings.setTmdbApiKey(key)
                                            app.metadataRepository.tmdbApiKey = app.appSettings.getTmdbApiKey()
                                            vm.explore.clearMetadataCacheAndReload(reloadDiscover = true)
                                        },
                                        onClearMetadataCache = {
                                            vm.explore.clearMetadataCacheAndReload(reloadDiscover = false)
                                            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                                runCatching {
                                                    val loader = coil3.SingletonImageLoader.get(this@MainActivity)
                                                    loader.memoryCache?.clear()
                                                    loader.diskCache?.clear()
                                                }
                                            }
                                            vm.postInfo("Caché de pósters y catálogo limpiada")
                                        },
                                        onShowRawFilenames = app.appSettings::setShowRawFilenames,
                                        onBroadGeneralSearch = app.appSettings::setBroadGeneralSearchEnabled,
                                        onHideAdultContent = app.appSettings::setHideAdultContent,
                                        onAdultOnlySearch = app.appSettings::setAdultOnlySearch,
                                        onToggleProvider = app.appSettings::toggleSearchProvider,
                                        onToggleAdultProvider = app.appSettings::setAdultProviderEnabled,
                                        onAddTorznab = { name, url, apiKey, cats ->
                                            val saved = app.torznabStore.addOrUpdate(name, url, apiKey, cats)
                                            if (saved != null) {
                                                vm.postInfo("Proveedor «${saved.name}» guardado")
                                            } else {
                                                vm.postInfo("URL o datos inválidos para Torznab")
                                            }
                                        },
                                        onRemoveTorznab = app.torznabStore::remove,
                                        onPickFolder = requestFolder,
                                        onDirectPlayDefault = session::setDirectPlayDefault,
                                        onAllowMobileData = app::setAllowMobileDataEnabled,
                                        onNetworkPolicy = app::setTransferNetworkPolicySynced,
                                        onCleanupEngineCache = session::cleanupCache,
                                        onOpenAdvancedEngineSettings = { showAdvancedEngineSettings = true },
                                        onBackupPins = app::setBackupPinsEnabled,
                                        onLocalMetadataLookup = app.appSettings::setLocalMetadataLookupEnabled,
                                        onScanLocalFolder = session::scanLocalFolder,
                                        onAcknowledgeLocalVolume = session::acknowledgeLocalVolumeRoot,
                                        onRestoreLocal = { item -> session.restoreLocal(item.key) },
                                        onAddExtraFolder = {
                                            runCatching { extraFolderPicker.launch(null) }
                                                .onFailure { err ->
                                                    app.diagnosticsService.record(
                                                        org.cinito.online.diagnostics.DiagSubsystem.APP,
                                                        org.cinito.online.diagnostics.DiagLevel.ERROR,
                                                        "saf_extra_folder",
                                                        "Failed to launch extra folder picker: ${err.javaClass.simpleName}: ${err.message}",
                                                    )
                                                    session.showError("No se pudo abrir el selector de carpetas.")
                                                }
                                        },
                                        onRemoveExtraFolder = session::removeExtraFolder,
                                        onAcknowledgeExtraVolume = session::acknowledgeExtraVolumeRoot,
                                        onPickLocalFiles = {
                                            runCatching { pickedFilesPicker.launch(arrayOf("video/*")) }
                                                .onFailure { err ->
                                                    app.diagnosticsService.record(
                                                        org.cinito.online.diagnostics.DiagSubsystem.APP,
                                                        org.cinito.online.diagnostics.DiagLevel.ERROR,
                                                        "saf_pick_files",
                                                        "Failed to launch video picker: ${err.javaClass.simpleName}: ${err.message}",
                                                    )
                                                    session.showError("No se pudo abrir el selector de videos.")
                                                }
                                        },
                                        onDefaultPinMode = session::setDefaultPinMode,
                                        onExportBetaDiagnostics = {
                                            runCatching {
                                                val report = app.exportBetaDiagnosticsJson()
                                                val share = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_SUBJECT, "CiniTo diagnóstico beta")
                                                    putExtra(Intent.EXTRA_TEXT, report)
                                                }
                                                this@MainActivity.startActivity(Intent.createChooser(share, "Exportar diagnóstico beta"))
                                            }.onFailure { err ->
                                                app.diagnosticsService.recordException(
                                                    org.cinito.online.diagnostics.DiagSubsystem.APP,
                                                    "export_beta_diag",
                                                    "Failed to share beta diagnostics",
                                                    err,
                                                )
                                                session.showError("No se pudo exportar el diagnóstico beta")
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        }
                    }
                }

                if (showAllowMobileConfirmDialog) {
                    AlertDialog(
                        onDismissRequest = { showAllowMobileConfirmDialog = false },
                        title = { Text("¿Permitir uso de datos móviles?") },
                        text = {
                            Text("La aplicación está configurada en modo Solo Wi-Fi por defecto para evitar consumo de tu plan de datos. ¿Quieres activar el uso con datos móviles ahora?")
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    app.setAllowMobileDataEnabled(true)
                                    showAllowMobileConfirmDialog = false
                                },
                            ) {
                                Text("Activar datos móviles")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showAllowMobileConfirmDialog = false }) {
                                Text("Mantener Solo Wi-Fi")
                            }
                        },
                    )
                }

                // 1-tap streaming preparing sheet overlay
                if (engineState.prepareMode == PrepareMode.QuickStream) {
                    QuickStreamSheet(
                        target = engineState.quickStreamTarget,
                        draft = engineState.prepare,
                        error = engineState.error,
                        sourceStatus = engineState.sourceStatus,
                        onSwitchToChooseFiles = session::switchQuickStreamToFileChooser,
                        onRetry = session::retryQuickPrepare,
                        onCancel = session::cancelQuickPrepare,
                    )
                }

                // Shared modal AddSheet / Delete / ClearAll / Diagnostics
                if (engineState.addSheetOpen) {
                    val prefetch = engineState.prepare?.takeIf {
                        it.source == engineState.magnetDraft.trim() ||
                            (engineState.magnetDraft.isBlank() && isTorrentFileSource(it.source))
                    }
                    val existing = existingLibraryEntry(engineState)
                    AddSheet(
                        magnet = engineState.magnetDraft,
                        engineReady = engineState.engineReady,
                        error = engineState.error,
                        status = engineState.sourceStatus ?: prefetchStatus(prefetch),
                        connecting = engineState.sourceStatus != null ||
                            prefetch != null && prefetch.torrent?.ready != true && existing == null,
                        sourceFileName = prefetch?.source?.takeIf(::isTorrentFileSource)?.let(::torrentFileName),
                        onMagnet = session::setMagnet,
                        onAdd = session::addCurrent,
                        onOpenFile = ::pickTorrentFile,
                        onDismiss = session::closeAddSheet,
                        draft = prefetch,
                        freeBytes = engineState.freeBytes,
                        destination = engineState.storageFolderName,
                        onToggle = session::toggleFile,
                        onSelectAll = session::selectAllFiles,
                        onSelectNone = session::selectNoFiles,
                        onSelectVideos = session::selectVideoFiles,
                        onDownload = session::startDownload,
                        onDirectPlay = session::startDirectPlay,
                        onSaveTorrent = session::savePreparedTorrentForStreaming,
                        directPlayDefault = engineState.directPlayDefault,
                        existingEntry = existing,
                        onOpenExisting = existing?.let {
                            {
                                session.closeAddSheet()
                                selectedDetailsKey = it.key
                            }
                        },
                    )
                }
                engineState.deleteRequest?.let { req ->
                    val targetEntry = engineState.library.find { it.key == req.key }
                    val freedBytes = targetEntry?.let { entry ->
                        entry.downloaded.takeIf { it > 0L } ?: entry.total
                    } ?: 0L
                    val inMyList = targetEntry != null &&
                        (titleKey(targetEntry) in savedTitleKeys || savedTorrentKey(targetEntry.key) in savedTitleKeys)
                    DeleteDialog(
                        title = req.title,
                        onEraseFiles = {
                            if (selectedDetailsKey == req.key) selectedDetailsKey = null
                            session.deleteErase()
                        },
                        onDismiss = session::dismissDelete,
                        freedBytes = freedBytes,
                        inMyList = inMyList,
                    )
                }
                engineState.localDeleteRequest?.let { req ->
                    val d = req.model
                    AlertDialog(
                        onDismissRequest = session::dismissDeleteLocal,
                        title = { Text(d.title) },
                        text = { Text(d.body) },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    if (selectedDetailsKey == req.key) selectedDetailsKey = null
                                    session.confirmDeleteLocal()
                                },
                            ) { Text(d.confirmLabel, color = CinemaColors.Danger) }
                        },
                        dismissButton = {
                            TextButton(onClick = session::dismissDeleteLocal) { Text(d.cancelLabel) }
                        },
                    )
                }
                pendingDuplicateChoices?.let { (dupTitle, options) ->
                    AlertDialog(
                        onDismissRequest = { pendingDuplicateChoices = null },
                        title = { Text("Elegir copia de $dupTitle") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                options.forEach { opt ->
                                    OutlinedButton(
                                        onClick = {
                                            pendingDuplicateChoices = null
                                            val entry = engineState.library.find { it.key == opt.key && !it.isDeleting }
                                                ?: engineState.localItems.find { it.key == opt.key }?.entry
                                            if (entry != null) session.play(entry)
                                        },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                    ) {
                                        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(opt.summary, style = MaterialTheme.typography.bodyMedium, color = CinemaColors.TextPrimary)
                                            Text(opt.fileName, style = MaterialTheme.typography.bodySmall, color = CinemaColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {},
                        dismissButton = {
                            TextButton(onClick = { pendingDuplicateChoices = null }) { Text("Cancelar") }
                        },
                    )
                }
                if (engineState.clearAllConfirm) {
                    ClearAllDialog(
                        onConfirm = session::confirmClearAll,
                        onDismiss = session::dismissClearAll,
                    )
                }
                engineState.diagnosticsPreview?.let { report ->
                    AlertDialog(
                        onDismissRequest = session::closeDiagnostics,
                        title = { Text("Diagnóstico") },
                        text = { Text(report) },
                        confirmButton = { TextButton(onClick = session::shareDiagnostics) { Text("Compartir") } },
                        dismissButton = { TextButton(onClick = session::closeDiagnostics) { Text("Cerrar") } },
                    )
                }

                }

                val showCastRemote = castState.isConnected && !playerState.isInPipMode &&
                    (showGlobalCastRemote || (playback != null && !playerMinimized))
                if (showCastRemote) {
                    BackHandler {
                        showGlobalCastRemote = false
                        vm.minimizePlayer()
                    }
                    CastRemoteOverlay(
                        castState = castState,
                        overlayState = castOverlayState,
                        actions = castUiActions,
                        isSavedTorrent = activePlaybackEntry != null &&
                            activePlaybackEntry.key.lowercase(java.util.Locale.ROOT) in savedTorrentHashes,
                        onToggleSaveTorrent = activePlaybackEntry?.let { entry ->
                            { session.toggleSaveTorrentEntry(entry.key) }
                        },
                        onBack = {
                            showGlobalCastRemote = false
                            vm.minimizePlayer()
                        },
                    )
                }

                if (showGlobalCastDevices) {
                    GlobalCastDeviceSheet(
                        castState = castState,
                        actions = castUiActions,
                        subtitleStyle = prefs.subtitleStyle,
                        showOpenRemoteButton = !showCastRemote,
                        onDismiss = { showGlobalCastDevices = false },
                    )
                }
            }
        }
    }

    private fun openSearchResult(
        result: TorrentSearchResult,
        directPlay: Boolean,
        season: Int? = null,
        episode: Int? = null,
        displayTitle: String? = null,
        media: MediaMetadata? = null,
        autoDownload: Boolean = false,
        onOpenExistingDetails: (String) -> Unit,
    ) {
        vm.explore.cancelProbeAndClaimOwnership(result)
        val hash = result.normalizedInfoHash ?: result.infoHash ?: infoHashFromMagnet(result.magnetUri)
        val existing = hash?.let { h -> session.ui.value.library.find { !it.isDeleting && it.key.equals(h, true) } }
        if (existing != null) {
            if (directPlay) {
                val epIdx = findMatchingEpisodeFileIndex(existing, season, episode)
                if (epIdx != null || !existing.hasMultipleVideos()) {
                    session.play(existing, epIdx)
                } else {
                    onOpenExistingDetails(existing.key)
                }
            } else if (autoDownload && existing.directPlay) {
                session.promoteDirectPlayToDownload(existing)
            } else {
                onOpenExistingDetails(existing.key)
            }
            return
        }
        val titleLabel = displayTitle?.takeIf { it.isNotBlank() } ?: result.parsed.cleanTitle
        val mediaRef = media?.toLibraryMediaRef(season = season, episode = episode)
        if (directPlay) {
            session.startQuickStream(
                torrentId = result.magnetUri,
                displayTitle = titleLabel,
                season = season,
                episode = episode,
                reportedSeeders = result.seeders,
                reportedPeers = result.peers,
                media = mediaRef,
            )
        } else {
            if (autoDownload) {
                pendingAutoDownloadSource = result.magnetUri
                vm.postInfo(getString(R.string.snackbar_download_preparing))
            }
            session.openFileChooserForMagnet(
                torrentId = result.magnetUri,
                displayTitle = titleLabel,
                reportedSeeders = result.seeders,
                reportedPeers = result.peers,
                media = mediaRef,
            )
        }
    }

    /**
     * «Fijar versión» toggle of a release row: pins this exact release for (title, season, episode),
     * replacing the previous pin (Deshacer comes from the session notice), or unpins it when it already is
     * the pinned one. It never downloads. First use explains that nothing is downloaded.
     */
    private fun toggleReleasePin(
        result: TorrentSearchResult,
        media: MediaMetadata?,
        season: Int?,
        episode: Int?,
    ) {
        val hash = releaseInfoHash(result) ?: return
        val key = releaseTitleKey(media?.id, result) ?: return
        val scopeSeason = if (media?.type == "series") season else null
        val scopeEpisode = if (media?.type == "series") episode else null
        val current = pinFor(session.ui.value.pins, key, scopeSeason, scopeEpisode)
        if (current != null && current.infohash == hash &&
            current.season == scopeSeason && current.episode == scopeEpisode
        ) {
            session.unpinVersion(PinScope(key, scopeSeason, scopeEpisode))
            return
        }
        val now = System.currentTimeMillis()
        val pin = pinFromResult(result, key, scopeSeason, scopeEpisode, now) ?: return
        val title = SavedTitle(
            key = key,
            mediaId = media?.id?.takeIf { it.isNotBlank() },
            type = media?.type,
            title = media?.title?.takeIf { it.isNotBlank() } ?: result.parsed.cleanTitle,
            year = media?.year,
            posterUrl = media?.posterUrl,
            savedAt = now,
        )
        session.pinVersion(title, pin)
        val prefs = getSharedPreferences(UI_HINTS_PREFS, MODE_PRIVATE)
        if (!prefs.getBoolean(HINT_PIN_FIRST_USE, false)) {
            prefs.edit().putBoolean(HINT_PIN_FIRST_USE, true).apply()
            vm.postInfo(getString(R.string.snackbar_pin_first_use))
        }
    }

    /**
     * Closing the file selector of a catalog release with its metadata loaded keeps that choice as the
     * pinned version of the title (no download). Releases without catalog media are left alone.
     */
    private fun pinPreparedVersionOnClose(state: UiState) {
        val draft = state.prepare ?: return
        val torrent = draft.torrent ?: return
        val media = state.quickStreamTarget?.media ?: return
        val titleKey = media.id?.takeIf { it.isNotBlank() } ?: return
        val hash = torrent.infoHash ?: return
        val now = System.currentTimeMillis()
        val pin = normalizePin(
            PinnedSource(
                titleKey = titleKey,
                season = media.season,
                episode = media.episode,
                infohash = hash,
                magnet = torrent.magnetURI?.takeIf { it.isNotBlank() } ?: draft.source,
                name = torrent.name ?: media.title,
                sizeBytes = torrent.length.takeIf { it > 0 },
                quality = extractQuality(torrent.name.orEmpty()),
                languages = emptyList(),
                fileIndices = null,
                providerId = null,
                pinnedAt = now,
            ),
        ) ?: return
        session.pinVersion(
            SavedTitle(
                key = titleKey,
                mediaId = titleKey,
                type = media.type,
                title = media.title,
                year = media.year,
                posterUrl = media.posterUrl,
                savedAt = now,
            ),
            pin,
        )
    }

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (vm.activePlaybackEvent.value == null) return
            when (intent?.action) {
                ACTION_PIP_PLAY_PAUSE -> vm.playerController.togglePlayPause()
                ACTION_PIP_SEEK_BACK -> vm.playerController.seekBy(-10_000L)
                ACTION_PIP_SEEK_FORWARD -> vm.playerController.seekBy(10_000L)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildPipParams(): PictureInPictureParams {
        val state = vm.playerController.state.value
        val (w, h) = CinemaPlayerUiLogic.pipAspectRatio(state.videoWidth, state.videoHeight)
        val rewIntent = PendingIntent.getBroadcast(
            this,
            101,
            Intent(ACTION_PIP_SEEK_BACK).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val playPauseIntent = PendingIntent.getBroadcast(
            this,
            102,
            Intent(ACTION_PIP_PLAY_PAUSE).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val fwdIntent = PendingIntent.getBroadcast(
            this,
            103,
            Intent(ACTION_PIP_SEEK_FORWARD).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val actions = listOf(
            RemoteAction(
                AndroidIcon.createWithResource(this, android.R.drawable.ic_media_rew),
                "Retroceder 10s",
                "Retroceder 10 segundos",
                rewIntent,
            ),
            RemoteAction(
                AndroidIcon.createWithResource(
                    this,
                    if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                ),
                if (state.isPlaying) "Pausar" else "Reproducir",
                if (state.isPlaying) "Pausar video" else "Reproducir video",
                playPauseIntent,
            ),
            RemoteAction(
                AndroidIcon.createWithResource(this, android.R.drawable.ic_media_ff),
                "Adelantar 10s",
                "Adelantar 10 segundos",
                fwdIntent,
            ),
        )
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational(w, h))
            .setActions(actions)
            .build()
    }

    private fun enterPipIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            val entered = runCatching { enterPictureInPictureMode(buildPipParams()) }.getOrDefault(false)
            if (!entered) {
                vm.postInfo("Picture-in-Picture está desactivado en los ajustes del sistema.")
            }
        } else {
            vm.postInfo("Picture-in-Picture no es compatible con este dispositivo.")
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        vm.playerController.setInPipMode(isInPictureInPictureMode)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (vm.activePlaybackEvent.value != null &&
            vm.playerController.state.value.isPlaying &&
            !app.castManager.session.value.isConnected
        ) {
            enterPipIfSupported()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    override fun onStart() {
        super.onStart()
        app.setCurrentActivity(this)
        session.onForeground()
    }

    override fun onStop() {
        if (pendingHistoryRemovalKeys.isNotEmpty()) {
            pendingHistoryRemovalKeys.toList().forEach { key ->
                session.finalizeRemoveFromHistory(key)
            }
            pendingHistoryRemovalKeys.clear()
        }
        if (!isInPictureInPictureMode && !isChangingConfigurations && !app.castManager.session.value.isConnected) {
            vm.playerController.pause()
        }
        if (isFinishing) app.clearCurrentActivity(this)
        super.onStop()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(pipActionReceiver) }
        app.clearCurrentActivity(this)
        super.onDestroy()
    }

    companion object {
        private const val ACTION_PIP_PLAY_PAUSE = "org.cinito.online.action.PIP_PLAY_PAUSE"
        private const val ACTION_PIP_SEEK_BACK = "org.cinito.online.action.PIP_SEEK_BACK"
        private const val ACTION_PIP_SEEK_FORWARD = "org.cinito.online.action.PIP_SEEK_FORWARD"
        private const val UI_HINTS_PREFS = "cinito_ui_hints"
        private const val HINT_PIN_FIRST_USE = "pin_first_use_shown"
        private const val AUTO_DOWNLOAD_TIMEOUT_MS = 45_000L
    }

    private fun handleEvent(event: UiEvent) {
        when (event) {
            UiEvent.PickTorrent -> pickTorrentFile()
            UiEvent.PickFolder -> try {
                folderPicker.launch(null)
            } catch (err: Exception) {
                app.diagnosticsService.recordException(
                    org.cinito.online.diagnostics.DiagSubsystem.LOCAL_STORAGE,
                    "saf_pick_folder",
                    "Failed to launch folder picker",
                    err,
                )
                session.showError("No se pudo abrir el selector de carpetas.")
            }
            is UiEvent.PickFileForRepair -> {
                pendingRepairTarget = Pair(event.entryKey, event.fileIndex)
                pendingRepairNeedsWrite = session.ui.value.library
                    .firstOrNull { it.key == event.entryKey }
                    ?.files?.firstOrNull { it.index == event.fileIndex }
                    ?.let(::repairNeedsWrite) ?: false
                try {
                    fileRepairPicker.launch(arrayOf("*/*"))
                } catch (err: Exception) {
                    app.diagnosticsService.recordException(
                        org.cinito.online.diagnostics.DiagSubsystem.LOCAL_STORAGE,
                        "saf_pick_repair",
                        "Failed to launch repair file picker",
                        err,
                    )
                    session.showError("No se pudo abrir el selector de archivos.")
                }
            }
            UiEvent.RequestNotifications -> requestNotifications()
            is UiEvent.OpenContent -> {
                val isVideo = event.mime.startsWith("video/") || event.mime.startsWith("audio/")
                if (isVideo && (app.castManager.session.value.isConnected || !app.appSettings.preferences.value.useExternalPlayer)) {
                    vm.startIntegratedPlayback(event)
                } else {
                    openExternalContent(event)
                }
            }
            is UiEvent.ShareText -> startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, event.text)
                    },
                    "Compartir diagnóstico",
                ),
            )
            UiEvent.ExitApp -> finish()
            // M3: Snackbar "Descarga iniciada · Ver" / Deshacer (docs/LIBRARY_REDESIGN.md §2.2.7)
            is UiEvent.DownloadStarted, is UiEvent.HistoryRemoved -> Unit
        }
    }

    private fun handleIncoming(intent: Intent?) {
        if (intent?.action !in setOf(Intent.ACTION_VIEW, Intent.ACTION_SEND)) return
        try {
            val stream = if (Build.VERSION.SDK_INT >= 33) {
                intent?.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent?.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            }
            val source = intent?.data ?: stream
            if (source?.scheme == "content") {
                session.openTorrent(source)
                return
            }
            val text = source?.toString() ?: intent?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            val supported = extractTorrentLink(text)
            if (supported != null) {
                val hash = infoHashFromMagnet(supported)
                val existing = hash?.let { h -> session.ui.value.library.find { it.key.equals(h, true) } }
                if (existing != null) {
                    session.openDetails(existing.key)
                } else {
                    session.add(supported)
                }
            } else {
                session.showError(
                    if (source?.scheme == "file") "Abre el archivo .torrent usando el selector dentro de Agregar."
                    else "Abre un enlace magnet, una URL .torrent o comparte un archivo .torrent.",
                )
            }
        } catch (_: RuntimeException) {
            session.showError("No se pudo leer este elemento compartido.")
        }
    }

    private fun pickTorrentFile() {
        try {
            torrentPicker.launch(arrayOf("application/x-bittorrent", "*/*"))
        } catch (_: ActivityNotFoundException) {
            session.showError("No hay selector de archivos disponible en este dispositivo.")
        } catch (_: SecurityException) {
            session.showError("No se pudo abrir el selector de archivos.")
        }
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun resolveDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun openExternalContent(event: UiEvent.OpenContent) {
        val uri = Uri.parse(event.uri)
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, event.mime)
            val grants = (listOf(PlaybackItem(event.uri, event.name)) + event.playlist + event.subtitles)
                .distinctBy { it.uri }.filter { Uri.parse(it.uri).scheme == "content" }
            if (grants.isNotEmpty()) {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newRawUri(grants.first().name, Uri.parse(grants.first().uri)).apply {
                    grants.drop(1).forEach { addItem(ClipData.Item(Uri.parse(it.uri))) }
                }
            }
            putExtra(Intent.EXTRA_TITLE, event.name)
            putExtra("title", event.name)
            putExtra("return_result", true)
            putExtra("position", event.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            putExtra("video_list", event.playlist.map { Uri.parse(it.uri) }.toTypedArray())
            putExtra("video_list.name", event.playlist.map { it.name }.toTypedArray())
            putExtra("video_list.filename", event.playlist.map { it.name }.toTypedArray())
            putExtra("video_list_is_explicit", true)
            putExtra("subs", event.subtitles.map { Uri.parse(it.uri) }.toTypedArray())
            putExtra("subs.name", event.subtitles.map { it.name }.toTypedArray())
            putExtra("subs.enable", event.subtitles.take(1).map { Uri.parse(it.uri) }.toTypedArray())
            event.subtitles.firstOrNull()?.let { putExtra("subtitles_location", it.uri) }
        }
        launchedPlaybackUri = event.uri
        launchedPlaybackItems = event.playlist.map { it.uri }.toSet()
        launchedBookmarkUris = event.bookmarkUris
        launchedExternalAtMs = System.currentTimeMillis()
        event.playbackLeaseKey?.let { app.httpPlaybackLease.begin(event.uri, it) }
        try {
            externalViewer.launch(view)
        } catch (_: Exception) {
            app.httpPlaybackLease.finish(event.uri)
            session.finishPlayback(event.bookmarkUris[event.uri] ?: event.uri)
            launchedPlaybackUri = null
            launchedPlaybackItems = emptySet()
            launchedBookmarkUris = emptyMap()
            launchedExternalAtMs = 0L
            session.showError("No se encontró un reproductor externo compatible (VLC, MPV, Just Player).")
        }
    }
}

private fun existingLibraryEntry(state: UiState): DownloadEntry? {
    val hash = infoHashFromMagnet(state.magnetDraft) ?: state.prepare?.torrent?.infoHash
    return state.library.find { entry ->
        (hash != null && entry.key.equals(hash, true)) ||
            (state.prepare?.engineId != null && entry.engineId == state.prepare.engineId)
    }
}

private fun findMatchingEntry(
    library: List<DownloadEntry>,
    playback: UiEvent.OpenContent,
): DownloadEntry? = library.find { e ->
    e.key == playback.playbackLeaseKey ||
        e.files.any { PlaybackProvider.uriFor(e, it).toString() == playback.uri } ||
        playback.bookmarkUris.values.any { bUri ->
            e.files.any { PlaybackProvider.uriFor(e, it).toString() == bUri }
        }
}

@Composable
private fun ActiveCastMiniBar(
    castState: CastSessionState,
    onOpenRemote: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNextEpisode: (() -> Unit)? = null,
    onStopCasting: () -> Unit,
) {
    if (!castState.isConnected) return
    CastMiniControlBar(
        castState = castState,
        onOpenRemote = onOpenRemote,
        onTogglePlayPause = onTogglePlayPause,
        onNextEpisode = onNextEpisode,
        onStopCasting = onStopCasting,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GlobalCastDeviceSheet(
    castState: CastSessionState,
    actions: CastUiActions,
    subtitleStyle: SubtitleStyleConfig,
    showOpenRemoteButton: Boolean,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.Surface,
        contentColor = CinemaColors.TextPrimary,
    ) {
        CastDeviceSheetContent(
            castState = castState,
            actions = actions,
            subtitleStyle = subtitleStyle,
            showOpenRemoteButton = showOpenRemoteButton,
            onDismiss = onDismiss,
        )
    }
}

private fun MediaMetadata.toLibraryMediaRef(
    season: Int? = null,
    episode: Int? = null,
): LibraryMediaRef = LibraryMediaRef(
    id = id.takeIf { it.isNotBlank() },
    type = type.takeIf { it.isNotBlank() },
    title = title,
    year = year,
    posterUrl = posterUrl,
    season = season,
    episode = episode,
)

private fun LibraryMediaRef?.isMissingOrIncomplete(): Boolean =
    this == null || id.isNullOrBlank() || posterUrl.isNullOrBlank()

private fun SavedTitle.toMediaMetadata(): MediaMetadata = MediaMetadata(
    id = mediaId?.takeIf { it.isNotBlank() } ?: key,
    type = if (type.equals("series", ignoreCase = true)) "series" else "movie",
    title = title,
    year = year,
    posterUrl = posterUrl,
)
