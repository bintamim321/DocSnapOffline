package com.docsnap.offline.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class DocSnapTypeConverters {
    @TypeConverter
    fun fromPageStatus(status: PageStatus): String = status.name

    @TypeConverter
    fun toPageStatus(raw: String): PageStatus = runCatching {
        PageStatus.valueOf(raw)
    }.getOrDefault(PageStatus.PENDING)
}

@Database(
    entities = [ProjectEntity::class, PageEntity::class],
    version = 1,
    exportSchema = false
)
@TypeConverters(DocSnapTypeConverters::class)
abstract class DocSnapDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
    abstract fun pageDao(): PageDao

    companion object {
        @Volatile
        private var instance: DocSnapDatabase? = null

        fun getInstance(context: Context): DocSnapDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    DocSnapDatabase::class.java,
                    "docsnap_offline.db"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
