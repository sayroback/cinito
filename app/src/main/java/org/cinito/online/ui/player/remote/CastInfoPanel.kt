package org.cinito.online.ui.player.remote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.ScrollState
import org.cinito.online.R
import org.cinito.online.cast.CastPlaybackStatus
import org.cinito.online.cast.CastSessionState
import org.cinito.online.cast.WebOsCastMode
import org.cinito.online.player.FormattedPlayerMedia
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import org.cinito.online.ui.theme.tabular

/**
 * Panel de información del control remoto: título, estado, avisos, acciones de error y chips.
 * Es el único contenido desplazable de la pantalla. El transporte vive en el dock fijo.
 * [scrollState] llega desde la pantalla para conservar la posición si cambia la orientación.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CastInfoPanel(
    modifier: Modifier,
    scrollState: ScrollState,
    deviceName: String,
    hasDlna: Boolean,
    castState: CastSessionState,
    formattedTitle: FormattedPlayerMedia?,
    isInMyList: Boolean,
    onToggleMyList: (() -> Unit)?,
    onRetryCast: () -> Unit,
    onSelectWebOsMode: (WebOsCastMode) -> Unit,
    onOpenAudioSheet: () -> Unit,
    onOpenSubtitleSheet: () -> Unit,
    onOpenControlSheet: () -> Unit,
    onOpenEpisodesSheet: () -> Unit,
) {
    Column(
        modifier = modifier
            .verticalScroll(scrollState)
            .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
    ) {
        PanelTitle(
            castState = castState,
            formattedTitle = formattedTitle,
            deviceName = deviceName,
            isInMyList = isInMyList,
            onToggleMyList = onToggleMyList,
        )

        castState.pairingPromptDeviceName?.let { tvName ->
            Surface(
                shape = RoundedCornerShape(CinemaRadius.md),
                color = CinemaColors.PrimaryMuted,
                border = BorderStroke(1.dp, CinemaColors.Primary),
            ) {
                Text(
                    text = stringResource(R.string.cast_remote_pairing, tvName),
                    style = MaterialTheme.typography.bodySmall,
                    color = CinemaColors.TextPrimary,
                    modifier = Modifier.padding(horizontal = CinemaSpacing.md, vertical = CinemaSpacing.sm),
                )
            }
        }

        if (castState.hasActiveMedia) {
            PanelStatus(castState = castState, deviceName = deviceName)
        }

        castState.commandNotice?.let { notice ->
            Text(
                text = notice,
                style = MaterialTheme.typography.bodySmall,
                color = CinemaColors.Danger,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        if (castState.status == CastPlaybackStatus.Error) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
            ) {
                Button(
                    onClick = onRetryCast,
                    modifier = Modifier.heightIn(min = CinemaSizes.buttonPrimary),
                ) {
                    Text(stringResource(R.string.cast_retry))
                }
                if (castState.canSwitchWebOsMode) {
                    val altMode = if (castState.activeWebOsMode == WebOsCastMode.Browser && hasDlna) {
                        WebOsCastMode.Dlna
                    } else {
                        WebOsCastMode.Browser
                    }
                    OutlinedButton(
                        onClick = { onSelectWebOsMode(altMode) },
                        modifier = Modifier.heightIn(min = CinemaSizes.buttonPrimary),
                    ) {
                        Text(stringResource(R.string.cast_try_mode, altMode.label))
                    }
                }
            }
        }

        if (castState.hasActiveMedia) {
            CastQuickChips(
                castState = castState,
                onOpenAudio = onOpenAudioSheet,
                onOpenSubtitles = onOpenSubtitleSheet,
                onOpenControl = onOpenControlSheet,
                onOpenEpisodes = onOpenEpisodesSheet,
            )
        }
    }
}

@Composable
private fun PanelTitle(
    castState: CastSessionState,
    formattedTitle: FormattedPlayerMedia?,
    deviceName: String,
    isInMyList: Boolean,
    onToggleMyList: (() -> Unit)?,
) {
    if (formattedTitle != null && castState.hasActiveMedia) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
            ) {
                Text(
                    text = formattedTitle.primaryTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    color = CinemaColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                formattedTitle.episodeBadge?.let { badge ->
                    EpisodeBadge(badge)
                }
            }
            onToggleMyList?.let { toggle ->
                MyListToggle(isInMyList = isInMyList, onToggle = toggle)
            }
        }
    } else {
        Text(
            text = stringResource(R.string.cast_remote_idle_title),
            style = MaterialTheme.typography.titleLarge,
            color = CinemaColors.TextPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.cast_remote_idle_body, deviceName),
            style = MaterialTheme.typography.bodySmall,
            color = CinemaColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PanelStatus(castState: CastSessionState, deviceName: String) {
    val statusText = when {
        castState.status == CastPlaybackStatus.Error && castState.errorMessage != null -> castState.errorMessage
        castState.status == CastPlaybackStatus.Connecting -> stringResource(R.string.cast_status_connecting, deviceName)
        castState.status == CastPlaybackStatus.Buffering -> stringResource(R.string.cast_status_buffering)
        castState.status == CastPlaybackStatus.Playing -> stringResource(R.string.cast_status_playing, deviceName)
        castState.status == CastPlaybackStatus.Paused -> stringResource(R.string.cast_status_paused, deviceName)
        castState.status == CastPlaybackStatus.Error -> stringResource(R.string.cast_status_error)
        else -> deviceName
    }
    Text(
        text = statusText,
        style = MaterialTheme.typography.bodyMedium,
        color = if (castState.status == CastPlaybackStatus.Error) CinemaColors.Danger else CinemaColors.TextSecondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun EpisodeBadge(badge: String) {
    Surface(shape = RoundedCornerShape(CinemaRadius.sm), color = CinemaColors.PrimaryMuted) {
        Text(
            text = badge,
            style = MaterialTheme.typography.labelMedium.tabular(),
            color = CinemaColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = CinemaSpacing.sm, vertical = CinemaSpacing.xxs),
        )
    }
}

@Composable
private fun MyListToggle(isInMyList: Boolean, onToggle: () -> Unit) {
    val state = stringResource(if (isInMyList) R.string.a11y_my_list_added else R.string.a11y_my_list_not_added)
    IconButton(
        onClick = onToggle,
        modifier = Modifier
            .size(CinemaSizes.touchMin)
            .semantics { stateDescription = state },
    ) {
        Icon(
            imageVector = if (isInMyList) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
            contentDescription = stringResource(R.string.a11y_my_list_toggle),
            tint = if (isInMyList) CinemaColors.Primary else CinemaColors.TextPrimary,
        )
    }
}
