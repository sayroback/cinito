package org.cinito.online.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import webtor.app.local.LocalFolderStatus
import webtor.app.local.LocalScanUi

class LibrarySettingsModelTest {
    private val now = 10_000_000_000L

    @Test fun permissionCopyIsExactAndNeverReadOnly() {
        assertEquals(
            "Aquí guarda CiniTo tus descargas y reconoce tus videos. No mueve tus archivos y solo borra uno si tú lo pides.",
            LibrarySettingsModel.FOLDER_PERMISSION_COPY,
        )
        assertFalse(LibrarySettingsModel.FOLDER_PERMISSION_COPY.contains("lectura", ignoreCase = true))
    }

    @Test fun hiddenTitleShowsCount() {
        assertEquals("Videos quitados (0) · Restaurar", LibrarySettingsModel.hiddenTitle(0))
        assertEquals("Videos quitados (3) · Restaurar", LibrarySettingsModel.hiddenTitle(3))
    }

    @Test fun lastScanBuckets() {
        fun at(msAgo: Long) = LocalScanUi(lastScanAt = now - msAgo)
        assertEquals("Aún no se ha buscado.", LibrarySettingsModel.lastScan(LocalScanUi(), now))
        assertEquals("Último escaneo: hace menos de 1 min", LibrarySettingsModel.lastScan(at(30_000), now))
        assertEquals("Último escaneo: hace 5 min", LibrarySettingsModel.lastScan(at(5 * 60_000L), now))
        assertEquals("Último escaneo: hace 2 h", LibrarySettingsModel.lastScan(at(2 * 3_600_000L), now))
        assertEquals("Último escaneo: hace 3 d", LibrarySettingsModel.lastScan(at(3 * 86_400_000L), now))
    }

    @Test fun lastScanFutureClockClampsAndPartialIsFlagged() {
        val s = LocalScanUi(lastScanAt = now + 5_000, partial = true)
        assertEquals(
            "Último escaneo: hace menos de 1 min · la lista puede estar incompleta",
            LibrarySettingsModel.lastScan(s, now),
        )
    }

    @Test fun scanningOverridesLastScan() {
        assertEquals(LibrarySettingsModel.SCANNING, LibrarySettingsModel.lastScan(LocalScanUi(scanning = true, lastScanAt = 1), now))
    }

    @Test fun canScanOnlyWithReadyFolderAndIdle() {
        assertFalse(LibrarySettingsModel.canScan(LocalScanUi(folder = LocalFolderStatus.NoFolder)))
        assertFalse(LibrarySettingsModel.canScan(LocalScanUi(folder = LocalFolderStatus.NeedsVolumeAck)))
        assertFalse(LibrarySettingsModel.canScan(LocalScanUi(folder = LocalFolderStatus.Ready, scanning = true)))
        assertTrue(LibrarySettingsModel.canScan(LocalScanUi(folder = LocalFolderStatus.Ready)))
        assertTrue(LibrarySettingsModel.canScan(LocalScanUi(folder = LocalFolderStatus.PermissionLost)))
    }

    @Test fun volumeConfirmationOnlyForVolumeRoot() {
        assertTrue(LibrarySettingsModel.needsVolumeConfirmation(LocalScanUi(folder = LocalFolderStatus.NeedsVolumeAck)))
        assertFalse(LibrarySettingsModel.needsVolumeConfirmation(LocalScanUi(folder = LocalFolderStatus.Ready)))
    }

    @Test fun lookupNoteDeclaresFileNamesLeaveThePhoneOnlyWhenOn() {
        assertTrue(LibrarySettingsModel.localLookupNote(true).contains("JustWatch"))
        assertTrue(LibrarySettingsModel.localLookupNote(true).contains("nombre"))
        assertFalse(LibrarySettingsModel.localLookupNote(false).contains("JustWatch"))
    }

    @Test fun backupNotePointsToPrivacyAndMagnets() {
        assertTrue(LibrarySettingsModel.BACKUP_PINS_NOTE.contains("PRIVACY.md"))
        assertTrue(LibrarySettingsModel.BACKUP_PINS_NOTE.contains("magnet"))
    }

    @Test fun noForbiddenGlossaryTerms() {
        val all = listOf(
            LibrarySettingsModel.CARD_TITLE, LibrarySettingsModel.BACKUP_PINS_TITLE, LibrarySettingsModel.BACKUP_PINS_NOTE,
            LibrarySettingsModel.LOCAL_LOOKUP_TITLE, LibrarySettingsModel.LOCAL_LOOKUP_NOTE_ON, LibrarySettingsModel.LOCAL_LOOKUP_NOTE_OFF,
            LibrarySettingsModel.hiddenSupporting(0), LibrarySettingsModel.hiddenSupporting(2),
        ) + LocalFolderStatus.entries.map(LibrarySettingsModel::folderStatus)
        val banned = listOf("fuente", "Archivo local", "Enviar a TV", "Guardar ", "Encontrado")
        all.forEach { t -> banned.forEach { assertFalse("$t contains $it", t.contains(it, ignoreCase = true)) } }
    }
}
