package io.disconnected.keyboard

import android.content.res.AssetManager
import java.util.Locale

internal class Suggestions private constructor(private val words: Map<Language, List<Entry>>) {
    private data class Entry(val word: String, val key: String, val frequencyRank: Int)

    fun complete(language: Language, prefix: String): List<String> {
        val key = normalized(language, prefix)
        if (key.length < 2) return emptyList()
        val entries = words.getValue(language)
        val start = entries.binarySearchBy(key) { it.key }.let { if (it < 0) -it - 1 else it }
        val candidates = ArrayList<Entry>(3)
        for (index in start until entries.size) {
            val entry = entries[index]
            if (!entry.key.startsWith(key)) break
            if (entry.word == prefix || entry.key == key) continue
            val insert = candidates.indexOfFirst { it.frequencyRank > entry.frequencyRank }
            if (insert >= 0) {
                candidates.add(insert, entry)
            } else if (candidates.size < 3) {
                candidates.add(entry)
            }
            if (candidates.size > 3) candidates.removeAt(3)
        }

        return candidates.map { entry ->
            val word = entry.word
            when {
                language == Language.FA -> word
                prefix.length >= 2 && prefix.all { it.isUpperCase() } -> word.uppercase(Locale.ROOT)
                prefix.firstOrNull()?.isUpperCase() == true -> word.replaceFirstChar { it.uppercaseChar() }
                else -> word
            }
        }
    }

    companion object {
        fun load(assets: AssetManager): Suggestions {
            val lists = Language.entries.associateWith { language ->
                val asset = if (language == Language.FA) "words_fa.txt" else "words_en.txt"
                assets.open(asset).bufferedReader().useLines { lines ->
                    lines.mapIndexed { rank, term -> Entry(term, normalized(language, term), rank) }
                        .distinctBy { it.key }
                        .sortedBy { it.key }
                        .toList()
                }
            }
            return Suggestions(lists)
        }

        fun accepts(language: Language, text: String): Boolean {
            return text.isNotEmpty() && text.all { character ->
                when (language) {
                    Language.EN -> character in 'A'..'Z' || character in 'a'..'z' || character == '\''
                    Language.FA -> character in 'ء'..'غ' || character in 'ف'..'ٕ' ||
                        character in "پچژکگیۀآ\u200C"
                }
            }
        }

        private fun normalized(language: Language, word: String): String {
            return if (language == Language.EN) word.lowercase(Locale.ROOT)
            else word.replace('ي', 'ی').replace('ى', 'ی').replace('ك', 'ک')
                .filterNot { it == '\u200C' || it in '\u064B'..'\u065F' }
        }
    }
}
