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
import com.thelightphone.dictionary.data.OfflinePackStatus
import com.thelightphone.dictionary.data.TranslateLanguage
import com.thelightphone.dictionary.data.TranslateRepository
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
import kotlinx.coroutines.launch

enum class LanguageScreenMode {
    PACKS,
    PICK_SOURCE,
    PICK_TARGET,
}

class LanguagePacksViewModel(
    private val translateRepository: TranslateRepository,
) : LightViewModel<Unit>() {

    val sourceLang = translateRepository.sourceLang
    val targetLang = translateRepository.targetLang
    val packStatuses = translateRepository.packStatuses

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        super.onScreenShow(screen)
        viewModelScope.launch {
            translateRepository.refreshPackStatuses()
        }
    }

    fun selectLanguage(mode: LanguageScreenMode, lang: TranslateLanguage) {
        when (mode) {
            LanguageScreenMode.PICK_SOURCE -> translateRepository.setLanguages(lang, targetLang.value)
            LanguageScreenMode.PICK_TARGET -> translateRepository.setLanguages(sourceLang.value, lang)
            LanguageScreenMode.PACKS -> Unit
        }
    }

    fun downloadPack(lang: TranslateLanguage) {
        translateRepository.startDownloadPack(lang)
    }

    fun cancelDownload(lang: TranslateLanguage) {
        translateRepository.cancelDownloadPack(lang)
    }

    fun removePack(lang: TranslateLanguage) {
        viewModelScope.launch {
            translateRepository.removeOfflinePack(lang)
        }
    }
}

class LanguagePacksScreen(
    sealedActivity: SealedLightActivity,
    private val translateRepository: TranslateRepository,
    private val mode: LanguageScreenMode = LanguageScreenMode.PACKS,
) : LightScreen<Unit, LanguagePacksViewModel>(sealedActivity) {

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

    override val viewModelClass: Class<LanguagePacksViewModel>
        get() = LanguagePacksViewModel::class.java

    override fun createViewModel() = LanguagePacksViewModel(translateRepository)

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val sourceLang by viewModel.sourceLang.collectAsState()
        val targetLang by viewModel.targetLang.collectAsState()
        val packStatuses by viewModel.packStatuses.collectAsState()

        val activeForeign = remember(sourceLang, targetLang) {
            when {
                targetLang != TranslateLanguage.ENGLISH -> targetLang
                sourceLang != TranslateLanguage.ENGLISH -> sourceLang
                else -> null
            }
        }

        val orderedPacks = remember(activeForeign, packStatuses) {
            TranslateLanguage.downloadablePacks.sortedWith(
                compareByDescending<TranslateLanguage> { it == activeForeign }
                    .thenByDescending { packStatuses[it.code]?.isInstalled == true }
            )
        }

        val orderedLanguages = remember(sourceLang, targetLang, packStatuses) {
            TranslateLanguage.entries.sortedWith(
                compareByDescending<TranslateLanguage> { it == TranslateLanguage.ENGLISH }
                    .thenByDescending { it == sourceLang || it == targetLang }
                    .thenByDescending { packStatuses[it.code]?.isInstalled == true }
            )
        }

        val wheelModeActive by WheelModeSession.active.collectAsState()
        var wheelIndex by remember { mutableIntStateOf(0) }

        LaunchedEffect(wheelModeActive) {
            wheelBridge.captureTurns = wheelModeActive
        }

        val wheelItems = remember(mode, orderedPacks, orderedLanguages, packStatuses, sourceLang, targetLang) {
            when (mode) {
                LanguageScreenMode.PACKS -> orderedPacks.map { lang ->
                    val status = packStatuses[lang.code]
                    val subtitle = formatPackSubtitle(lang, status)
                    val trailing = when {
                        status?.progressMessage != null -> "Cancel"
                        status?.isInstalled == true -> "Remove"
                        else -> "Get"
                    }
                    WheelDialItem(lang.code, "${lang.displayName} ↔ English", subtitle, trailing)
                }
                LanguageScreenMode.PICK_SOURCE,
                LanguageScreenMode.PICK_TARGET -> orderedLanguages.map { lang ->
                    val isSelected = (mode == LanguageScreenMode.PICK_SOURCE && lang == sourceLang) ||
                        (mode == LanguageScreenMode.PICK_TARGET && lang == targetLang)
                    val offlineReady = lang == TranslateLanguage.ENGLISH || packStatuses[lang.code]?.isInstalled == true
                    val sub = buildString {
                        append(lang.nativeName)
                        if (offlineReady && lang != TranslateLanguage.ENGLISH) append(" · Offline ready")
                    }
                    WheelDialItem(
                        id = lang.code,
                        title = lang.displayName,
                        subtitle = sub,
                        trailing = if (isSelected) "✓" else lang.shortCode,
                    )
                }
            }
        }

        fun activateWheelItem(item: WheelDialItem) {
            val lang = TranslateLanguage.findByCodeOrNull(item.id) ?: return
            if (mode == LanguageScreenMode.PACKS) {
                val status = packStatuses[lang.code]
                when {
                    status?.progressMessage != null -> viewModel.cancelDownload(lang)
                    status?.isInstalled == true -> viewModel.removePack(lang)
                    else -> viewModel.downloadPack(lang)
                }
            } else {
                viewModel.selectLanguage(mode, lang)
                goBack()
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

        val topBarTitle = when (mode) {
            LanguageScreenMode.PACKS -> "Language Packs"
            LanguageScreenMode.PICK_SOURCE -> "Translate From"
            LanguageScreenMode.PICK_TARGET -> "Translate To"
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
                            contentDescription = "Back",
                            onClick = { goBack() },
                        ),
                        center = LightTopBarCenter.Text(topBarTitle),
                        modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp()),
                    )

                    LightScrollView(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(start = 1.5f.gridUnitsAsDp())
                    ) {
                        Spacer(modifier = Modifier.height(6.dp))

                        if (mode == LanguageScreenMode.PACKS) {
                            LightText(
                                text = "Download dual-language dictionaries for instant offline word lookup in both directions. Sentences translate online.",
                                variant = LightTextVariant.Fine,
                                modifier = Modifier.padding(end = 1.5f.gridUnitsAsDp(), bottom = 12.dp),
                            )

                            orderedPacks.forEachIndexed { idx, lang ->
                                val status = packStatuses[lang.code]
                                val isDownloading = status?.progressMessage != null
                                val isInstalled = status?.isInstalled == true

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(end = 1.5f.gridUnitsAsDp())
                                        .lightClickable {
                                            when {
                                                isDownloading -> viewModel.cancelDownload(lang)
                                                isInstalled -> viewModel.removePack(lang)
                                                else -> viewModel.downloadPack(lang)
                                            }
                                        }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        LightText(
                                            text = "${lang.displayName} ↔ English",
                                            variant = LightTextVariant.Paragraph,
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        LightText(
                                            text = formatPackSubtitle(lang, status),
                                            variant = LightTextVariant.Detail,
                                        )
                                    }

                                    Spacer(modifier = Modifier.padding(horizontal = 6.dp))

                                    LightText(
                                        text = when {
                                            isDownloading -> "Cancel"
                                            isInstalled -> "Remove"
                                            else -> "Download"
                                        },
                                        variant = LightTextVariant.Detail,
                                    )
                                }

                                if (idx < orderedPacks.lastIndex) {
                                    HorizontalDivider(
                                        color = LightThemeTokens.colors.content.copy(alpha = 0.16f),
                                        thickness = 0.5.dp,
                                        modifier = Modifier.padding(end = 1.5f.gridUnitsAsDp()),
                                    )
                                }
                            }
                        } else {
                            orderedLanguages.forEachIndexed { idx, lang ->
                                val isSelected = (mode == LanguageScreenMode.PICK_SOURCE && lang == sourceLang) ||
                                    (mode == LanguageScreenMode.PICK_TARGET && lang == targetLang)
                                val isInstalled = packStatuses[lang.code]?.isInstalled == true

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(end = 1.5f.gridUnitsAsDp())
                                        .lightClickable {
                                            viewModel.selectLanguage(mode, lang)
                                            goBack()
                                        }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        LightText(
                                            text = lang.displayName,
                                            variant = LightTextVariant.Paragraph,
                                        )
                                        val sub = buildString {
                                            if (lang.nativeName != lang.displayName) {
                                                append(lang.nativeName)
                                            }
                                            if (isInstalled) {
                                                if (isNotEmpty()) append(" · ")
                                                append("Offline ready")
                                            }
                                        }
                                        if (sub.isNotBlank()) {
                                            Spacer(modifier = Modifier.height(2.dp))
                                            LightText(
                                                text = sub,
                                                variant = LightTextVariant.Detail,
                                            )
                                        }
                                    }

                                    LightText(
                                        text = if (isSelected) "✓" else lang.shortCode,
                                        variant = LightTextVariant.Detail,
                                    )
                                }

                                if (idx < orderedLanguages.lastIndex) {
                                    HorizontalDivider(
                                        color = LightThemeTokens.colors.content.copy(alpha = 0.16f),
                                        thickness = 0.5.dp,
                                        modifier = Modifier.padding(end = 1.5f.gridUnitsAsDp()),
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))
                    }
                }

                if (wheelModeActive) {
                    WheelModeScaffold(
                        title = topBarTitle,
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

private fun formatPackSubtitle(lang: TranslateLanguage, status: OfflinePackStatus?): String {
    val progress = status?.progressMessage
    if (!progress.isNullOrBlank()) return progress
    if (status?.isInstalled == true) {
        val total = status.totalCount
        val countLabel = if (total >= 1000) "${total / 1000}k entries" else "$total entries"
        return "${lang.nativeName} · Installed ($countLabel)"
    }
    return "${lang.nativeName} · ${lang.approxSizeLabel}"
}
