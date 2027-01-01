package com.photobooth.client.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.backupDataStore: DataStore<Preferences> by preferencesDataStore(name = "backup_settings")

data class BackupSettings(
    val autoBackupEnabled: Boolean = false,
    val usbTransferEnabled: Boolean = true,
    val syncPaused: Boolean = false,
    val mirrorFolderAlbums: Boolean = true,
    val excludedFolderNames: Set<String> = emptySet(),
    val targetAlbumId: String? = null,
    val targetAlbumTitle: String? = null,
    val wifiOnly: Boolean = true,
    val requiresCharging: Boolean = false,
    val autoSpamScanAfterBackup: Boolean = true
)

@Singleton
class BackupSettingsStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    val settingsFlow: Flow<BackupSettings> = context.backupDataStore.data.map { prefs ->
        BackupSettings(
            autoBackupEnabled = prefs[KEY_AUTO_BACKUP_ENABLED] ?: false,
            usbTransferEnabled = prefs[KEY_USB_TRANSFER_ENABLED] ?: true,
            syncPaused = prefs[KEY_SYNC_PAUSED] ?: false,
            mirrorFolderAlbums = prefs[KEY_MIRROR_FOLDER_ALBUMS] ?: true,
            excludedFolderNames = prefs[KEY_EXCLUDED_FOLDER_NAMES] ?: emptySet(),
            targetAlbumId = prefs[KEY_TARGET_ALBUM_ID],
            targetAlbumTitle = prefs[KEY_TARGET_ALBUM_TITLE],
            wifiOnly = prefs[KEY_WIFI_ONLY] ?: true,
            requiresCharging = prefs[KEY_REQUIRES_CHARGING] ?: false,
            autoSpamScanAfterBackup = prefs[KEY_AUTO_SPAM_SCAN_AFTER_BACKUP] ?: true
        )
    }

    suspend fun getSnapshot(): BackupSettings = settingsFlow.first()

    suspend fun setAutoBackupEnabled(enabled: Boolean) {
        context.backupDataStore.edit {
            it[KEY_AUTO_BACKUP_ENABLED] = enabled
            if (enabled) {
                it[KEY_SYNC_PAUSED] = false
            }
        }
    }

    suspend fun setUsbTransferEnabled(enabled: Boolean) {
        context.backupDataStore.edit {
            it[KEY_USB_TRANSFER_ENABLED] = enabled
            if (enabled) {
                it[KEY_SYNC_PAUSED] = false
            }
        }
    }

    suspend fun setSyncPaused(paused: Boolean) {
        context.backupDataStore.edit { it[KEY_SYNC_PAUSED] = paused }
    }

    suspend fun setMirrorFolderAlbums(mirror: Boolean) {
        context.backupDataStore.edit { it[KEY_MIRROR_FOLDER_ALBUMS] = mirror }
    }

    suspend fun setExcludedFolderNames(excluded: Set<String>) {
        context.backupDataStore.edit {
            it[KEY_EXCLUDED_FOLDER_NAMES] = excluded.map { name -> name.trim() }
                .filter { name -> name.isNotEmpty() }
                .toSet()
        }
    }

    suspend fun setFolderSyncEnabled(folderName: String, enabled: Boolean) {
        val clean = folderName.trim()
        if (clean.isEmpty()) return
        context.backupDataStore.edit { prefs ->
            val current = (prefs[KEY_EXCLUDED_FOLDER_NAMES] ?: emptySet()).toMutableSet()
            current.removeAll { it.equals(clean, ignoreCase = true) }
            if (!enabled) {
                current.add(clean)
            }
            prefs[KEY_EXCLUDED_FOLDER_NAMES] = current
        }
    }

    suspend fun setTargetAlbum(albumId: String?, albumTitle: String?) {
        context.backupDataStore.edit { prefs ->
            if (albumId.isNullOrBlank()) {
                prefs.remove(KEY_TARGET_ALBUM_ID)
                prefs.remove(KEY_TARGET_ALBUM_TITLE)
            } else {
                prefs[KEY_TARGET_ALBUM_ID] = albumId
                if (albumTitle != null) {
                    prefs[KEY_TARGET_ALBUM_TITLE] = albumTitle
                }
            }
        }
    }

    suspend fun setWifiOnly(wifiOnly: Boolean) {
        context.backupDataStore.edit { it[KEY_WIFI_ONLY] = wifiOnly }
    }

    suspend fun setRequiresCharging(requiresCharging: Boolean) {
        context.backupDataStore.edit { it[KEY_REQUIRES_CHARGING] = requiresCharging }
    }

    suspend fun setAutoSpamScanAfterBackup(enabled: Boolean) {
        context.backupDataStore.edit { it[KEY_AUTO_SPAM_SCAN_AFTER_BACKUP] = enabled }
    }

    companion object {
        private val KEY_AUTO_BACKUP_ENABLED = booleanPreferencesKey("auto_backup_enabled")
        private val KEY_USB_TRANSFER_ENABLED = booleanPreferencesKey("usb_transfer_enabled")
        private val KEY_SYNC_PAUSED = booleanPreferencesKey("sync_paused")
        private val KEY_MIRROR_FOLDER_ALBUMS = booleanPreferencesKey("mirror_folder_albums")
        private val KEY_EXCLUDED_FOLDER_NAMES = stringSetPreferencesKey("excluded_folder_names")
        private val KEY_TARGET_ALBUM_ID = stringPreferencesKey("target_album_id")
        private val KEY_TARGET_ALBUM_TITLE = stringPreferencesKey("target_album_title")
        private val KEY_WIFI_ONLY = booleanPreferencesKey("wifi_only")
        private val KEY_REQUIRES_CHARGING = booleanPreferencesKey("requires_charging")
        private val KEY_AUTO_SPAM_SCAN_AFTER_BACKUP = booleanPreferencesKey("auto_spam_scan_after_backup")
    }
}
