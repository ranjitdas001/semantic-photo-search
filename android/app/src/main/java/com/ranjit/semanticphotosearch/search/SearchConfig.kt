package com.ranjit.semanticphotosearch.search

data class SearchConfig(val rewritePrompt: Boolean = false) {
    fun prompt(query: String): String {
        if (!rewritePrompt) return query
        val text = query.lowercase()
        if (prefixes.any { text.startsWith(it) }) return text
        val words = text.split(" ")
        val prefix = rules.firstOrNull { (keywords, _) -> words.any { it in keywords } }?.second
        return "${prefix ?: "a high-quality photo of"} $text"
    }

    companion object {
        const val MIN_SCORE = 0.22f
        const val CONFIDENT_SCORE = 0.25f
        const val MAX_DROP = 0.04f
        private val prefixes = listOf("a ", "an ", "the ", "photo of", "image of", "picture of", "screenshot of")
        private val rules = listOf(
            setOf("screenshot", "code", "app", "ui", "chat", "message") to "a digital screenshot of",
            setOf("receipt", "document", "text", "bill", "letter") to "a scanned document showing",
            setOf("meme", "drawing", "art", "sketch", "logo", "icon") to "a graphic or illustration of",
            setOf("selfie", "face", "portrait") to "a close-up portrait of",
        )
        private val relations = listOf(
            Regex(" (?:in|on|under|beside|behind|next to|with|and) "),
            Regex(" (?:riding|catching|holding|playing|orbiting|flying over) "),
        )

        fun sceneParts(query: String): List<String> {
            val text = query.lowercase()
            for (pattern in relations) {
                val parts = pattern.split(text, limit = 2)
                if (parts.size == 2) return parts
            }
            return emptyList()
        }
    }
}
