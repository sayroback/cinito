package org.cinito.online.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import org.cinito.online.R
import org.cinito.online.metadata.MediaMetadata
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import webtor.app.DownloadEntry
import webtor.app.ItemState
import webtor.app.local.LocalItem

/**
 * «Ver todo» of «En este teléfono»: every finished download and folder video as a poster grid.
 * Compact top bar (back · one-line title · ⋮ «Buscar videos nuevos»); system back also returns.
 */
@Composable
internal fun PhoneSeeAllScreen(
    items: List<PhoneShelfItem>,
    rawEntries: List<DownloadEntry>,
    metadataMap: Map<String, MediaMetadata>,
    hideAdult: Boolean,
    stateOfLocal: (LocalItem) -> ItemState,
    buildEntryActions: (DownloadEntry) -> LibraryCardActions,
    onOpenEntry: (DownloadEntry) -> Unit,
    callbacks: LocalItemCallbacks,
    onBack: () -> Unit,
    onScanFolder: (() -> Unit)?,
    onOpenMenu: (title: String, subtitle: String?, actions: LibraryCardActions) -> Unit,
) {
    BackHandler(onBack = onBack)
    var menuExpanded by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaColors.Background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = CinemaSpacing.xxs,
                    end = CinemaSpacing.screenEndWithIconButton,
                    top = CinemaSpacing.sm,
                    bottom = CinemaSpacing.xxs,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.sizeIn(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.a11y_back),
                    tint = CinemaColors.TextPrimary,
                )
            }
            Text(
                text = stringResource(R.string.library_row_on_phone),
                style = MaterialTheme.typography.titleLarge,
                color = CinemaColors.TextPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = CinemaSpacing.xs)
                    .semantics { heading() },
            )
            if (onScanFolder != null) {
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.sizeIn(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = stringResource(R.string.a11y_more_options),
                            tint = CinemaColors.TextPrimary,
                        )
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.library_scan_menu), maxLines = 1) },
                            onClick = {
                                menuExpanded = false
                                onScanFolder()
                            },
                        )
                    }
                }
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = CinemaSizes.posterGridMin),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = CinemaSpacing.screen,
                end = CinemaSpacing.screen,
                top = CinemaSpacing.xs,
                bottom = CinemaSpacing.listBottom,
            ),
            horizontalArrangement = Arrangement.spacedBy(CinemaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.md),
        ) {
            items(items = items, key = { it.key }) { shelfItem ->
                PhoneShelfCard(
                    shelfItem = shelfItem,
                    rawEntries = rawEntries,
                    metadataMap = metadataMap,
                    hideAdult = hideAdult,
                    stateOfLocal = stateOfLocal,
                    buildEntryActions = buildEntryActions,
                    onOpenEntry = onOpenEntry,
                    callbacks = callbacks,
                    onOpenMenu = onOpenMenu,
                )
            }
        }
    }
}
