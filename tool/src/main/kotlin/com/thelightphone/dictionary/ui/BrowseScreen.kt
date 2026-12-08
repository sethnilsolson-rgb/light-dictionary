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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class BrowseViewModel(
    private val repository: DictionaryRepository,
) : LightViewModel<Unit>() {

    private val _words = MutableStateFlow<List<String>>(emptyList())
    val words: StateFlow<List<String>> = _words.asStateFlow()

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        super.onScreenShow(screen)
        viewModelScope.launch {
            _words.value = runCatching { repository.getAllKnownWordsAlphabetical() }
                .getOrDefault(emptyList())
        }
    }
}

class BrowseScreen(
    sealedActivity: SealedLightActivity,
    private val repository: DictionaryRepository,
) : LightScreen<Unit, BrowseViewModel>(sealedActivity) {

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

    override val viewModelClass: Class<BrowseViewModel>
        get() = BrowseViewModel::class.java

    override fun createViewModel() = BrowseViewModel(repository)

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val allWords by viewModel.words.collectAsState()

        val groupedWords = remember(allWords) {
            allWords.groupBy { it.firstOrNull()?.uppercaseChar() ?: '#' }
        }
        val letters = remember(groupedWords) { groupedWords.keys.sorted() }

        val wheelModeActive by WheelModeSession.active.collectAsState()
        var pickedLetter by remember { mutableStateOf<Char?>(null) }
        var wheelIndex by remember { mutableIntStateOf(0) }

        LaunchedEffect(wheelModeActive) {
            wheelBridge.captureTurns = wheelModeActive
        }

        val letterItems = remember(letters, groupedWords) {
            buildList {
                add(WheelDialItem("back_home", "‹ Back to Dictionary", "Return to main menu"))
                letters.forEach { ch ->
                    val count = groupedWords[ch]?.size ?: 0
                    add(
                        WheelDialItem(
                            id = "letter_$ch",
                            title = ch.toString(),
                            subtitle = "$count words",
                            trailing = "→",
                        ),
                    )
                }
            }
        }

        val wordsForPickedLetter = remember(pickedLetter, groupedWords) {
            pickedLetter?.let { groupedWords[it] } ?: emptyList()
        }
        val wordItems = remember(wordsForPickedLetter) {
            buildList {
                add(WheelDialItem("back_letters", "‹ All Letters (A–Z)", "Pick another letter"))
                wordsForPickedLetter.forEachIndexed { idx, w ->
                    add(WheelDialItem(id = "word_$idx", title = w, trailing = "→"))
                }
            }
        }

        val activeItems = if (pickedLetter == null) letterItems else wordItems

        fun activateItem(item: WheelDialItem) {
            if (pickedLetter == null) {
                if (item.id == "back_home") {
                    goBack()
                    return
                }
                val ch = item.id.removePrefix("letter_").firstOrNull() ?: return
                pickedLetter = ch
                wheelIndex = 1.coerceAtMost(wordItems.lastIndex.coerceAtLeast(0))
            } else {
                if (item.id == "back_letters") {
                    pickedLetter = null
                    wheelIndex = 0
                    return
                }
                val idx = item.id.removePrefix("word_").toIntOrNull()
                val word = idx?.let { wordsForPickedLetter.getOrNull(it) } ?: return
                // Stay in Wheel Mode when opening word!
                navigateTo(screenFactory = { act -> WordDetailScreen(act, word, repository) })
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
                    activateItem(activeItems[wheelIndex.coerceIn(0, activeItems.lastIndex)])
                }
            },
            onDoubleClick = {
                if (WheelModeSession.toggle()) {
                    pickedLetter = null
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
                            onClick = { goBack() },
                        ),
                        center = LightTopBarCenter.Text("Browse A–Z"),
                        modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp())
                    )

                    LightScrollView(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(start = 1.5f.gridUnitsAsDp())
                    ) {
                        Spacer(modifier = Modifier.height(6.dp))

                        groupedWords.forEach { (letter, wordsForLetter) ->
                            // Section header
                            LightText(
                                text = letter.toString(),
                                variant = LightTextVariant.Detail,
                                modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)
                            )

                            wordsForLetter.forEach { word ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(end = 1.5f.gridUnitsAsDp())
                                        .lightClickable {
                                            navigateTo(screenFactory = { act ->
                                                WordDetailScreen(act, word, repository)
                                            })
                                        }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    LightText(
                                        text = word,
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
                        title = pickedLetter?.let { "Words: $it" } ?: "Browse A–Z",
                        stepHint = if (pickedLetter == null) "STEP 1 · PICK LETTER" else "STEP 2 · PICK WORD",
                        items = activeItems,
                        selectedIndex = wheelIndex,
                        onSelectIndex = { wheelIndex = it },
                        onActivate = { activateItem(it) },
                        onBack = {
                            if (pickedLetter != null) {
                                pickedLetter = null
                                wheelIndex = 0
                            } else {
                                goBack()
                            }
                        },
                        onExit = { WheelModeSession.set(false) },
                    )
                }
            }
        }
    }
}
