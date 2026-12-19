package com.thelightphone.dictionary

import com.thelightphone.dictionary.data.ApiWordEntry
import com.thelightphone.dictionary.data.BuiltInDictionary
import com.thelightphone.dictionary.data.WebsterParser
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DictionaryTest {

    @Test
    fun testBuiltInWordLookup() {
        val entry = BuiltInDictionary.find("epiphany")
        assertNotNull(entry)
        assertEquals("epiphany", entry.word)
        assertEquals("/ɪˈpɪf.ən.i/", entry.phonetic)
        assertTrue(entry.origin.contains("Greek epiphaneia"))
        assertTrue(entry.meanings.isNotEmpty())

        val nounMeaning = entry.meanings.first()
        assertEquals("noun", nounMeaning.partOfSpeech)
        assertTrue(nounMeaning.definitions.isNotEmpty())

        val firstDef = nounMeaning.definitions.first()
        assertTrue(firstDef.definition.contains("sudden revelation"))
        assertNotNull(firstDef.example)
        assertTrue(firstDef.example!!.contains("strolling quietly"))
    }

    @Test
    fun testSearchWords() {
        val results = BuiltInDictionary.search("epi")
        assertTrue(results.isNotEmpty())
        assertTrue("epiphany" in results)

        val subResults = BuiltInDictionary.search("sub")
        assertTrue("sublime" in subResults)
    }

    @Test
    fun testAlphabeticalOrder() {
        val allWords = BuiltInDictionary.getAlphabeticalIndex()
        assertTrue(allWords.size >= 30)

        for (i in 0 until allWords.size - 1) {
            assertTrue(
                allWords[i] < allWords[i + 1],
                "Word ${allWords[i]} should precede ${allWords[i + 1]} alphabetically"
            )
        }
    }

    @Test
    fun testOriginEtymologyPresence() {
        val wordsWithOrigin = BuiltInDictionary.entries.filter { it.origin.isNotBlank() }
        assertEquals(BuiltInDictionary.entries.size, wordsWithOrigin.size)
    }

    @Test
    fun testExampleSentenceUsagePresence() {
        val wordsWithExamples = BuiltInDictionary.entries.filter { entry ->
            entry.meanings.any { m -> m.definitions.any { !it.example.isNullOrBlank() } }
        }
        assertTrue(wordsWithExamples.size >= 30)
    }

    @Test
    fun testWebsterParserPosAndInflectionCleanup() {
        val raw = "() of Run\n\n(v. t.) To move swiftly; as, to run a race.\n\n(n.) The act of running."
        val entry = WebsterParser.parse("run", raw)
        assertEquals("run", entry.word)
        assertEquals(2, entry.meanings.size)
        assertEquals("verb", entry.meanings[0].partOfSpeech)
        assertEquals("To move swiftly", entry.meanings[0].definitions.first().definition)
        assertEquals("to run a race.", entry.meanings[0].definitions.first().example)
        assertEquals("noun", entry.meanings[1].partOfSpeech)
        assertFalse(entry.meanings[0].definitions.first().definition.contains("(v. t.)"))

        val prepEntry = WebsterParser.parse("above", "(prep.) In or to a higher place.")
        assertEquals("preposition", prepEntry.meanings.first().partOfSpeech)
        assertEquals("In or to a higher place.", prepEntry.meanings.first().definitions.first().definition)
    }

    @Test
    fun testScrabbleScoringAndLevenshtein() {
        // Standard English Scrabble tile values
        assertEquals(11, WebsterParser.calculateScrabbleScore("qi"))        // Q(10)+I(1)
        assertEquals(11, WebsterParser.calculateScrabbleScore("za"))        // Z(10)+A(1)
        assertEquals(15, WebsterParser.calculateScrabbleScore("alphabet"))  // A1+L1+P3+H4+A1+B3+E1+T1
        assertEquals(26, WebsterParser.calculateScrabbleScore("quixotic"))  // Q10+U1+I1+X8+O1+T1+I1+C3
        assertEquals(17, WebsterParser.calculateScrabbleScore("serendipity")) // S1+E1+R1+E1+N1+D2+I1+P3+I1+T1+Y4
        assertEquals(7, WebsterParser.calculateScrabbleScore("hate"))       // H4+A1+T1+E1

        assertEquals(2, WebsterParser.levenshteinDistance("alfabet", "alphabet"))
        assertEquals(2, WebsterParser.levenshteinDistance("brail", "braille"))
    }

    @Test
    fun testApiJsonParsing() {
        val jsonStr = """[{"word":"love","phonetic":"/lʌv/","phonetics":[{"text":"/lʌv/","audio":""}],"meanings":[{"partOfSpeech":"noun","definitions":[{"definition":"Strong affection.","synonyms":["affection"],"antonyms":["hate"]}],"synonyms":[],"antonyms":[]}]}]"""
        val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }
        val entries = json.decodeFromString<List<ApiWordEntry>>(jsonStr)
        assertEquals(1, entries.size)
        assertEquals("love", entries.first().word)
        assertEquals("/lʌv/", entries.first().phonetic)
    }

    @Test
    fun testOfflineDatabaseAssetExistsAndUnderGitHubLimit() {
        val parts = (0..3).map { idx ->
            File("src/main/assets/offline_dictionary_%02d.bin".format(idx))
        }
        val maxBuildServerBytes = 5L * 1024L * 1024L
        var totalBytes = 0L
        for (part in parts) {
            assertTrue(part.exists(), "${part.name} must exist")
            assertTrue(part.length() > 0L, "${part.name} must not be empty")
            assertTrue(
                part.length() <= maxBuildServerBytes,
                "${part.name} must stay <= 5 MiB for Light build server, got ${part.length()} bytes"
            )
            totalBytes += part.length()
        }
        val totalMb = totalBytes / (1024.0 * 1024.0)
        assertTrue(totalMb > 10.0, "Compressed lexicon chunks should exceed 10 MB, got $totalMb MB")
        assertTrue(totalMb < 50.0, "Compressed lexicon chunks must stay under 50 MB, got $totalMb MB")

        val header = ByteArray(16)
        val streams = java.util.Collections.enumeration(parts.map { it.inputStream() })
        java.util.zip.GZIPInputStream(java.io.SequenceInputStream(streams)).use { gz ->
            var read = 0
            while (read < header.size) {
                val n = gz.read(header, read, header.size - read)
                if (n <= 0) break
                read += n
            }
        }
        assertEquals("SQLite format 3\u0000", String(header, Charsets.US_ASCII))
    }

    @Test
    fun testInlinePressAndHoldWordExtractionAndStemming() {
        val def = "Marked by unwavering tenacity; enduringly resilient."
        assertEquals("tenacity", com.thelightphone.dictionary.data.DictionaryRepository.extractWordAt(def, 24))
        assertEquals("resilient", com.thelightphone.dictionary.data.DictionaryRepository.extractWordAt(def, def.length - 2))

        val running = com.thelightphone.dictionary.data.DictionaryRepository.buildEnglishCandidates("running")
        assertTrue(running.contains("run"), "Expected stem 'run' in $running")

        val enduringly = com.thelightphone.dictionary.data.DictionaryRepository.buildEnglishCandidates("enduringly")
        assertTrue(enduringly.contains("enduring"), "Expected stem 'enduring' in $enduringly")

        val carried = com.thelightphone.dictionary.data.DictionaryRepository.buildEnglishCandidates("carried")
        assertTrue(carried.contains("carry"), "Expected stem 'carry' in $carried")
    }

    @Test
    fun testWheelDoubleClickClassifierAndSmoothEngine() {
        val classifier = com.thelightphone.dictionary.ui.WheelMultiClickClassifier()
        assertTrue(classifier.onPress(1000L) is com.thelightphone.dictionary.ui.WheelPressDecision.ScheduleSingle)
        assertTrue(classifier.onPress(1180L) is com.thelightphone.dictionary.ui.WheelPressDecision.TriggerDoubleNow)

        val engine = com.thelightphone.dictionary.ui.SmoothWheelScrollEngine()
        assertTrue(engine.onPulse(1, 2000L, 0f, 1000f, 32f, isGliding = false))
        assertTrue(engine.targetPx > 0f)
    }

    @Test
    fun testDashboardManifestAndBackupRoundTripAndWordListParser() {
        val manifest = com.thelightphone.sample.ToolEntryPoint.getToolManagerManifest()
        assertEquals("Dictionary", manifest.title)
        assertEquals(3, manifest.roots.size)

        val backupNode = manifest.roots[0] as com.thelightphone.toolmanager.ClientLeafNode
        assertTrue(backupNode.canBeBackedUp)
        val backupSpec = backupNode.spec as com.thelightphone.toolmanager.FileBrowserSpec
        assertEquals("dictionary_backup", backupSpec.path)
        assertTrue(backupSpec.headerText?.isNotBlank() == true)

        val importNode = manifest.roots[1] as com.thelightphone.toolmanager.ClientLeafNode
        assertFalse(importNode.canBeBackedUp)
        val importSpec = importNode.spec as com.thelightphone.toolmanager.FileBrowserSpec
        assertEquals("import", importSpec.path)
        assertTrue(importSpec.headerText?.isNotBlank() == true)

        val exportNode = manifest.roots[2] as com.thelightphone.toolmanager.ClientLeafNode
        val exportSpec = exportNode.spec as com.thelightphone.toolmanager.JobSpec
        assertEquals(com.thelightphone.sample.DICTIONARY_EXPORT_JOB_KEY, exportSpec.path)
        assertTrue(exportSpec.headerText?.isNotBlank() == true)

        val dto = com.thelightphone.dictionary.data.DictionaryBackupDto(
            exportedAtEpochMs = 12345L,
            bookmarks = listOf(
                com.thelightphone.dictionary.data.DictionaryBookmarkBackupDto(
                    word = "epiphany",
                    snippet = "A moment of sudden revelation.",
                    partOfSpeech = "noun",
                    bookmarkedAt = 1000L,
                ),
                com.thelightphone.dictionary.data.DictionaryBookmarkBackupDto(
                    word = "serendipity",
                    snippet = "Fortunate discovery by chance.",
                    partOfSpeech = "noun",
                    bookmarkedAt = 2000L,
                ),
            ),
            recentSearches = listOf(
                com.thelightphone.dictionary.data.DictionaryRecentBackupDto("quixotic", 3000L),
            ),
        )

        val encoded = com.thelightphone.dictionary.data.DictionaryBackup.encodeBackupJson(dto)
        val decoded = com.thelightphone.dictionary.data.DictionaryBackup.decodeBackupJson(encoded)
        assertNotNull(decoded)
        assertEquals(2, decoded.bookmarks.size)
        assertEquals("quixotic", decoded.recentSearches.single().word)

        val md = com.thelightphone.dictionary.data.DictionaryBackup.formatSavedWordsMarkdown(dto)
        assertTrue(md.contains("**epiphany**"))
        assertTrue(md.contains("**serendipity**"))

        // Plain word-list parser handles markdown exports, bullet lists, and plain text
        val parsedFromMd = com.thelightphone.dictionary.data.DictionaryBackup.parsePlainWordList(md)
        assertTrue("epiphany" in parsedFromMd)
        assertTrue("serendipity" in parsedFromMd)
        assertTrue("quixotic" in parsedFromMd)

        val parsedFromTxt = com.thelightphone.dictionary.data.DictionaryBackup.parsePlainWordList(
            """
            # GRE Study List
            - ubiquitous: present everywhere
            * ephemeral
            Perspicacious, having a ready insight
            ephemeral
            """.trimIndent()
        )
        assertEquals(listOf("ubiquitous", "ephemeral", "perspicacious"), parsedFromTxt)

        val zipBytes = com.thelightphone.dictionary.data.DictionaryBackup.exportZipBytes(dto)
        val entries = mutableSetOf<String>()
        java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entries += entry.name
                entry = zis.nextEntry
            }
        }
        assertTrue("README.txt" in entries)
        assertTrue(com.thelightphone.dictionary.data.DictionaryBackup.BACKUP_JSON_NAME in entries)
        assertTrue(com.thelightphone.dictionary.data.DictionaryBackup.BACKUP_MD_NAME in entries)

        val tmpDir = java.nio.file.Files.createTempDirectory("dict-backup-test").toFile()
        try {
            assertFalse(com.thelightphone.dictionary.data.DictionaryBackup.hasExternalMirrorUpdate(tmpDir))
            val mirrorFile = File(
                com.thelightphone.dictionary.data.DictionaryBackup.backupDir(tmpDir),
                com.thelightphone.dictionary.data.DictionaryBackup.BACKUP_JSON_NAME,
            )
            mirrorFile.writeText(encoded)
            assertTrue(com.thelightphone.dictionary.data.DictionaryBackup.hasExternalMirrorUpdate(tmpDir))

            com.thelightphone.dictionary.data.DictionaryBackup.mirrorMetaFile(tmpDir)
                .writeText(com.thelightphone.dictionary.data.DictionaryBackup.sha256Hex(mirrorFile.readBytes()))
            assertFalse(com.thelightphone.dictionary.data.DictionaryBackup.hasExternalMirrorUpdate(tmpDir))

            mirrorFile.writeText("$encoded\n")
            assertTrue(com.thelightphone.dictionary.data.DictionaryBackup.hasExternalMirrorUpdate(tmpDir))

            val exportDir = File(
                com.thelightphone.dictionary.data.DictionaryBackup.sharedRoot(tmpDir),
                com.thelightphone.sample.DICTIONARY_EXPORT_JOB_KEY,
            ).apply { mkdirs() }
            val oldZip = File(exportDir, "Dictionary-Backup-2026-01-01.zip").apply { writeBytes(zipBytes) }
            com.thelightphone.dictionary.data.DictionaryBackup.cleanOldExportZips(
                tmpDir,
                com.thelightphone.sample.DICTIONARY_EXPORT_JOB_KEY,
            )
            assertFalse(oldZip.exists())
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
