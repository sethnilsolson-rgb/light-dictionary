package com.thelightphone.dictionary.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.thelightphone.dictionary.data.DictionaryRepository
import com.thelightphone.dictionary.db.DictionaryDatabase
import com.thelightphone.dictionary.db.RecentSearchEntity
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.buildDatabase
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextField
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

class HomeScreenViewModel(
    private val repository: DictionaryRepository,
) : LightViewModel<Unit>() {

    private val _recentSearches = MutableStateFlow<List<RecentSearchEntity>>(emptyList())
    val recentSearches: StateFlow<List<RecentSearchEntity>> = _recentSearches.asStateFlow()

    private val _bookmarkCount = MutableStateFlow(0)
    val bookmarkCount: StateFlow<Int> = _bookmarkCount.asStateFlow()

    private var recentJob: Job? = null
    private var bookmarkJob: Job? = null

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        super.onScreenShow(screen)
        recentJob?.cancel()
        recentJob = viewModelScope.launch {
            repository.recentSearches
                .catch { emit(emptyList()) }
                .collect { list ->
                    _recentSearches.value = list
                }
        }
        bookmarkJob?.cancel()
        bookmarkJob = viewModelScope.launch {
            repository.bookmarkCount
                .catch { emit(0) }
                .collect { count ->
                    _bookmarkCount.value = count
                }
        }
    }

    fun clearRecentSearches() {
        viewModelScope.launch {
            runCatching { repository.clearRecentSearches() }
        }
    }

    fun deleteRecentSearch(word: String) {
        viewModelScope.launch {
            runCatching { repository.deleteRecentSearch(word) }
        }
    }
}

@InitialScreen
class HomeScreen(
    sealedActivity: SealedLightActivity,
) : LightScreen<Unit, HomeScreenViewModel>(sealedActivity) {

    private val repository by lazy {
        DictionaryRepository.getInstance {
            lightContext.buildDatabase(
                DictionaryDatabase::class.java,
                DictionaryRepository.DATABASE_NAME
            ) {
                createFromInputStream {
                    val parts = listOf(
                        "offline_dictionary_00.bin",
                        "offline_dictionary_01.bin",
                        "offline_dictionary_02.bin",
                        "offline_dictionary_03.bin",
                    )
                    java.util.zip.GZIPInputStream(
                        object : java.io.InputStream() {
                            private var partIndex = 0
                            private var current: java.io.ByteArrayInputStream? = null

                            private fun ensureCurrent(): java.io.ByteArrayInputStream? {
                                while (true) {
                                    val stream = current
                                    if (stream != null && stream.available() > 0) return stream
                                    current = null
                                    if (partIndex >= parts.size) {
                                        return null
                                    }
                                    current = java.io.ByteArrayInputStream(
                                        lightContext.readAsset(parts[partIndex++])
                                    )
                                }
                            }

                            override fun read(): Int {
                                val stream = ensureCurrent() ?: return -1
                                return stream.read()
                            }

                            override fun read(b: ByteArray, off: Int, len: Int): Int {
                                if (len == 0) return 0
                                val stream = ensureCurrent() ?: return -1
                                return stream.read(b, off, len)
                            }

                            override fun close() {
                                current = null
                            }
                        }
                    )
                }
                fallbackToDestructiveMigration(true)
            }
        }
    }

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

    override val viewModelClass: Class<HomeScreenViewModel>
        get() = HomeScreenViewModel::class.java

    override fun createViewModel() = HomeScreenViewModel(repository)

    private fun openSearchKeyboard() {
        editText(
            title = "Search Word",
            text = "",
            singleLine = true,
            submitIcon = LightIcons.SEARCH,
        ) { result ->
            if (result is LightTextEditResult.Submitted) {
                val query = result.text.trim()
                if (query.isNotBlank()) {
                    navigateTo(screenFactory = { act ->
                        WordDetailScreen(act, query, repository)
                    })
                }
            }
        }
    }

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val recentSearches by viewModel.recentSearches.collectAsState()
        val bookmarkCount by viewModel.bookmarkCount.collectAsState()

        var wheelModeActive by remember { mutableStateOf(false) }
        var wheelInRecents by remember { mutableStateOf(false) }
        var wheelIndex by remember { mutableIntStateOf(0) }

        LaunchedEffect(wheelModeActive) {
            wheelBridge.captureTurns = wheelModeActive
        }

        val homeWheelItems = remember(bookmarkCount, recentSearches) {
            buildList {
                add(WheelDialItem("search", "Search Word…", "Look up any word"))
                add(WheelDialItem("browse", "Browse Words (A–Z)", "Rotary alphabetical index"))
                add(
                    WheelDialItem(
                        "saved",
                        "Saved Words",
                        if (bookmarkCount == 1) "1 bookmarked word" else "$bookmarkCount bookmarked words",
                        "$bookmarkCount",
                    ),
                )
                if (recentSearches.isNotEmpty()) {
                    add(
                        WheelDialItem(
                            "recent",
                            "Recent Lookups",
                            "Latest: ${recentSearches.first().word}",
                            "${recentSearches.size}",
                        ),
                    )
                    add(WheelDialItem("clear_recent", "Clear Recent History", "Remove recent lookups"))
                }
            }
        }

        val recentWheelItems = remember(recentSearches) {
            recentSearches.mapIndexed { idx, r ->
                WheelDialItem(id = "rec_$idx", title = r.word, trailing = "→")
            }
        }

        val activeItems = if (wheelInRecents) recentWheelItems else homeWheelItems

        fun activateWheelItem(item: WheelDialItem) {
            if (wheelInRecents) {
                val idx = item.id.removePrefix("rec_").toIntOrNull()
                val word = idx?.let { recentSearches.getOrNull(it)?.word } ?: return
                wheelModeActive = false
                navigateTo(screenFactory = { act -> WordDetailScreen(act, word, repository) })
            } else {
                when (item.id) {
                    "search" -> {
                        wheelModeActive = false
                        openSearchKeyboard()
                    }
                    "browse" -> {
                        wheelModeActive = false
                        navigateTo(screenFactory = { act -> BrowseScreen(act, repository) })
                    }
                    "saved" -> {
                        wheelModeActive = false
                        navigateTo(screenFactory = { act -> BookmarksScreen(act, repository) })
                    }
                    "recent" -> {
                        wheelInRecents = true
                        wheelIndex = 0
                    }
                    "clear_recent" -> {
                        viewModel.clearRecentSearches()
                        wheelIndex = 0
                    }
                }
            }
        }

        WheelGestureEffect(
            bridge = wheelBridge,
            onTurnUp = {
                if (wheelModeActive && activeItems.isNotEmpty()) {
                    wheelIndex = (wheelIndex - 1).coerceAtLeast(0)
                }
            },
            onTurnDown = {
                if (wheelModeActive && activeItems.isNotEmpty()) {
                    wheelIndex = (wheelIndex + 1).coerceAtMost(activeItems.lastIndex)
                }
            },
            onSingleClick = {
                if (wheelModeActive && activeItems.isNotEmpty()) {
                    activateWheelItem(activeItems[wheelIndex.coerceIn(0, activeItems.lastIndex)])
                }
            },
            onDoubleClick = {
                if (wheelModeActive) {
                    if (wheelInRecents) {
                        wheelInRecents = false
                        wheelIndex = 0
                    } else {
                        wheelModeActive = false
                    }
                }
            },
            onTripleClick = {
                if (wheelModeActive) {
                    wheelModeActive = false
                } else {
                    wheelInRecents = false
                    wheelIndex = 0
                    wheelModeActive = true
                }
            },
        )

        LightTheme(colors = themeColors) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    LightTopBar(
                        center = LightTopBarCenter.Text("Dictionary"),
                        modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp())
                    )

                    LightScrollView(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(start = 1.5f.gridUnitsAsDp())
                    ) {
                        Spacer(modifier = Modifier.height(10.dp))

                        // Search bar launcher
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 1.5f.gridUnitsAsDp())
                        ) {
                            LightTextField(
                                label = "",
                                value = "",
                                placeholder = "Search a word...",
                                onClick = {
                                    editText(
                                        title = "Search Word",
                                        text = "",
                                        singleLine = true,
                                        submitIcon = LightIcons.SEARCH,
                                    ) { result ->
                                        if (result is LightTextEditResult.Submitted) {
                                            val query = result.text.trim()
                                            if (query.isNotBlank()) {
                                                navigateTo(screenFactory = { act ->
                                                    WordDetailScreen(act, query, repository)
                                                })
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                            Spacer(modifier = Modifier.height(16.dp))

                            // Navigation Actions
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = 1.5f.gridUnitsAsDp())
                            ) {
                                // Browse A-Z button
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .lightClickable {
                                            navigateTo(screenFactory = { act ->
                                                BrowseScreen(act, repository)
                                            })
                                        }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        LightText("Browse Words (A–Z)", variant = LightTextVariant.Paragraph)
                                        Spacer(modifier = Modifier.height(2.dp))
                                        LightText("Alphabetical index from A to Z", variant = LightTextVariant.Detail)
                                    }
                                    LightText("→", variant = LightTextVariant.Detail)
                                }

                                // Saved words button
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .lightClickable {
                                            navigateTo(screenFactory = { act ->
                                                BookmarksScreen(act, repository)
                                            })
                                        }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        LightText("Saved Words", variant = LightTextVariant.Paragraph)
                                        Spacer(modifier = Modifier.height(2.dp))
                                        val sub = if (bookmarkCount == 1) "1 word saved" else "$bookmarkCount words saved"
                                        LightText(sub, variant = LightTextVariant.Detail)
                                    }
                                    LightText("→", variant = LightTextVariant.Detail)
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            // Recent Lookups
                            if (recentSearches.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(end = 1.5f.gridUnitsAsDp()),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    LightText("RECENT", variant = LightTextVariant.Detail)
                                    Spacer(modifier = Modifier.weight(1f))
                                    LightText(
                                        text = "Clear",
                                        variant = LightTextVariant.Detail,
                                        modifier = Modifier.lightClickable {
                                            viewModel.clearRecentSearches()
                                        }
                                    )
                                }

                                Spacer(modifier = Modifier.height(6.dp))

                                recentSearches.forEach { search ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(end = 1.5f.gridUnitsAsDp())
                                            .lightClickable {
                                                navigateTo(screenFactory = { act ->
                                                    WordDetailScreen(act, search.word, repository)
                                                })
                                            }
                                            .padding(vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        LightText(
                                            text = search.word,
                                            variant = LightTextVariant.Paragraph,
                                            modifier = Modifier.weight(1f)
                                        )
                                        LightText(
                                            text = "→",
                                            variant = LightTextVariant.Detail
                                        )
                                }
                            }
                        }
                    }
                }

                if (wheelModeActive) {
                    WheelModeScaffold(
                        title = if (wheelInRecents) "Recent Lookups" else "Dictionary",
                        stepHint = if (wheelInRecents) "RECENT WORDS" else "WHEEL MODE · DICTIONARY",
                        items = activeItems,
                        selectedIndex = wheelIndex,
                        onSelectIndex = { wheelIndex = it },
                        onActivate = { activateWheelItem(it) },
                        onBack = {
                            if (wheelInRecents) {
                                wheelInRecents = false
                                wheelIndex = 0
                            } else {
                                wheelModeActive = false
                            }
                        },
                        onExit = { wheelModeActive = false },
                    )
                }
            }
        }
    }
}
