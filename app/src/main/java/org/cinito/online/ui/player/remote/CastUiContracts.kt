package org.cinito.online.ui.player.remote

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import org.cinito.online.cast.CastDevice
import org.cinito.online.cast.CastTransportMode
import org.cinito.online.cast.TvRemoteKey
import org.cinito.online.player.PlaybackSessionHelpers
import org.cinito.online.settings.SubtitleStyleConfig

/**
 * Contrato único de comandos para todas las superficies Cast/TV
 * (`CastRemoteOverlay`, `CastDeviceSheetContent`, `CastMiniControlBar`).
 *
 * Sin defaults `{}` silenciosos en los comandos obligatorios: el compilador obliga
 * a cablear cada acción y evita botones muertos o spinners infinitos (p. ej. `onConnectByIp`).
 */
@Immutable
data class CastUiActions(
    val onStartDiscovery: () -> Unit,
    val onRefreshDiscovery: () -> Unit,
    val onStopDiscovery: () -> Unit,
    val onSelectDevice: (CastDevice) -> Unit,
    val onConnectByIp: (String, onError: (String) -> Unit, onSuccess: () -> Unit) -> Unit,
    val onSelectWebOsMode: (CastTransportMode) -> Unit,
    val onTogglePlayPause: () -> Unit,
    val onSeekTo: (Long) -> Unit,
    val onVolumeChange: (Float) -> Unit,
    val onToggleMute: (Boolean) -> Unit,
    val onSelectAudio: (Int) -> Unit,
    val onSelectSubtitle: (Int?) -> Unit,
    val onToggleTvSubtitles: (Boolean) -> Unit,
    val onPickLocalSubtitle: () -> Unit,
    val onUpdateSubtitleStyle: (SubtitleStyleConfig) -> Unit,
    val onSelectPlaylistIndex: (Int) -> Unit,
    val onSendRemoteKey: (TvRemoteKey) -> Unit,
    val onRetryCast: () -> Unit,
    val onStopPlaybackKeepTv: (() -> Unit)?,
    val onWatchOnPhone: (() -> Unit)?,
    val onDisconnectTv: () -> Unit,
    val onOpenExternalFallback: (() -> Unit)?,
    val onOpenDevices: () -> Unit,
    val onOpenRemote: () -> Unit,
)

/**
 * Estado contextual derivado de la biblioteca/reproducción actual para el control remoto.
 * Calculado una sola vez en el host para evitar deriva entre pantallas.
 */
@Immutable
data class CastMediaOverlayState(
    val title: String = "",
    val subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    val isSavedInLibrary: Boolean = false,
    val onSaveToLibrary: (() -> Unit)? = null,
    val isInMyList: Boolean = false,
    val onToggleMyList: (() -> Unit)? = null,
    val downloadProgressPercent: Int? = null,
)

/**
 * Única gestión del ciclo de vida de descubrimiento Cast en UI:
 * mantiene un piso mínimo de 2.5 s al cerrar la hoja y siempre detiene el escaneo al salir.
 */
@Composable
fun CastDiscoveryEffect(
    active: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    val latestStart by rememberUpdatedState(onStart)
    val latestStop by rememberUpdatedState(onStop)
    var startedAtMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(active) {
        if (active) {
            startedAtMs = System.currentTimeMillis()
            latestStart()
        } else if (startedAtMs > 0L) {
            val remaining = PlaybackSessionHelpers.remainingDiscoveryFloorMs(
                startedAtMs = startedAtMs,
                nowMs = System.currentTimeMillis(),
            )
            if (remaining > 0L) delay(remaining)
            startedAtMs = 0L
            latestStop()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (startedAtMs > 0L) {
                startedAtMs = 0L
                latestStop()
            }
        }
    }
}
