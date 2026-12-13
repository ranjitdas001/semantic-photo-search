package com.ranjit.semanticphotosearch.ml

import android.content.res.AssetManager
import android.util.JsonReader
import java.text.Normalizer
import java.util.Locale

class ClipTokenizer(assets: AssetManager) {
    data class Tokens(val inputIds: LongArray, val attentionMask: LongArray)

    private val vocab = HashMap<String, Long>(66000)
    private val ranks = HashMap<String, Int>(66000)

    init {
        JsonReader(assets.open("vocab.json").bufferedReader()).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                val token = reader.nextName()
                vocab[token] = reader.nextLong()
            }
            reader.endObject()
        }
        assets.open("merges.txt").bufferedReader().useLines { lines ->
            lines.drop(1).filter { it.isNotBlank() }.forEachIndexed { rank, pair ->
                ranks[pair] = rank
            }
        }
    }

    fun encode(query: String): Tokens {
        val text = Normalizer.normalize(query, Normalizer.Form.NFC)
            .replace(whitespace, " ").trim().lowercase(Locale.ROOT)
        val ids = LongArray(CONTEXT) { END }
        ids[0] = START
        var next = 1
        words@ for (match in pattern.findAll(text)) {
            val word = match.value
            val tokens = if (word == "<|startoftext|>" || word == "<|endoftext|>") {
                listOf(word)
            } else {
                bpe(word)
            }
            for (token in tokens) {
                ids[next++] = vocab.getValue(token)
                if (next == CONTEXT - 1) break@words
            }
        }
        // The first unfilled slot is EOS. Subsequent identical IDs are padding.
        return Tokens(ids, LongArray(CONTEXT) { if (it <= next) 1L else 0L })
    }

    private fun bpe(word: String): List<String> {
        var symbols = word.toByteArray(Charsets.UTF_8).mapTo(ArrayList()) {
            byteChars[it.toInt() and 255].toString()
        }
        symbols[symbols.lastIndex] += "</w>"
        while (symbols.size > 1) {
            var best = Int.MAX_VALUE
            var index = -1
            for (i in 0 until symbols.lastIndex) {
                val rank = ranks[symbols[i] + " " + symbols[i + 1]] ?: continue
                if (rank < best) {
                    best = rank
                    index = i
                }
            }
            if (index < 0) break
            val first = symbols[index]
            val second = symbols[index + 1]
            val merged = ArrayList<String>(symbols.size)
            var i = 0
            while (i < symbols.size) {
                if (symbols[i] == first && symbols.getOrNull(i + 1) == second) {
                    merged.add(first + second)
                    i += 2
                } else {
                    merged.add(symbols[i++])
                }
            }
            symbols = merged
        }
        return symbols
    }

    private companion object {
        const val CONTEXT = 77
        const val START = 49406L
        const val END = 49407L
        val whitespace = Regex("""[\s\p{Z}\u0085]+""")
        val pattern = Regex("""<\|startoftext\|>|<\|endoftext\|>|'s|'t|'re|'ve|'m|'ll|'d|\p{L}+|\p{N}|[^\s\p{L}\p{N}]+""")
        val byteChars = run {
            var extra = 256
            CharArray(256) { byte ->
                when (byte) {
                    in 33..126, in 161..172, in 174..255 -> byte.toChar()
                    else -> (extra++).toChar()
                }
            }
        }
    }
}
