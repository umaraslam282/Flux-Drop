package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [DownloadRecordEntity::class, SyncedMediaItemEntity::class],
    version = 2,
    exportSchema = false
)
abstract class FluxDropDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
    abstract fun syncedMediaDao(): SyncedMediaDao

    companion object {
        @Volatile
        private var INSTANCE: FluxDropDatabase? = null

        fun getInstance(context: Context): FluxDropDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    FluxDropDatabase::class.java,
                    "fluxdrop.db"
                ).fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
