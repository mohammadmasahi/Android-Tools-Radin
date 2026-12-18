package io.disconnected.keyboard

import android.content.ClipboardManager
import android.content.SharedPreferences
import android.content.res.Configuration
import android.icu.text.BreakIterator
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors

class DisconnectedIme : InputMethodService() {
    private enum class Shift { OFF, ONCE, LOCKED }

    private lateinit var preferences: Preferences
    private lateinit var haptics: KeyHaptics
    private var style = Appearance()
    private var options = Options()
    private var language = Language.FA
    private var page = Page.LETTERS
    private var shift = Shift.OFF
    private var lastShiftTap = 0L
    private var keyboard: KeyboardView? = null
    private var editor: EditorInfo? = null
    private var composing = ""
    private var selectionStart = -1
    private var selectionEnd = -1
    private var dictionary: Suggestions? = null
    private var dictionaryLoading = false
    private var dictionariesUnavailable = false
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val graphemes = BreakIterator.getCharacterInstance(Locale.ROOT)

    private val reload = Runnable {
        style = preferences.appearance()
        options = preferences.options()
        if (!suggestionsAllowed()) finishComposition()
        if ((page == Page.EMOJI && !options.emoji) || (page == Page.NUMPAD && !options.numpad)) {
            page = initialPage()
        }
        prepareDictionary()
        render()
    }
    private val preferenceObserver = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != "typing_language") {
            main.removeCallbacks(reload)
            main.post(reload)
        }
    }

    override fun onCreate() {
        super.onCreate()
        preferences = Preferences(this)
        haptics = KeyHaptics(this)
        style = preferences.appearance()
        options = preferences.options()
        language = preferences.language()
        preferences.storage.registerOnSharedPreferenceChangeListener(preferenceObserver)
    }

    override fun onDestroy() {
        preferences.storage.unregisterOnSharedPreferenceChangeListener(preferenceObserver)
        worker.shutdownNow()
        main.removeCallbacksAndMessages(null)
        keyboard = null
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        return KeyboardView(
            this,
            onKey = ::handle,
            onLongKey = ::handleLongPress,
            onPress = { duration -> haptics.tick(options, duration) },
            onPaste = ::paste,
            onSuggestion = ::applySuggestion
        ).also {
            keyboard = it
            render()
        }
    }

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        super.onStartInput(info, restarting)
        editor = info
        composing = ""
        selectionStart = info?.initialSelStart ?: -1
        selectionEnd = info?.initialSelEnd ?: -1
        page = initialPage()
        shift = Shift.OFF
        lastShiftTap = 0
        updateAutomaticShift()
        prepareDictionary()
        render()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        @Suppress("DEPRECATION")
        window?.window?.apply {
            navigationBarColor = style.surface
            decorView.systemUiVisibility = decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        }
        render()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        finishComposition()
        super.onFinishInputView(finishingInput)
    }

    override fun onFinishInput() {
        finishComposition()
        editor = null
        selectionStart = -1
        selectionEnd = -1
        super.onFinishInput()
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        render()
    }

    override fun onCurrentInputMethodSubtypeChanged(subtype: InputMethodSubtype?) {
        super.onCurrentInputMethodSubtypeChanged(subtype)
        val tag = subtype?.languageTag.orEmpty()
        if (tag.startsWith("fa")) switchLanguage(Language.FA)
        if (tag.startsWith("en")) switchLanguage(Language.EN)
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        selectionStart = newSelStart
        selectionEnd = newSelEnd
        if (composing.isNotEmpty() &&
            (newSelStart != newSelEnd || candidatesEnd != newSelEnd || candidatesStart < 0)
        ) {
            finishComposition()
        }
    }

    private fun render() {
        val view = keyboard ?: return
        val rows = preferences.rows(language, page).let { keys ->
            if (numericField()) keys.map { row -> row.map { key -> key.copy(value = numericText(key.value)) } }
            else keys
        }
        view.bind(style, options, language, rows, enterIcon(), pasteAllowed = editor != null)
        updateShiftView()
        updateSuggestions()
    }

    private fun prepareDictionary() {
        if (!suggestionsAllowed() || dictionary != null || dictionaryLoading || dictionariesUnavailable) return
        dictionaryLoading = true
        worker.execute {
            val result = try {
                Suggestions.load(assets)
            } catch (_: IOException) {
                null
            }
            main.post {
                dictionaryLoading = false
                dictionary = result
                dictionariesUnavailable = result == null
                updateSuggestions()
            }
        }
    }

    private fun handle(key: KeySpec) {
        when (key.action) {
            KeyAction.TEXT -> type(key.output(language, page == Page.LETTERS && shift != Shift.OFF))
            KeyAction.SHIFT -> toggleShift()
            KeyAction.BACKSPACE -> backspace()
            KeyAction.ENTER -> enter()
            KeyAction.LANGUAGE -> switchLanguage(language.other())
            KeyAction.SPACE -> type(" ")
            KeyAction.ZWNJ -> type("\u200C")
            KeyAction.LETTERS -> changePage(Page.LETTERS)
            KeyAction.SYMBOLS -> changePage(Page.SYMBOLS)
            KeyAction.MORE -> changePage(Page.MORE)
            KeyAction.NUMPAD -> if (options.numpad) changePage(Page.NUMPAD)
            KeyAction.EMOJI -> if (options.emoji && !numericField()) changePage(Page.EMOJI)
        }
    }

    private fun handleLongPress(key: KeySpec): Boolean = when (key.action) {
        KeyAction.SYMBOLS -> options.numpad.also { if (it) changePage(Page.NUMPAD) }
        KeyAction.SPACE -> (options.emoji && !numericField()).also { if (it) changePage(Page.EMOJI) }
        KeyAction.LANGUAGE -> {
            getSystemService(InputMethodManager::class.java).showInputMethodPicker()
            true
        }
        else -> false
    }

    private fun switchLanguage(next: Language) {
        if (next == language) return
        finishComposition()
        language = next
        preferences.saveLanguage(next)
        shift = Shift.OFF
        lastShiftTap = 0
        updateAutomaticShift()
        render()
    }

    private fun changePage(next: Page) {
        if (next == page) return
        finishComposition()
        page = next
        if (page == Page.LETTERS) updateAutomaticShift()
        render()
    }

    private fun toggleShift() {
        val now = SystemClock.uptimeMillis()
        shift = when {
            shift == Shift.LOCKED -> Shift.OFF
            lastShiftTap > 0 && now - lastShiftTap < 360 -> Shift.LOCKED
            shift == Shift.ONCE -> Shift.OFF
            else -> Shift.ONCE
        }
        lastShiftTap = if (shift == Shift.LOCKED) 0 else now
        updateShiftView()
    }

    private fun updateAutomaticShift() {
        val inputType = editor?.inputType ?: return
        if (language == Language.EN && page == Page.LETTERS && shift != Shift.LOCKED &&
            inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT && !sensitive()
        ) {
            val caps = currentInputConnection?.getCursorCapsMode(inputType) ?: 0
            shift = if (caps == 0) Shift.OFF else Shift.ONCE
        }
        updateShiftView()
    }

    private fun updateShiftView() {
        keyboard?.showShift(page == Page.LETTERS && shift != Shift.OFF, shift == Shift.LOCKED)
    }

    private fun type(value: String) {
        if (value.isEmpty()) return
        val connection = currentInputConnection ?: return
        val text = if (numericField()) numericText(value) else value
        val compose = suggestionsAllowed() && (text != "\u200C" || composing.isNotEmpty()) &&
            Suggestions.accepts(language, text) && composing.length + text.length <= 48
        if (compose && connection.setComposingText(composing + text, 1)) {
            composing += text
            updateSuggestions()
        } else {
            finishComposition()
            commit(connection, text)
        }

        clearSelection()
        lastShiftTap = 0
        if (shift == Shift.ONCE && text.any { !it.isWhitespace() }) {
            shift = Shift.OFF
            updateShiftView()
        } else if (!compose) {
            updateAutomaticShift()
        }
    }

    private fun backspace() {
        val connection = currentInputConnection ?: return
        if (composing.isNotEmpty()) {
            val remainder = composing.substring(0, lastCharacterStart(composing))
            if (connection.setComposingText(remainder, 1)) {
                composing = remainder
                if (remainder.isEmpty()) connection.finishComposingText()
                updateSuggestions()
                if (remainder.isEmpty()) updateAutomaticShift()
                return
            }
            finishComposition()
        }

        if (selectionStart >= 0 && selectionStart != selectionEnd) {
            if (!connection.commitText("", 1)) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            clearSelection()
        } else if (sensitive() || editor?.inputType == InputType.TYPE_NULL) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        } else {
            val text = connection.getTextBeforeCursor(64, 0)?.toString()
            if (!text.isNullOrEmpty()) {
                if (!connection.deleteSurroundingText(text.length - lastCharacterStart(text), 0)) {
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                }
            } else if (!connection.deleteSurroundingTextInCodePoints(1, 0)) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            }
        }
        updateAutomaticShift()
    }

    private fun lastCharacterStart(text: String): Int {
        // A ZWNJ is typed by its own key and can be removed without deleting its preceding letter.
        if (text.endsWith('\u200C')) return text.length - 1
        graphemes.setText(text)
        val boundary = graphemes.preceding(text.length)
        graphemes.setText("")
        return boundary.coerceAtLeast(0)
    }

    private fun enter() {
        val info = editor ?: return
        val connection = currentInputConnection ?: return
        finishComposition()
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0) {
            if (info.actionLabel != null && connection.performEditorAction(info.actionId)) return
            if (sendDefaultEditorAction(true)) return
        }
        if (info.inputType == InputType.TYPE_NULL) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        else commit(connection, "\n")
        clearSelection()
        updateAutomaticShift()
    }

    private fun enterIcon(): EnterIcon {
        val info = editor ?: return EnterIcon.RETURN
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return EnterIcon.RETURN
        return when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_NEXT -> EnterIcon.NEXT
            EditorInfo.IME_ACTION_GO -> EnterIcon.GO
            EditorInfo.IME_ACTION_SEARCH -> EnterIcon.SEARCH
            EditorInfo.IME_ACTION_SEND -> EnterIcon.SEND
            EditorInfo.IME_ACTION_DONE -> EnterIcon.DONE
            else -> if (info.actionLabel != null) EnterIcon.DONE else EnterIcon.RETURN
        }
    }

    private fun paste() {
        val connection = currentInputConnection ?: return
        val clip = try {
            getSystemService(ClipboardManager::class.java)?.primaryClip
        } catch (_: SecurityException) {
            null
        } ?: return
        if (clip.itemCount == 0) return
        val text = clip.getItemAt(0).text?.toString()?.takeIf { it.isNotEmpty() } ?: return
        finishComposition()
        commit(connection, text)
        clearSelection()
        updateAutomaticShift()
    }

    private fun applySuggestion(word: String) {
        if (!suggestionsAllowed() || composing.isEmpty()) return
        val connection = currentInputConnection ?: return
        if (connection.commitText(word, 1)) {
            composing = ""
            clearSelection()
            updateSuggestions()
            updateAutomaticShift()
        }
    }

    private fun finishComposition() {
        if (composing.isEmpty()) return
        composing = ""
        currentInputConnection?.finishComposingText()
        updateSuggestions()
    }

    private fun updateSuggestions() {
        val words = if (suggestionsAllowed() && composing.length >= 2)
            dictionary?.complete(language, composing).orEmpty() else emptyList()
        keyboard?.showSuggestions(words)
    }

    private fun commit(connection: InputConnection, text: String) {
        if (editor?.inputType != InputType.TYPE_NULL && connection.commitText(text, 1)) return
        if (text.length > 32) return
        val events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray())
        if (events != null) events.forEach { connection.sendKeyEvent(it) }
        else if (editor?.inputType == InputType.TYPE_NULL) connection.commitText(text, 1)
    }

    private fun clearSelection() {
        selectionStart = -1
        selectionEnd = -1
    }

    private fun initialPage() = if (numericField()) {
        if (options.numpad) Page.NUMPAD else Page.SYMBOLS
    } else Page.LETTERS

    private fun numericField(): Boolean = when ((editor?.inputType ?: 0) and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME -> true
        else -> false
    }

    private fun numericText(value: String): String = buildString(value.length) {
        value.forEach { character ->
            append(when (character) {
                in '۰'..'۹' -> '0' + (character - '۰')
                in '٠'..'٩' -> '0' + (character - '٠')
                '٫' -> '.'
                '٬' -> ','
                else -> character
            })
        }
    }

    private fun sensitive(): Boolean {
        val type = editor?.inputType ?: return true
        val variation = type and InputType.TYPE_MASK_VARIATION
        return when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            InputType.TYPE_CLASS_TEXT -> variation in passwordVariations
            else -> false
        } || ((editor?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
    }

    private fun suggestionsAllowed(): Boolean {
        val type = editor?.inputType ?: return false
        return options.suggestions && page == Page.LETTERS && !sensitive() &&
            type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
            type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0 &&
            type and InputType.TYPE_MASK_VARIATION !in completionExcludedVariations
    }

    private companion object {
        val passwordVariations = setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        )
        val completionExcludedVariations = setOf(
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_FILTER
        )
    }
}
