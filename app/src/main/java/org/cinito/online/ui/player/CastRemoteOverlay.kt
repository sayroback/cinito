package org.cinito.online.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import org.cinito.online.cast.CastSessionState
import org.cinito.online.cast.WebOsCastMode
import org.cinito.online.cast.WebOsRemoteKey
import org.cinito.online.player.CinemaPlayerUiLogic
import org.cinito.online.settings.SubtitleStyleConfig
import org.cinito.online.ui.player.remote.CastDpadSheetContent
import org.cinito.online.ui.player.remote.CastInfoPanel
import org.cinito.online.ui.player.remote.CastRemoteHeader
import org.cinito.online.ui.player.remote.CastTransportDock
import org.cinito.online.ui.player.remote.RemoteAudioSheet
import org.cinito.online.ui.player.remote.RemoteEpisodesSheet
import org.cinito.online.ui.player.remote.RemoteSubtitleSheet
import org.cinito.online.ui.theme.CinemaColors

/** Hoja abierta sobre el control remoto. Una sola a la vez: cambiar de hoja no la cierra. */
private enum class RemoteSheet {
    None,
    Audio,
    Subtitles,
    Episodes,
    Control,
}

/**
 * Control remoto de pantalla completa para un TV conectado.
 *
 * Composición: cabecera ([CastRemoteHeader]) + área de dos zonas (panel desplazable
 * [CastInfoPanel] y dock fijo [CastTransportDock]) en vertical u horizontal + hojas
 * ([RemoteSheet]) para audio, subtítulos, episodios y Control TV.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CastRemoteOverlay(
    title: String,
    castState: CastSessionState,
    subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    onUpdateSubtitleStyle: (SubtitleStyleConfig) -> Unit = {},
    onBack: () -> Unit,
    onOpenCastDevices: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: (Boolean) -> Unit = {},
    onSelectAudio: (Int) -> Unit = {},
    onSelectSubtitle: (Int?) -> Unit = {},
    onToggleTvSubtitles: (Boolean) -> Unit = {},
    onPickLocalSubtitle: () -> Unit = {},
    onSelectPlaylistIndex: (Int) -> Unit = {},
    onSelectWebOsMode: (WebOsCastMode) -> Unit = {},
    onSendRemoteKey: (WebOsRemoteKey) -> Unit = {},
    onRetryCast: () -> Unit = {},
    onStopPlaybackKeepTv: (() -> Unit)? = null,
    onStopCastingToPhone: (() -> Unit)? = null,
    onDisconnectTv: (() -> Unit)? = null,
    isSavedInLibrary: Boolean = false,
    onSaveToLibrary: (() -> Unit)? = null,
    isInMyList: Boolean = false,
    onToggleMyList: (() -> Unit)? = null,
    downloadProgressPercent: Int? = null,
) {
    var activeSheet by remember { mutableStateOf(RemoteSheet.None) }
    // Hoisted above the layout branch: the panel keeps its scroll position across portrait/landscape.
    val infoScroll = rememberScrollState()

    val resolvedTitle = title.ifBlank { castState.mediaTitle }
    val formattedTitle = remember(resolvedTitle) {
        if (resolvedTitle.isBlank()) null else CinemaPlayerUiLogic.formatMediaTitle(resolvedTitle)
    }

    // Early exit only after every remember above, so slot order stays stable when the TV disconnects.
    val dev = castState.connectedDevice ?: return

    // One definition of each zone; the layout below decides where they sit.
    val panel: @Composable (Modifier) -> Unit = { modifier ->
        CastInfoPanel(
            modifier = modifier,
            scrollState = infoScroll,
            deviceName = dev.name,
            hasDlna = dev.hasDlna,
            castState = castState,
            formattedTitle = formattedTitle,
            isInMyList = isInMyList,
            onToggleMyList = onToggleMyList,
            onRetryCast = onRetryCast,
            onSelectWebOsMode = onSelectWebOsMode,
            onOpenAudioSheet = { activeSheet = RemoteSheet.Audio },
            onOpenSubtitleSheet = { activeSheet = RemoteSheet.Subtitles },
            onOpenControlSheet = { activeSheet = RemoteSheet.Control },
            onOpenEpisodesSheet = { activeSheet = RemoteSheet.Episodes },
        )
    }
    val dock: @Composable (Modifier) -> Unit = { modifier ->
        CastTransportDock(
            modifier = modifier,
            castState = castState,
            onTogglePlayPause = onTogglePlayPause,
            onSeekTo = onSeekTo,
            onSelectPlaylistIndex = onSelectPlaylistIndex,
            onVolumeChange = onVolumeChange,
            onToggleMute = onToggleMute,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0D12))
            .windowInsetsPadding(WindowInsets.safeDrawing)
            // Pase Final: los hijos (pista, botones) ven el gesto antes; aquí solo se consume lo sobrante.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Final).changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        CastRemoteHeader(
            deviceName = dev.name,
            modeLabel = castState.activeModeLabel,
            onBack = onBack,
            onOpenCastDevices = onOpenCastDevices,
            downloadProgressPercent = if (castState.hasActiveMedia) downloadProgressPercent else null,
            onSaveToLibrary = if (castState.hasActiveMedia) onSaveToLibrary else null,
            isSavedInLibrary = castState.hasActiveMedia && isSavedInLibrary,
            onWatchOnPhone = if (castState.hasActiveMedia) onStopCastingToPhone else null,
            onStopPlayback = if (castState.hasActiveMedia) onStopPlaybackKeepTv else null,
            onDisconnectTv = onDisconnectTv,
        )

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            val isWide = maxWidth > maxHeight && maxWidth >= 540.dp
            if (isWide) {
                Row(modifier = Modifier.fillMaxSize()) {
                    panel(Modifier.weight(1f).fillMaxHeight())
                    VerticalDivider(color = CinemaColors.HairlineBorder)
                    Box(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        dock(Modifier)
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    panel(Modifier.weight(1f).fillMaxWidth())
                    HorizontalDivider(color = CinemaColors.HairlineBorder)
                    dock(Modifier)
                }
            }
        }
    }

    if (activeSheet != RemoteSheet.None) {
        ModalBottomSheet(
            onDismissRequest = { activeSheet = RemoteSheet.None },
            containerColor = CinemaColors.Surface,
            contentColor = CinemaColors.TextPrimary,
        ) {
            when (activeSheet) {
                RemoteSheet.Audio -> RemoteAudioSheet(
                    castState = castState,
                    onSelectAudio = { idx ->
                        onSelectAudio(idx)
                        activeSheet = RemoteSheet.None
                    },
                    onSwitchMode = { mode ->
                        onSelectWebOsMode(mode)
                        activeSheet = RemoteSheet.None
                    },
                    onOpenDpad = { activeSheet = RemoteSheet.Control },
                    commandNotice = castState.commandNotice,
                )
                RemoteSheet.Subtitles -> RemoteSubtitleSheet(
                    castState = castState,
                    subtitleStyle = subtitleStyle,
                    onSelectSubtitle = { idx ->
                        onSelectSubtitle(idx)
                        activeSheet = RemoteSheet.None
                    },
                    onToggleTvSubtitles = onToggleTvSubtitles,
                    onPickLocalSubtitle = {
                        activeSheet = RemoteSheet.None
                        onPickLocalSubtitle()
                    },
                    onUpdateSubtitleStyle = onUpdateSubtitleStyle,
                    onSwitchMode = { mode ->
                        onSelectWebOsMode(mode)
                        activeSheet = RemoteSheet.None
                    },
                    onRemoteKey = onSendRemoteKey,
                    onOpenDpad = { activeSheet = RemoteSheet.Control },
                    commandNotice = castState.commandNotice,
                )
                RemoteSheet.Episodes -> RemoteEpisodesSheet(
                    castState = castState,
                    onSelectIndex = { idx ->
                        onSelectPlaylistIndex(idx)
                        activeSheet = RemoteSheet.None
                    },
                    commandNotice = castState.commandNotice,
                )
                RemoteSheet.Control -> CastDpadSheetContent(
                    onSendRemoteKey = onSendRemoteKey,
                    commandNotice = castState.commandNotice,
                )
                RemoteSheet.None -> Unit
            }
        }
    }
}
