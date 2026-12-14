package com.photobooth.client.worker

import com.photobooth.client.data.local.BackupSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LocalPhotoCleanupManagerTest {

    @Test
    fun formatsStorageSizesHumanReadably() {
        assertEquals("0 B", LocalPhotoCleanupManager.formatStorageSize(0L))
        assertEquals("512 B", LocalPhotoCleanupManager.formatStorageSize(512L))
        assertEquals("480 KB", LocalPhotoCleanupManager.formatStorageSize(480L * 1024L))
        assertEquals("12.5 MB", LocalPhotoCleanupManager.formatStorageSize((12.5 * 1024.0 * 1024.0).toLong()))
        assertEquals("2.50 GB", LocalPhotoCleanupManager.formatStorageSize((2.5 * 1024.0 * 1024.0 * 1024.0).toLong()))
    }

    @Test
    fun backupSettingsDefaultsToUnpaused() {
        val defaults = BackupSettings()
        assertFalse(defaults.syncPaused)
        assertFalse(defaults.autoBackupEnabled)
    }
}
