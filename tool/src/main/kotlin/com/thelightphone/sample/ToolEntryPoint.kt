package com.thelightphone.sample

import android.util.Log
import com.thelightphone.dictionary.data.DictionaryBackup
import com.thelightphone.dictionary.data.DictionaryRepository
import com.thelightphone.dictionary.db.DictionaryDatabase
import com.thelightphone.sdk.EntryPoint
import com.thelightphone.sdk.LightEntryPoint
import com.thelightphone.sdk.LightJob
import com.thelightphone.sdk.LightJobHandler
import com.thelightphone.sdk.LightJobResult
import com.thelightphone.sdk.buildDatabase
import com.thelightphone.sdk.shared.LightServerData
import com.thelightphone.toolmanager.ClientLeafNode
import com.thelightphone.toolmanager.ClientToolManifest
import com.thelightphone.toolmanager.FileBrowserSpec
import com.thelightphone.toolmanager.JobSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val DICTIONARY_EXPORT_JOB_KEY = "export-words"

@LightJob(DICTIONARY_EXPORT_JOB_KEY)
val dictionaryExportWordsJob: LightJobHandler = { ctx, _ ->
    val repo = DictionaryRepository.getInstance(filesDir = ctx.filesDir) {
        ctx.buildDatabase(
            DictionaryDatabase::class.java,
            DictionaryRepository.DATABASE_NAME,
        ) {
            createFromInputStream {
                DictionaryRepository.openBundledLexiconStream { ctx.readAsset(it) }
            }
            fallbackToDestructiveMigration(true)
        }
    }
    DictionaryBackup.syncWithDashboard(repo)
    val snapshot = repo.exportBackupSnapshotSync()
    val zipBytes = DictionaryBackup.exportZipBytes(snapshot)
    DictionaryBackup.cleanOldExportZips(ctx.filesDir, DICTIONARY_EXPORT_JOB_KEY)
    val dateStamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    val fileName = "Dictionary-Backup-$dateStamp.zip"
    ctx.fileShare.writeBytes("$DICTIONARY_EXPORT_JOB_KEY/$fileName", zipBytes)
    LightJobResult.Success(
        outputFilePath = fileName,
        message = "Exported ${snapshot.bookmarks.size} saved words, ${snapshot.recentSearches.size} recent lookups, and ${snapshot.cachedWords.size} cached definitions.",
    )
}

@EntryPoint
object ToolEntryPoint : LightEntryPoint {
    const val BACKUP_RELATIVE_DIR = "dictionary_backup"
    const val IMPORT_RELATIVE_DIR = "import"

    private val _usbUpdateCount = MutableStateFlow(0L)
    val usbUpdateCount: StateFlow<Long> = _usbUpdateCount.asStateFlow()

    override suspend fun onToolCreate(
        serverData: StateFlow<LightServerData?>,
    ) {
        Log.d("Dictionary", "Dictionary tool initialized")
    }

    override suspend fun onPushNotification(
        data: ByteArray,
    ) {
        // Dictionary is an offline-first reference tool
    }

    override fun getToolManagerManifest(): ClientToolManifest = ClientToolManifest(
        title = "Dictionary",
        roots = listOf(
            ClientLeafNode(
                FileBrowserSpec(
                    label = "Saved Words Backup (Auto-Synced)",
                    path = BACKUP_RELATIVE_DIR,
                    headerText = "Automatically updated whenever you save words or look up definitions. Included in LightOS Cloud Backups — download dictionary_backup.json or a readable Saved_Words.md vocabulary sheet anytime.",
                ),
                canBeBackedUp = true,
            ),
            ClientLeafNode(
                FileBrowserSpec(
                    label = "Restore / Import Words",
                    path = IMPORT_RELATIVE_DIR,
                    headerText = "Upload a Dictionary-Backup .zip, dictionary_backup.json, or any plain .txt/.md word list (one word per line) here from the Light Phone Dashboard. Imported words are automatically defined offline and merged without duplicates.",
                ),
                canBeBackedUp = false,
            ),
            ClientLeafNode(
                JobSpec(
                    label = "Export Saved Words (.zip)",
                    path = DICTIONARY_EXPORT_JOB_KEY,
                    headerText = "Packages all Saved Words, recent lookups, and cached online definitions into a portable .zip (JSON + Saved_Words.md) ready to download from the Light Phone Dashboard.",
                    buttonText = "Export Words ZIP",
                ),
            ),
        ),
    )

    override suspend fun onToolManagerDataUpdate() {
        super.onToolManagerDataUpdate()
        DictionaryRepository.peekInstance()?.let { repo ->
            DictionaryBackup.syncWithDashboard(repo)
        }
        _usbUpdateCount.value = System.currentTimeMillis()
    }
}
