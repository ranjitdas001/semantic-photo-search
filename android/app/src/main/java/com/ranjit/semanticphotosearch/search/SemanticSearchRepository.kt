package com.ranjit.semanticphotosearch.search

import com.ranjit.semanticphotosearch.data.db.MODEL_VERSION
import com.ranjit.semanticphotosearch.data.db.PhotoEmbeddingEntity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class SearchResultItem(val mediaId: Long, val contentUri: String, val score: Float)

data class SearchOutcome(
    val results: List<SearchResultItem>,
    val latencyMs: Long,
    val searchedCount: Int,
    val isLowConfidence: Boolean,
    val statusMessage: String? = null,
)

private const val DIM = 512

/** Published only after construction. No array or mutable view escapes a snapshot. */
private class Snapshot(rows: List<PhotoEmbeddingEntity>) {
    private val mediaIds: LongArray
    private val uris: List<String>
    private val embeddings: FloatArray

    init {
        val valid = rows.filter { it.modelVersion == MODEL_VERSION && it.embedding.size == DIM * Float.SIZE_BYTES }
        mediaIds = LongArray(valid.size) { valid[it].mediaId }
        uris = valid.map { it.contentUri }
        embeddings = FloatArray(valid.size * DIM)
        valid.forEachIndexed { i, row ->
            // Decode straight into the shared buffer without allocating a second vector per photo.
            ByteBuffer.wrap(row.embedding).order(ByteOrder.LITTLE_ENDIAN)
                .asFloatBuffer().get(embeddings, i * DIM, DIM)
        }
    }

    fun count(visible: Set<Long>) = mediaIds.count { it in visible }

    private fun dot(index: Int, vector: FloatArray): Float {
        val offset = index * DIM
        var score = 0f
        for (j in 0 until DIM) score += embeddings[offset + j] * vector[j]
        return score
    }

    suspend fun rank(
        visible: Set<Long>,
        vector: FloatArray,
        topK: Int,
        parts: List<String>,
        encode: suspend (String) -> FloatArray,
    ): List<SearchResultItem> {
        // Match the prototype's scene candidate pool even for a one-result request.
        val capacity = minOf(mediaIds.size, maxOf(20, topK))
        val scores = FloatArray(capacity)
        val indices = IntArray(capacity)
        var size = 0
        for (i in mediaIds.indices) {
            if (i % 128 == 0) currentCoroutineContext().ensureActive()
            if (mediaIds[i] !in visible) continue
            val score = dot(i, vector)
            if (!score.isFinite() || score < SearchConfig.MIN_SCORE) continue
            if (size == capacity && score <= scores[size - 1]) continue
            var pos = minOf(size, capacity - 1)
            while (pos > 0 && scores[pos - 1] < score) {
                scores[pos] = scores[pos - 1]
                indices[pos] = indices[pos - 1]
                pos--
            }
            indices[pos] = i
            scores[pos] = score
            if (size < capacity) size++
        }
        if (size == 0) return emptyList()
        val cues = parts.map { encode(it) }
        val results = mutableListOf<SearchResultItem>()
        var cutoff = SearchConfig.MIN_SCORE
        for (pos in 0 until size) {
            val score = scores[pos]
            if (score < cutoff || results.size == topK) break
            val i = indices[pos]
            if (cues.any { dot(i, it) < SearchConfig.MIN_SCORE }) continue
            if (results.isEmpty()) {
                if (cues.isNotEmpty() && score < SearchConfig.CONFIDENT_SCORE) break
                cutoff = maxOf(SearchConfig.MIN_SCORE, score - SearchConfig.MAX_DROP)
            }
            results.add(SearchResultItem(mediaIds[i], uris[i], score))
            if (score < SearchConfig.CONFIDENT_SCORE && results.size == 1) break
        }
        return results
    }
}

class SemanticSearchRepository(
    rows: Flow<List<PhotoEmbeddingEntity>>,
    scope: CoroutineScope,
    private val visibleIds: StateFlow<Set<Long>>,
    validator: () -> QueryValidator,
    private val encodeText: (String) -> FloatArray,
    private val config: SearchConfig = SearchConfig(),
) {
    private val queryValidator by lazy(validator)
    private val encoderMutex = Mutex()
    private val snapshot = rows.conflate().map { Snapshot(it) }.flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, null)

    val indexedCount = combine(snapshot, visibleIds) { index, ids -> index?.count(ids) }
        .flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, null)

    private suspend fun encode(text: String) = encoderMutex.withLock {
        currentCoroutineContext().ensureActive()
        val vector = encodeText(text)
        currentCoroutineContext().ensureActive()
        require(vector.size == DIM)
        vector
    }

    suspend fun search(rawQuery: String, topK: Int = 24): SearchOutcome = withContext(Dispatchers.Default) {
        val start = System.nanoTime()
        fun elapsed() = (System.nanoTime() - start) / 1_000_000
        val error = queryValidator.error(rawQuery)
        if (error != null || topK <= 0) {
            return@withContext SearchOutcome(emptyList(), elapsed(), 0, false, error)
        }
        val index = snapshot.filterNotNull().first()
        val visible = visibleIds.value
        val count = index.count(visible)
        if (count == 0) return@withContext SearchOutcome(emptyList(), elapsed(), 0, false, "Index your photos first.")
        val query = rawQuery.trim().replace(Regex("""\s+"""), " ")
        val matches = index.rank(visible, encode(config.prompt(query)), topK, SearchConfig.sceneParts(query), ::encode)
        val low = matches.isEmpty() || matches.first().score < SearchConfig.CONFIDENT_SCORE
        SearchOutcome(matches, elapsed(), count, low, when {
            matches.isEmpty() -> "No relevant photos found. Try a different description."
            low -> "One possible match"
            else -> null
        })
    }
}
