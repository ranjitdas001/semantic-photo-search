package com.ranjit.semanticphotosearch.data.db

import android.net.Uri
import androidx.room.Room
import com.ranjit.semanticphotosearch.media.GalleryMediaItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EmbeddingCodecAndDiffTest {
    private fun photo(id: Long) = GalleryMediaItem(
        id, Uri.parse("content://media/external/images/media/$id"), 100L, 1024L, "$id.jpg",
    )

    @Test
    fun roundTripAndLittleEndianLayout() {
        val vector = FloatArray(512) { 1f - it / 64f }
        val bytes = EmbeddingCodec.encode(vector)
        assertEquals(2048, bytes.size)
        assertArrayEquals(byteArrayOf(0, 0, -128, 63), bytes.copyOf(4))
        assertArrayEquals(vector, EmbeddingCodec.decode(bytes), 0f)
    }

    @Test
    fun rejectsShortAndOversizedInputs() {
        for (dimension in listOf(511, 513)) {
            assertThrows(IllegalArgumentException::class.java) { EmbeddingCodec.encode(FloatArray(dimension)) }
        }
        for (size in listOf(2047, 2049)) {
            assertThrows(IllegalArgumentException::class.java) { EmbeddingCodec.decode(ByteArray(size)) }
        }
    }

    @Test
    fun diffDetectsNewModifiedResizedAndOldModelRows() {
        val metadata = (1L..5L).map { MediaMetadataRow(it, 100, 1024, MODEL_VERSION) }.toMutableList()
        metadata[3] = metadata[3].copy(modelVersion = "old")
        val gallery = listOf(
            photo(1), photo(2).copy(dateModified = 101), photo(3).copy(fileSize = 1025),
            photo(4), photo(6),
        )
        val diff = GalleryDiff.compute(gallery, metadata)
        assertEquals(listOf(2L, 3L, 4L, 6L), diff.toIndex.map { it.mediaId })
        assertEquals(listOf(5L), diff.toDeleteIds)
    }

    @Test
    fun checkpointLeavesOnlyUnfinishedRowsForResume() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java).build()
        try {
            val dao = db.photoEmbeddingDao()
            val gallery = (1L..18L).map(::photo)
            val checkpoint = gallery.take(16).map {
                PhotoEmbeddingEntity(it.mediaId, it.contentUri.toString(), it.dateModified, it.fileSize, ByteArray(2048))
            }
            dao.upsertBatch(checkpoint)
            dao.upsertBatch(checkpoint)
            assertEquals(16, dao.observeCount().first())
            assertEquals(checkpoint.toSet(), dao.observeAll().first().toSet())
            val diff = GalleryDiff.compute(gallery, dao.getMetadataSnapshot())
            assertEquals(gallery.takeLast(2), diff.toIndex)
            assertTrue(diff.toDeleteIds.isEmpty())
            dao.deleteByIds(listOf(1L, 2L))
            assertEquals(14, dao.observeCount().first())
        } finally {
            db.close()
        }
    }
}
