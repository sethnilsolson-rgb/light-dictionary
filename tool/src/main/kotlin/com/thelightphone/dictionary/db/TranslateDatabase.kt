package com.thelightphone.dictionary.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        BilingualEntryEntity::class,
        TranslationHistoryEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class TranslateDatabase : RoomDatabase() {
    abstract fun translateDao(): TranslateDao
}
