package org.cinito.online.cast

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.cinito.online.network.DohProvider
import org.cinito.online.network.HardenedNetworkClient
import org.cinito.online.settings.SubtitleStyleConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import webtor.app.PlaybackItem

/**
 * Characterization and regression tests for the TV control commands exposed by [CastManager]
 * (play/pause, seek, volume, mute, remote keys, audio) and for connect-time failure handling.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CastManagerCommandsTest {
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class ScriptedClient : CastSessionClient {
        override val canReuseConnection: Boolean = true
        var connectIdleBehavior: suspend () -> Boolean = { true }
        var commandFailure: Throwable? = null
        var remoteKeyResult: Boolean = true
        var audioFailure: Throwable? = null
        var subtitleStyleFailure: Throwable? = null
        var lastCallback: ((CastRemoteUpdate) -> Unit)? = null
        var seeks = mutableListOf<Long>()
        var volumes = mutableListOf<Float>()
        var mutes = mutableListOf<Boolean>()
        var subtitleStyles = mutableListOf<SubtitleStyleConfig>()
        var playCount = 0
        var pauseCount = 0
        var loadBehavior: suspend (callIndex: Int) -> Unit = {}
        var loadCalls = 0
        var lastLoadedPositionMs = 0L
        var lastLoadedSubtitleStyle: SubtitleStyleConfig? = null
        var lastLoadedSubtitles: List<CastSubtitleTrack> = emptyList()
        var lastLoadedAudioIndex: Int? = null
        var lastLoadedSubtitleIndex: Int? = null
        var stopCount = 0
        var stopBehavior: suspend (callIndex: Int) -> Unit = {}
        var closeCount = 0
        var closeFailure: Throwable? = null

        override suspend fun connectIdle(
            device: CastDevice,
            mediaServerBaseUrl: String?,
            onUpdate: (CastRemoteUpdate) -> Unit,
        ): Boolean {
            lastCallback = onUpdate
            return connectIdleBehavior()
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
        ) {
            lastCallback = onUpdate
            loadCalls++
            lastLoadedPositionMs = positionMs
            lastLoadedSubtitleStyle = subtitleStyle
            lastLoadedSubtitles = subtitles
            lastLoadedAudioIndex = initialAudioIndex
            lastLoadedSubtitleIndex = initialSubtitleIndex
            loadBehavior(loadCalls)
            onUpdate(CastRemoteUpdate(status = CastPlaybackStatus.Playing, positionMs = positionMs, durationMs = 120_000L))
        }

        private fun failIfScripted() {
            commandFailure?.let { throw it }
        }

        override suspend fun play() {
            playCount++
            failIfScripted()
        }

        override suspend fun pause() {
            pauseCount++
            failIfScripted()
        }

        override suspend fun seekTo(positionMs: Long) {
            seeks += positionMs
            failIfScripted()
        }

        override suspend fun setVolume(fraction: Float) {
            volumes += fraction
            failIfScripted()
        }

        override suspend fun setMuted(muted: Boolean) {
            mutes += muted
            failIfScripted()
        }

        override suspend fun selectSubtitleIndex(index: Int?) = Unit

        override suspend fun selectAudioTrack(index: Int) {
            audioFailure?.let { throw it }
        }

        override suspend fun sendTvRemoteKey(key: WebOsRemoteKey): Boolean = remoteKeyResult

        override suspend fun updateSubtitleStyle(style: SubtitleStyleConfig) {
            subtitleStyles += style
            subtitleStyleFailure?.let { throw it }
        }

        override suspend fun stop() {
            stopCount++
            stopBehavior(stopCount)
        }

        override fun close() {
            closeCount++
            closeFailure?.let { throw it }
        }
    }

    private val otherTv = CastDevice(
        id = "gcast:192.168.1.61",
        name = "Chromecast Cuarto",
        model = "Chromecast",
        host = "192.168.1.61",
        port = 8009,
        protocol = CastProtocol.GoogleCast,
        vendor = CastVendor.Google,
    )

    private val tv = CastDevice(
        id = "gcast:192.168.1.60",
        name = "Chromecast Sala",
        model = "Chromecast",
        host = "192.168.1.60",
        port = 8009,
        protocol = CastProtocol.GoogleCast,
        vendor = CastVendor.Google,
    )

    private fun newManager(
        client: ScriptedClient,
        nowMs: () -> Long = System::currentTimeMillis,
        onProgressBookmark: (String, Long, Long) -> Unit = { _, _, _ -> },
    ) = CastManager(
        context = null,
        networkClient = HardenedNetworkClient(DohProvider.System),
        playbackLeases = webtor.app.PlaybackLeases {},
        onProgressBookmark = onProgressBookmark,
        hostIpProvider = { "127.0.0.1" },
        ioDispatcher = testDispatcher,
        clientFactory = { _, _, _ -> client },
        nowMs = nowMs,
    )

    private fun media(audio: List<CastAudioTrack> = emptyList()) = CastMediaSource(
        title = "Movie.2024.mkv",
        sourceUri = "http://127.0.0.1:9999/movie.mkv",
        mimeType = "video/x-matroska",
        positionMs = 0L,
        durationMs = 120_000L,
        subtitles = emptyList(),
        audioTracks = audio,
        initialAudioIndex = audio.firstOrNull()?.index,
        bookmarkUri = "magnet:?xt=urn:btih:1111111111111111111111111111111111111111",
    )

    @Test
    fun connectIdleTimeoutSurfacesErrorAndClearsConnectingFlag() = runTest(testDispatcher) {
        val client = ScriptedClient().apply {
            // Mirrors GoogleCastClient: withTimeout(10_000) { readySignal.await() } expires.
            connectIdleBehavior = { withTimeout(10_000L) { awaitCancellation() } }
        }
        val manager = newManager(client)

        manager.connectDevice(tv)
        advanceUntilIdle()

        val state = manager.session.value
        assertFalse("isConnectingDevice must not stay true after a timeout", state.isConnectingDevice)
        assertEquals(CastPlaybackStatus.Error, state.status)
        assertNotNull(state.errorMessage)
        manager.shutdown()
    }

    @Test
    fun stopPlaybackKeepConnectionClearsConnectingFlag() = runTest(testDispatcher) {
        val client = ScriptedClient().apply {
            connectIdleBehavior = { awaitCancellation() }
        }
        val manager = newManager(client)

        manager.connectDevice(tv)
        advanceUntilIdle()
        assertTrue(manager.session.value.isConnectingDevice)

        manager.stopPlaybackKeepConnection()
        advanceUntilIdle()

        assertFalse(manager.session.value.isConnectingDevice)
        manager.shutdown()
    }

    @Test
    fun seekVolumeMuteApplyOptimisticStateAndReachClient() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client)
        manager.castMedia(tv, media())
        advanceUntilIdle()

        manager.seekTo(30_000L)
        manager.setVolume(0.4f)
        manager.setMuted(true)
        advanceUntilIdle()

        assertEquals(listOf(30_000L), client.seeks)
        assertEquals(listOf(0.4f), client.volumes)
        assertEquals(listOf(true), client.mutes)
        assertEquals(30_000L, manager.session.value.positionMs)
        assertEquals(0.4f, manager.session.value.volume, 0.0001f)
        assertTrue(manager.session.value.isMuted)
        manager.shutdown()
    }

    @Test
    fun seekByUsesLatestSessionPositionAndClampsAtZero() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client)
        manager.castMedia(tv, media())
        advanceUntilIdle()

        manager.seekTo(5_000L)
        manager.seekBy(-10_000L)
        advanceUntilIdle()

        assertEquals(listOf(5_000L, 0L), client.seeks)
        assertEquals(0L, manager.session.value.positionMs)
        manager.shutdown()
    }

    @Test
    fun togglePlayPauseSendsPauseWhilePlayingAndPlayOtherwise() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client)
        manager.castMedia(tv, media())
        advanceUntilIdle()
        assertEquals(CastPlaybackStatus.Playing, manager.session.value.status)

        manager.togglePlayPause()
        advanceUntilIdle()
        assertEquals(1, client.pauseCount)
        assertEquals(0, client.playCount)

        client.lastCallback?.invoke(CastRemoteUpdate(status = CastPlaybackStatus.Paused, positionMs = 1_000L))
        manager.togglePlayPause()
        advanceUntilIdle()
        assertEquals(1, client.playCount)
        manager.shutdown()
    }

    @Test
    fun failedSeekRevertsPositionAndReportsError() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client)
        manager.castMedia(tv, media())
        advanceUntilIdle()
        client.lastCallback?.invoke(CastRemoteUpdate(status = CastPlaybackStatus.Playing, positionMs = 10_000L))
        client.commandFailure = IllegalStateException("tv unreachable")

        manager.seekTo(42_000L)
        runCurrent()

        assertEquals(10_000L, manager.session.value.positionMs)
        assertEquals("No se pudo mover la reproducción en el TV.", manager.session.value.commandNotice)
        assertNull("transient command failures must not become a session error", manager.session.value.errorMessage)
        manager.shutdown()
    }

    @Test
    fun failedVolumeAndMuteRevertWithNoticeButNoSessionError() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client)
        manager.castMedia(tv, media())
        advanceUntilIdle()
        val volumeBefore = manager.session.value.volume
        client.commandFailure = IllegalStateException("tv unreachable")

        manager.setVolume(0.2f)
        manager.setMuted(true)
        // runCurrent, not advanceUntilIdle: the notice auto-clears on a delayed job that idle would run.
        runCurrent()

        assertEquals(volumeBefore, manager.session.value.volume, 0.0001f)
        assertFalse(manager.session.value.isMuted)
        assertNull(manager.session.value.errorMessage)
        assertEquals("No se pudo cambiar el volumen del TV.", manager.session.value.commandNotice)
        manager.shutdown()
    }

    @Test
    fun failedPlayPauseShowsNoticeThatAutoClears() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client)
        manager.castMedia(tv, media())
        advanceUntilIdle()
        client.commandFailure = IllegalStateException("tv unreachable")

        manager.togglePlayPause()
        runCurrent()
        assertEquals("El TV no respondió al comando de reproducción.", manager.session.value.commandNotice)

        // A healthy poll must not wipe the notice early (it is not the session error)...
        client.lastCallback?.invoke(CastRemoteUpdate(status = CastPlaybackStatus.Playing, positionMs = 1_000L))
        assertNotNull(manager.session.value.commandNotice)

        // ...but it goes away on its own.
        advanceTimeBy(4_100L)
        runCurrent()
        assertNull(manager.session.value.commandNotice)
        manager.shutdown()
    }

    @Test
    fun seekIsClampedToKnownDuration() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client)
        manager.castMedia(tv, media())
        advanceUntilIdle()
        assertEquals(120_000L, manager.session.value.durationMs)

        manager.seekBy(500_000L)
        advanceUntilIdle()

        assertEquals(listOf(120_000L), client.seeks)
        assertEquals(120_000L, manager.session.value.positionMs)
        manager.shutdown()
    }

    @Test
    fun pollsContradictingRecentSeekAndVolumeAreIgnoredUntilWindowExpires() = runTest(testDispatcher) {
        var clock = 200_000L
        val client = ScriptedClient()
        val manager = newManager(client, nowMs = { clock })
        manager.castMedia(tv, media())
        advanceUntilIdle()

        manager.seekTo(60_000L)
        manager.setVolume(0.3f)
        advanceUntilIdle()

        // Stale poll from before the TV applied the commands.
        client.lastCallback?.invoke(
            CastRemoteUpdate(status = CastPlaybackStatus.Playing, positionMs = 5_000L, volume = 0.9f),
        )
        assertEquals(60_000L, manager.session.value.positionMs)
        assertEquals(0.3f, manager.session.value.volume, 0.0001f)

        // A poll agreeing with the target is accepted.
        client.lastCallback?.invoke(CastRemoteUpdate(status = CastPlaybackStatus.Playing, positionMs = 61_000L))
        assertEquals(61_000L, manager.session.value.positionMs)

        // After the volume window (5 s, > SSAP poll interval) the TV is the source of truth again.
        clock += 5_100L
        client.lastCallback?.invoke(
            CastRemoteUpdate(status = CastPlaybackStatus.Playing, positionMs = 5_000L, volume = 0.9f),
        )
        assertEquals(5_000L, manager.session.value.positionMs)
        assertEquals(0.9f, manager.session.value.volume, 0.0001f)
        manager.shutdown()
    }

    /** A rejected remote key (false) surfaces as a transient notice, never as the session error. */
    @Test
    fun rejectedRemoteKeyShowsNoticeWithoutSessionError() = runTest(testDispatcher) {
        val client = ScriptedClient().apply { remoteKeyResult = false }
        val manager = newManager(client)
        manager.castMedia(tv, media())
        advanceUntilIdle()

        manager.sendTvRemoteKey(WebOsRemoteKey.ENTER)
        runCurrent()

        assertEquals("El TV no respondió al control remoto.", manager.session.value.commandNotice)
        assertNull(manager.session.value.errorMessage)
        manager.shutdown()
    }

    @Test
    fun cancelledAudioSwitchIsNotTreatedAsFailure() = runTest(testDispatcher) {
        val client = ScriptedClient().apply {
            audioFailure = kotlinx.coroutines.CancellationException("superseded")
        }
        val manager = newManager(client)
        val tracks = listOf(
            CastAudioTrack(0, "Español Latino", "es-419", "EAC3", org.cinito.online.metadata.AudioLanguageTag.Latino),
            CastAudioTrack(1, "English", "en", "TRUEHD", org.cinito.online.metadata.AudioLanguageTag.Other),
        )
        manager.castMedia(tv, media(audio = tracks))
        advanceUntilIdle()
        client.lastCallback?.invoke(
            CastRemoteUpdate(
                audioTracksUpdate = tracks,
                audioCapabilityOverride = CastAudioControlCapability.NativeSwitch,
            ),
        )

        manager.selectAudioIndex(1)
        advanceUntilIdle()

        assertEquals(1, manager.session.value.activeAudioIndex)
        assertNull(manager.session.value.commandNotice)
        assertNull(manager.session.value.errorMessage)
        manager.shutdown()
    }

    @Test
    fun audioSwitchFailureRevertsIndexAndReportsNotice() = runTest(testDispatcher) {
        val client = ScriptedClient().apply { audioFailure = IllegalStateException("audio switch failed") }
        val manager = newManager(client)
        val tracks = listOf(
            CastAudioTrack(0, "Español Latino", "es-419", "EAC3", org.cinito.online.metadata.AudioLanguageTag.Latino),
            CastAudioTrack(1, "English", "en", "TRUEHD", org.cinito.online.metadata.AudioLanguageTag.Other),
        )
        manager.castMedia(tv, media(audio = tracks))
        advanceUntilIdle()
        client.lastCallback?.invoke(
            CastRemoteUpdate(
                audioTracksUpdate = tracks,
                audioCapabilityOverride = CastAudioControlCapability.NativeSwitch,
            ),
        )
        assertEquals(0, manager.session.value.activeAudioIndex)

        manager.selectAudioIndex(1)
        runCurrent()

        assertEquals(0, manager.session.value.activeAudioIndex)
        assertEquals("No se pudo cambiar la pista de audio.", manager.session.value.commandNotice)
        assertNull(manager.session.value.errorMessage)
        manager.shutdown()
    }

    @Test
    fun endedWithNextEpisodeEmitsAutoNextOnlyOnce() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client)
        val requested = mutableListOf<Int>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            manager.autoNextEpisodeRequests.collect { requested += it }
        }
        advanceUntilIdle()
        val playlist = listOf(
            PlaybackItem("http://127.0.0.1:9999/e01.mkv", "E01.mkv"),
            PlaybackItem("http://127.0.0.1:9999/e02.mkv", "E02.mkv"),
        )
        manager.castMedia(tv, media().copy(playlist = playlist, currentPlaylistIndex = 0))
        advanceUntilIdle()

        client.lastCallback?.invoke(CastRemoteUpdate(status = CastPlaybackStatus.Idle, ended = true))
        client.lastCallback?.invoke(CastRemoteUpdate(status = CastPlaybackStatus.Idle, ended = true))
        advanceUntilIdle()

        assertEquals(listOf(1), requested)
        collector.cancel()
        manager.shutdown()
    }

    @Test
    fun castMediaFailureSurfacesTvMessageAndLeavesError() = runTest(testDispatcher) {
        val client = ScriptedClient().apply { loadBehavior = { throw java.io.IOException("TV rechazó el formato") } }
        val manager = newManager(client)

        manager.castMedia(tv, media())
        advanceUntilIdle()

        val state = manager.session.value
        assertEquals(CastPlaybackStatus.Error, state.status)
        assertEquals("TV rechazó el formato", state.errorMessage)
        assertFalse(state.isConnectingDevice)
        assertEquals("a failed load must close its client", 1, client.closeCount)
        manager.shutdown()
    }

    @Test
    fun newCastMediaSupersedesStillLoadingOneWithoutStaleError() = runTest(testDispatcher) {
        val client = ScriptedClient().apply { loadBehavior = { call -> if (call == 1) awaitCancellation() } }
        val manager = newManager(client)

        manager.castMedia(tv, media().copy(title = "A.mkv"))
        advanceUntilIdle()
        manager.castMedia(tv, media().copy(title = "B.mkv"))
        advanceUntilIdle()

        val state = manager.session.value
        assertEquals("B.mkv", state.mediaTitle)
        assertEquals(CastPlaybackStatus.Playing, state.status)
        assertNull(state.errorMessage)
        manager.shutdown()
    }

    @Test
    fun lateUpdatesFromDisconnectedClientAreIgnored() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client)
        manager.castMedia(tv, media())
        advanceUntilIdle()
        val staleCallback = client.lastCallback!!

        manager.disconnectDevice()
        advanceUntilIdle()
        staleCallback(CastRemoteUpdate(status = CastPlaybackStatus.Playing, positionMs = 9_000L, volume = 0.1f))

        val state = manager.session.value
        assertNull(state.connectedDevice)
        assertNull(state.activeSourceUri)
        assertEquals(CastPlaybackStatus.Idle, state.status)
        manager.shutdown()
    }

    @Test
    fun disconnectTearsDownEvenWhenBookmarkSaveFails() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client, onProgressBookmark = { _, _, _ -> error("db locked") })
        manager.castMedia(tv, media())
        advanceUntilIdle()

        manager.disconnectDevice()
        advanceUntilIdle()

        assertNull(manager.session.value.connectedDevice)
        assertEquals(1, client.stopCount)
        assertEquals(1, client.closeCount)
    }

    @Test
    fun clientCloseFailureDoesNotBreakDisconnect() = runTest(testDispatcher) {
        val client = ScriptedClient().apply { closeFailure = IllegalStateException("socket already closed") }
        val manager = newManager(client)
        manager.castMedia(tv, media())
        advanceUntilIdle()

        manager.disconnectDevice()
        advanceUntilIdle()

        assertNull(manager.session.value.connectedDevice)
        assertEquals(1, client.closeCount)
    }

    @Test
    fun bookmarkSaveFailureDuringUpdateDoesNotReachTheClientThread() = runTest(testDispatcher) {
        var clock = 500_000L
        val client = ScriptedClient()
        val manager = newManager(client, nowMs = { clock }, onProgressBookmark = { _, _, _ -> error("db locked") })
        manager.castMedia(tv, media())
        advanceUntilIdle()
        clock += 10_000L

        // The callback runs on the protocol client's own thread: it must never throw.
        client.lastCallback!!(CastRemoteUpdate(status = CastPlaybackStatus.Playing, positionMs = 30_000L, durationMs = 120_000L))

        assertEquals(30_000L, manager.session.value.positionMs)
        manager.shutdown()
    }

    @Test
    fun disconnectWhileSwitchingDeviceDoesNotResurrectTheSession() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client)
        manager.castMedia(tv, media())
        advanceUntilIdle()

        // Switching TVs stops the old client first; that TV hangs, and the user gives up and disconnects.
        client.stopBehavior = { call -> if (call == 1) awaitCancellation() }
        manager.castMedia(otherTv, media().copy(title = "B.mkv"))
        runCurrent()
        manager.disconnectDevice()
        advanceUntilIdle()

        val state = manager.session.value
        assertNull("session must stay cleared after the user disconnected", state.connectedDevice)
        assertNull(state.activeSourceUri)
        assertEquals(CastPlaybackStatus.Idle, state.status)
    }

    @Test
    fun trackCatalogRefreshFillsEmptyTvAudioListWithoutTouchingPlayback() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client)
        manager.castMedia(tv, media())
        advanceUntilIdle()
        assertTrue(manager.session.value.audioTracks.isEmpty())
        val statusBefore = manager.session.value.status
        val positionBefore = manager.session.value.positionMs

        val phone = listOf(CastAudioTrack(0, "English", "en"), CastAudioTrack(1, "Español", "es"))
        manager.updateTrackCatalog(
            sourceUri = "http://127.0.0.1:9999/other.mkv",
            audioTracks = phone,
            preferredAudioIndex = 1,
            embeddedSubtitleLabels = emptyList(),
        )
        assertTrue("another media must not be refreshed", manager.session.value.audioTracks.isEmpty())

        manager.updateTrackCatalog(
            sourceUri = media().sourceUri,
            audioTracks = phone,
            preferredAudioIndex = 1,
            embeddedSubtitleLabels = emptyList(),
        )
        advanceUntilIdle()

        val filled = manager.session.value
        assertEquals(phone, filled.audioTracks)
        assertEquals(1, filled.activeAudioIndex)
        assertEquals(statusBefore, filled.status)
        assertEquals(positionBefore, filled.positionMs)
        assertNull(filled.activeSubtitleIndex)
        manager.shutdown()
    }

    @Test
    fun trackCatalogRefreshNeverOverwritesTvReportedAudioList() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val reported = listOf(CastAudioTrack(0, "Español", "es"), CastAudioTrack(1, "English", "en"))
        val manager = newManager(client)
        manager.castMedia(tv, media(audio = reported))
        advanceUntilIdle()

        manager.updateTrackCatalog(
            sourceUri = media().sourceUri,
            audioTracks = listOf(CastAudioTrack(0, "Phone only", "fr")),
            preferredAudioIndex = 0,
            embeddedSubtitleLabels = emptyList(),
        )
        advanceUntilIdle()

        assertEquals(reported, manager.session.value.audioTracks)
        assertEquals(0, manager.session.value.activeAudioIndex)
        manager.shutdown()
    }

    @Test
    fun updateSubtitleStyleIsSafeWhenDisconnectedAndPropagatesOnRetry() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client)
        val updatedStyle = SubtitleStyleConfig(fontSizeSp = 28f)

        // Disconnected: safe no-op with no spurious error or commandNotice.
        manager.updateSubtitleStyle(updatedStyle)
        advanceUntilIdle()
        assertNull(manager.session.value.commandNotice)
        assertNull(manager.session.value.errorMessage)
        assertTrue(client.subtitleStyles.isEmpty())

        // Connected: forwards to client and persists in currentSource for retryCast().
        manager.castMedia(tv, media())
        advanceUntilIdle()
        manager.updateSubtitleStyle(updatedStyle)
        advanceUntilIdle()
        assertEquals(listOf(updatedStyle), client.subtitleStyles)

        manager.retryCast()
        advanceUntilIdle()
        assertEquals(updatedStyle, client.lastLoadedSubtitleStyle)

        // Failure while connected surfaces commandNotice (check via runCurrent before 4s auto-clear).
        client.subtitleStyleFailure = IllegalStateException("receiver offline")
        manager.updateSubtitleStyle(SubtitleStyleConfig(fontSizeSp = 22f))
        runCurrent()
        assertNotNull(manager.session.value.commandNotice)
        manager.shutdown()
    }

    @Test
    fun switchWebOsModeAndRetryPreservePlaybackPositionAndSubtitles() = runTest(testDispatcher) {
        val webOsTv = CastDevice(
            id = "webos:192.168.1.70",
            name = "LG OLED",
            model = "OLED",
            host = "192.168.1.70",
            port = 3001,
            protocol = CastProtocol.WebOs,
            vendor = CastVendor.LG,
            avTransportControlUrl = "http://192.168.1.70:1234/avt",
        )
        val requestedModes = mutableListOf<WebOsCastMode>()
        val client = ScriptedClient()
        val manager = CastManager(
            context = null,
            networkClient = HardenedNetworkClient(DohProvider.System),
            playbackLeases = webtor.app.PlaybackLeases {},
            onProgressBookmark = { _, _, _ -> },
            hostIpProvider = { "127.0.0.1" },
            ioDispatcher = testDispatcher,
            clientFactory = { _, mode, _ ->
                requestedModes += mode
                client
            },
        )

        manager.castMedia(webOsTv, media(audio = listOf(CastAudioTrack(0, "EN", "en"), CastAudioTrack(1, "ES", "es"))))
        advanceUntilIdle()
        client.lastCallback!!(CastRemoteUpdate(status = CastPlaybackStatus.Playing, positionMs = 45_000L, durationMs = 120_000L))
        manager.addLocalSubtitle(PlaybackItem("content://subs/custom.srt", "custom.srt"))
        advanceUntilIdle()

        manager.switchWebOsMode(WebOsCastMode.Dlna)
        advanceUntilIdle()

        assertEquals(listOf(WebOsCastMode.Auto, WebOsCastMode.Dlna), requestedModes)
        assertEquals(45_000L, client.lastLoadedPositionMs)
        assertTrue(client.lastLoadedSubtitles.any { it.name.contains("custom", ignoreCase = true) })
        manager.shutdown()
    }

    @Test
    fun addLocalSubtitleWithoutActiveMediaReportsCommandNotice() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client)
        manager.connectDevice(tv)
        advanceUntilIdle()

        manager.addLocalSubtitle(PlaybackItem("content://subs/orphan.srt", "orphan.srt"))
        runCurrent()

        assertNotNull(manager.session.value.commandNotice)
        manager.shutdown()
    }

    @Test
    fun connectByIpWhenDiscoveryUnavailableCallsOnNotFoundImmediately() = runTest(testDispatcher) {
        val client = ScriptedClient()
        val manager = newManager(client)
        var errorMsg: String? = null

        manager.connectByIp("192.168.1.99", onNotFound = { errorMsg = it })
        advanceUntilIdle()

        assertNotNull(errorMsg)
        manager.shutdown()
    }
}
