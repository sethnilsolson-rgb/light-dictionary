package com.thelightphone.dictionary.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "bilingual_entries",
    indices = [
        Index(value = ["langPair", "lookupKey"]),
        Index(value = ["langPair", "foldedKey"]),
    ],
)
data class BilingualEntryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    /** Direction pair key, e.g. `"de-en"` or `"en-de"`. */
    val langPair: String,
    /** Lowercased exact lookup key (preserves accents/umlauts). */
    val lookupKey: String,
    /** Lowercased ASCII-folded key (e.g. `"estacion"` for `"estación"`). */
    val foldedKey: String,
    /** Display headword with original casing (e.g. `"Bahnhof"`, `"water"`). */
    val headword: String,
    /** Concise part-of-speech tag if known (`noun`, `verb`, `adj`, ...). */
    val partOfSpeech: String = "",
    /** Formatted translation/gloss text. */
    val definition: String,
    /** 0 = primary lemma/first sense, 1 = secondary/inflected form. */
    val rank: Int = 0,
)

@Entity(
    tableName = "translation_history",
    indices = [
        Index(value = ["sourceLang", "targetLang", "normalizedSource"]),
        Index(value = ["saved", "createdAt"]),
    ],
)
data class TranslationHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val sourceLang: String,
    val targetLang: String,
    val normalizedSource: String,
    val sourceText: String,
    val translatedText: String,
    val bilingualDetails: String = "",
    val detectedLang: String = "",
    val sourceTag: String = "Online",
    val saved: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)
