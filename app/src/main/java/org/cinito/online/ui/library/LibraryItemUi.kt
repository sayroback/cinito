package org.cinito.online.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.vector.ImageVector
import org.cinito.online.R
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.CinemaRadius
import org.cinito.online.ui.theme.CinemaSizes
import org.cinito.online.ui.theme.CinemaSpacing
import webtor.app.Availability
import webtor.app.BytesPhase
import webtor.app.DownloadEntry
import webtor.app.isVideoName
import webtor.app.DownloadShelfState
import webtor.app.Intent
import webtor.app.ItemFacts
import webtor.app.ItemIcon
import webtor.app.ItemRef
import webtor.app.ItemState
import webtor.app.ItemStateText
import webtor.app.LibraryNotices
import webtor.app.MenuAction
import webtor.app.SavedFile
import webtor.app.downloadShelfState
import webtor.app.local.LocalItem
import webtor.app.local.LocalScanUi

// ---------------------------------------------------------------------------------------------
// Biblioteca v2 §6 — glue between the pure model (ItemState) and the Compose cards/lists.
// Nothing here decides state: it only maps facts in and menu actions out.
// ---------------------------------------------------------------------------------------------

/** One tile of the «En este teléfono» shelf: a finished CiniTo download or a folder video. */
sealed interface PhoneShelfItem {
    val key: String

    /** Newest first. */
    val sortKey: Long

    data class Torrent(val entry: DownloadEntry) : PhoneShelfItem {
        override val key: String get() = entry.key
        override val sortKey: Long get() = maxOf(entry.lastPlayedAt ?: 0L, entry.addedAt)
    }

    data class Local(val item: LocalItem) : PhoneShelfItem {
        override val key: String get() = item.key
        override val sortKey: Long get() = maxOf(item.lastWatchedAt, item.firstSeenAt)
    }
}

/** Merges verified downloads and folder videos into one shelf (one entity, one shelf). */
fun phoneShelfItems(completed: List<DownloadEntry>, locals: List<LocalItem>): List<PhoneShelfItem> =
    (completed.map { PhoneShelfItem.Torrent(it) } + locals.filter { !it.hidden }.map { PhoneShelfItem.Local(it) })
        .sortedWith(compareByDescending<PhoneShelfItem> { it.sortKey }.thenBy { it.key })

/**
 * Everything a card needs to act on folder videos and to cast. The host (MainActivity) owns the
 * implementations; defaults are no-ops so previews and tests need nothing.
 */
data class LocalItemCallbacks(
    val onPlay: (LocalItem) -> Unit = {},
    val onCast: (LocalItem) -> Unit = {},
    val onSearchData: (LocalItem) -> Unit = {},
    val onToggleMyList: (LocalItem) -> Unit = {},
    val onOpenDetails: (LocalItem) -> Unit = {},
    val onRemove: (LocalItem) -> Unit = {},
    val onCastEntry: (DownloadEntry, SavedFile?) -> Unit = { _, _ -> },
    /** «Dar acceso a la carpeta» / «Elegir carpeta» / «Conectar carpeta»: opens the folder picker. */
    val onGrantFolderAccess: () -> Unit = {},
    /** The user accepted scanning a whole volume root («Permitir búsqueda»). */
    val onAcknowledgeVolume: () -> Unit = {},
    val onRecognize: () -> Unit = {},
    val onDismissUnconfirmed: () -> Unit = {},
    val onMarkLocalsSeen: () -> Unit = {},
    val onRestoreLocal: (LocalItem) -> Unit = {},
)

/** Folder-scan facts the root screen renders (§5). */
data class LocalShelfState(
    val items: List<LocalItem> = emptyList(),
    val hidden: List<LocalItem> = emptyList(),
    val scan: LocalScanUi = LocalScanUi(),
)

// ---- facts ------------------------------------------------------------------------------------

internal fun DownloadEntry.shelfBytesPhase(): BytesPhase = when {
    directPlay -> BytesPhase.None
    else -> when (downloadShelfState()) {
        DownloadShelfState.COMPLETED -> BytesPhase.Verified
        DownloadShelfState.ACTIVE -> BytesPhase.Downloading
        DownloadShelfState.PAUSED -> BytesPhase.Paused
        DownloadShelfState.ERROR -> BytesPhase.Error
    }
}

internal fun DownloadEntry.toItemFacts(
    inMyList: Boolean,
    pinned: Boolean,
    castActive: Boolean,
    inUse: Boolean,
): ItemFacts {
    val bookmark = files
        .filter { it.completedAt == 0L && it.playbackPositionMs > 0L && it.playbackDurationMs > 0L }
        .maxByOrNull { it.bookmarkUpdatedAt }
    val videoFiles = files.filter { it.name.isVideoName() || it.path.isVideoName() }.ifEmpty { files }
    val watched = bookmark == null && videoFiles.isNotEmpty() && videoFiles.all { it.completedAt > 0L }
    val phase = shelfBytesPhase()
    return ItemFacts(
        ref = ItemRef.Torrent(key),
        bytes = phase,
        downloadPercent = if (phase == BytesPhase.None) 0 else (progress * 100f).toInt().coerceIn(0, 100),
        sizeBytes = total,
        positionMs = bookmark?.playbackPositionMs ?: 0L,
        durationMs = bookmark?.playbackDurationMs ?: 0L,
        watched = watched,
        intent = when {
            pinned -> Intent.Pinned
            inMyList -> Intent.MyList
            else -> Intent.None
        },
        availability = Availability.Available,
        castActive = castActive,
        inUse = inUse,
        inHistory = lastPlayedAt != null,
    )
}

internal fun LocalItem.toItemFacts(
    inMyList: Boolean,
    castActive: Boolean,
    inUse: Boolean,
): ItemFacts = ItemFacts(
    ref = ItemRef.Local(key),
    sizeBytes = sizeBytes,
    positionMs = if (watched) 0L else positionMs,
    durationMs = durationMs,
    watched = watched,
    intent = if (inMyList) Intent.MyList else Intent.None,
    availability = availability,
    castActive = castActive,
    inUse = inUse,
)

// ---- icons ------------------------------------------------------------------------------------

/** Glyph of the subtitle: icon + text, never colour alone (R-A11Y-2). */
internal fun ItemIcon.toVector(): ImageVector? = when (this) {
    ItemIcon.Unavailable -> Icons.Default.Warning
    ItemIcon.DownloadError -> Icons.Default.ErrorOutline
    ItemIcon.DownloadPaused -> Icons.Default.Pause
    ItemIcon.Downloading -> Icons.Default.Download
    ItemIcon.Downloaded -> Icons.Default.DownloadDone
    ItemIcon.FromFolder -> Icons.Default.Folder
    ItemIcon.Pinned -> Icons.Default.PushPin
    ItemIcon.MyList -> Icons.Default.Bookmark
    ItemIcon.None -> null
}

internal fun menuActionIcon(action: MenuAction, state: ItemState): ImageVector = when (action) {
    MenuAction.Play -> Icons.Default.PlayArrow
    MenuAction.CastToTv -> Icons.Default.Cast
    MenuAction.SearchData, MenuAction.SearchVersion -> Icons.Default.Search
    MenuAction.GrantFolderAccess -> Icons.Default.FolderOpen
    MenuAction.ToggleMyList ->
        if (state.facts.intent != Intent.None) Icons.Default.Bookmark else Icons.Default.BookmarkBorder
    MenuAction.ToggleWatched ->
        if (state.facts.watched) Icons.Default.VisibilityOff else Icons.Default.Visibility
    MenuAction.Details -> Icons.Default.Info
    MenuAction.RemoveFromHistory, MenuAction.RemoveFromLibrary -> Icons.Default.RemoveCircleOutline
    MenuAction.DeleteDownload -> Icons.Default.Delete
}

// ---- actions ----------------------------------------------------------------------------------

/**
 * Card actions of a CiniTo entry, generated from [state]. [playFile] is the file «Reproducir» opens;
 * when null, Play falls back to details. Optional lambdas add the rows ItemState does not know
 * about («Quitar de Seguir viendo», «Descargar» of a sample).
 */
internal fun entryCardActions(
    entry: DownloadEntry,
    state: ItemState,
    playFile: SavedFile?,
    callbacks: LocalItemCallbacks,
    onPlay: (DownloadEntry, SavedFile) -> Unit,
    onOpenDetails: () -> Unit,
    onToggleMyList: ((DownloadEntry) -> Unit)?,
    onToggleWatched: ((DownloadEntry) -> Unit)?,
    onRemoveFromHistory: ((DownloadEntry) -> Unit)?,
    onDeleteDownload: ((DownloadEntry) -> Unit)?,
    onDownload: ((DownloadEntry) -> Unit)? = null,
    onRemoveFromContinue: (() -> Unit)? = null,
): LibraryCardActions = LibraryCardActions(
    isInMyList = state.facts.intent != Intent.None,
    isWatched = state.facts.watched,
    onPlay = playFile?.let { file -> { onPlay(entry, file) } },
    onRemoveFromContinue = onRemoveFromContinue,
    onDownload = if (entry.directPlay) onDownload?.let { cb -> { cb(entry) } } else null,
    onOpenDetails = onOpenDetails,
    itemState = state,
    onAction = { action ->
        when (action) {
            MenuAction.Play -> if (playFile != null) onPlay(entry, playFile) else onOpenDetails()
            MenuAction.CastToTv -> callbacks.onCastEntry(entry, playFile)
            MenuAction.ToggleMyList -> onToggleMyList?.invoke(entry)
            MenuAction.ToggleWatched -> onToggleWatched?.invoke(entry)
            MenuAction.Details, MenuAction.SearchVersion -> onOpenDetails()
            MenuAction.RemoveFromHistory -> onRemoveFromHistory?.invoke(entry)
            MenuAction.DeleteDownload -> onDeleteDownload?.invoke(entry)
            MenuAction.GrantFolderAccess -> callbacks.onGrantFolderAccess()
            MenuAction.SearchData, MenuAction.RemoveFromLibrary -> Unit
        }
    },
)

/** Card actions of a folder video: Reproducir · Transmitir a TV · Buscar datos · Mi lista ─ Quitar de la biblioteca. */
internal fun localCardActions(
    item: LocalItem,
    state: ItemState,
    callbacks: LocalItemCallbacks,
    onRemoveFromContinue: (() -> Unit)? = null,
): LibraryCardActions = LibraryCardActions(
    isInMyList = state.facts.intent != Intent.None,
    isWatched = state.facts.watched,
    onRemoveFromContinue = onRemoveFromContinue,
    itemState = state,
    onAction = { action ->
        when (action) {
            MenuAction.Play -> callbacks.onPlay(item)
            MenuAction.CastToTv -> callbacks.onCast(item)
            MenuAction.SearchData -> callbacks.onSearchData(item)
            MenuAction.ToggleMyList -> callbacks.onToggleMyList(item)
            MenuAction.Details -> callbacks.onOpenDetails(item)
            MenuAction.RemoveFromLibrary -> callbacks.onRemove(item)
            MenuAction.GrantFolderAccess -> callbacks.onGrantFolderAccess()
            else -> Unit
        }
    },
)

/** Text under the title of a card: «No disponible · causa» in full contrast, else the state subtitle. */
@Composable
internal fun stateSubtitle(state: ItemState): String = when (state.facts.availability) {
    Availability.Missing -> stringResource(R.string.library_unavailable_missing)
    Availability.NoAccess -> stringResource(R.string.library_unavailable_no_access)
    Availability.Available -> state.subtitle
}

/** `onClickLabel` of a card: names the origin («Reproducir, de tu carpeta»); unavailable items say what the tap does. */
internal fun itemClickLabel(state: ItemState): String = when (state.facts.availability) {
    Availability.NoAccess -> ItemStateText.GRANT_FOLDER_ACCESS
    Availability.Missing -> ItemStateText.DETAILS
    Availability.Available -> when {
        state.facts.ref is ItemRef.Local -> "${ItemStateText.PLAY}, ${ItemStateText.ORIGIN_FOLDER.lowercase()}"
        state.facts.effectiveBytes == BytesPhase.Verified ->
            "${ItemStateText.PLAY}, ${ItemStateText.ORIGIN_CINITO.lowercase()}"
        state.facts.bytes != BytesPhase.None -> ItemStateText.DETAILS
        else -> ItemStateText.DETAILS
    }
}

/** Poster card of a folder video: same ⬇✓ poster as a CiniTo download, origin in the subtitle. */
@Composable
internal fun LocalPosterCard(
    item: LocalItem,
    state: ItemState,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    actions: LibraryCardActions,
    modifier: Modifier = Modifier,
) {
    LibraryPosterCard(
        title = item.title,
        posterUrl = item.entry.media?.posterUrl,
        subtitle = stateSubtitle(state),
        onClick = onClick,
        onMoreClick = onMoreClick,
        modifier = modifier,
        actions = actions,
        isSeriesFallback = item.season != null,
        itemState = state,
        onClickLabel = itemClickLabel(state),
    )
}

/** «+N nuevos»: tap acknowledges them. The touch target is 48 dp even though the pill is smaller. */
@Composable
internal fun NewLocalsChip(
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (count <= 0) return
    val clickLabel = stringResource(R.string.library_new_chip_click)
    Row(
        modifier = modifier
            .heightIn(min = CinemaSizes.touchMin)
            .clickable(role = Role.Button, onClickLabel = clickLabel, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = CinemaRadius.pill,
            color = CinemaColors.PrimaryMuted,
            border = BorderStroke(CinemaSpacing.hair / 2, CinemaColors.Primary),
        ) {
            Text(
                text = pluralStringResource(R.plurals.library_new_chip, count, count),
                style = MaterialTheme.typography.labelMedium,
                color = CinemaColors.TextPrimary,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = CinemaSpacing.sm, vertical = CinemaSpacing.xxs),
            )
        }
    }
}

// ---- inline pieces of «En este teléfono» --------------------------------------------------------

/**
 * First scan, inline (R-ID-11): progress + counter while it runs, then one explicit closing line.
 * The counter is NOT a live region (R-A11Y-4); only the closing line is announced, once.
 */
@Composable
internal fun LocalScanInlineRow(
    scanning: Boolean,
    foundCount: Int,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CinemaSpacing.screen),
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
    ) {
        if (scanning) {
            Text(
                text = stringResource(R.string.library_scan_inline, foundCount),
                style = MaterialTheme.typography.bodySmall,
                color = CinemaColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = CinemaSpacing.xxs),
                color = CinemaColors.Primary,
                trackColor = CinemaColors.SurfaceBright,
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (foundCount > 0) {
                        pluralStringResource(R.plurals.library_scan_found, foundCount, foundCount)
                    } else {
                        stringResource(R.string.library_scan_found_none)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = CinemaColors.TextPrimary,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
                TextButton(
                    onClick = onClose,
                    modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
                ) {
                    Text(stringResource(R.string.library_scan_close))
                }
            }
        }
    }
}

/** «N videos aún no están completos · Reconocer», visible and dismissable (§5). */
@Composable
internal fun UnconfirmedLine(
    count: Int,
    onRecognize: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = CinemaSpacing.screen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = LibraryNotices.unconfirmedLine(count),
            style = MaterialTheme.typography.bodySmall,
            color = CinemaColors.TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = onRecognize,
            modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
        ) {
            Text(text = LibraryNotices.RECOGNIZE, maxLines = 1)
        }
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.sizeIn(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.library_unconfirmed_dismiss),
                tint = CinemaColors.TextSecondary,
            )
        }
    }
}

/** Non-modal notice with one ≥48 dp action (permission lost, volume root). */
@Composable
internal fun LibraryActionBanner(
    text: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CinemaSpacing.screen),
        shape = RoundedCornerShape(CinemaRadius.md),
        color = CinemaColors.SurfaceElevated,
        border = BorderStroke(CinemaSpacing.hair / 2, CinemaColors.HairlineBorderStrong),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = CinemaSpacing.md, top = CinemaSpacing.xxs, bottom = CinemaSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = CinemaColors.Gold,
                modifier = Modifier.size(CinemaSpacing.md),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = CinemaColors.TextPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = CinemaSpacing.xs),
            )
            TextButton(
                onClick = onAction,
                modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
            ) {
                Text(text = actionLabel, maxLines = 1)
            }
            if (onDismiss != null) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.sizeIn(minWidth = CinemaSizes.touchMin, minHeight = CinemaSizes.touchMin),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.library_unconfirmed_dismiss),
                        tint = CinemaColors.TextSecondary,
                    )
                }
            }
        }
    }
}

/** Explanation before the SAF picker (R-ID-12). The copy is true: the folder grant allows writing. */
@Composable
internal fun FolderExplainerDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = { Text(stringResource(R.string.library_folder_explainer_title)) },
        text = { Text(stringResource(R.string.library_folder_explainer_body)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
            ) { Text(stringResource(R.string.library_choose_folder)) }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = CinemaSizes.touchMin),
            ) { Text(stringResource(R.string.library_not_now)) }
        },
    )
}

/** Tonal card of the empty state: «¿Ya tienes videos en el teléfono? [Conectar carpeta]» (R-ID-18). */
@Composable
internal fun ConnectFolderCard(
    onConnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(CinemaRadius.md),
        color = CinemaColors.SurfaceBright,
    ) {
        Column(
            modifier = Modifier.padding(CinemaSpacing.md),
            verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xs),
        ) {
            Text(
                text = stringResource(R.string.library_folder_cta_text),
                style = MaterialTheme.typography.bodyMedium,
                color = CinemaColors.TextPrimary,
            )
            OutlinedButton(
                onClick = onConnect,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = CinemaSizes.buttonPrimary),
            ) {
                Icon(Icons.Default.Folder, contentDescription = null)
                Text(
                    text = stringResource(R.string.library_connect_folder),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = CinemaSpacing.xs),
                )
            }
        }
    }
}

/** «Videos quitados (N) · Restaurar»: the way back of «Quitar de la biblioteca» (§7). */
@Composable
internal fun HiddenLocalsSection(
    hidden: List<LocalItem>,
    onRestore: (LocalItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (hidden.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CinemaSpacing.screen, vertical = CinemaSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(CinemaSpacing.xxs),
    ) {
        Text(
            text = stringResource(R.string.library_hidden_locals, hidden.size),
            style = MaterialTheme.typography.titleSmall,
            color = CinemaColors.TextPrimary,
        )
        hidden.forEach { item ->
            val restoreLabel = stringResource(R.string.library_hidden_restore_for, item.title)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = CinemaColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { onRestore(item) },
                    modifier = Modifier
                        .heightIn(min = CinemaSizes.touchMin)
                        .semantics { contentDescription = restoreLabel },
                ) {
                    Text(stringResource(R.string.library_hidden_restore), maxLines = 1)
                }
            }
        }
    }
}
