package com.thelightphone.dictionary.ui

import android.content.ActivityNotFoundException
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.thelightphone.dictionary.data.DictionaryRepository
import com.thelightphone.dictionary.data.TranslateLanguage
import com.thelightphone.dictionary.data.TranslateRepository
import com.thelightphone.dictionary.data.TranslationResult
import com.thelightphone.dictionary.data.TranslationService
import com.thelightphone.dictionary.db.TranslationHistoryEntity
import com.thelightphone.lp3Keyboard.textentry.TextEntryAction
import com.thelightphone.lp3Keyboard.textentry.TextEntryIcon
import com.thelightphone.lp3Keyboard.textentry.TextEntryMode
import com.thelightphone.lp3Keyboard.textentry.TextEntryPosition
import com.thelightphone.lp3Keyboard.textentry.TextEntryProtocol
import com.thelightphone.lp3Keyboard.textentry.TextEntryRequest
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.textentry.LightTextEditResult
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

class TranslateViewModel(
    private val translateRepository: TranslateRepository,
) : LightViewModel<Unit>() {

    val sourceLang = translateRepository.sourceLang
    val targetLang = translateRepository.targetLang
    val packStatuses = translateRepository.packStatuses

    private val _activeResult = MutableStateFlow<TranslationResult?>(null)
    val activeResult: StateFlow<TranslationResult?> = _activeResult.asStateFlow()

    private val _isTranslating = MutableStateFlow(false)
    val isTranslating: StateFlow<Boolean> = _isTranslating.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _recentTranslations = MutableStateFlow<List<TranslationHistoryEntity>>(emptyList())
    val recentTranslations: StateFlow<List<TranslationHistoryEntity>> = _recentTranslations.asStateFlow()

    private val _savedTranslations = MutableStateFlow<List<TranslationHistoryEntity>>(emptyList())
    val savedTranslations: StateFlow<List<TranslationHistoryEntity>> = _savedTranslations.asStateFlow()

    private var translateJob: Job? = null
    private var recentJob: Job? = null
    private var savedJob: Job? = null

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        super.onScreenShow(screen)
        viewModelScope.launch {
            translateRepository.refreshPackStatuses()
        }
        recentJob?.cancel()
        recentJob = viewModelScope.launch {
            translateRepository.recentTranslations
                .catch { emit(emptyList()) }
                .collect { _recentTranslations.value = it }
        }
        savedJob?.cancel()
        savedJob = viewModelScope.launch {
            translateRepository.savedTranslations
                .catch { emit(emptyList()) }
                .collect { _savedTranslations.value = it }
        }
    }

    fun swapLanguages() {
        translateRepository.swapLanguages()
        _errorMessage.value = null
    }

    fun translate(text: String, preferOnline: Boolean = false) {
        val clean = text.trim()
        if (clean.isBlank()) return
        translateJob?.cancel()
        translateJob = viewModelScope.launch {
            _isTranslating.value = true
            _errorMessage.value = null
            val res = translateRepository.translate(
                rawQuery = clean,
                source = sourceLang.value,
                target = targetLang.value,
                preferOnline = preferOnline,
            )
            _isTranslating.value = false
            res.onSuccess { result ->
                _activeResult.value = result
            }.onFailure { err ->
                _errorMessage.value = err.message ?: "Translation unavailable"
            }
        }
    }

    fun showHistoryItem(item: TranslationHistoryEntity) {
        _errorMessage.value = null
        _activeResult.value = TranslationResult(
            historyId = item.id,
            sourceLang = TranslateLanguage.fromCode(item.sourceLang),
            targetLang = TranslateLanguage.fromCode(item.targetLang),
            sourceText = item.sourceText,
            translatedText = item.translatedText,
            bilingualDetails = item.bilingualDetails,
            detectedLangCode = item.detectedLang,
            sourceTag = item.sourceTag,
            isOffline = item.sourceTag != "Online",
            isSaved = item.saved,
        )
    }

    fun toggleActiveSaved() {
        val current = _activeResult.value ?: return
        if (current.historyId <= 0L) return
        viewModelScope.launch {
            val next = translateRepository.toggleSaved(current.historyId, current.isSaved)
            _activeResult.value = current.copy(isSaved = next)
        }
    }

    fun toggleHistoryItemSaved(item: TranslationHistoryEntity) {
        viewModelScope.launch {
            val next = translateRepository.toggleSaved(item.id, item.saved)
            val current = _activeResult.value
            if (current != null && current.historyId == item.id) {
                _activeResult.value = current.copy(isSaved = next)
            }
        }
    }

    fun clearUnsavedHistory() {
        viewModelScope.launch {
            translateRepository.clearUnsavedHistory()
        }
    }
}

class TranslateScreen(
    sealedActivity: SealedLightActivity,
    private val dictionaryRepository: DictionaryRepository,
    private val translateRepository: TranslateRepository,
) : LightScreen<Unit, TranslateViewModel>(sealedActivity) {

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

    override val viewModelClass: Class<TranslateViewModel>
        get() = TranslateViewModel::class.java

    override fun createViewModel() = TranslateViewModel(translateRepository)

    private fun openTranslateInput(initialText: String = "") {
        val src = viewModel.sourceLang.value
        val tgt = viewModel.targetLang.value
        val title = "Translate (${src.shortCode} → ${tgt.shortCode})"
        if (lightContext.textEntry.isKeyboardAvailable != false) {
            val request = TextEntryRequest(
                title = title,
                mode = TextEntryMode.Multi,
                actions = listOf(
                    TextEntryAction(
                        TextEntryProtocol.ACTION_ID_CANCEL,
                        TextEntryPosition.TopLeft,
                        TextEntryAction.Content.Icon(TextEntryIcon.Back),
                        "Back",
                    ),
                    TextEntryAction(
                        "done",
                        TextEntryPosition.BottomCenter,
                        TextEntryAction.Content.Text("Done"),
                        "Done",
                    ),
                ),
                returnActionId = null,
                options = mapOf(TextEntryProtocol.OPTION_AUTO_CAPITALIZE to "true"),
            )
            viewModel.viewModelScope.launch {
                try {
                    val result = lightContext.textEntry.enterText(initialText, request)
                    if (result != null && result.actionId == "done") {
                        val query = result.text.trim()
                        if (query.isNotBlank()) {
                            viewModel.translate(query)
                        }
                    }
                } catch (_: ActivityNotFoundException) {
                    openFallbackTranslateInput(title, initialText)
                }
            }
            return
        }
        openFallbackTranslateInput(title, initialText)
    }

    private fun openFallbackTranslateInput(title: String, initialText: String) {
        editText(
            title = title,
            text = initialText,
            singleLine = false,
            autoCapitalize = true,
            submitLabel = "Done",
        ) { result ->
            if (result is LightTextEditResult.Submitted) {
                val query = result.text.trim()
                if (query.isNotBlank()) {
                    Handler(Looper.getMainLooper()).post {
                        viewModel.translate(query)
                    }
                }
            }
        }
    }

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val sourceLang by viewModel.sourceLang.collectAsState()
        val targetLang by viewModel.targetLang.collectAsState()
        val packStatuses by viewModel.packStatuses.collectAsState()
        val activeResult by viewModel.activeResult.collectAsState()
        val isTranslating by viewModel.isTranslating.collectAsState()
        val errorMessage by viewModel.errorMessage.collectAsState()
        val recentTranslations by viewModel.recentTranslations.collectAsState()
        val savedTranslations by viewModel.savedTranslations.collectAsState()

        val pairForeignLang = remember(sourceLang, targetLang) {
            when {
                sourceLang == TranslateLanguage.ENGLISH && targetLang.hasOfflinePack -> targetLang
                targetLang == TranslateLanguage.ENGLISH && sourceLang.hasOfflinePack -> sourceLang
                else -> null
            }
        }
        val pairOfflineReady = pairForeignLang != null && packStatuses[pairForeignLang.code]?.isInstalled == true
        val pairDownloading = pairForeignLang?.let { packStatuses[it.code]?.progressMessage }

        val unsavedRecents = remember(recentTranslations) {
            recentTranslations.filter { !it.saved }
        }

        val wheelModeActive by WheelModeSession.active.collectAsState()
        var wheelIndex by remember { mutableIntStateOf(0) }

        LaunchedEffect(wheelModeActive) {
            wheelBridge.captureTurns = wheelModeActive
        }

        val wheelItems = remember(sourceLang, targetLang, pairOfflineReady, activeResult, savedTranslations, unsavedRecents) {
            buildList {
                add(WheelDialItem("input", "Type or Dictate…", "${sourceLang.displayName} → ${targetLang.displayName}"))
                add(WheelDialItem("swap", "Swap Languages", "${sourceLang.shortCode} ⇄ ${targetLang.shortCode}"))
                add(WheelDialItem("pick_src", "From: ${sourceLang.displayName}", "Choose source language", sourceLang.shortCode))
                add(WheelDialItem("pick_tgt", "To: ${targetLang.displayName}", "Choose target language", targetLang.shortCode))
                add(
                    WheelDialItem(
                        "packs",
                        "Offline Language Packs",
                        if (pairOfflineReady) "Offline words ready" else "Download dual-language dictionaries",
                    ),
                )
                if (activeResult != null) {
                    add(
                        WheelDialItem(
                            "save_active",
                            if (activeResult!!.isSaved) "Remove Saved Phrase" else "Save Phrase",
                            activeResult!!.translatedText.take(36),
                        ),
                    )
                }
                savedTranslations.take(6).forEach { item ->
                    add(WheelDialItem("hist_${item.id}", item.sourceText.take(32), item.translatedText.take(36), "★"))
                }
                unsavedRecents.take(6).forEach { item ->
                    add(WheelDialItem("hist_${item.id}", item.sourceText.take(32), item.translatedText.take(36), "→"))
                }
            }
        }

        fun activateWheelItem(item: WheelDialItem) {
            when {
                item.id == "input" -> openTranslateInput()
                item.id == "swap" -> viewModel.swapLanguages()
                item.id == "pick_src" -> navigateTo(screenFactory = { act ->
                    LanguagePacksScreen(act, translateRepository, LanguageScreenMode.PICK_SOURCE)
                })
                item.id == "pick_tgt" -> navigateTo(screenFactory = { act ->
                    LanguagePacksScreen(act, translateRepository, LanguageScreenMode.PICK_TARGET)
                })
                item.id == "packs" -> navigateTo(screenFactory = { act ->
                    LanguagePacksScreen(act, translateRepository, LanguageScreenMode.PACKS)
                })
                item.id == "save_active" -> viewModel.toggleActiveSaved()
                item.id.startsWith("hist_") -> {
                    val id = item.id.removePrefix("hist_").toLongOrNull() ?: return
                    val found = (savedTranslations + recentTranslations).firstOrNull { it.id == id } ?: return
                    viewModel.showHistoryItem(found)
                }
            }
        }

        WheelGestureEffect(
            bridge = wheelBridge,
            onTurnUp = {
                if (wheelModeActive && wheelItems.isNotEmpty()) {
                    wheelIndex = (wheelIndex - 1).coerceAtLeast(0)
                }
            },
            onTurnDown = {
                if (wheelModeActive && wheelItems.isNotEmpty()) {
                    wheelIndex = (wheelIndex + 1).coerceAtMost(wheelItems.lastIndex)
                }
            },
            onSingleClick = {
                if (wheelModeActive && wheelItems.isNotEmpty()) {
                    activateWheelItem(wheelItems[wheelIndex.coerceIn(0, wheelItems.lastIndex)])
                }
            },
            onDoubleClick = {
                if (WheelModeSession.toggle()) {
                    wheelIndex = 0
                }
            },
        )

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
                            contentDescription = "Back",
                            onClick = { goBack() },
                        ),
                        center = LightTopBarCenter.Text("Translate"),
                        rightButton = LightBarButton.Text(
                            text = "Packs",
                            contentDescription = "Offline language packs",
                            onClick = {
                                navigateTo(screenFactory = { act ->
                                    LanguagePacksScreen(act, translateRepository, LanguageScreenMode.PACKS)
                                })
                            },
                        ),
                        modifier = Modifier.padding(bottom = 0.25f.gridUnitsAsDp()),
                    )

                    LightScrollView(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(start = 1.5f.gridUnitsAsDp())
                    ) {
                        Spacer(modifier = Modifier.height(4.dp))

                        // Compact Language Pair Bar: [ English ]  ⇄  [ German ]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 1.5f.gridUnitsAsDp()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .lightClickable {
                                        navigateTo(screenFactory = { act ->
                                            LanguagePacksScreen(act, translateRepository, LanguageScreenMode.PICK_SOURCE)
                                        })
                                    }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                LightText(
                                    text = "${sourceLang.displayName} ▾",
                                    variant = LightTextVariant.Paragraph,
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .lightClickable { viewModel.swapLanguages() }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                LightText(
                                    text = "⇄",
                                    variant = LightTextVariant.Subheading,
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .lightClickable {
                                        navigateTo(screenFactory = { act ->
                                            LanguagePacksScreen(act, translateRepository, LanguageScreenMode.PICK_TARGET)
                                        })
                                    }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.CenterEnd,
                            ) {
                                LightText(
                                    text = "${targetLang.displayName} ▾",
                                    variant = LightTextVariant.Paragraph,
                                )
                            }
                        }

                        // Quiet 1-line capability status
                        val statusCaption = when {
                            pairDownloading != null -> pairDownloading
                            pairOfflineReady -> "Offline words ready · Online sentences"
                            pairForeignLang != null -> "Online · Tap Packs for offline ${pairForeignLang.displayName} words"
                            else -> "Online translation"
                        }
                        LightText(
                            text = statusCaption,
                            variant = LightTextVariant.Fine,
                            modifier = Modifier.padding(end = 1.5f.gridUnitsAsDp(), bottom = 10.dp),
                        )

                        // Multi-line sentence input box — opens native LightOS keyboard (with built-in voice-to-text mic)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 1.5f.gridUnitsAsDp())
                                .heightIn(min = 76.dp)
                                .border(
                                    width = 1.dp,
                                    color = LightThemeTokens.colors.content.copy(alpha = 0.45f),
                                    shape = RoundedCornerShape(4.dp),
                                )
                                .lightClickable { openTranslateInput() }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            contentAlignment = Alignment.TopStart,
                        ) {
                            LightText(
                                text = "Type or dictate a word or sentence…",
                                variant = LightTextVariant.Detail,
                                lighten = true,
                                maxLines = 3,
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        // Active Result / Loading / Error
                        if (isTranslating) {
                            LightText(
                                text = "Translating…",
                                variant = LightTextVariant.Paragraph,
                                modifier = Modifier.padding(end = 1.5f.gridUnitsAsDp(), bottom = 14.dp),
                            )
                        } else if (errorMessage != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = 1.5f.gridUnitsAsDp(), bottom = 14.dp)
                            ) {
                                LightText(
                                    text = errorMessage ?: "",
                                    variant = LightTextVariant.Detail,
                                )
                            }
                        } else if (activeResult != null) {
                            val res = activeResult!!
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = 1.5f.gridUnitsAsDp(), bottom = 18.dp)
                            ) {
                                // Original text
                                LightText(
                                    text = "${res.sourceLang.shortCode} · ${res.sourceText}",
                                    variant = LightTextVariant.Detail,
                                    modifier = Modifier.lightClickable {
                                        openTranslateInput(res.sourceText)
                                    },
                                )

                                Spacer(modifier = Modifier.height(8.dp))

                                HorizontalDivider(
                                    color = LightThemeTokens.colors.content.copy(alpha = 0.25f),
                                    thickness = 0.75.dp,
                                )

                                Spacer(modifier = Modifier.height(10.dp))

                                // Translated text — big, crisp, readable across a counter
                                val resultVariant = if (res.translatedText.length <= 28) {
                                    LightTextVariant.Heading
                                } else {
                                    LightTextVariant.Subheading
                                }
                                LightText(
                                    text = res.translatedText,
                                    variant = resultVariant,
                                )

                                // Bilingual dictionary breakdown (noun/verb/gender/alternatives)
                                if (res.bilingualDetails.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    LightText(
                                        text = res.bilingualDetails,
                                        variant = LightTextVariant.Detail,
                                    )
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                // Subtle action bar: source tag + Save + Online/Define shortcuts
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    LightText(
                                        text = "${res.targetLang.shortCode} · ${res.sourceTag}",
                                        variant = LightTextVariant.Fine,
                                    )

                                    Spacer(modifier = Modifier.weight(1f))

                                    if (res.isOffline && TranslationService.isSingleWordQuery(res.sourceText)) {
                                        LightText(
                                            text = "More online",
                                            variant = LightTextVariant.Detail,
                                            modifier = Modifier.lightClickable {
                                                viewModel.translate(res.sourceText, preferOnline = true)
                                            },
                                        )
                                    }

                                    // If either side is a single English word, offer 1-tap English definition!
                                    val englishWord = extractSingleEnglishWord(res)
                                    if (englishWord != null) {
                                        LightText(
                                            text = "Define",
                                            variant = LightTextVariant.Detail,
                                            modifier = Modifier.lightClickable {
                                                navigateTo(screenFactory = { act ->
                                                    WordDetailScreen(act, englishWord, dictionaryRepository)
                                                })
                                            },
                                        )
                                    }

                                    LightText(
                                        text = if (res.isSaved) "★ Saved" else "☆ Save",
                                        variant = LightTextVariant.Detail,
                                        modifier = Modifier.lightClickable {
                                            viewModel.toggleActiveSaved()
                                        },
                                    )
                                }
                            }
                        }

                        // Saved Phrases (offline travel phrasebook)
                        if (savedTranslations.isNotEmpty()) {
                            LightText(
                                text = "SAVED PHRASES",
                                variant = LightTextVariant.Detail,
                                modifier = Modifier.padding(end = 1.5f.gridUnitsAsDp()),
                            )
                            Spacer(modifier = Modifier.height(6.dp))

                            savedTranslations.forEach { item ->
                                TranslationHistoryRow(
                                    item = item,
                                    onClick = { viewModel.showHistoryItem(item) },
                                    onToggleSave = { viewModel.toggleHistoryItemSaved(item) },
                                    modifier = Modifier.padding(end = 1.5f.gridUnitsAsDp()),
                                )
                            }

                            Spacer(modifier = Modifier.height(14.dp))
                        }

                        // Recent Translations
                        if (unsavedRecents.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = 1.5f.gridUnitsAsDp()),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LightText("RECENT", variant = LightTextVariant.Detail)
                                Spacer(modifier = Modifier.weight(1f))
                                LightText(
                                    text = "Clear",
                                    variant = LightTextVariant.Detail,
                                    modifier = Modifier.lightClickable {
                                        viewModel.clearUnsavedHistory()
                                    },
                                )
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            unsavedRecents.forEach { item ->
                                TranslationHistoryRow(
                                    item = item,
                                    onClick = { viewModel.showHistoryItem(item) },
                                    onToggleSave = { viewModel.toggleHistoryItemSaved(item) },
                                    modifier = Modifier.padding(end = 1.5f.gridUnitsAsDp()),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))
                    }
                }

                if (wheelModeActive) {
                    WheelModeScaffold(
                        title = "Translate (${sourceLang.shortCode} ⇄ ${targetLang.shortCode})",
                        stepHint = "WHEEL MODE · 2× TO EXIT",
                        items = wheelItems,
                        selectedIndex = wheelIndex,
                        onSelectIndex = { wheelIndex = it },
                        onActivate = { activateWheelItem(it) },
                        onBack = { goBack() },
                        onExit = { WheelModeSession.set(false) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TranslationHistoryRow(
    item: TranslationHistoryEntity,
    onClick: () -> Unit,
    onToggleSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .lightClickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            LightText(
                text = item.sourceText,
                variant = LightTextVariant.Paragraph,
            )
            Spacer(modifier = Modifier.height(2.dp))
            LightText(
                text = "${item.sourceLang.uppercase()}→${item.targetLang.uppercase()} · ${item.translatedText}",
                variant = LightTextVariant.Detail,
            )
        }
        Spacer(modifier = Modifier.padding(horizontal = 6.dp))
        LightText(
            text = if (item.saved) "★" else "☆",
            variant = LightTextVariant.Detail,
            modifier = Modifier
                .lightClickable(onClick = onToggleSave)
                .padding(horizontal = 4.dp, vertical = 4.dp),
        )
    }
}

private fun extractSingleEnglishWord(res: TranslationResult): String? {
    val candidate = when {
        res.targetLang == TranslateLanguage.ENGLISH -> res.translatedText
        res.sourceLang == TranslateLanguage.ENGLISH -> res.sourceText
        else -> return null
    }.trim()
    if (candidate.isBlank() || candidate.contains(' ') || candidate.length > 30) return null
    val cleaned = candidate.trim('.', ',', ';', '!', '?', '"', '\'')
    return if (cleaned.length >= 2 && cleaned.all { it in 'a'..'z' || it in 'A'..'Z' || it == '-' }) {
        cleaned.lowercase()
    } else {
        null
    }
}
