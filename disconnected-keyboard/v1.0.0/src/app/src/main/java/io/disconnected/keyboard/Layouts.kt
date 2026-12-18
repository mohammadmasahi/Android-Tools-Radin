package io.disconnected.keyboard

import java.util.Locale

internal enum class Language(val label: String, val tag: String) {
    FA("فارسی", "fa-IR"),
    EN("English", "en-US");

    fun other() = if (this == FA) EN else FA
}

internal enum class Page(val label: String) {
    LETTERS("حروف"),
    SYMBOLS("اعداد و علائم"),
    MORE("علائم بیشتر"),
    NUMPAD("صفحه عددی"),
    EMOJI("ایموجی")
}

internal enum class KeyAction(val label: String) {
    TEXT("نویسه"),
    SHIFT("شیفت"),
    BACKSPACE("پاک‌کردن"),
    ENTER("ورود"),
    LANGUAGE("تغییر زبان"),
    SPACE("فاصله"),
    ZWNJ("نیم‌فاصله"),
    LETTERS("حروف"),
    SYMBOLS("اعداد و علائم"),
    MORE("علائم بیشتر"),
    NUMPAD("صفحه عددی"),
    EMOJI("ایموجی")
}

internal data class KeySpec(
    val id: String = "",
    val value: String = "",
    val action: KeyAction = KeyAction.TEXT,
    val weight: Float = 1f,
    val shiftedValue: String = "",
    val hapticMs: Int? = null
) {
    fun output(language: Language, shifted: Boolean): String {
        if (!shifted) return value
        if (shiftedValue.isNotEmpty()) return shiftedValue
        return if (language == Language.EN) value.uppercase(Locale.ROOT) else value
    }
}

internal typealias KeyRows = List<List<KeySpec>>

internal object Layouts {
    const val MAX_ROWS = 5
    const val MAX_KEYS = 16
    const val MAX_TEXT_LENGTH = 24
    const val MIN_WEIGHT = 0.6f
    const val MAX_WEIGHT = 6f

    private val defaults = Language.entries.associateWith { language ->
        Page.entries.associateWith { page ->
            when (page) {
                Page.LETTERS -> if (language == Language.FA) persian() else english()
                Page.SYMBOLS -> symbols(language)
                Page.MORE -> more(language)
                Page.NUMPAD -> numpad(language)
                Page.EMOJI -> emoji()
            }.mapIndexed { row, keys ->
                keys.mapIndexed { column, key -> key.copy(id = "$row-$column") }
            }
        }
    }

    fun default(language: Language, page: Page): KeyRows = defaults.getValue(language).getValue(page)

    fun required(language: Language, page: Page): Set<KeyAction> = buildSet {
        add(KeyAction.BACKSPACE)
        add(KeyAction.ENTER)
        add(KeyAction.LANGUAGE)
        when (page) {
            Page.LETTERS -> {
                add(KeyAction.SYMBOLS)
                add(KeyAction.SHIFT)
                add(KeyAction.SPACE)
                if (language == Language.FA) add(KeyAction.ZWNJ)
            }
            Page.SYMBOLS -> {
                add(KeyAction.MORE)
                add(KeyAction.LETTERS)
            }
            Page.MORE -> {
                add(KeyAction.SYMBOLS)
                add(KeyAction.LETTERS)
            }
            Page.EMOJI, Page.NUMPAD -> add(KeyAction.LETTERS)
        }
    }

    fun canRemove(language: Language, page: Page, keys: KeyRows, removing: List<KeySpec>): Boolean {
        val removedIds = removing.map { it.id }.toSet()
        val remaining = keys.flatten().filterNot { it.id in removedIds }
        return remaining.any { it.action == KeyAction.TEXT } &&
            remaining.map { it.action }.containsAll(required(language, page))
    }

    private fun text(value: String, shifted: String = "") = KeySpec(value = value, shiftedValue = shifted)
    private fun row(values: String) = values.split(' ').map { text(it) }
    private fun row(values: String, shifted: String) =
        values.split(' ').zip(shifted.split(' ')) { key, alt -> text(key, alt) }

    private fun action(action: KeyAction, weight: Float = 1f) = KeySpec(action = action, weight = weight)

    private fun bottom(language: Language, page: Page): List<KeySpec> = buildList {
        val switch = if (page == Page.LETTERS) KeyAction.SYMBOLS else KeyAction.LETTERS
        add(action(switch, 1.53f))
        add(action(KeyAction.LANGUAGE, 1.13f))
        add(text(if (language == Language.FA) "،" else ","))
        if (language == Language.FA) add(action(KeyAction.ZWNJ, 1.05f))
        add(action(KeyAction.SPACE, if (language == Language.FA) 4.65f else 4.05f))
        add(text("."))
        add(action(KeyAction.ENTER, 1.45f))
    }

    private fun english() = listOf(
        row("q w e r t y u i o p"),
        row("a s d f g h j k l"),
        listOf(action(KeyAction.SHIFT, 1.5f)) + row("z x c v b n m") +
            action(KeyAction.BACKSPACE, 1.5f),
        bottom(Language.EN, Page.LETTERS)
    )

    // Left-to-right physical order of the ISIRI 9147 letter rows. Text direction is handled by the editor.
    private fun persian() = listOf(
        row("ض ص ث ق ف غ ع ه خ ح ج چ", "ْ ٌ ٍ ً ُ ِ َ ّ ] [ } {"),
        row("ش س ی ب ل ا ت ن م ک گ", "ؤ ئ ي إ أ آ ة » « : ؛"),
        listOf(action(KeyAction.SHIFT, 1.28f)) + row("ظ ط ز ر ذ د پ و", "ك ٓ ژ ٰ ـ ٔ ء ؟") +
            action(KeyAction.BACKSPACE, 1.4f),
        bottom(Language.FA, Page.LETTERS)
    )

    private fun digits(language: Language) =
        if (language == Language.FA) "۱ ۲ ۳ ۴ ۵ ۶ ۷ ۸ ۹ ۰" else "1 2 3 4 5 6 7 8 9 0"

    private fun symbols(language: Language): KeyRows {
        val middle = if (language == Language.FA) "@ # ٪ & * - + ( ) /" else "@ # $ % & - + ( ) /"
        val lower = if (language == Language.FA) "٬ ٫ ! ؟ ؛ « »" else "= _ ! ? ' \" :"
        return listOf(
            row(digits(language)),
            row(middle),
            listOf(action(KeyAction.MORE, 1.25f)) + row(lower) +
                action(KeyAction.BACKSPACE, 1.5f),
            bottom(language, Page.SYMBOLS)
        )
    }

    private fun more(language: Language) = listOf(
        row("~ ` | • √ π ÷ × ¶ ∆"),
        row("£ € ¥ ¢ $ ^ ° = { }"),
        listOf(action(KeyAction.SYMBOLS, 1.25f)) + row("\\ © ® ™ < > [ ]") +
            action(KeyAction.BACKSPACE, 1.4f),
        bottom(language, Page.MORE)
    )

    private fun numpad(language: Language): KeyRows {
        val number = digits(language).split(' ')
        return listOf(
            listOf(text(number[0]), text(number[1]), text(number[2]), action(KeyAction.BACKSPACE)),
            listOf(text(number[3]), text(number[4]), text(number[5]), text("-")),
            listOf(text(number[6]), text(number[7]), text(number[8]), text("+")),
            listOf(action(KeyAction.LETTERS), action(KeyAction.LANGUAGE), text(number[9]),
                text(if (language == Language.FA) "٫" else "."), action(KeyAction.ENTER))
        )
    }

    private fun emoji() = listOf(
        row("😀 😅 😂 🙂 😉 😍 🤩 😎 🥹"),
        row("😢 😭 😡 🙃 🤔 🙏 👍 👏 🤝"),
        row("❤️ 💜 ✨ 🎉 🔥 🌿 🌙 ⭐ 💯"),
        listOf(action(KeyAction.LETTERS, 1.6f), action(KeyAction.LANGUAGE, 1.4f),
            action(KeyAction.SPACE, 3.5f), action(KeyAction.BACKSPACE, 1.4f), action(KeyAction.ENTER, 1.4f))
    )
}
