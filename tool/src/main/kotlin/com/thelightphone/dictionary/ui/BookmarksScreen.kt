package com.thelightphone.dictionary.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.thelightphone.dictionary.data.DictionaryBackup
import com.thelightphone.dictionary.data.DictionaryBackupMirrorStatus
import com.thelightphone.dictionary.data.DictionaryRepository
import com.thelightphone.dictionary.db.BookmarkWordEntity
import com.thelightphone.sample.ToolEntryPoint
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BookmarksViewModel(
    private val repository: DictionaryRepository,
) : LightViewModel<Unit>() {

    private val _bookmarks = MutableStateFlow<List<BookmarkWordEntity>>(emptyList())
    val bookmarks: StateFlow<List<BookmarkWordEntity>> = _bookmarks.asStateFlow()

    private val _backupStatus = MutableStateFlow(DictionaryBackupMirrorStatus())
    val backupStatus: StateFlow<DictionaryBackupMirrorStatus> = _backupStatus.asStateFlow()

    private val _syncMessage = MutableStateFlow<String?>(null)
    val syncMessage: StateFlow<String?> = _syncMessage.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private var bookmarksJob: Job? = null

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        super.onScreenShow(screen)
        bookmarksJob?.cancel()
        bookmarksJob = viewModelScope.launch {
            repository.bookmarks
                .catch { emit(emptyList()) }
                .collect { list ->
                    _bookmarks.value = list
                }
        }
        viewModelScope.launch {
            syncDashboardBackupInternal(silent = true)
        }
    }

    fun onDashboardDataUpdated() {
        viewModelScope.launch {
            syncDashboardBackupInternal(silent = true)
        }
    }

    fun syncDashboardBackup() {
        if (_isSyncing.value) return
        viewModelScope.launch {
            syncDashboardBackupInternal(silent = false)
        }
    }

    private suspend fun syncDashboardBackupInternal(silent: Boolean) {
        _isSyncing.value = true
        try {
            val result = DictionaryBackup.syncWithDashboard(repository)
            _backupStatus.value = DictionaryBackup.getMirrorStatus(repository)
            if (result.hasChanges) {
                _syncMessage.value = result.summaryText()
            } else if (!silent) {
                _syncMessage.value = "Synced to Light Phone Dashboard"
            }
        } catch (_: Exception) {
            if (!silent) {
                _syncMessage.value = "Dashboard sync failed"
            }
        } finally {
            _isSyncing.value = false
        }
    }

    fun removeBookmark(bookmark: BookmarkWordEntity) {
        viewModelScope.launch {
            runCatching { repository.deleteBookmark(bookmark) }
            _backupStatus.value = DictionaryBackup.getMirrorStatus(repository)
        }
    }
}

class BookmarksScreen(
    sealedActivity: SealedLightActivity,
    private val repository: DictionaryRepository,
) : LightScreen<Unit, BookmarksViewModel>(sealedActivity) {

    private val wheelBridge = WheelHardwareBridge()

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (wheelBridge.onKeyDown(keyCode, event)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyMultiple(keyCode: Int, repeatCount: Int, event: KeyEvent): Boolean {
        if (wheelBridge.onKeyMultiple(keyCode, repeatCount)) return true
        return super.onKeyMultiple(keyCode, repeatCount, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (wheelBridge.onKeyUp(keyCode)) return true
        return super.onKeyUp(keyCode, event)
    }

    override val viewModelClass: Class<BookmarksViewModel>
        get() = BookmarksViewModel::class.java

    override fun createViewModel() = BookmarksViewModel(repository)

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val bookmarks by viewModel.bookmarks.collectAsState()
        val backupStatus by viewModel.backupStatus.collectAsState()
        val syncMessage by viewModel.syncMessage.collectAsState()
        val isSyncing by viewModel.isSyncing.collectAsState()
        val usbUpdateCount by ToolEntryPoint.usbUpdateCount.collectAsState()
        val wheelModeActive by WheelModeSession.active.collectAsState()
        var wheelIndex by remember { mutableIntStateOf(0) }

        LaunchedEffect(usbUpdateCount) {
            if (usbUpdateCount > 0L) {
                viewModel.onDashboardDataUpdated()
            }
        }

        LaunchedEffect(wheelModeActive) {
            wheelBridge.captureTurns = wheelModeActive
        }

        val wheelItems = remember(bookmarks, backupStatus) {
            buildList {
                add(WheelDialItem("back_home", "‹ Back to Dictionary", "Return to main menu"))
                bookmarks.forEachIndexed { idx, bm ->
                    val sub = listOf(bm.partOfSpeech, bm.snippet).filter { it.isNotBlank() }.joinToString(" · ")
                    add(WheelDialItem("bm_$idx", bm.word, sub.ifBlank { null }, "→"))
                }
                add(
                    WheelDialItem(
                        "dashboard_sync",
                        if (backupStatus.hasPendingImport) "Import from Dashboard" else "Sync Dashboard Backup",
                        backupStatus.countsSummary(),
                    ),
                )
            }
        }

        fun activateWheel(item: WheelDialItem) {
            when (item.id) {
                "back_home" -> {
                    goBack()
                    return
                }
                "dashboard_sync" -> {
                    viewModel.syncDashboardBackup()
                    return
                }
            }
            val idx = item.id.removePrefix("bm_").toIntOrNull()
            val bm = idx?.let { bookmarks.getOrNull(it) } ?: return
            navigateTo(screenFactory = { act -> WordDetailScreen(act, bm.word, repository) })
        }

        WheelGestureEffect(
            bridge = wheelBridge,
            onTurnUp = { if (wheelModeActive && wheelItems.isNotEmpty()) wheelIndex = (wheelIndex - 1).coerceAtLeast(0) },
            onTurnDown = { if (wheelModeActive && wheelItems.isNotEmpty()) wheelIndex = (wheelIndex + 1).coerceAtMost(wheelItems.lastIndex) },
            onSingleClick = {
                if (wheelModeActive && wheelItems.isNotEmpty()) {
                    activateWheel(wheelItems[wheelIndex.coerceIn(0, wheelItems.lastIndex)])
                }
            },
            onDoubleClick = { if (WheelModeSession.toggle()) wheelIndex = 0 },
        )

        if (wheelModeActive) {
            LightTheme(colors = themeColors) {
                WheelModeScaffold(
                    title = "Saved Words",
                    stepHint = "WHEEL MODE · 2× TO EXIT",
                    items = wheelItems,
                    selectedIndex = wheelIndex,
                    onSelectIndex = { wheelIndex = it },
                    onActivate = ::activateWheel,
                    onBack = { goBack() },
                    onExit = { WheelModeSession.set(false) },
                )
            }
            return
        }

        val syncTimeLabel = remember(backupStatus.lastSyncedEpochMs) {
            backupStatus.lastSyncedEpochMs?.let { ts ->
                SimpleDateFormat("MMM d, h:mm a", Locale.US).format(Date(ts))
            }
        }
        val dashboardSubtitle = when {
            isSyncing -> "Syncing saved words…"
            backupStatus.hasPendingImport -> "Import ready · Tap to restore"
            syncTimeLabel != null -> "${backupStatus.countsSummary()} · Synced $syncTimeLabel"
            else -> "Auto-synced to LightOS Cloud & Dashboard"
        }

        LightTheme(colors = themeColors) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background)
                    .swipeToBack { goBack() }
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    LightTopBar(
                        leftButton = LightBarButton.LightIcon(
                            icon = LightIcons.BACK,
                            onClick = { goBack() },
                        ),
                        center = LightTopBarCenter.Text("Saved Words"),
                        modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp())
                    )

                    LightScrollView(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(start = 1.5f.gridUnitsAsDp())
                    ) {
                        Spacer(modifier = Modifier.height(6.dp))

                        if (bookmarks.isEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = 1.5f.gridUnitsAsDp(), top = 20.dp, bottom = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                LightText("No saved words yet.", variant = LightTextVariant.Paragraph)
                                Spacer(modifier = Modifier.height(6.dp))
                                LightText(
                                    "Tap the bookmark ribbon on any word to save it, or upload a word list from Light Phone Dashboard.",
                                    variant = LightTextVariant.Detail,
                                )
                            }
                        } else {
                            bookmarks.forEach { bookmark ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(end = 1.5f.gridUnitsAsDp())
                                        .lightClickable {
                                            navigateTo(screenFactory = { act ->
                                                WordDetailScreen(act, bookmark.word, repository)
                                            })
                                        }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        LightText(
                                            text = bookmark.word,
                                            variant = LightTextVariant.Subheading,
                                        )

                                        if (bookmark.partOfSpeech.isNotBlank() || bookmark.snippet.isNotBlank()) {
                                            Spacer(modifier = Modifier.height(2.dp))
                                            val subtitle = if (bookmark.partOfSpeech.isNotBlank() && bookmark.snippet.isNotBlank()) {
                                                "${bookmark.partOfSpeech} • ${bookmark.snippet}"
                                            } else {
                                                bookmark.partOfSpeech.ifBlank { bookmark.snippet }
                                            }
                                            LightText(
                                                text = subtitle,
                                                variant = LightTextVariant.Detail,
                                            )
                                        }
                                    }

                                    LightText(
                                        text = "✕",
                                        variant = LightTextVariant.Detail,
                                        modifier = Modifier
                                            .padding(start = 12.dp, end = 4.dp)
                                            .lightClickable {
                                                viewModel.removeBookmark(bookmark)
                                            }
                                    )
                                }
                            }
                        }

                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = LightThemeTokens.colors.content.copy(alpha = 0.22f),
                            modifier = Modifier
                                .padding(end = 1.5f.gridUnitsAsDp(), top = 12.dp, bottom = 10.dp),
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 1.5f.gridUnitsAsDp(), bottom = 20.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .lightClickable { viewModel.syncDashboardBackup() }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    LightText(
                                        text = "Light Phone Dashboard",
                                        variant = LightTextVariant.Paragraph,
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    LightText(
                                        text = dashboardSubtitle,
                                        variant = LightTextVariant.Detail,
                                    )
                                }
                                LightText(
                                    text = when {
                                        isSyncing -> "Syncing"
                                        backupStatus.hasPendingImport -> "Import"
                                        else -> "Sync"
                                    },
                                    variant = LightTextVariant.Detail,
                                    modifier = Modifier.padding(start = 12.dp),
                                )
                            }

                            if (!syncMessage.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                LightText(
                                    text = syncMessage.orEmpty(),
                                    variant = LightTextVariant.Superfine,
                                )
                            } else {
                                Spacer(modifier = Modifier.height(4.dp))
                                LightText(
                                    text = "Auto-backed up to LightOS Cloud & Dashboard. Upload .zip, .json, or .txt word lists to import.",
                                    variant = LightTextVariant.Superfine,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
