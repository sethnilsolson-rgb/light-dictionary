package com.thelightphone.dictionary.data

import com.thelightphone.sample.ToolEntryPoint
import com.thelightphone.toolmanager.LightFileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class DictionaryBookmarkBackupDto(
    val word: String,
    val snippet: String = "",
    val partOfSpeech: String = "",
    val bookmarkedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class DictionaryRecentBackupDto(
    val word: String,
    val searchedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class DictionaryCachedWordBackupDto(
    val word: String,
    val phonetic: String = "",
    val origin: String = "",
    val meaningsJson: String = "[]",
    val cachedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class DictionaryBackupDto(
    val formatVersion: Int = 1,
    val exportedAtEpochMs: Long = System.currentTimeMillis(),
    val bookmarks: List<DictionaryBookmarkBackupDto> = emptyList(),
    val recentSearches: List<DictionaryRecentBackupDto> = emptyList(),
    val cachedWords: List<DictionaryCachedWordBackupDto> = emptyList(),
)

data class DictionaryBackupMirrorStatus(
    val bookmarkCount: Int = 0,
    val recentCount: Int = 0,
    val cachedWordsCount: Int = 0,
    val lastSyncedEpochMs: Long? = null,
    val hasPendingImport: Boolean = false,
) {
    fun countsSummary(): String {
        val parts = mutableListOf<String>()
        if (bookmarkCount > 0) parts += "$bookmarkCount saved word${if (bookmarkCount == 1) "" else "s"}"
        if (recentCount > 0) parts += "$recentCount recent"
        if (cachedWordsCount > 0) parts += "$cachedWordsCount cached"
        return if (parts.isEmpty()) "No saved words yet" else parts.joinToString(" · ")
    }
}

data class DictionaryBackupImportResult(
    val bookmarksAdded: Int = 0,
    val recentsAdded: Int = 0,
    val cachedWordsAdded: Int = 0,
    val filesProcessed: Int = 0,
) {
    val hasChanges: Boolean
        get() = bookmarksAdded > 0 || recentsAdded > 0 || cachedWordsAdded > 0

    operator fun plus(other: DictionaryBackupImportResult): DictionaryBackupImportResult =
        DictionaryBackupImportResult(
            bookmarksAdded = bookmarksAdded + other.bookmarksAdded,
            recentsAdded = recentsAdded + other.recentsAdded,
            cachedWordsAdded = cachedWordsAdded + other.cachedWordsAdded,
            filesProcessed = filesProcessed + other.filesProcessed,
        )

    fun summaryText(): String {
        val parts = mutableListOf<String>()
        if (bookmarksAdded > 0) parts += "$bookmarksAdded saved word${if (bookmarksAdded == 1) "" else "s"}"
        if (recentsAdded > 0) parts += "$recentsAdded recent"
        if (cachedWordsAdded > 0) parts += "$cachedWordsAdded cached"
        return if (parts.isEmpty()) {
            "Backup checked — already up to date"
        } else {
            "Restored " + parts.joinToString(", ")
        }
    }
}

/**
 * Portable JSON + Markdown + ZIP backup, plain word-list import (.txt/.md/.csv), and
 * Light Phone Dashboard / LightOS Cloud Backup synchronization for Dictionary.
 */
object DictionaryBackup {

    const val BACKUP_JSON_NAME = "dictionary_backup.json"
    const val BACKUP_MD_NAME = "Saved_Words.md"
    internal const val MIRROR_META_NAME = "dictionary_backup_mirror.meta"

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val importMutex = Mutex()
    private val mirrorMutex = Mutex()

    fun sharedRoot(filesDir: File): File =
        File(filesDir, LightFileProvider.SHARED_DIR).apply { if (!exists()) mkdirs() }

    fun backupDir(filesDir: File): File =
        File(sharedRoot(filesDir), ToolEntryPoint.BACKUP_RELATIVE_DIR).apply { if (!exists()) mkdirs() }

    fun importDir(filesDir: File): File =
        File(sharedRoot(filesDir), ToolEntryPoint.IMPORT_RELATIVE_DIR).apply { if (!exists()) mkdirs() }

    /**
     * Stored directly inside [filesDir] (outside `files/shared/`) so LightOS Cloud Backup does
     * not mirror it. When a fresh install restores `dictionary_backup/dictionary_backup.json` from
     * LightOS Cloud Backup or a user replaces it via Dashboard, the SHA-256 digest differs and
     * we auto-restore BEFORE syncing local DB changes back out.
     */
    fun mirrorMetaFile(filesDir: File): File = File(filesDir, MIRROR_META_NAME)

    internal fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun hasExternalMirrorUpdate(filesDir: File): Boolean {
        val mirrorJson = File(backupDir(filesDir), BACKUP_JSON_NAME)
        if (!mirrorJson.isFile || mirrorJson.length() == 0L) return false
        val expectedHash = runCatching {
            mirrorMetaFile(filesDir).takeIf { it.isFile }?.readText(Charsets.UTF_8)?.trim()
        }.getOrNull()
        val actualHash = runCatching { sha256Hex(mirrorJson.readBytes()) }.getOrNull() ?: return false
        return expectedHash == null || expectedHash != actualHash
    }

    fun cleanOldExportZips(filesDir: File, exportSubdir: String) {
        val dir = File(sharedRoot(filesDir), exportSubdir)
        if (!dir.isDirectory) return
        dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".zip", ignoreCase = true) }
            ?.forEach { runCatching { it.delete() } }
    }

    fun encodeBackupJson(dto: DictionaryBackupDto): String = json.encodeToString(dto)

    fun decodeBackupJson(raw: String): DictionaryBackupDto? =
        runCatching { json.decodeFromString<DictionaryBackupDto>(raw) }.getOrNull()

    /**
     * Parses a plain text, Markdown, or CSV word list uploaded via the Light Phone Dashboard
     * (e.g., vocabulary study lists or exported `Saved_Words.md`).
     */
    fun parsePlainWordList(rawText: String): List<String> {
        val words = LinkedHashSet<String>()
        rawText.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isBlank() || trimmed.startsWith("#")) return@forEach
            val strippedBullet = trimmed
                .removePrefix("- ")
                .removePrefix("* ")
                .removePrefix("• ")
                .trim()
            // Skip metadata bullets from exported markdown (e.g. "- Exported: ...")
            if (strippedBullet.startsWith("Exported:", ignoreCase = true) ||
                strippedBullet.startsWith("Saved Words:", ignoreCase = true) ||
                strippedBullet.startsWith("Recent Searches:", ignoreCase = true)
            ) {
                return@forEach
            }
            val head = strippedBullet
                .substringBefore("—")
                .substringBefore(" - ")
                .substringBefore(":")
                .substringBefore(",")
                .substringBefore("\t")
                .replace("**", "")
                .replace("__", "")
                .replace("`", "")
                .substringBefore(" (")
                .trim()
                .trim('\'', '’', '"', '.', ';')
                .lowercase(Locale.US)
            if (head.length in 2..40 && head.all { it in 'a'..'z' || it == '-' || it == '\'' || it == ' ' }) {
                if (head.count { it == ' ' } <= 2) {
                    words.add(head)
                }
            }
        }
        return words.toList()
    }

    fun formatSavedWordsMarkdown(dto: DictionaryBackupDto): String {
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        return buildString {
            appendLine("# Light Dictionary — Saved Words")
            appendLine()
            appendLine("- Exported: ${dateFmt.format(Date(dto.exportedAtEpochMs))}")
            appendLine("- Saved Words: ${dto.bookmarks.size}")
            appendLine("- Recent Searches: ${dto.recentSearches.size}")
            appendLine()

            if (dto.bookmarks.isNotEmpty()) {
                appendLine("## Saved Vocabulary")
                appendLine()
                dto.bookmarks.sortedByDescending { it.bookmarkedAt }.forEach { bm ->
                    val pos = if (bm.partOfSpeech.isNotBlank()) " (${bm.partOfSpeech})" else ""
                    val def = if (bm.snippet.isNotBlank()) " — ${bm.snippet}" else ""
                    appendLine("- **${bm.word}**$pos$def")
                }
                appendLine()
            }

            if (dto.recentSearches.isNotEmpty()) {
                appendLine("## Recent Lookups")
                appendLine()
                dto.recentSearches.sortedByDescending { it.searchedAt }.forEach { recent ->
                    appendLine("- ${recent.word}")
                }
            }
        }.trimEnd() + "\n"
    }

    fun exportZipBytes(dto: DictionaryBackupDto): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            val readme = buildString {
                appendLine("Light Dictionary — Portable Backup")
                appendLine("==================================")
                appendLine()
                appendLine("Contents:")
                appendLine("  - $BACKUP_JSON_NAME : Lossless backup of Saved Words, recent lookups, and cached online definitions.")
                appendLine("  - $BACKUP_MD_NAME   : Human-readable vocabulary sheet.")
                appendLine()
                appendLine("To restore or import vocabulary on any Light Phone:")
                appendLine("  1. Open Light Phone Dashboard -> Dictionary -> Restore / Import Words.")
                appendLine("  2. Upload this .zip, $BACKUP_JSON_NAME, or any plain .txt/.md word list (one word per line).")
                appendLine("  3. Open Dictionary on your phone — words are automatically defined offline and merged without duplicates.")
            }
            zos.putNextEntry(ZipEntry("README.txt"))
            zos.write(readme.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry(BACKUP_JSON_NAME))
            zos.write(encodeBackupJson(dto).toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry(BACKUP_MD_NAME))
            zos.write(formatSavedWordsMarkdown(dto).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    suspend fun importFromZipBytes(
        bytes: ByteArray,
        repo: DictionaryRepository,
    ): DictionaryBackupImportResult = withContext(Dispatchers.IO) {
        var jsonText: String? = null
        var fallbackText: String? = null
        runCatching {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name.substringAfterLast('/')
                        when {
                            name.equals(BACKUP_JSON_NAME, ignoreCase = true) ||
                                (jsonText == null && name.endsWith(".json", ignoreCase = true)) -> {
                                jsonText = zis.readBytes().toString(Charsets.UTF_8)
                            }
                            fallbackText == null &&
                                (name.endsWith(".txt", ignoreCase = true) || name.endsWith(".md", ignoreCase = true)) &&
                                !name.equals("README.txt", ignoreCase = true) -> {
                                fallbackText = zis.readBytes().toString(Charsets.UTF_8)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        val dto = jsonText?.let { decodeBackupJson(it) }
        if (dto != null) {
            return@withContext repo.importBackupDto(dto).copy(filesProcessed = 1)
        }
        val words = fallbackText?.let { parsePlainWordList(it) }.orEmpty()
        if (words.isNotEmpty()) {
            return@withContext repo.importPlainWordList(words).copy(filesProcessed = 1)
        }
        DictionaryBackupImportResult()
    }

    suspend fun restoreFromMirrorIfNeeded(repo: DictionaryRepository): DictionaryBackupImportResult =
        withContext(Dispatchers.IO) {
            val filesDir = repo.filesDirOrNull() ?: return@withContext DictionaryBackupImportResult()
            importMutex.withLock {
                if (!hasExternalMirrorUpdate(filesDir)) {
                    return@withLock DictionaryBackupImportResult()
                }
                val mirrorJson = File(backupDir(filesDir), BACKUP_JSON_NAME)
                val raw = runCatching { mirrorJson.readText(Charsets.UTF_8) }.getOrNull()
                    ?: return@withLock DictionaryBackupImportResult()
                val dto = decodeBackupJson(raw) ?: return@withLock DictionaryBackupImportResult()
                val imported = repo.importBackupDto(dto)
                imported.copy(filesProcessed = if (imported.hasChanges) 1 else 0)
            }
        }

    suspend fun importPendingDashboardFiles(repo: DictionaryRepository): DictionaryBackupImportResult =
        withContext(Dispatchers.IO) {
            val filesDir = repo.filesDirOrNull() ?: return@withContext DictionaryBackupImportResult()
            importMutex.withLock {
                val dir = importDir(filesDir)
                val files = dir.listFiles()
                    ?.filter { it.isFile && !it.name.startsWith(".") }
                    ?.sortedBy { it.lastModified() }
                    ?: return@withLock DictionaryBackupImportResult()

                var total = DictionaryBackupImportResult()
                for (file in files) {
                    val lower = file.name.lowercase(Locale.US)
                    val res = when {
                        lower.endsWith(".zip") -> {
                            val bytes = runCatching { file.readBytes() }.getOrNull()
                            if (bytes != null) importFromZipBytes(bytes, repo) else DictionaryBackupImportResult()
                        }
                        lower.endsWith(".json") -> {
                            val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                            val dto = raw?.let { decodeBackupJson(it) }
                            if (dto != null) repo.importBackupDto(dto).copy(filesProcessed = 1)
                            else DictionaryBackupImportResult()
                        }
                        lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".csv") -> {
                            val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                            val words = raw?.let { parsePlainWordList(it) }.orEmpty()
                            if (words.isNotEmpty()) repo.importPlainWordList(words).copy(filesProcessed = 1)
                            else DictionaryBackupImportResult()
                        }
                        else -> DictionaryBackupImportResult()
                    }
                    if (res.filesProcessed > 0) {
                        runCatching { file.delete() }
                    }
                    total += res
                }
                total
            }
        }

    suspend fun syncSharedBackupMirror(repo: DictionaryRepository) = withContext(Dispatchers.IO) {
        val filesDir = repo.filesDirOrNull() ?: return@withContext
        mirrorMutex.withLock {
            runCatching {
                val dir = backupDir(filesDir)
                val dto = repo.exportBackupSnapshotSync()
                val jsonBytes = encodeBackupJson(dto).toByteArray(Charsets.UTF_8)
                val mdBytes = formatSavedWordsMarkdown(dto).toByteArray(Charsets.UTF_8)

                writeAtomic(File(dir, BACKUP_JSON_NAME), jsonBytes)
                writeAtomic(File(dir, BACKUP_MD_NAME), mdBytes)
                writeAtomic(mirrorMetaFile(filesDir), sha256Hex(jsonBytes).toByteArray(Charsets.UTF_8))
            }
        }
    }

    /**
     * Full Dashboard sync cycle:
     * 1. Auto-restore from LightOS Cloud Backup / externally edited `dictionary_backup.json` FIRST.
     * 2. Process any `.zip` / `.json` / `.txt` / `.md` / `.csv` files uploaded into `import/`.
     * 3. Refresh the shared `dictionary_backup/` mirror + internal SHA-256 meta digest.
     */
    suspend fun syncWithDashboard(repo: DictionaryRepository): DictionaryBackupImportResult {
        val cloudRestored = restoreFromMirrorIfNeeded(repo)
        val imported = importPendingDashboardFiles(repo)
        syncSharedBackupMirror(repo)
        return cloudRestored + imported
    }

    suspend fun getMirrorStatus(repo: DictionaryRepository): DictionaryBackupMirrorStatus =
        withContext(Dispatchers.IO) {
            val dto = runCatching { repo.exportBackupSnapshotSync() }.getOrNull()
            val filesDir = repo.filesDirOrNull()
            val mirrorJson = filesDir?.let { File(backupDir(it), BACKUP_JSON_NAME) }
            val lastSynced = mirrorJson?.takeIf { it.isFile && it.length() > 0L }?.lastModified()
            val hasPending = filesDir?.let { dir ->
                val importFiles = importDir(dir).listFiles()?.any { f ->
                    val lower = f.name.lowercase(Locale.US)
                    f.isFile && !f.name.startsWith(".") &&
                        (lower.endsWith(".zip") || lower.endsWith(".json") ||
                            lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".csv"))
                } == true
                importFiles || hasExternalMirrorUpdate(dir)
            } ?: false

            DictionaryBackupMirrorStatus(
                bookmarkCount = dto?.bookmarks?.size ?: 0,
                recentCount = dto?.recentSearches?.size ?: 0,
                cachedWordsCount = dto?.cachedWords?.size ?: 0,
                lastSyncedEpochMs = lastSynced,
                hasPendingImport = hasPending,
            )
        }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        target.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            runCatching { tmp.delete() }
        }
    }
}
