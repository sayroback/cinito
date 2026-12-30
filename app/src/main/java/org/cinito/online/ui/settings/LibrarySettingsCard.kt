package org.cinito.online.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import org.cinito.online.settings.AppPreferences
import org.cinito.online.ui.theme.CinemaColors
import org.cinito.online.ui.theme.tabular
import webtor.app.PinMode
import webtor.app.PinModeCopy
import webtor.app.UiState
import webtor.app.formatBytes
import webtor.app.local.ExtraRootInfo
import webtor.app.local.LocalItem
import webtor.app.local.LocalPickCopy
import webtor.app.local.MAX_EXTRA_ROOTS

/**
 * «Biblioteca y carpeta» in Ajustes (docs/LIBRARY_FLOW_V2.md §5–§7): folder, scan, hidden videos and
 * the two privacy switches. No liveRegion anywhere: counters are read on demand, never announced.
 */
@Composable
internal fun LibrarySettingsContent(
    prefs: AppPreferences,
    engineState: UiState,
    nowMs: Long,
    onBackupPins: (Boolean) -> Unit,
    onLocalLookup: (Boolean) -> Unit,
    onPickFolder: () -> Unit,
    onScanNow: () -> Unit,
    onAcknowledgeVolume: () -> Unit,
    onRestoreLocal: (LocalItem) -> Unit,
    onAddExtraFolder: () -> Unit = {},
    onRemoveExtraFolder: (String) -> Unit = {},
    onAcknowledgeExtraVolume: (String) -> Unit = {},
    onPickLocalFiles: () -> Unit = {},
    onDefaultPinMode: (PinMode) -> Unit = {},
) {
    val scan = engineState.localScan
    val hidden = engineState.hiddenLocals

    // Folder: view / change.
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Carpeta de descargas y videos", style = MaterialTheme.typography.bodyLarge, color = CinemaColors.TextPrimary)
            Text(
                text = "${engineState.storageFolderName} · ${formatBytes(engineState.freeBytes.coerceAtLeast(0L))} libres",
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = CinemaColors.TextSecondary,
            )
            Text(
                text = LibrarySettingsModel.FOLDER_PERMISSION_COPY,
                style = MaterialTheme.typography.bodySmall,
                color = CinemaColors.TextSecondary,
            )
        }
        OutlinedButton(onClick = onPickFolder, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cambiar") }
    }

    // Volume-root confirmation (R-SEC-8).
    if (LibrarySettingsModel.needsVolumeConfirmation(scan)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = LibrarySettingsModel.VOLUME_WARNING,
                style = MaterialTheme.typography.bodySmall,
                color = CinemaColors.TextPrimary,
            )
            OutlinedButton(onClick = onAcknowledgeVolume, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(LibrarySettingsModel.VOLUME_CONFIRM)
            }
        }
    }

    // Scan now + last scan state.
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = LibrarySettingsModel.lastScan(scan, nowMs),
                style = MaterialTheme.typography.bodyMedium,
                color = CinemaColors.TextPrimary,
            )
            Text(
                text = LibrarySettingsModel.folderStatus(scan.folder),
                style = MaterialTheme.typography.bodySmall,
                color = CinemaColors.TextSecondary,
            )
        }
        OutlinedButton(
            onClick = onScanNow,
            enabled = LibrarySettingsModel.canScan(scan),
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(if (scan.scanning) LibrarySettingsModel.SCANNING else LibrarySettingsModel.SCAN_NOW) }
    }

    LibrarySettingsDivider()
    ExtraFoldersSection(
        extras = engineState.localExtraRoots,
        onAdd = onAddExtraFolder,
        onRemove = onRemoveExtraFolder,
        onAcknowledgeVolume = onAcknowledgeExtraVolume,
    )
    LibrarySettingsDivider()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(LibrarySettingsModel.PICK_FILES_TITLE, style = MaterialTheme.typography.bodyLarge, color = CinemaColors.TextPrimary)
            Text(
                text = LocalPickCopy.NO_RESCAN,
                style = MaterialTheme.typography.bodySmall,
                color = CinemaColors.TextSecondary,
            )
        }
        OutlinedButton(onClick = onPickLocalFiles, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(LibrarySettingsModel.PICK_FILES_ACTION)
        }
    }
    LibrarySettingsDivider()
    PinModeDefaultSection(current = engineState.pinModeDefault, onSelect = onDefaultPinMode)
    LibrarySettingsDivider()
    HiddenLocalsSection(hidden, onRestoreLocal)
    LibrarySettingsDivider()

    A11ySwitchRow(
        title = LibrarySettingsModel.LOCAL_LOOKUP_TITLE,
        subtitle = LibrarySettingsModel.localLookupNote(prefs.localMetadataLookupEnabled),
        checked = prefs.localMetadataLookupEnabled,
        onCheckedChange = onLocalLookup,
    )
    LibrarySettingsDivider()
    A11ySwitchRow(
        title = LibrarySettingsModel.BACKUP_PINS_TITLE,
        subtitle = LibrarySettingsModel.BACKUP_PINS_NOTE,
        checked = prefs.backupPinsEnabled,
        onCheckedChange = onBackupPins,
    )
}

@Composable
private fun HiddenLocalsSection(hidden: List<LocalItem>, onRestore: (LocalItem) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val canExpand = hidden.isNotEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .then(
                    if (canExpand) {
                        Modifier
                            .clickable(role = Role.Button) { expanded = !expanded }
                            .semantics { stateDescription = if (expanded) "Lista abierta" else "Lista cerrada" }
                    } else Modifier,
                ),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = LibrarySettingsModel.hiddenTitle(hidden.size),
                style = MaterialTheme.typography.bodyLarge,
                color = CinemaColors.TextPrimary,
            )
            Text(
                text = LibrarySettingsModel.hiddenSupporting(hidden.size),
                style = MaterialTheme.typography.bodySmall,
                color = CinemaColors.TextSecondary,
            )
        }
        if (canExpand && expanded) {
            hidden.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = item.title.ifBlank { item.name },
                        style = MaterialTheme.typography.bodyMedium,
                        color = CinemaColors.TextPrimary,
                        maxLines = 2,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = { onRestore(item) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .semantics { contentDescription = "${LibrarySettingsModel.RESTORE} ${item.title.ifBlank { item.name }}" },
                    ) { Text(LibrarySettingsModel.RESTORE) }
                }
            }
        }
    }
}

/** Switch row: whole row toggles, ≥48 dp, and the state is spoken ("Activado"/"Desactivado"), not only colour. */
@Composable
private fun A11ySwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .semantics { stateDescription = LibrarySettingsModel.switchState(checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = CinemaColors.TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = CinemaColors.TextSecondary)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun ExtraFoldersSection(
    extras: List<ExtraRootInfo>,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
    onAcknowledgeVolume: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(LibrarySettingsModel.EXTRA_FOLDERS_TITLE, style = MaterialTheme.typography.bodyLarge, color = CinemaColors.TextPrimary)
                Text(LibrarySettingsModel.EXTRA_FOLDERS_NOTE, style = MaterialTheme.typography.bodySmall, color = CinemaColors.TextSecondary)
            }
            OutlinedButton(
                onClick = onAdd,
                enabled = extras.size < MAX_EXTRA_ROOTS,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(LibrarySettingsModel.ADD_EXTRA_FOLDER) }
        }
        extras.forEach { extra ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = extra.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = CinemaColors.TextPrimary,
                        maxLines = 2,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = { onRemove(extra.id) },
                        colors = ButtonDefaults.textButtonColors(contentColor = CinemaColors.Danger),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .semantics { contentDescription = "${LibrarySettingsModel.REMOVE_EXTRA_FOLDER} ${extra.label}" },
                    ) { Text(LibrarySettingsModel.REMOVE_EXTRA_FOLDER) }
                }
                if (extra.needsVolumeAck) {
                    Text(
                        text = LibrarySettingsModel.VOLUME_WARNING,
                        style = MaterialTheme.typography.bodySmall,
                        color = CinemaColors.TextPrimary,
                    )
                    OutlinedButton(
                        onClick = { onAcknowledgeVolume(extra.id) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(LibrarySettingsModel.VOLUME_CONFIRM) }
                }
            }
        }
    }
}

@Composable
private fun PinModeDefaultSection(current: PinMode, onSelect: (PinMode) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(LibrarySettingsModel.PIN_MODE_TITLE, style = MaterialTheme.typography.bodyLarge, color = CinemaColors.TextPrimary)
        Text(LibrarySettingsModel.PIN_MODE_NOTE, style = MaterialTheme.typography.bodySmall, color = CinemaColors.TextSecondary)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PinMode.entries.forEach { mode ->
                val selected = current == mode
                val label = if (mode == PinMode.PREFERENCE) PinModeCopy.PREFERENCE_LABEL else PinModeCopy.EXACT_LABEL
                FilterChip(
                    selected = selected,
                    onClick = { onSelect(mode) },
                    label = { Text(label, maxLines = 2) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .semantics { stateDescription = if (selected) "Seleccionado" else "No seleccionado" },
                )
            }
        }
    }
}

@Composable
private fun LibrarySettingsDivider() {
    HorizontalDivider(color = CinemaColors.HairlineBorder)
}
