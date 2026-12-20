package com.thelightphone.dictionary.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class LangPairCount(
    val langPair: String,
    val entryCount: Int,
)

@Dao
interface TranslateDao {

    // ---- Bilingual Offline Dictionaries ----

    @Query(
        """
        SELECT * FROM bilingual_entries
        WHERE langPair = :langPair AND lookupKey = :lookupKey
        ORDER BY rank ASC, length(headword) ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun lookupExact(
        langPair: String,
        lookupKey: String,
        limit: Int = 12,
    ): List<BilingualEntryEntity>

    @Query(
        """
        SELECT * FROM bilingual_entries
        WHERE langPair = :langPair AND foldedKey = :foldedKey
        ORDER BY rank ASC, length(headword) ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun lookupFolded(
        langPair: String,
        foldedKey: String,
        limit: Int = 12,
    ): List<BilingualEntryEntity>

    @Query(
        """
        SELECT * FROM bilingual_entries
        WHERE langPair = :langPair AND foldedKey LIKE :prefix
        ORDER BY rank ASC, length(lookupKey) ASC, lookupKey ASC
        LIMIT :limit
        """
    )
    suspend fun searchPrefix(
        langPair: String,
        prefix: String,
        limit: Int = 8,
    ): List<BilingualEntryEntity>

    @Query("SELECT COUNT(*) FROM bilingual_entries WHERE langPair = :langPair")
    suspend fun countEntries(langPair: String): Int

    @Query("SELECT langPair, COUNT(*) AS entryCount FROM bilingual_entries GROUP BY langPair")
    suspend fun getAllPairCounts(): List<LangPairCount>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntries(entries: List<BilingualEntryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntry(entry: BilingualEntryEntity)

    @Query("DELETE FROM bilingual_entries WHERE langPair = :langPair")
    suspend fun deleteLangPair(langPair: String)

    // ---- Translation History & Saved Phrases ----

    @Query("SELECT * FROM translation_history ORDER BY createdAt DESC LIMIT 30")
    fun getRecentTranslations(): Flow<List<TranslationHistoryEntity>>

    @Query("SELECT * FROM translation_history WHERE saved = 1 ORDER BY createdAt DESC")
    fun getSavedTranslations(): Flow<List<TranslationHistoryEntity>>

    @Query("SELECT * FROM translation_history WHERE saved = 1 ORDER BY createdAt DESC")
    suspend fun getSavedTranslationsSync(): List<TranslationHistoryEntity>

    @Query("SELECT COUNT(*) FROM translation_history WHERE saved = 1")
    fun getSavedCount(): Flow<Int>

    @Query(
        """
        SELECT * FROM translation_history
        WHERE sourceLang = :sourceLang AND targetLang = :targetLang AND normalizedSource = :normalizedSource
        ORDER BY saved DESC, createdAt DESC
        LIMIT 1
        """
    )
    suspend fun findCachedTranslation(
        sourceLang: String,
        targetLang: String,
        normalizedSource: String,
    ): TranslationHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTranslation(entry: TranslationHistoryEntity): Long

    @Query("UPDATE translation_history SET saved = :saved WHERE id = :id")
    suspend fun updateSaved(id: Long, saved: Boolean)

    @Query("DELETE FROM translation_history WHERE id = :id")
    suspend fun deleteTranslation(id: Long)

    @Query("DELETE FROM translation_history WHERE saved = 0")
    suspend fun clearUnsavedHistory()
}
