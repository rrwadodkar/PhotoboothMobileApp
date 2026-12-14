package com.photobooth.client.worker

import com.photobooth.client.data.local.BackupSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderSyncConfigTest {

    @Test
    fun `resolveAlbumTitleForFolder maps Camera to Camera Roll`() {
        assertEquals("Camera Roll", PhotoBackupWorker.resolveAlbumTitleForFolder("Camera"))
        assertEquals("Camera Roll", PhotoBackupWorker.resolveAlbumTitleForFolder("camera"))
        assertEquals("Camera Roll", PhotoBackupWorker.resolveAlbumTitleForFolder("  "))
    }

    @Test
    fun `resolveAlbumTitleForFolder preserves other mobile folder names`() {
        assertEquals("WhatsApp Video", PhotoBackupWorker.resolveAlbumTitleForFolder("WhatsApp Video"))
        assertEquals("Screenshots", PhotoBackupWorker.resolveAlbumTitleForFolder("Screenshots"))
        assertEquals("Download", PhotoBackupWorker.resolveAlbumTitleForFolder("  Download  "))
    }

    @Test
    fun `BackupSettings defaults mirror folder albums, include all folders, and auto-scan spam`() {
        val defaults = BackupSettings()
        assertTrue(defaults.mirrorFolderAlbums)
        assertTrue(defaults.excludedFolderNames.isEmpty())
        assertTrue(defaults.autoSpamScanAfterBackup)
    }
}
