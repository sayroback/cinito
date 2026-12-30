package org.cinito.online.ui.player.remote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.cinito.online.R
import org.cinito.online.cast.CastSessionState
import org.cinito.online.cast.CastTransportMode
import org.cinito.online.cast.TvRemoteKey
import org.cinito.online.player.CinemaPlayerUiLogic
import org.cinito.online.settings.SubtitleStyleConfig
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import org.cinito.online.ui.theme.tabular

private val SheetRowShape = RoundedCornerShape(CinemaRadius.md)

@Composable
internal fun RemoteAudioSheet(
    castState: CastSessionState,
    onSelectAudio: (Int) -> Unit,
    onSwitchMode: (CastTransportMode) -> Unit,
    onOpenDpad: () -> Unit,
    commandNotice: String? = null,
) {
    val audioTitle = stringResource(R.string.cast_sheet_title_audio)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.xs)
            .navigationBarsPadding()
            .semantics { paneTitle = audioTitle },
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
    ) {
        CastCommandNoticeText(commandNotice)
        Text(audioTitle, style = MaterialTheme.typography.titleLarge, color = CinemaColors.TextPrimary)
        CastAudioTrackSection(
            castState = castState,
            onSelectAudio = onSelectAudio,
            layout = CastTrackLayout.RadioList,
            onSwitchMode = onSwitchMode,
            onOpenDpad = onOpenDpad,
        )
        Spacer(Modifier.height(CinemaSpacing.sm))
    }
}

@Composable
internal fun RemoteSubtitleSheet(
    castState: CastSessionState,
    subtitleStyle: SubtitleStyleConfig,
    onSelectSubtitle: (Int?) -> Unit,
    onToggleTvSubtitles: (Boolean) -> Unit = {},
    onPickLocalSubtitle: () -> Unit,
    onUpdateSubtitleStyle: (SubtitleStyleConfig) -> Unit,
    onSwitchMode: (CastTransportMode) -> Unit = {},
    onRemoteKey: (TvRemoteKey) -> Unit = {},
    onOpenDpad: () -> Unit = {},
    commandNotice: String? = null,
) {
    val subtitlesTitle = stringResource(R.string.cast_sheet_title_subtitles)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.xs)
            .navigationBarsPadding()
            .semantics { paneTitle = subtitlesTitle },
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
    ) {
        CastCommandNoticeText(commandNotice)
        Text(subtitlesTitle, style = MaterialTheme.typography.titleLarge, color = CinemaColors.TextPrimary)
        CastSubtitleControlSection(
            castState = castState,
            subtitleStyle = subtitleStyle,
            onSelectSubtitle = onSelectSubtitle,
            onToggleTvSubtitles = onToggleTvSubtitles,
            layout = CastTrackLayout.RadioList,
            onPickLocalSubtitle = onPickLocalSubtitle,
            onUpdateSubtitleStyle = onUpdateSubtitleStyle,
            onSwitchMode = onSwitchMode,
            onRemoteKey = onRemoteKey,
            onOpenDpad = onOpenDpad,
        )
        Spacer(Modifier.height(CinemaSpacing.sm))
    }
}

@Composable
internal fun RemoteEpisodesSheet(
    castState: CastSessionState,
    onSelectIndex: (Int) -> Unit,
    commandNotice: String? = null,
) {
    val episodesTitle = stringResource(R.string.cast_sheet_title_episodes)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.xs)
            .navigationBarsPadding()
            .semantics { paneTitle = episodesTitle },
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
    ) {
        CastCommandNoticeText(commandNotice)
        Text(episodesTitle, style = MaterialTheme.typography.titleLarge, color = CinemaColors.TextPrimary)
        LazyColumn(
            modifier = Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
            contentPadding = PaddingValues(bottom = 20.dp),
        ) {
            itemsIndexed(castState.playlist, key = { idx, item -> "$idx:${item.uri}" }) { idx, item ->
                val isCurrent = idx == castState.currentPlaylistIndex
                val formatted = remember(item.name) { CinemaPlayerUiLogic.formatMediaTitle(item.name) }
                Surface(
                    shape = SheetRowShape,
                    color = if (isCurrent) CinemaColors.PrimaryMuted else CinemaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, if (isCurrent) CinemaColors.Primary else CinemaColors.HairlineBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = CinemaSizes.touchMin)
                        .clip(SheetRowShape)
                        .selectable(
                            selected = isCurrent,
                            role = Role.RadioButton,
                            onClick = { onSelectIndex(idx) },
                        ),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = formatted.episodeBadge ?: "#${idx + 1}",
                            style = MaterialTheme.typography.labelMedium.tabular(),
                            color = if (isCurrent) CinemaColors.Secondary else CinemaColors.PrimarySoft,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = formatted.primaryTitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = CinemaColors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (isCurrent) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = CinemaColors.Secondary)
                        }
                    }
                }
            }
        }
    }
}
