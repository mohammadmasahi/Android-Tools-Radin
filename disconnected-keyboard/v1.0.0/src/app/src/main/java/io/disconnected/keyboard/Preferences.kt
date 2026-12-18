package io.disconnected.keyboard

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal enum class KeyFrame(val label: String) {
    FILLED("توپر"),
    OUTLINED("خط‌دار"),
    FLAT("بدون کادر")
}

internal data class Appearance(
    val surface: Int = 0xff19181c.toInt(),
    val key: Int = 0xff333137.toInt(),
    val ink: Int = 0xfff4f1f7.toInt(),
    val control: Int = 0xff4b4357.toInt(),
    val height: Int = 226,
    val gap: Int = 4,
    val radius: Int = 8,
    val font: Int = 19,
    val scale: Int = 100,
    val frame: KeyFrame = KeyFrame.FILLED
)

internal data class Options(
    val suggestions: Boolean = true,
    val highlight: Boolean = true,
    val haptics: Boolean = true,
    val hapticMs: Int = 12,
    val pasteHapticMs: Int? = null,
    val suggestionHaptics: List<Int?> = List(3) { null },
    val numpad: Boolean = true,
    val emoji: Boolean = true
) {
    companion object {
        const val MAX_HAPTIC_MS = 100
    }
}

internal class Preferences(context: Context) {
    val storage = context.getSharedPreferences("keyboard_settings", Context.MODE_PRIVATE)

    fun language() = if (storage.getString("typing_language", "FA") == "EN") Language.EN else Language.FA

    fun saveLanguage(language: Language) {
        storage.edit().putString("typing_language", language.name).apply()
    }

    fun appearance(): Appearance {
        val defaults = Appearance()
        return Appearance(
            surface = storage.getInt("surface", defaults.surface),
            key = storage.getInt("key", defaults.key),
            ink = storage.getInt("ink", defaults.ink),
            control = storage.getInt("control", defaults.control),
            height = storage.getInt("height", defaults.height).coerceIn(168, 334),
            gap = storage.getInt("gap", defaults.gap).coerceIn(0, 10),
            radius = storage.getInt("radius", defaults.radius).coerceIn(0, 24),
            font = storage.getInt("font", defaults.font).coerceIn(13, 30),
            scale = storage.getInt("scale", defaults.scale).coerceIn(72, 100),
            frame = KeyFrame.entries.find { it.name == storage.getString("frame", null) } ?: defaults.frame
        )
    }

    fun save(appearance: Appearance) {
        storage.edit()
            .putInt("surface", appearance.surface)
            .putInt("key", appearance.key)
            .putInt("ink", appearance.ink)
            .putInt("control", appearance.control)
            .putInt("height", appearance.height)
            .putInt("gap", appearance.gap)
            .putInt("radius", appearance.radius)
            .putInt("font", appearance.font)
            .putInt("scale", appearance.scale)
            .putString("frame", appearance.frame.name)
            .apply()
    }

    fun options() = Options(
        suggestions = storage.getBoolean("suggestions", true),
        highlight = storage.getBoolean("highlight", true),
        haptics = storage.getBoolean("haptics", true),
        hapticMs = storage.getInt("haptic_ms", 12).coerceIn(0, Options.MAX_HAPTIC_MS),
        pasteHapticMs = storedDuration("paste_haptic_ms"),
        suggestionHaptics = List(3) { storedDuration("suggestion_haptic_ms_$it") },
        numpad = storage.getBoolean("numpad", true),
        emoji = storage.getBoolean("emoji", true)
    )

    private fun storedDuration(key: String) = storage.getInt(key, -1).takeIf { it in 0..Options.MAX_HAPTIC_MS }

    fun save(options: Options) {
        storage.edit()
            .putBoolean("suggestions", options.suggestions)
            .putBoolean("highlight", options.highlight)
            .putBoolean("haptics", options.haptics)
            .putInt("haptic_ms", options.hapticMs)
            .putInt("paste_haptic_ms", options.pasteHapticMs ?: -1)
            .putBoolean("numpad", options.numpad)
            .putBoolean("emoji", options.emoji)
            .also { editor ->
                options.suggestionHaptics.forEachIndexed { index, duration ->
                    editor.putInt("suggestion_haptic_ms_$index", duration ?: -1)
                }
            }
            .apply()
    }

    fun rows(language: Language, page: Page): KeyRows {
        val saved = storage.getString(layoutKey(language, page), null) ?: return Layouts.default(language, page)
        return try {
            readRows(JSONArray(saved), language, page) ?: Layouts.default(language, page)
        } catch (_: JSONException) {
            Layouts.default(language, page)
        }
    }

    private fun readRows(source: JSONArray, language: Language, page: Page): KeyRows? {
        if (source.length() !in 1..Layouts.MAX_ROWS) return null
        val ids = mutableSetOf<String>()
        val rows = List(source.length()) { rowIndex ->
            val row = source.getJSONArray(rowIndex)
            if (row.length() !in 1..Layouts.MAX_KEYS) return null
            List(row.length()) { columnIndex ->
                val key = row.getJSONObject(columnIndex)
                val id = key.getString("id")
                val action = KeyAction.entries.find { it.name == key.getString("action") } ?: return null
                val value = key.optString("value")
                val shifted = key.optString("shifted")
                if (id.isBlank() || !ids.add(id) ||
                    (action == KeyAction.TEXT && value.isBlank()) ||
                    value.length > Layouts.MAX_TEXT_LENGTH || shifted.length > Layouts.MAX_TEXT_LENGTH
                ) return null
                KeySpec(
                    id, value, action,
                    key.optDouble("weight", 1.0).toFloat().coerceIn(Layouts.MIN_WEIGHT, Layouts.MAX_WEIGHT),
                    shifted,
                    key.optInt("haptic", -1).takeIf { it in 0..Options.MAX_HAPTIC_MS }
                )
            }
        }
        return rows.takeIf { Layouts.canRemove(language, page, it, emptyList()) }
    }

    fun saveRows(language: Language, page: Page, rows: KeyRows) {
        val data = JSONArray()
        rows.forEach { row ->
            val array = JSONArray()
            row.forEach { key ->
                array.put(JSONObject().apply {
                    put("id", key.id)
                    put("action", key.action.name)
                    put("value", key.value)
                    put("shifted", key.shiftedValue)
                    put("weight", key.weight.toDouble())
                    put("haptic", key.hapticMs ?: -1)
                })
            }
            data.put(array)
        }
        storage.edit().putString(layoutKey(language, page), data.toString()).apply()
    }

    fun resetRows(language: Language, page: Page) {
        storage.edit().remove(layoutKey(language, page)).apply()
    }

    companion object {
        fun layoutKey(language: Language, page: Page) = "layout_${language.name}_${page.name}"
    }
}
