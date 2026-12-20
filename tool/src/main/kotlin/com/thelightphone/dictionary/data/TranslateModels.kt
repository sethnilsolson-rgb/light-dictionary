package com.thelightphone.dictionary.data

import kotlinx.serialization.Serializable

/**
 * Supported languages for Translate & Dual-Language Offline Dictionaries.
 * Every offline pack URL is verified against open-source Wiktionary TSV or FreeDict TEI mirrors.
 */
enum class TranslateLanguage(
    val code: String,
    val shortCode: String,
    val displayName: String,
    val nativeName: String,
    val wiktionaryTsvName: String? = null,
    val freeDictForwardPair: String? = null,
    val freeDictReversePair: String? = null,
    val approxSizeLabel: String = "",
) {
    ENGLISH(
        code = "en",
        shortCode = "EN",
        displayName = "English",
        nativeName = "English",
    ),
    GERMAN(
        code = "de",
        shortCode = "DE",
        displayName = "German",
        nativeName = "Deutsch",
        wiktionaryTsvName = "German-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~26 MB",
    ),
    SPANISH(
        code = "es",
        shortCode = "ES",
        displayName = "Spanish",
        nativeName = "Español",
        wiktionaryTsvName = "Spanish-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~20 MB",
    ),
    FRENCH(
        code = "fr",
        shortCode = "FR",
        displayName = "French",
        nativeName = "Français",
        wiktionaryTsvName = "French-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~13 MB",
    ),
    ITALIAN(
        code = "it",
        shortCode = "IT",
        displayName = "Italian",
        nativeName = "Italiano",
        wiktionaryTsvName = "Italian-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~21 MB",
    ),
    PORTUGUESE(
        code = "pt",
        shortCode = "PT",
        displayName = "Portuguese",
        nativeName = "Português",
        wiktionaryTsvName = "Portuguese-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~9 MB",
    ),
    DUTCH(
        code = "nl",
        shortCode = "NL",
        displayName = "Dutch",
        nativeName = "Nederlands",
        freeDictForwardPair = "nld-eng",
        freeDictReversePair = "eng-nld",
        approxSizeLabel = "~11 MB",
    ),
    POLISH(
        code = "pl",
        shortCode = "PL",
        displayName = "Polish",
        nativeName = "Polski",
        wiktionaryTsvName = "Polish-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~25 MB",
    ),
    RUSSIAN(
        code = "ru",
        shortCode = "RU",
        displayName = "Russian",
        nativeName = "Русский",
        wiktionaryTsvName = "Russian-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~20 MB",
    ),
    SWEDISH(
        code = "sv",
        shortCode = "SV",
        displayName = "Swedish",
        nativeName = "Svenska",
        freeDictForwardPair = "swe-eng",
        approxSizeLabel = "~2 MB",
    ),
    DANISH(
        code = "da",
        shortCode = "DA",
        displayName = "Danish",
        nativeName = "Dansk",
        wiktionaryTsvName = "Danish-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~2 MB",
    ),
    NORWEGIAN(
        code = "no",
        shortCode = "NO",
        displayName = "Norwegian",
        nativeName = "Norsk",
        wiktionaryTsvName = "Norwegian Bokmål-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~2 MB",
    ),
    JAPANESE(
        code = "ja",
        shortCode = "JA",
        displayName = "Japanese",
        nativeName = "日本語",
        wiktionaryTsvName = "Japanese-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~22 MB",
    ),
    CHINESE(
        code = "zh",
        shortCode = "ZH",
        displayName = "Chinese",
        nativeName = "中文",
        wiktionaryTsvName = "Chinese-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~14 MB",
    ),
    KOREAN(
        code = "ko",
        shortCode = "KO",
        displayName = "Korean",
        nativeName = "한국어",
        wiktionaryTsvName = "Korean-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~7 MB",
    ),
    ARABIC(
        code = "ar",
        shortCode = "AR",
        displayName = "Arabic",
        nativeName = "العربية",
        wiktionaryTsvName = "Arabic-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~16 MB",
    ),
    TURKISH(
        code = "tr",
        shortCode = "TR",
        displayName = "Turkish",
        nativeName = "Türkçe",
        wiktionaryTsvName = "Turkish-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~11 MB",
    ),
    GREEK(
        code = "el",
        shortCode = "EL",
        displayName = "Greek",
        nativeName = "Ελληνικά",
        wiktionaryTsvName = "Greek-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~10 MB",
    ),
    CZECH(
        code = "cs",
        shortCode = "CS",
        displayName = "Czech",
        nativeName = "Čeština",
        wiktionaryTsvName = "Czech-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~5 MB",
    ),
    UKRAINIAN(
        code = "uk",
        shortCode = "UK",
        displayName = "Ukrainian",
        nativeName = "Українська",
        wiktionaryTsvName = "Ukrainian-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~6 MB",
    ),
    ROMANIAN(
        code = "ro",
        shortCode = "RO",
        displayName = "Romanian",
        nativeName = "Română",
        wiktionaryTsvName = "Romanian-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~13 MB",
    ),
    HINDI(
        code = "hi",
        shortCode = "HI",
        displayName = "Hindi",
        nativeName = "हिन्दी",
        wiktionaryTsvName = "Hindi-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~6 MB",
    ),
    HEBREW(
        code = "he",
        shortCode = "HE",
        displayName = "Hebrew",
        nativeName = "עברית",
        wiktionaryTsvName = "Hebrew-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~2 MB",
    ),
    VIETNAMESE(
        code = "vi",
        shortCode = "VI",
        displayName = "Vietnamese",
        nativeName = "Tiếng Việt",
        wiktionaryTsvName = "Vietnamese-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~3 MB",
    ),
    INDONESIAN(
        code = "id",
        shortCode = "ID",
        displayName = "Indonesian",
        nativeName = "Bahasa Indonesia",
        wiktionaryTsvName = "Indonesian-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~2 MB",
    ),
    TAGALOG(
        code = "tl",
        shortCode = "TL",
        displayName = "Tagalog",
        nativeName = "Tagalog",
        wiktionaryTsvName = "Tagalog-English Wiktionary dictionary.tsv",
        approxSizeLabel = "~2 MB",
    );

    val hasOfflinePack: Boolean
        get() = wiktionaryTsvName != null || freeDictForwardPair != null

    val forwardPairKey: String
        get() = "$code-en"

    val reversePairKey: String
        get() = "en-$code"

    companion object {
        val downloadablePacks: List<TranslateLanguage>
            get() = entries.filter { it != ENGLISH && it.hasOfflinePack }

        fun fromCode(code: String?): TranslateLanguage {
            val normalized = code?.trim()?.lowercase()?.substringBefore('-').orEmpty()
            return entries.firstOrNull { it.code == normalized } ?: ENGLISH
        }

        fun findByCodeOrNull(code: String?): TranslateLanguage? {
            val normalized = code?.trim()?.lowercase()?.substringBefore('-').orEmpty()
            return entries.firstOrNull { it.code == normalized }
        }
    }
}

@Serializable
data class TranslatePrefsDto(
    val sourceCode: String = TranslateLanguage.ENGLISH.code,
    val targetCode: String = TranslateLanguage.GERMAN.code,
)

data class TranslationResult(
    val historyId: Long = 0L,
    val sourceLang: TranslateLanguage,
    val targetLang: TranslateLanguage,
    val sourceText: String,
    val translatedText: String,
    val bilingualDetails: String = "",
    val detectedLangCode: String = "",
    val sourceTag: String = "Online",
    val isOffline: Boolean = false,
    val isSaved: Boolean = false,
)

data class OfflinePackStatus(
    val language: TranslateLanguage,
    val forwardCount: Int = 0,
    val reverseCount: Int = 0,
    val isInstalled: Boolean = false,
    val progressMessage: String? = null,
) {
    val totalCount: Int get() = forwardCount + reverseCount
}
