package com.photobooth.client.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.photobooth.client.data.local.db.AppDatabase
import com.photobooth.client.data.local.db.BackedUpMediaDao
import com.photobooth.client.data.local.db.MediaHashCacheDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    private val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE backed_up_media ADD COLUMN metadataSynced INTEGER NOT NULL DEFAULT 0"
            )
        }
    }

    private val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE backed_up_media ADD COLUMN activeUploadId TEXT"
            )
        }
    }

    private val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE backed_up_media ADD COLUMN sha256 TEXT")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `media_hash_cache` (
                    `mediaStoreId` INTEGER NOT NULL,
                    `dateModified` INTEGER NOT NULL,
                    `sizeBytes` INTEGER NOT NULL,
                    `sha256` TEXT NOT NULL,
                    `updatedAtEpochMs` INTEGER NOT NULL,
                    PRIMARY KEY(`mediaStoreId`, `dateModified`, `sizeBytes`)
                )
                """.trimIndent()
            )
        }
    }

    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            "photobooth_client.db"
        )
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
            .fallbackToDestructiveMigration()
            .build()

    @Provides
    fun provideBackedUpMediaDao(db: AppDatabase): BackedUpMediaDao =
        db.backedUpMediaDao()

    @Provides
    fun provideMediaHashCacheDao(db: AppDatabase): MediaHashCacheDao =
        db.mediaHashCacheDao()
}
