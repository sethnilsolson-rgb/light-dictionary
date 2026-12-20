package com.thelightphone.dictionary.data

import com.thelightphone.dictionary.db.BilingualEntryEntity
import com.thelightphone.dictionary.db.TranslateDatabase
import com.thelightphone.dictionary.db.TranslationHistoryEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class TranslateRepository(
    private val database: TranslateDatabase,
    @Volatile private var filesDir: File? = null,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadJobs = ConcurrentHashMap<String, Job>()

    private val _sourceLang = MutableStateFlow(TranslateLanguage.ENGLISH)
    val sourceLang: StateFlow<TranslateLanguage> = _sourceLang.asStateFlow()

    private val _targetLang = MutableStateFlow(TranslateLanguage.GERMAN)
    val targetLang: StateFlow<TranslateLanguage> = _targetLang.asStateFlow()

    private val _packStatuses = MutableStateFlow<Map<String, OfflinePackStatus>>(emptyMap())
    val packStatuses: StateFlow<Map<String, OfflinePackStatus>> = _packStatuses.asStateFlow()

    val recentTranslations: Flow<List<TranslationHistoryEntity>> =
        database.translateDao().getRecentTranslations()

    val savedTranslations: Flow<List<TranslationHistoryEntity>> =
        database.translateDao().getSavedTranslations()

    val savedCount: Flow<Int> = database.translateDao().getSavedCount()

    init {
        loadPrefs()
        ioScope.launch { refreshPackStatuses() }
    }

    fun attachFilesDir(dir: File?) {
        if (dir != null && filesDir == null) {
            filesDir = dir
            loadPrefs()
        }
    }

    private fun prefsFile(): File? = filesDir?.let { File(it, PREFS_FILE_NAME) }

    private fun loadPrefs() {
        val file = prefsFile() ?: return
        if (!file.isFile) return
        runCatching {
            val dto = json.decodeFromString<TranslatePrefsDto>(file.readText(Charsets.UTF_8))
            val src = TranslateLanguage.fromCode(dto.sourceCode)
            val tgt = TranslateLanguage.fromCode(dto.targetCode)
            if (src != tgt) {
                _sourceLang.value = src
                _targetLang.value = tgt
            }
        }
    }

    private fun savePrefs(src: TranslateLanguage, tgt: TranslateLanguage) {
        val file = prefsFile() ?: return
        ioScope.launch {
            runCatching {
                file.parentFile?.let { if (!it.exists()) it.mkdirs() }
                file.writeText(
                    json.encodeToString(TranslatePrefsDto(sourceCode = src.code, targetCode = tgt.code)),
                    Charsets.UTF_8,
                )
            }
        }
    }

    fun setLanguages(source: TranslateLanguage, target: TranslateLanguage) {
        val resolvedTarget = if (source == target) {
            if (source == TranslateLanguage.ENGLISH) TranslateLanguage.GERMAN else TranslateLanguage.ENGLISH
        } else {
            target
        }
        _sourceLang.value = source
        _targetLang.value = resolvedTarget
        savePrefs(source, resolvedTarget)
    }

    fun swapLanguages() {
        val prevSrc = _sourceLang.value
        val prevTgt = _targetLang.value
        _sourceLang.value = prevTgt
        _targetLang.value = prevSrc
        savePrefs(prevTgt, prevSrc)
    }

    fun isOfflineReadyForPair(source: TranslateLanguage, target: TranslateLanguage): Boolean {
        val lang = offlineLanguageForPair(source, target) ?: return false
        return _packStatuses.value[lang.code]?.isInstalled == true
    }

    private fun offlineLanguageForPair(
        source: TranslateLanguage,
        target: TranslateLanguage,
    ): TranslateLanguage? = when {
        source == TranslateLanguage.ENGLISH && target.hasOfflinePack -> target
        target == TranslateLanguage.ENGLISH && source.hasOfflinePack -> source
        else -> null
    }

    suspend fun refreshPackStatuses() = withContext(Dispatchers.IO) {
        val counts = runCatching { database.translateDao().getAllPairCounts() }
            .getOrDefault(emptyList())
            .associate { it.langPair to it.entryCount }

        val map = LinkedHashMap<String, OfflinePackStatus>()
        for (lang in TranslateLanguage.downloadablePacks) {
            val existingProgress = _packStatuses.value[lang.code]?.progressMessage
            val forwardRaw = counts[lang.forwardPairKey] ?: 0
            val reverseRaw = counts[lang.reversePairKey] ?: 0
            val hasComplete = runCatching {
                database.translateDao().lookupExact(lang.forwardPairKey, TranslationService.COMPLETE_MARKER_KEY, 1).isNotEmpty()
            }.getOrDefault(false)
            val forwardCount = if (hasComplete) (forwardRaw - 1).coerceAtLeast(0) else forwardRaw
            map[lang.code] = OfflinePackStatus(
                language = lang,
                forwardCount = forwardCount,
                reverseCount = reverseRaw,
                isInstalled = hasComplete && forwardCount > 0,
                progressMessage = existingProgress,
            )
        }
        _packStatuses.value = map
    }

    fun startDownloadPack(language: TranslateLanguage) {
        if (downloadJobs[language.code]?.isActive == true) return
        val job = ioScope.launch {
            updateProgress(language, "Starting download…")
            try {
                val res = TranslationService.downloadOfflinePack(
                    language = language,
                    dao = database.translateDao(),
                    onProgress = { msg -> updateProgress(language, msg) },
                )
                if (res.isFailure) {
                    updateProgress(language, null)
                }
            } catch (_: CancellationException) {
                updateProgress(language, null)
            } finally {
                downloadJobs.remove(language.code)
                updateProgress(language, null)
                refreshPackStatuses()
            }
        }
        downloadJobs[language.code] = job
    }

    fun cancelDownloadPack(language: TranslateLanguage) {
        downloadJobs.remove(language.code)?.cancel()
        updateProgress(language, null)
    }

    suspend fun removeOfflinePack(language: TranslateLanguage) = withContext(Dispatchers.IO) {
        cancelDownloadPack(language)
        runCatching {
            database.translateDao().deleteLangPair(language.forwardPairKey)
            database.translateDao().deleteLangPair(language.reversePairKey)
        }
        refreshPackStatuses()
    }

    private fun updateProgress(language: TranslateLanguage, message: String?) {
        _packStatuses.update { cur ->
            val prev = cur[language.code] ?: OfflinePackStatus(language = language)
            cur + (language.code to prev.copy(progressMessage = message))
        }
    }

    /**
     * Translates a single word OR full sentence:
     * 1. Single words with an installed bilingual pack resolve instantaneously offline (0ms).
     *    If the user typed in the opposite direction by accident (e.g., German word while set to EN->DE),
     *    automatically detects the offline match in DE->EN too!
     * 2. Previously translated words/phrases resolve from the local offline cache if offline.
     * 3. Sentences (or uncached words without an offline pack) translate online via Google Translate
     *    with automatic MyMemory fallback, and are cached offline into `translation_history`.
     */
    suspend fun translate(
        rawQuery: String,
        source: TranslateLanguage = _sourceLang.value,
        target: TranslateLanguage = _targetLang.value,
        preferOnline: Boolean = false,
    ): Result<TranslationResult> = withContext(Dispatchers.IO) {
        val query = rawQuery.trim()
        if (query.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter a word or phrase to translate"))
        }

        val dao = database.translateDao()
        val normalized = TranslationService.normalizeLookupKey(query)
        val isSingleWord = TranslationService.isSingleWordQuery(query)

        // 1. Offline dual-language dictionary lookup for single words
        if (isSingleWord && !preferOnline) {
            val directOffline = lookupOfflineWord(source, target, query)
            if (directOffline != null) {
                val savedResult = persistHistory(directOffline)
                return@withContext Result.success(savedResult)
            }

            // Helpful auto-flip: if user typed a word from the target language without tapping ⇄
            val reverseOffline = lookupOfflineWord(target, source, query)
            if (reverseOffline != null) {
                val savedResult = persistHistory(reverseOffline)
                return@withContext Result.success(savedResult)
            }
        }

        // 2. Check cached online translation (exact match) if not forcing fresh online fetch
        val cached = runCatching {
            dao.findCachedTranslation(source.code, target.code, normalized)
        }.getOrNull()

        // 3. Online translation (sentences, or words not in local offline pack)
        val online = TranslationService.translateOnline(
            text = query,
            sourceLangCode = source.code,
            targetLangCode = target.code,
        )

        if (online.isSuccess) {
            val resp = online.getOrThrow()
            // Auto-flip if online detected the input is actually in targetLang and returned identical text
            val identical = TranslationService.normalizeLookupKey(resp.translatedText) == normalized
            if (identical && resp.detectedLangCode.equals(target.code, ignoreCase = true)) {
                val flipped = TranslationService.translateOnline(
                    text = query,
                    sourceLangCode = target.code,
                    targetLangCode = source.code,
                ).getOrNull()
                if (flipped != null) {
                    val result = TranslationResult(
                        sourceLang = target,
                        targetLang = source,
                        sourceText = query,
                        translatedText = flipped.translatedText,
                        bilingualDetails = flipped.bilingualDetails,
                        detectedLangCode = flipped.detectedLangCode,
                        sourceTag = "Online",
                        isOffline = false,
                    )
                    return@withContext Result.success(persistHistory(result))
                }
            }

            val result = TranslationResult(
                sourceLang = source,
                targetLang = target,
                sourceText = query,
                translatedText = resp.translatedText,
                bilingualDetails = resp.bilingualDetails,
                detectedLangCode = resp.detectedLangCode,
                sourceTag = resp.providerName,
                isOffline = false,
            )
            return@withContext Result.success(persistHistory(result))
        }

        // 4. Offline fallback: return cached translation if we've translated this before
        if (cached != null) {
            return@withContext Result.success(
                TranslationResult(
                    historyId = cached.id,
                    sourceLang = TranslateLanguage.fromCode(cached.sourceLang),
                    targetLang = TranslateLanguage.fromCode(cached.targetLang),
                    sourceText = cached.sourceText,
                    translatedText = cached.translatedText,
                    bilingualDetails = cached.bilingualDetails,
                    detectedLangCode = cached.detectedLang,
                    sourceTag = "Cached",
                    isOffline = true,
                    isSaved = cached.saved,
                )
            )
        }

        // 5. Offline prefix fallback for single words if exact match missed
        if (isSingleWord) {
            val prefixFallback = lookupOfflinePrefix(source, target, query)
            if (prefixFallback != null) {
                return@withContext Result.success(persistHistory(prefixFallback))
            }
        }

        val packLang = offlineLanguageForPair(source, target)
        val hint = if (packLang != null && _packStatuses.value[packLang.code]?.isInstalled != true) {
            "Offline — download the ${packLang.displayName} pack in Packs for offline word lookup, or connect to translate sentences."
        } else {
            online.exceptionOrNull()?.message ?: "Offline — connect to translate sentences."
        }
        Result.failure(IllegalStateException(hint))
    }

    internal suspend fun lookupOfflineWord(
        source: TranslateLanguage,
        target: TranslateLanguage,
        query: String,
    ): TranslationResult? {
        val pairKey = "${source.code}-${target.code}"
        val dao = database.translateDao()
        val key = TranslationService.normalizeLookupKey(query)
        val folded = TranslationService.foldDiacritics(query)

        var matches = dao.lookupExact(pairKey, key, 10)
            .filter { it.lookupKey != TranslationService.COMPLETE_MARKER_KEY }
        if (matches.isEmpty() && folded != key) {
            matches = dao.lookupFolded(pairKey, folded, 10)
                .filter { it.lookupKey != TranslationService.COMPLETE_MARKER_KEY }
        }
        if (matches.isEmpty()) return null

        return formatOfflineMatches(source, target, query, matches)
    }

    private suspend fun lookupOfflinePrefix(
        source: TranslateLanguage,
        target: TranslateLanguage,
        query: String,
    ): TranslationResult? {
        val folded = TranslationService.foldDiacritics(query)
        if (folded.length < 3) return null
        val pairKey = "${source.code}-${target.code}"
        val matches = database.translateDao().searchPrefix(pairKey, "$folded%", 6)
            .filter { it.lookupKey != TranslationService.COMPLETE_MARKER_KEY }
        if (matches.isEmpty()) return null
        return formatOfflineMatches(source, target, matches.first().headword, matches)
    }

    private fun formatOfflineMatches(
        source: TranslateLanguage,
        target: TranslateLanguage,
        displaySource: String,
        matches: List<BilingualEntryEntity>,
    ): TranslationResult {
        val isReverseFromEnglish = source == TranslateLanguage.ENGLISH
        if (isReverseFromEnglish) {
            // Multiple foreign lemmas mapped from the same English gloss (e.g. "water" -> Wasser, gießen)
            val uniqueTargets = LinkedHashMap<String, String>()
            for (m in matches) {
                val word = m.definition.trim()
                if (word.isNotBlank() && !uniqueTargets.containsKey(word.lowercase())) {
                    uniqueTargets[word.lowercase()] = if (m.partOfSpeech.isNotBlank()) {
                        "$word (${m.partOfSpeech})"
                    } else {
                        word
                    }
                }
            }
            val primary = matches.first().definition.trim()
            val detailLines = uniqueTargets.values.drop(1).take(5).joinToString(" · ")
            val firstPos = matches.first().partOfSpeech
            val details = buildString {
                if (firstPos.isNotBlank()) append(firstPos)
                if (detailLines.isNotBlank()) {
                    if (isNotEmpty()) append("\nAlso: ") else append("Also: ")
                    append(detailLines)
                }
            }
            return TranslationResult(
                sourceLang = source,
                targetLang = target,
                sourceText = displaySource,
                translatedText = primary,
                bilingualDetails = details,
                sourceTag = "Offline",
                isOffline = true,
            )
        } else {
            // Foreign -> English: definition already contains clean POS + glosses
            val first = matches.first()
            val lines = first.definition.lines().map { it.trim() }.filter { it.isNotBlank() }
            val primaryLine = lines.firstOrNull().orEmpty()
                .replace(Regex("""^[a-z]{2,12}:\s*"""), "")
                .substringBefore(';')
                .trim()
                .ifBlank { first.definition }
            val fullDetails = buildString {
                append(first.definition)
                val extra = matches.drop(1)
                    .map { it.definition }
                    .distinct()
                    .filter { it != first.definition }
                    .take(2)
                if (extra.isNotEmpty()) {
                    append("\n")
                    append(extra.joinToString("\n"))
                }
            }
            return TranslationResult(
                sourceLang = source,
                targetLang = target,
                sourceText = first.headword.ifBlank { displaySource },
                translatedText = primaryLine,
                bilingualDetails = if (fullDetails == primaryLine) "" else fullDetails,
                sourceTag = "Offline",
                isOffline = true,
            )
        }
    }

    private suspend fun persistHistory(result: TranslationResult): TranslationResult {
        val dao = database.translateDao()
        val normalized = TranslationService.normalizeLookupKey(result.sourceText)
        val existing = runCatching {
            dao.findCachedTranslation(result.sourceLang.code, result.targetLang.code, normalized)
        }.getOrNull()
        val keepSaved = existing?.saved == true || result.isSaved
        val entity = TranslationHistoryEntity(
            id = existing?.id ?: 0L,
            sourceLang = result.sourceLang.code,
            targetLang = result.targetLang.code,
            normalizedSource = normalized,
            sourceText = result.sourceText,
            translatedText = result.translatedText,
            bilingualDetails = result.bilingualDetails,
            detectedLang = result.detectedLangCode,
            sourceTag = result.sourceTag,
            saved = keepSaved,
            createdAt = System.currentTimeMillis(),
        )
        val id = runCatching { dao.insertTranslation(entity) }.getOrDefault(existing?.id ?: 0L)
        return result.copy(historyId = id, isSaved = keepSaved)
    }

    suspend fun toggleSaved(historyId: Long, currentlySaved: Boolean): Boolean = withContext(Dispatchers.IO) {
        val next = !currentlySaved
        runCatching { database.translateDao().updateSaved(historyId, next) }
        next
    }

    suspend fun deleteHistoryItem(id: Long) = withContext(Dispatchers.IO) {
        runCatching { database.translateDao().deleteTranslation(id) }
    }

    suspend fun clearUnsavedHistory() = withContext(Dispatchers.IO) {
        runCatching { database.translateDao().clearUnsavedHistory() }
    }

    suspend fun getSavedTranslationsSync(): List<TranslationHistoryEntity> = withContext(Dispatchers.IO) {
        runCatching { database.translateDao().getSavedTranslationsSync() }.getOrDefault(emptyList())
    }

    companion object {
        const val DATABASE_NAME = "light_translate_v1.db"
        private const val PREFS_FILE_NAME = "translate_prefs.json"

        @Volatile
        private var instance: TranslateRepository? = null

        fun getInstance(
            filesDir: File? = null,
            databaseProvider: () -> TranslateDatabase,
        ): TranslateRepository {
            val existing = instance
            if (existing != null) {
                existing.attachFilesDir(filesDir)
                return existing
            }
            return synchronized(this) {
                val secondCheck = instance
                if (secondCheck != null) {
                    secondCheck.attachFilesDir(filesDir)
                    secondCheck
                } else {
                    TranslateRepository(databaseProvider(), filesDir).also { instance = it }
                }
            }
        }

        fun peekInstance(): TranslateRepository? = instance
    }
}
