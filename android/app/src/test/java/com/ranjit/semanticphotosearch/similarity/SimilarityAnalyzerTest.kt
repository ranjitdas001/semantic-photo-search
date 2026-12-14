package com.ranjit.semanticphotosearch.similarity

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.room.Room
import androidx.lifecycle.SavedStateHandle
import com.ranjit.semanticphotosearch.ui.ScanState
import com.ranjit.semanticphotosearch.ui.SimilarTabState
import kotlinx.coroutines.flow.first
import com.ranjit.semanticphotosearch.data.db.*
import com.ranjit.semanticphotosearch.media.GalleryMediaItem
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SimilarityAnalyzerTest {
    private val app = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
    private val dao = db.photoEmbeddingDao()
    private val analyzer = SimilarityAnalyzer(dao, app.contentResolver)

    @After fun close() = db.close()

    private fun photo(id: Long, date: Long = 1000, width: Int = 100, size: Long = id * 100) =
        GalleryMediaItem(id, Uri.parse("content://photos/$id"), date, size, "$id.jpg", width, 100)

    private fun row(p: GalleryMediaItem, hash: Long, axis: Int = 0, cosine: Float = 1f): PhotoEmbeddingEntity {
        val v = FloatArray(512)
        v[axis] = cosine
        v[axis + 1] = sqrt(1f - cosine * cosine)
        return PhotoEmbeddingEntity(p.mediaId, p.contentUri.toString(), p.dateModified, p.fileSize,
            EmbeddingCodec.encode(v), dHash = hash)
    }

    @Test fun gradientsAreStableAcrossBrightnessAndResize() {
        fun gradient(width: Int, lift: Int, reverse: Boolean): Long {
            val image = Bitmap.createBitmap(width, 8, Bitmap.Config.ARGB_8888)
            for (x in 0 until width) {
                val c = lift + (if (reverse) width - x else x) * 200 / width
                for (y in 0..7) image.setPixel(x, y, Color.rgb(c, c, c))
            }
            val hash = PerceptualHash.computeDHash(image)
            assertFalse(image.isRecycled)
            image.recycle()
            return hash
        }
        val a = gradient(9, 0, false)
        assertEquals(-1L, a)
        assertEquals(0, PerceptualHash.hammingDistance(a, gradient(9, 0, false)))
        assertTrue(PerceptualHash.hammingDistance(a, gradient(36, 20, false)) <= 6)
        assertEquals(64, PerceptualHash.hammingDistance(a, gradient(9, 0, true)))
    }

    @Test fun exactCopiesUseFileBytesCacheAndEarliestTieBreak() = runBlocking {
        val photos = (1L..4L).map { id ->
            val file = File(app.cacheDir, "sample$id.jpg").apply { writeText(if (id == 4L) "xyz" else "abc") }
            photo(id, date = if (id == 1L) 200 else 100, size = 3).copy(contentUri = Uri.fromFile(file))
        }
        dao.upsertBatch(photos.map { row(it, if (it.mediaId == 4L) -1L else 0L, it.mediaId.toInt() * 2) })
        val report = analyzer.analyze(photos)
        assertEquals(2L, report.exactGroups.single().items.first().mediaId)
        assertEquals(6L, report.totalReclaimableBytes)
        assertTrue(report.compressedGroups.isEmpty())
        assertTrue(report.burstGroups.isEmpty())
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            dao.getForScan(listOf(1L)).single().sha256)
        assertEquals(setOf(1L, 3L), report.suggestedIds)
        assertEquals(3L, report.without(setOf(1L)).totalReclaimableBytes)
        assertTrue(report.without(report.suggestedIds).groups.isEmpty())
    }

    @Test fun compressedGroupsUseBestAnchorAndPreventChains() = runBlocking {
        val a = photo(1, width = 500)
        val b = photo(2)
        val c = photo(3)
        dao.upsertBatch(listOf(row(a, 0), row(b, 63), row(c, 4095, 2)))
        val report = analyzer.analyze(listOf(c, b, a))
        assertEquals(listOf(1L, 2L), report.compressedGroups.single().items.map { it.mediaId })
        assertTrue(report.burstGroups.isEmpty())
        assertEquals(200L, report.totalReclaimableBytes)
        val tied = analyzer.analyze(listOf(b, c))
        assertEquals(3L, tied.compressedGroups.single().items.first().mediaId)
    }

    @Test fun burstWindowAndGlobalThresholdAreInclusive() = runBlocking {
        val anchor = photo(1, width = 1000)
        val close = photo(2, date = 1300)
        val far = photo(3, date = 1301)
        val global = photo(4, date = 5000)
        val weak = photo(5)
        dao.upsertBatch(listOf(row(anchor, 0), row(close, 255, cosine = .89f),
            row(far, 255, cosine = .89f), row(global, 255, cosine = .93f), row(weak, 255, cosine = .889f)))
        suspend fun groups(other: GalleryMediaItem) = analyzer.analyze(listOf(anchor, other)).burstGroups
        assertEquals(1, groups(close).size)
        assertTrue(groups(far).isEmpty())
        assertEquals(1L, groups(global).single().items.first().mediaId)
        assertTrue(groups(weak).isEmpty())
    }

    @Test fun burstClustersRequireDirectMatchToBestPhoto() = runBlocking {
        val a = photo(1, width = 500)
        val b = photo(2)
        val c = photo(3)
        dao.upsertBatch(listOf(row(a, 0), row(b, 255, cosine = .94f), row(c, 65535, cosine = .8f)))
        assertEquals(1, analyzer.analyze(listOf(b, c)).burstGroups.size)
        val group = analyzer.analyze(listOf(c, b, a)).burstGroups.single()
        assertEquals(listOf(1L, 2L), group.items.map { it.mediaId })
    }

    @Test fun missingThumbnailHashBackfillsWithoutChangingVector() = runBlocking {
        val file = File(app.cacheDir, "thumbnail.png")
        val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val photo = photo(1, size = file.length())
        shadowOf(app.contentResolver).registerInputStreamSupplier(photo.contentUri) { file.inputStream() }
        val original = row(photo, 0).copy(dHash = null)
        dao.upsertBatch(listOf(original))
        analyzer.analyze(listOf(photo))
        val saved = dao.observeAll().first().single()
        assertEquals(0L, saved.dHash)
        assertNull(saved.sha256)
        assertArrayEquals(original.embedding, saved.embedding)
    }

    @Test fun cancelledTrashPreservesRowsAndApprovalPrunesOnlyRequestedIds() = runBlocking {
        val a = photo(1, width = 500)
        val b = photo(2)
        val c = photo(3)
        dao.upsertBatch(listOf(row(a, 0), row(b, 1), row(c, 2)))
        val saved = SavedStateHandle()
        val refreshed = CompletableDeferred<Unit>()
        val tab = SimilarTabState(app, dao, this, saved) { refreshed.complete(Unit) }
        tab.scan(listOf(a, b, c))
        withTimeout(10000) { while (tab.state is ScanState.Scanning) delay(10) }
        assertEquals(SimilarityTier.COMPRESSED, tab.tier)
        assertTrue(tab.selectedIds.isEmpty())
        tab.selectSuggested(true)
        assertEquals(setOf(2L, 3L), tab.selectedIds)
        tab.toggle(3L)
        saved["pendingTrash"] = longArrayOf(2L)
        tab.finishTrash(false)
        assertEquals(3, dao.observeCount().first())
        assertFalse(refreshed.isCompleted)
        saved["pendingTrash"] = longArrayOf(2L)
        tab.finishTrash(true)
        withTimeout(10000) { refreshed.await() }
        assertEquals(setOf(1L, 3L), dao.observeIds().first().toSet())
        assertEquals(setOf(1L, 3L), tab.report!!.photos.keys)
        assertEquals(300L, tab.report!!.totalReclaimableBytes)
        assertTrue(tab.selectedIds.isEmpty())
    }
}
