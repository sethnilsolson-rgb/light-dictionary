package com.thelightphone.dictionary.data

import com.thelightphone.dictionary.db.BilingualEntryEntity
import com.thelightphone.dictionary.db.TranslateDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

data class OnlineTranslationResponse(
    val translatedText: String,
    val bilingualDetails: String = "",
    val detectedLangCode: String = "",
    val providerName: String = "Online",
)

data class ParsedBilingualLine(
    val forward: List<BilingualEntryEntity>,
    val reverse: List<BilingualEntryEntity>,
)

object TranslationService {

    internal const val COMPLETE_MARKER_KEY = "__pack_complete__"

    private const val WIKTIONARY_TSV_BASE =
        "https://raw.githubusercontent.com/Vuizur/Wiktionary-Dictionaries/master/"
    private const val FREEDICT_BASE =
        "https://raw.githubusercontent.com/freedict/fd-dictionaries/master/"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val combiningMarksRegex = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val whitespaceRegex = Regex("""\s+""")
    private val leadingParensRegex = Regex("""^\([^)]{1,45}\)\s*""")
    private val trailingParensRegex = Regex("""\s*\([^)]{1,60}\)\s*$""")
    private val htmlTagRegex = Regex("""<[^>]+>""")
    private val skipReversePrefixes = listOf(
        "alternative form of",
        "alternative spelling of",
        "archaic form of",
        "clipping of",
        "contraction of",
        "diminutive of",
        "feminine of",
        "inflection of",
        "masculine of",
        "misspelling of",
        "nonstandard",
        "obsolete",
        "plural of",
        "past tense of",
        "past participle of",
        "present participle of",
        "short for",
        "singular of",
        "comparative of",
        "superlative of",
        "genitive of",
        "dative of",
        "accusative of",
        "first-person",
        "second-person",
        "third-person",
        "used to ",
        "a surname",
        "a male given name",
        "a female given name",
        "a municipality",
        "a city in",
        "a town in",
        "a village in",
    )

    fun normalizeLookupKey(text: String): String =
        text.trim()
            .lowercase(Locale.ROOT)
            .replace(whitespaceRegex, " ")

    fun foldDiacritics(text: String): String {
        val lower = normalizeLookupKey(text)
            .replace("ß", "ss")
            .replace("æ", "ae")
            .replace("œ", "oe")
            .replace("ø", "o")
            .replace("ł", "l")
            .replace("đ", "d")
        val decomposed = Normalizer.normalize(lower, Normalizer.Form.NFD)
        return combiningMarksRegex.replace(decomposed, "")
    }

    fun isSingleWordQuery(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > 42) return false
        if (trimmed.any { it == '\n' || it == '.' || it == '?' || it == '!' || it == ',' || it == ';' }) {
            return false
        }
        return trimmed.count { it == ' ' } <= 1
    }

    // =========================================================================
    // Online Translation (Google Translate primary + MyMemory automatic fallback)
    // =========================================================================

    suspend fun translateOnline(
        text: String,
        sourceLangCode: String,
        targetLangCode: String,
    ): Result<OnlineTranslationResponse> = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Nothing to translate"))
        }

        val google = fetchGoogleTranslate(cleanText, sourceLangCode, targetLangCode)
        if (google != null) {
            return@withContext Result.success(google)
        }

        val myMemory = fetchMyMemoryTranslate(cleanText, sourceLangCode, targetLangCode)
        if (myMemory != null) {
            return@withContext Result.success(myMemory)
        }

        Result.failure(IllegalStateException("Unable to reach translation service. Check Wi-Fi or cell connection."))
    }

    private suspend fun fetchGoogleTranslate(
        text: String,
        sourceLangCode: String,
        targetLangCode: String,
    ): OnlineTranslationResponse? = withTimeoutOrNull(8_000L) {
        runCatching {
            val sl = URLEncoder.encode(sourceLangCode, "UTF-8")
            val tl = URLEncoder.encode(targetLangCode, "UTF-8")
            val q = URLEncoder.encode(text, "UTF-8")
            val urlStr =
                "https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sl&tl=$tl&dt=t&dt=bd&q=$q"
            var conn: HttpURLConnection? = null
            try {
                conn = openConnection(urlStr, connectTimeoutMs = 4_000, readTimeoutMs = 6_000)
                if (conn.responseCode != HttpURLConnection.HTTP_OK) return@runCatching null
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                parseGoogleTranslateJson(body)
            } finally {
                conn?.disconnect()
            }
        }.getOrNull()
    }

    internal fun parseGoogleTranslateJson(body: String): OnlineTranslationResponse? {
        val root = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return null
        val sentencesArray = root.getOrNull(0) as? JsonArray ?: return null
        val translated = buildString {
            for (seg in sentencesArray) {
                val segArr = seg as? JsonArray ?: continue
                val piece = (segArr.getOrNull(0) as? JsonPrimitive)?.contentOrNull
                if (!piece.isNullOrEmpty()) append(piece)
            }
        }.trim()
        if (translated.isBlank()) return null

        val detectedLang = (root.getOrNull(2) as? JsonPrimitive)?.contentOrNull.orEmpty()

        // Optional bilingual dictionary breakdown (returned for single words via dt=bd)
        val detailsParts = mutableListOf<String>()
        val dictArray = root.getOrNull(1) as? JsonArray
        if (dictArray != null) {
            for (posElement in dictArray.take(4)) {
                val posArr = posElement as? JsonArray ?: continue
                val posName = (posArr.getOrNull(0) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                val detailedEntries = posArr.getOrNull(2) as? JsonArray
                val simpleTerms = posArr.getOrNull(1) as? JsonArray

                val terms = mutableListOf<String>()
                if (detailedEntries != null) {
                    for (entryEl in detailedEntries.take(4)) {
                        val entryArr = entryEl as? JsonArray ?: continue
                        val word = (entryArr.getOrNull(0) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                        val article = (entryArr.getOrNull(4) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                        if (word.isNotBlank()) {
                            val display = if (article.isNotBlank()) "$article $word" else word
                            if (display !in terms) terms.add(display)
                        }
                    }
                }
                if (terms.isEmpty() && simpleTerms != null) {
                    for (termEl in simpleTerms.take(4)) {
                        val word = (termEl as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                        if (word.isNotBlank() && word !in terms) terms.add(word)
                    }
                }
                if (terms.isNotEmpty()) {
                    val label = if (posName.isNotBlank()) "$posName: " else ""
                    detailsParts.add("$label${terms.joinToString(", ")}")
                }
            }
        }

        return OnlineTranslationResponse(
            translatedText = translated,
            bilingualDetails = detailsParts.joinToString("\n"),
            detectedLangCode = detectedLang,
            providerName = "Online",
        )
    }

    private suspend fun fetchMyMemoryTranslate(
        text: String,
        sourceLangCode: String,
        targetLangCode: String,
    ): OnlineTranslationResponse? = withTimeoutOrNull(8_000L) {
        if (sourceLangCode == "auto") return@withTimeoutOrNull null
        runCatching {
            val q = URLEncoder.encode(text, "UTF-8")
            val pair = URLEncoder.encode("$sourceLangCode|$targetLangCode", "UTF-8")
            val urlStr = "https://api.mymemory.translated.net/get?q=$q&langpair=$pair"
            var conn: HttpURLConnection? = null
            try {
                conn = openConnection(urlStr, connectTimeoutMs = 4_000, readTimeoutMs = 6_000)
                if (conn.responseCode != HttpURLConnection.HTTP_OK) return@runCatching null
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                parseMyMemoryJson(body)
            } finally {
                conn?.disconnect()
            }
        }.getOrNull()
    }

    internal fun parseMyMemoryJson(body: String): OnlineTranslationResponse? {
        val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val status = obj["responseStatus"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 200
        if (status != 200) return null
        val respData = obj["responseData"]?.jsonObject ?: return null
        val translated = respData["translatedText"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        if (translated.isBlank() || translated.startsWith("MYMEMORY WARNING", ignoreCase = true)) {
            return null
        }
        return OnlineTranslationResponse(
            translatedText = decodeHtmlEntities(translated),
            bilingualDetails = "",
            detectedLangCode = "",
            providerName = "Online",
        )
    }

    // =========================================================================
    // Offline Bilingual Pack Download & Bidirectional Indexing
    // =========================================================================

    suspend fun downloadOfflinePack(
        language: TranslateLanguage,
        dao: TranslateDao,
        onProgress: (String) -> Unit,
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (!language.hasOfflinePack || language == TranslateLanguage.ENGLISH) {
            return@withContext Result.failure(IllegalArgumentException("No offline pack for ${language.displayName}"))
        }
        var cleared = false
        try {
            val forwardKey = language.forwardPairKey
            val reverseKey = language.reversePairKey
            onProgress("Downloading ${language.displayName}…")

            dao.deleteLangPair(forwardKey)
            dao.deleteLangPair(reverseKey)
            cleared = true

            val total = when {
                language.wiktionaryTsvName != null -> downloadWiktionaryBidirectional(
                    language = language,
                    tsvFileName = language.wiktionaryTsvName,
                    dao = dao,
                    onProgress = onProgress,
                )
                language.freeDictForwardPair != null -> downloadFreeDictBidirectional(
                    language = language,
                    forwardPair = language.freeDictForwardPair,
                    reversePair = language.freeDictReversePair,
                    dao = dao,
                    onProgress = onProgress,
                )
                else -> 0
            }

            if (total <= 0) {
                cleanupPartial(language, dao)
                return@withContext Result.failure(IllegalStateException("No entries imported for ${language.displayName}"))
            }

            dao.insertEntry(
                BilingualEntryEntity(
                    langPair = forwardKey,
                    lookupKey = COMPLETE_MARKER_KEY,
                    foldedKey = COMPLETE_MARKER_KEY,
                    headword = COMPLETE_MARKER_KEY,
                    definition = "complete",
                    rank = 99,
                )
            )
            onProgress("${language.displayName} ready ($total entries)")
            Result.success(total)
        } catch (e: CancellationException) {
            if (cleared) cleanupPartial(language, dao)
            throw e
        } catch (t: Throwable) {
            if (cleared) cleanupPartial(language, dao)
            Result.failure(t)
        }
    }

    private suspend fun cleanupPartial(language: TranslateLanguage, dao: TranslateDao) {
        withContext(NonCancellable) {
            runCatching { dao.deleteLangPair(language.forwardPairKey) }
            runCatching { dao.deleteLangPair(language.reversePairKey) }
        }
    }

    private suspend fun downloadWiktionaryBidirectional(
        language: TranslateLanguage,
        tsvFileName: String,
        dao: TranslateDao,
        onProgress: (String) -> Unit,
    ): Int {
        val encodedName = URLEncoder.encode(tsvFileName, "UTF-8").replace("+", "%20")
        val url = WIKTIONARY_TSV_BASE + encodedName
        var conn: HttpURLConnection? = null
        var inserted = 0
        var nextProgressAt = 15_000
        val batch = ArrayList<BilingualEntryEntity>(2000)

        try {
            conn = openConnection(url, connectTimeoutMs = 10_000, readTimeoutMs = 30_000)
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("Download failed (HTTP ${conn.responseCode})")
            }
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8), 65536).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val parsed = parseWiktionaryTsvLine(language.code, line)
                    if (parsed.forward.isNotEmpty()) batch.addAll(parsed.forward)
                    if (parsed.reverse.isNotEmpty()) batch.addAll(parsed.reverse)
                    if (batch.size >= 2000) {
                        dao.insertEntries(batch)
                        inserted += batch.size
                        batch.clear()
                        if (inserted >= nextProgressAt) {
                            onProgress("Indexing ${language.displayName}… ${formatCount(inserted)}")
                            while (nextProgressAt <= inserted) nextProgressAt += 15_000
                        }
                    }
                    line = reader.readLine()
                }
            }
            if (batch.isNotEmpty()) {
                dao.insertEntries(batch)
                inserted += batch.size
                batch.clear()
            }
        } finally {
            conn?.disconnect()
        }
        return inserted
    }

    /**
     * Parses one Wiktionary TSV line into:
     * 1. Forward entries (`<lang>-en`): lemma + top inflected forms -> concise English definitions.
     * 2. Reverse entries (`en-<lang>`): clean primary English glosses -> foreign lemma.
     */
    internal fun parseWiktionaryTsvLine(
        langCode: String,
        line: String,
    ): ParsedBilingualLine {
        val tabIdx = line.indexOf('\t')
        if (tabIdx <= 0 || tabIdx >= line.lastIndex) {
            return ParsedBilingualLine(emptyList(), emptyList())
        }

        val rawForms = line.substring(0, tabIdx)
            .split('|')
            .map { it.trim() }
            .filter { it.isNotBlank() && it.length <= 60 }
        if (rawForms.isEmpty()) return ParsedBilingualLine(emptyList(), emptyList())

        val lemma = rawForms.first()
        val rawHtml = line.substring(tabIdx + 1)
        val sections = parseWiktionarySections(rawHtml)
        if (sections.isEmpty()) return ParsedBilingualLine(emptyList(), emptyList())

        val primaryPos = sections.first().pos
        val formattedDef = sections.take(3).joinToString("\n") { sec ->
            val sensesText = sec.senses.take(3).joinToString("; ")
            if (sec.pos.isNotBlank()) "${sec.pos}: $sensesText" else sensesText
        }.take(360)
        if (formattedDef.isBlank()) return ParsedBilingualLine(emptyList(), emptyList())

        val forwardPair = "$langCode-en"
        val reversePair = "en-$langCode"

        // Forward: lemma + up to 5 inflected forms (deduplicated by lookupKey)
        val seenKeys = HashSet<String>(8)
        val forward = ArrayList<BilingualEntryEntity>(6)
        rawForms.take(6).forEachIndexed { idx, form ->
            val key = normalizeLookupKey(form)
            if (key.isNotBlank() && seenKeys.add(key)) {
                val displayDef = if (idx == 0) formattedDef else "$lemma — $formattedDef"
                forward.add(
                    BilingualEntryEntity(
                        langPair = forwardPair,
                        lookupKey = key,
                        foldedKey = foldDiacritics(key),
                        headword = if (idx == 0) lemma else form,
                        partOfSpeech = primaryPos,
                        definition = displayDef.take(360),
                        rank = if (idx == 0) 0 else 1,
                    )
                )
            }
        }

        // Reverse (`en-<lang>`): extract clean, short English glosses for non-proper-noun lemmas
        val reverse = ArrayList<BilingualEntryEntity>(4)
        val isSkippedPos = primaryPos in setOf("name", "symbol", "punct", "letter", "character", "affix", "prefix", "suffix")
        if (!isSkippedPos && lemma.length <= 36) {
            val seenReverse = HashSet<String>(6)
            sections.take(2).forEachIndexed { secIdx, sec ->
                if (sec.pos in setOf("name", "symbol", "punct", "letter")) return@forEachIndexed
                sec.senses.take(2).forEachIndexed { senseIdx, sense ->
                    for (gloss in extractReverseEnglishGlosses(sense)) {
                        val key = normalizeLookupKey(gloss)
                        if (key.length in 2..32 && seenReverse.add(key)) {
                            reverse.add(
                                BilingualEntryEntity(
                                    langPair = reversePair,
                                    lookupKey = key,
                                    foldedKey = foldDiacritics(key),
                                    headword = gloss,
                                    partOfSpeech = sec.pos,
                                    definition = lemma,
                                    rank = if (secIdx == 0 && senseIdx == 0) 0 else 1,
                                )
                            )
                        }
                    }
                }
            }
        }

        return ParsedBilingualLine(forward = forward, reverse = reverse)
    }

    private data class WiktionarySection(
        val pos: String,
        val senses: List<String>,
    )

    private fun parseWiktionarySections(rawHtml: String): List<WiktionarySection> {
        val sections = mutableListOf<WiktionarySection>()
        // Split on `<br><i>` blocks which separate parts of speech in Vuizur Wiktionary TSVs
        val blocks = rawHtml.split(Regex("""<br\s*/?>\s*(?=<i>)""", RegexOption.IGNORE_CASE))
        val posRegex = Regex("""<i>([^<]{1,24})</i>""", RegexOption.IGNORE_CASE)
        val liRegex = Regex("""<li>(.*?)</li>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

        for (block in blocks) {
            val pos = posRegex.find(block)?.groupValues?.getOrNull(1)
                ?.trim()
                ?.lowercase(Locale.US)
                .orEmpty()
            val senses = liRegex.findAll(block)
                .map { cleanHtml(it.groupValues[1]) }
                .filter { it.isNotBlank() }
                .take(4)
                .toList()
            if (senses.isNotEmpty()) {
                sections.add(WiktionarySection(pos = pos, senses = senses))
            }
        }
        if (sections.isEmpty()) {
            val plain = cleanHtml(rawHtml)
            if (plain.isNotBlank()) {
                sections.add(WiktionarySection(pos = "", senses = listOf(plain.take(240))))
            }
        }
        return sections
    }

    internal fun extractReverseEnglishGlosses(sense: String): List<String> {
        val trimmed = sense.trim()
        if (trimmed.isBlank()) return emptyList()
        val lower = trimmed.lowercase(Locale.US)
        if (skipReversePrefixes.any { lower.startsWith(it) }) return emptyList()

        // Strip leading register tags like `(transport) station` and trailing notes like `water (H₂O)`
        var cleaned = trimmed
        repeat(2) { cleaned = leadingParensRegex.replace(cleaned, "").trim() }
        repeat(2) { cleaned = trailingParensRegex.replace(cleaned, "").trim() }
        val lowerCleaned = cleaned.lowercase(Locale.US)
        if (skipReversePrefixes.any { lowerCleaned.startsWith(it) }) return emptyList()

        val out = mutableListOf<String>()
        for (part in cleaned.split(';', ',')) {
            val candidate = part
                .trim()
                .removePrefix("to ")
                .trim('.', ' ', '"', '\'', '“', '”')
            if (candidate.length in 2..30 && candidate.count { it == ' ' } <= 2) {
                val hasLetters = candidate.any { it in 'a'..'z' || it in 'A'..'Z' }
                val hasNoNoise = !candidate.contains('(') && !candidate.contains(')') && !candidate.contains(':')
                if (hasLetters && hasNoNoise) {
                    out.add(candidate)
                    if (out.size >= 3) break
                }
            }
        }
        return out
    }

    private suspend fun downloadFreeDictBidirectional(
        language: TranslateLanguage,
        forwardPair: String,
        reversePair: String?,
        dao: TranslateDao,
        onProgress: (String) -> Unit,
    ): Int {
        var total = 0
        onProgress("Downloading ${language.displayName} → English…")
        total += downloadSingleFreeDict(
            pairSlug = forwardPair,
            targetLangPairKey = language.forwardPairKey,
            alsoPopulateReverseKey = if (reversePair == null) language.reversePairKey else null,
            dao = dao,
        )
        if (reversePair != null) {
            onProgress("Downloading English → ${language.displayName}…")
            total += downloadSingleFreeDict(
                pairSlug = reversePair,
                targetLangPairKey = language.reversePairKey,
                alsoPopulateReverseKey = null,
                dao = dao,
            )
        }
        return total
    }

    private suspend fun downloadSingleFreeDict(
        pairSlug: String,
        targetLangPairKey: String,
        alsoPopulateReverseKey: String?,
        dao: TranslateDao,
    ): Int {
        val url = "$FREEDICT_BASE$pairSlug/$pairSlug.tei"
        var conn: HttpURLConnection? = null
        var inserted = 0
        val batch = ArrayList<BilingualEntryEntity>(1000)
        try {
            conn = openConnection(url, connectTimeoutMs = 10_000, readTimeoutMs = 25_000)
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("Download failed for $pairSlug (HTTP ${conn.responseCode})")
            }
            val xml = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val entries = parseFreeDictTeiXml(xml, targetLangPairKey, alsoPopulateReverseKey)
            for (entry in entries) {
                batch.add(entry)
                if (batch.size >= 1000) {
                    dao.insertEntries(batch)
                    inserted += batch.size
                    batch.clear()
                }
            }
            if (batch.isNotEmpty()) {
                dao.insertEntries(batch)
                inserted += batch.size
                batch.clear()
            }
        } finally {
            conn?.disconnect()
        }
        return inserted
    }

    internal fun parseFreeDictTeiXml(
        xml: String,
        langPairKey: String,
        alsoPopulateReverseKey: String? = null,
    ): List<BilingualEntryEntity> {
        val out = ArrayList<BilingualEntryEntity>()
        val entryRegex = Regex("""<entry[^>]*>(.*?)</entry>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val orthRegex = Regex("""<orth[^>]*>(.*?)</orth>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val posRegex = Regex("""<pos[^>]*>(.*?)</pos>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val quoteRegex = Regex("""<quote[^>]*>(.*?)</quote>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val defRegex = Regex("""<def[^>]*>(.*?)</def>""", setOf(RegexOption.DOT_MATCHES_ALL))

        entryRegex.findAll(xml).forEach { match ->
            val block = match.groupValues[1]
            val orth = orthRegex.find(block)?.groupValues?.getOrNull(1)
                ?.let { cleanHtml(it) }
                .orEmpty()
            val pos = posRegex.find(block)?.groupValues?.getOrNull(1)
                ?.let { cleanHtml(it).lowercase(Locale.US) }
                .orEmpty()
            val quotes = quoteRegex.findAll(block)
                .map { cleanHtml(it.groupValues[1]) }
                .filter { it.isNotBlank() }
                .distinct()
                .take(5)
                .toList()
            val defText = if (quotes.isNotEmpty()) {
                quotes.joinToString("; ")
            } else {
                defRegex.findAll(block)
                    .map { cleanHtml(it.groupValues[1]) }
                    .filter { it.isNotBlank() }
                    .take(3)
                    .joinToString("; ")
            }
            if (orth.isNotBlank() && defText.isNotBlank()) {
                val key = normalizeLookupKey(orth)
                out.add(
                    BilingualEntryEntity(
                        langPair = langPairKey,
                        lookupKey = key,
                        foldedKey = foldDiacritics(key),
                        headword = orth,
                        partOfSpeech = pos,
                        definition = defText.take(360),
                        rank = 0,
                    )
                )
                if (alsoPopulateReverseKey != null) {
                    quotes.take(2).forEach { q ->
                        val revKey = normalizeLookupKey(q)
                        if (revKey.length in 2..32 && revKey.count { it == ' ' } <= 2) {
                            out.add(
                                BilingualEntryEntity(
                                    langPair = alsoPopulateReverseKey,
                                    lookupKey = revKey,
                                    foldedKey = foldDiacritics(revKey),
                                    headword = q,
                                    partOfSpeech = pos,
                                    definition = orth,
                                    rank = 0,
                                )
                            )
                        }
                    }
                }
            }
        }
        return out
    }

    private fun cleanHtml(raw: String): String =
        decodeHtmlEntities(htmlTagRegex.replace(raw, ""))
            .replace(whitespaceRegex, " ")
            .trim()

    private fun decodeHtmlEntities(text: String): String =
        text.replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")

    private fun formatCount(n: Int): String =
        if (n >= 1000) "${n / 1000}k" else n.toString()

    private fun openConnection(
        urlStr: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): HttpURLConnection {
        val url = URI(urlStr).toURL()
        return (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            requestMethod = "GET"
            instanceFollowRedirects = true
            setRequestProperty("Accept", "*/*")
            setRequestProperty("User-Agent", "LightDictionary/1.4 (Android; Mobile)")
        }
    }
}
