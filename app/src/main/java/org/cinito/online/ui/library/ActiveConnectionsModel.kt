package org.cinito.online.ui.library

import webtor.app.DownloadEntry
import webtor.app.EntryLifecycleState
import webtor.app.PrepareDraft
import webtor.app.QuickStreamTarget
import webtor.app.liveStatus

enum class ConnectionOrigin {
    LIVE_STREAM,
    OFFLINE_DOWNLOAD,
    PREPARING,
}

enum class ConnectionState {
    CONNECTED,
    CONNECTING,
    PAUSED,
    ERROR,
}

enum class ConnectionInUseBy {
    NONE,
    PLAYER,
    CAST,
}

data class ActiveConnectionItem(
    val id: String,
    val engineId: String,
    val title: String,
    val origin: ConnectionOrigin,
    val state: ConnectionState,
    val stateDetail: String?,
    val downloadSpeedBytesSec: Long,
    val uploadSpeedBytesSec: Long,
    val peers: Int,
    val progress: Float?,
    val inUseBy: ConnectionInUseBy,
    val controlsBusy: Boolean,
    val entry: DownloadEntry?,
    val isSavedOrInHistory: Boolean,
)

data class ActiveConnectionsSnapshot(
    val items: List<ActiveConnectionItem>,
    val totalDownSpeed: Long,
    val totalUpSpeed: Long,
    val totalPeers: Int,
    val hasError: Boolean,
)

fun deriveActiveConnections(
    library: List<DownloadEntry>,
    prepare: PrepareDraft?,
    quickStreamTarget: QuickStreamTarget?,
    savedTorrentHashes: Set<String>,
    inUseKey: String?,
    castConnected: Boolean,
    castHasActiveMedia: Boolean,
): ActiveConnectionsSnapshot {
    val normalizedSavedHashes = savedTorrentHashes.mapTo(HashSet()) { it.trim().lowercase() }
    val activeEntries = library.filter { !it.engineId.isNullOrBlank() && !it.isDeleting }
    val activeEngineIds = activeEntries.mapNotNullTo(HashSet()) { it.engineId }

    val items = buildList {
        for (entry in activeEntries) {
            val engineId = entry.engineId ?: continue
            val live = entry.liveStatus()
            val origin = if (entry.directPlay) {
                ConnectionOrigin.LIVE_STREAM
            } else {
                ConnectionOrigin.OFFLINE_DOWNLOAD
            }

            val state = classifyEntryState(entry, live)
            val stateDetail = resolveEntryStateDetail(entry, live, state)
            val downSpeed = if (state == ConnectionState.PAUSED || state == ConnectionState.ERROR) {
                0L
            } else {
                (live?.downloadSpeed ?: 0L).coerceAtLeast(0L)
            }
            val upSpeed = if (state == ConnectionState.PAUSED || state == ConnectionState.ERROR) {
                0L
            } else {
                (live?.uploadSpeed ?: 0L).coerceAtLeast(0L)
            }
            val peers = if (state == ConnectionState.PAUSED) {
                0
            } else {
                (live?.numPeers ?: 0).coerceAtLeast(0)
            }
            val inUseBy = if (!inUseKey.isNullOrBlank() && entry.key == inUseKey) {
                if (castConnected && castHasActiveMedia) {
                    ConnectionInUseBy.CAST
                } else {
                    ConnectionInUseBy.PLAYER
                }
            } else {
                ConnectionInUseBy.NONE
            }
            val title = entry.media?.title?.takeIf { it.isNotBlank() }
                ?: entry.title.takeIf { it.isNotBlank() }
                ?: entry.key
            val isSavedOrInHistory = entry.key.trim().lowercase() in normalizedSavedHashes ||
                entry.lastPlayedAt != null

            add(
                ActiveConnectionItem(
                    id = entry.key,
                    engineId = engineId,
                    title = title,
                    origin = origin,
                    state = state,
                    stateDetail = stateDetail,
                    downloadSpeedBytesSec = downSpeed,
                    uploadSpeedBytesSec = upSpeed,
                    peers = peers,
                    progress = if (entry.directPlay) null else entry.progress.coerceIn(0f, 1f),
                    inUseBy = inUseBy,
                    controlsBusy = entry.controlsBusy(),
                    entry = entry,
                    isSavedOrInHistory = isSavedOrInHistory,
                ),
            )
        }

        if (prepare != null && prepare.engineId.isNotBlank() && prepare.engineId !in activeEngineIds) {
            val torrent = prepare.torrent
            val state = classifyPrepareState(prepare)
            val stateDetail = when (state) {
                ConnectionState.ERROR -> prepare.error?.takeIf { it.isNotBlank() }
                    ?: torrent?.error?.takeIf { it.isNotBlank() }
                ConnectionState.PAUSED -> null
                ConnectionState.CONNECTING -> if (torrent?.ready == true) {
                    "Archivos listos"
                } else {
                    "Obteniendo metadatos…"
                }
                ConnectionState.CONNECTED -> if (torrent?.ready == true) {
                    "Archivos listos"
                } else {
                    null
                }
            }
            val downSpeed = if (state == ConnectionState.PAUSED || state == ConnectionState.ERROR) {
                0L
            } else {
                (torrent?.downloadSpeed ?: 0L).coerceAtLeast(0L)
            }
            val upSpeed = if (state == ConnectionState.PAUSED || state == ConnectionState.ERROR) {
                0L
            } else {
                (torrent?.uploadSpeed ?: 0L).coerceAtLeast(0L)
            }
            val peers = if (state == ConnectionState.PAUSED) {
                0
            } else {
                (torrent?.numPeers ?: 0).coerceAtLeast(0)
            }
            val title = quickStreamTarget?.displayTitle?.takeIf { it.isNotBlank() }
                ?: torrent?.name?.takeIf { it.isNotBlank() }
                ?: prepare.source.takeIf { it.isNotBlank() }
                ?: "Preparando torrent…"

            add(
                ActiveConnectionItem(
                    id = "prepare:${prepare.engineId}",
                    engineId = prepare.engineId,
                    title = title,
                    origin = ConnectionOrigin.PREPARING,
                    state = state,
                    stateDetail = stateDetail,
                    downloadSpeedBytesSec = downSpeed,
                    uploadSpeedBytesSec = upSpeed,
                    peers = peers,
                    progress = null,
                    inUseBy = ConnectionInUseBy.NONE,
                    controlsBusy = prepare.busy,
                    entry = null,
                    isSavedOrInHistory = false,
                ),
            )
        }
    }

    val sorted = items.sortedWith(
        compareBy<ActiveConnectionItem> { inUseSortRank(it.inUseBy) }
            .thenBy { stateSortRank(it.state) }
            .thenByDescending { it.downloadSpeedBytesSec + it.uploadSpeedBytesSec }
            .thenBy { it.title.lowercase() }
            .thenBy { it.id },
    )

    return ActiveConnectionsSnapshot(
        items = sorted,
        totalDownSpeed = sorted.sumOf { it.downloadSpeedBytesSec },
        totalUpSpeed = sorted.sumOf { it.uploadSpeedBytesSec },
        totalPeers = sorted.sumOf { it.peers },
        hasError = sorted.any { it.state == ConnectionState.ERROR },
    )
}

private fun classifyEntryState(
    entry: DownloadEntry,
    live: webtor.core.TorrentStatus?,
): ConnectionState {
    if (entry.error != null || live?.error != null || entry.lifecycleState == EntryLifecycleState.ERROR) {
        return ConnectionState.ERROR
    }
    if (
        entry.paused ||
        live?.paused == true ||
        entry.lifecycleState == EntryLifecycleState.PAUSED ||
        entry.lifecycleState == EntryLifecycleState.STOPPED
    ) {
        return ConnectionState.PAUSED
    }
    if (
        !entry.metadataReady ||
        entry.lifecycleState == EntryLifecycleState.PREPARING ||
        live == null ||
        !live.ready
    ) {
        return ConnectionState.CONNECTING
    }
    val hasLiveActivity = live.numPeers > 0 ||
        live.downloadSpeed > 0L ||
        live.uploadSpeed > 0L ||
        live.seeding ||
        live.resting ||
        entry.checking
    return if (hasLiveActivity) ConnectionState.CONNECTED else ConnectionState.CONNECTING
}

private fun resolveEntryStateDetail(
    entry: DownloadEntry,
    live: webtor.core.TorrentStatus?,
    state: ConnectionState,
): String? = when (state) {
    ConnectionState.ERROR -> entry.error?.takeIf { it.isNotBlank() }
        ?: live?.error?.takeIf { it.isNotBlank() }
        ?: entry.transferReason?.takeIf { it.isNotBlank() }
    ConnectionState.PAUSED -> entry.transferReason?.takeIf { it.isNotBlank() }
    ConnectionState.CONNECTING -> entry.transferReason?.takeIf { it.isNotBlank() }
        ?: when {
            entry.checking -> "Verificando ${entry.checkPercent}%"
            !entry.metadataReady -> "Obteniendo metadatos…"
            else -> "Buscando pares…"
        }
    ConnectionState.CONNECTED -> when {
        entry.checking -> "Verificando ${entry.checkPercent}%"
        live?.seeding == true -> "Compartiendo"
        live?.resting == true -> "En reposo"
        else -> entry.transferReason?.takeIf { it.isNotBlank() }
    }
}

private fun classifyPrepareState(prepare: PrepareDraft): ConnectionState {
    val torrent = prepare.torrent
    if (prepare.error != null || torrent?.error != null) {
        return ConnectionState.ERROR
    }
    if (torrent?.paused == true) {
        return ConnectionState.PAUSED
    }
    if (
        torrent != null &&
        torrent.ready &&
        (torrent.numPeers > 0 || torrent.downloadSpeed > 0L || torrent.uploadSpeed > 0L)
    ) {
        return ConnectionState.CONNECTED
    }
    return ConnectionState.CONNECTING
}

private fun inUseSortRank(inUseBy: ConnectionInUseBy): Int = when (inUseBy) {
    ConnectionInUseBy.CAST -> 0
    ConnectionInUseBy.PLAYER -> 1
    ConnectionInUseBy.NONE -> 2
}

private fun stateSortRank(state: ConnectionState): Int = when (state) {
    ConnectionState.CONNECTED -> 0
    ConnectionState.CONNECTING -> 1
    ConnectionState.ERROR -> 2
    ConnectionState.PAUSED -> 3
}
