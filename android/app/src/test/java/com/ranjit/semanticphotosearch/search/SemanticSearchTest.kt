package com.ranjit.semanticphotosearch.search

import com.ranjit.semanticphotosearch.data.db.EmbeddingCodec
import com.ranjit.semanticphotosearch.data.db.PhotoEmbeddingEntity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sqrt

class SemanticSearchTest {
    private val validator = QueryValidator(setOf("mountain", "beach"))

    private fun axis(i: Int) = FloatArray(512).also { it[i] = 1f }

    // The first three components give exact cosines against the synthetic text axes.
    private fun photo(id: Long, score: Float, dog: Float = 0f, beach: Float = 0f): PhotoEmbeddingEntity {
        val vector = FloatArray(512)
        vector[0] = score
        vector[1] = dog
        vector[2] = beach
        vector[3] = sqrt(1f - score * score - dog * dog - beach * beach)
        return PhotoEmbeddingEntity(id, "content://photos/$id", 0, 1, EmbeddingCodec.encode(vector))
    }

    private fun search(vararg photos: PhotoEmbeddingEntity, k: Int = 24, scene: Boolean = false) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = SemanticSearchRepository(
                flowOf(photos.toList()), scope, MutableStateFlow(photos.map { it.mediaId }.toSet()),
                { validator }, { text ->
                    check(photos.isNotEmpty())
                    when (text) {
                        "dog on beach", "mountain" -> axis(0)
                        "dog" -> axis(1)
                        "beach" -> axis(2)
                        else -> error("Unexpected prompt $text")
                    }
                },
            )
            withTimeout(5000) { repo.search(if (scene) " dog  on beach " else "  mountain  ", k) }
        } finally {
            scope.cancel()
        }
    }

    @Test fun validation() {
        for (text in listOf("", "   ", "d", "hi", "a b", "aqewsz", "asdfgh", "hhhh", "123", "in the", "dog ".repeat(70))) {
            assertNotNull(text, validator.error(text))
        }
        for (text in listOf("  DOG ", "a dog on the beach", "elephnt", "sunsett", "mountain")) {
            assertNull(text, validator.error(text))
        }
        assertEquals("a digital screenshot of screenshot", SearchConfig(true).prompt("Screenshot"))
    }

    @Test fun exactCosinesAndTopK() {
        val result = search(photo(1, .48f), photo(2, .5f), photo(3, .49f), k = 2)
        assertEquals(listOf(2L, 3L), result.results.map { it.mediaId })
        assertEquals(listOf(.5f, .49f), result.results.map { it.score })
        assertEquals(3, result.searchedCount)
        assertFalse(result.isLowConfidence)
    }

    @Test fun confidenceAndWeakMatch() {
        val none = search(photo(1, .219f))
        assertTrue(none.results.isEmpty())
        assertTrue(none.isLowConfidence)
        val weak = search(photo(1, .22f), photo(2, .22f))
        assertEquals(1, weak.results.size)
        assertTrue(weak.isLowConfidence)
    }

    @Test fun relativeDropAndAbsoluteFloor() {
        val strong = search(photo(1, .5f), photo(2, .46f), photo(3, .459f))
        assertEquals(listOf(1L, 2L), strong.results.map { it.mediaId })
        val nearFloor = search(photo(1, .25f), photo(2, .22f), photo(3, .219f))
        assertEquals(listOf(1L, 2L), nearFloor.results.map { it.mediaId })
    }

    @Test fun sceneRequiresBothCuesEvenForOneResult() {
        val result = search(photo(1, .6f, .1f, .4f), photo(2, .4f, .3f, .3f), k = 1, scene = true)
        assertEquals(2L, result.results.single().mediaId)
        assertTrue(search(photo(3, .24f, .3f, .3f), scene = true).results.isEmpty())
    }

    @Test fun emptyIndexSkipsInference() {
        val result = search()
        assertEquals(0, result.searchedCount)
        assertTrue(result.results.isEmpty())
        assertFalse(result.isLowConfidence)
    }

    @Test fun respectsSelectionAndRefreshesSnapshot() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val rows = MutableStateFlow(listOf(photo(1, .8f), photo(2, .4f)))
            val selected = MutableStateFlow(setOf(2L))
            val repo = SemanticSearchRepository(rows, scope, selected, { validator }, { axis(0) })
            withTimeout(5000) {
                assertEquals(2L, repo.search("dog").results.single().mediaId)
                selected.value = setOf(1L, 2L, 3L)
                rows.value = rows.value + photo(3, .9f)
                repo.indexedCount.first { it == 3 }
                assertEquals(3L, repo.search("dog").results.single().mediaId)
                selected.value = emptySet()
                assertTrue(repo.search("dog").results.isEmpty())
            }
        } finally {
            scope.cancel()
        }
    }

    private fun similar(
        visible: Set<Long> = setOf(1L, 2L, 3L, 4L),
        source: Long = 1L,
        limit: Int = 24,
        minimum: Float = .75f,
    ) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val rows = listOf(
                photo(1, 1f), photo(2, .75f), photo(3, .749f), photo(4, .94f), photo(5, .99f),
            )
            val repo = SemanticSearchRepository(
                flowOf(rows), scope, MutableStateFlow(visible),
                { error("Image search should not validate text") },
                { error("Image search should not call CLIP") },
            )
            withTimeout(5000) { repo.findSimilar(source, limit, minimum) }
        } finally {
            scope.cancel()
        }
    }

    @Test fun imageSearchExcludesSourceAndHiddenRowsAndIncludesExactFloor() {
        val result = similar()
        assertEquals(listOf(4L, 2L), result.results.map { it.mediaId })
        assertEquals(listOf(.94f, .75f), result.results.map { it.score })
        assertEquals(3, result.searchedCount)
        assertFalse(result.isLowConfidence)
        assertEquals(4L, similar(limit = 1).results.single().mediaId)
    }

    @Test fun imageSearchHonorsThresholdAndHandlesEmptyResults() {
        assertEquals(3, similar(minimum = .7f).results.size)
        val result = similar(minimum = .95f)
        assertTrue(result.results.isEmpty())
        assertEquals("No very similar photos found.", result.statusMessage)
        assertEquals(3, result.searchedCount)
        assertEquals(0, similar(visible = setOf(1L)).searchedCount)
    }

    @Test fun imageSearchRejectsUnindexedAndInaccessibleSources() {
        for (result in listOf(similar(visible = setOf(2L, 9L), source = 9L), similar(source = 5L))) {
            assertEquals(0, result.searchedCount)
            assertTrue(result.results.isEmpty())
            assertEquals("Index this photo first to find similar images.", result.statusMessage)
        }
    }
}
