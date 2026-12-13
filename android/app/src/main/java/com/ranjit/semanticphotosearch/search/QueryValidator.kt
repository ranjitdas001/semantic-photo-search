package com.ranjit.semanticphotosearch.search

import android.content.res.AssetManager
import android.util.JsonReader

class QueryValidator(private val vocabulary: Set<String>) {
    fun error(raw: String): String? {
        val text = raw.trim().lowercase()
        if (text.isEmpty()) return "Enter a description to search your photos."
        if (text.length > 256) return "Please enter at most 256 characters."
        if (text.length < 3) return TOO_SHORT
        val words = letters.findAll(text).map { it.value }.toList()
        if (words.isNotEmpty() && words.sumOf { it.length } < 3) return TOO_SHORT
        return if (words.any(::recognized)) null else "Please enter a meaningful search query."
    }

    private fun known(word: String) = word in extras || word in vocabulary

    private fun recognized(word: String): Boolean {
        if (word.length < 2 || word in ignored || word.all { it == word.first() }) return false
        if (repeatPattern.containsMatchIn(word)) return false
        if (word.length >= 4 && rows.any { word in it || word.reversed() in it }) return false
        if (known(word)) return true
        if (word.length !in 5..24) return false
        // Accept one edit without silently changing the text sent to CLIP.
        for (i in 0..word.length) {
            val left = word.take(i)
            val right = word.drop(i)
            if (known(left + right.drop(1)) || known(left + right.take(2).reversed() + right.drop(2))) return true
            for (letter in 'a'..'z') {
                if (known(left + letter + right) || known(left + letter + right.drop(1))) return true
            }
        }
        return false
    }

    companion object {
        private const val TOO_SHORT = "Please enter at least 3 characters."
        private val letters = Regex("""\p{L}+""")
        private val repeatPattern = Regex("""(.)\1{3,}""")
        private val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm", "abcdefghijklmnopqrstuvwxyz")
        private val ignored = "a an the in on at to of for and or with is are asd qwe zxc".split(" ").toSet()
        private val extras = ("kaziranga guwahati assam taj mahal whatsapp python pdf screenshot screenshots " +
            "surfboard surfboards selfie selfies frisbee laptop dog cat snake sunset space object match " +
            "elephant dimly astronaut invoice documents food").split(" ").toSet()

        fun fromAssets(assets: AssetManager): QueryValidator {
            val words = HashSet<String>()
            JsonReader(assets.open("vocab.json").bufferedReader()).use { reader ->
                reader.beginObject()
                while (reader.hasNext()) {
                    val token = reader.nextName()
                    reader.skipValue()
                    if (token.endsWith("</w>") && token.dropLast(4).all(Char::isLetter)) {
                        words.add(token.dropLast(4))
                    }
                }
                reader.endObject()
            }
            return QueryValidator(words)
        }
    }
}
