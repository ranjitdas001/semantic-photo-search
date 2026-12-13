package com.ranjit.semanticphotosearch.search

import androidx.room.Room
import com.ranjit.semanticphotosearch.data.db.AppDatabase
import com.ranjit.semanticphotosearch.data.db.EmbeddingCodec
import com.ranjit.semanticphotosearch.data.db.PhotoEmbeddingEntity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SearchIndexIntegrationTest {
    @Test fun bundledVocabularyAndRoomUpdatesReachSearch() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val dao = db.photoEmbeddingDao()
            val vector = FloatArray(512).apply { this[0] = 1f }
            val repo = SemanticSearchRepository(
                dao.observeAll(), scope, MutableStateFlow(setOf(1L, 2L)),
                { QueryValidator.fromAssets(app.assets) },
                { query -> check(query == "mountain"); vector },
            )
            withTimeout(15000) {
                repo.indexedCount.first { it == 0 }
                val row = PhotoEmbeddingEntity(1L, "content://photos/1", 0, 1, EmbeddingCodec.encode(vector))
                dao.upsertBatch(listOf(row, row.copy(mediaId = 2L, modelVersion = "obsolete")))
                repo.indexedCount.first { it == 1 }
                assertEquals("Please enter a meaningful search query.", repo.search("aqewsz").statusMessage)
                assertEquals(row.contentUri, repo.search("mountain").results.single().contentUri)
                dao.deleteByIds(listOf(1L))
                repo.indexedCount.first { it == 0 }
                assertTrue(repo.search("mountain").results.isEmpty())
            }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            db.close()
        }
    }
}
