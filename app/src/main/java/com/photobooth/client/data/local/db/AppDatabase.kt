package com.photobooth.client.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class BackupStatusConverters {
    @TypeConverter
    fun fromStatus(status: BackupStatus): String = status.name

    @TypeConverter
    fun toStatus(value: String): BackupStatus =
        runCatching { BackupStatus.valueOf(value) }.getOrDefault(BackupStatus.FAILED)
}

@Database(
    entities = [BackedUpMediaEntity::class, MediaHashCacheEntity::class],
    version = 4,
    exportSchema = true
)
@TypeConverters(BackupStatusConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun backedUpMediaDao(): BackedUpMediaDao
    abstract fun mediaHashCacheDao(): MediaHashCacheDao
}
