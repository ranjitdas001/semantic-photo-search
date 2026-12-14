package com.ranjit.semanticphotosearch.similarity

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import com.ranjit.semanticphotosearch.data.db.AppDatabase
import com.ranjit.semanticphotosearch.media.GalleryMediaItem
import com.ranjit.semanticphotosearch.ui.SimilarTabState
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SimilarityReportCacheTest {
    @get:Rule val directory = TemporaryFolder()

    private fun group(tier: SimilarityTier, vararg ids: Long): SimilarityGroup {
        val items = ids.mapIndexed { i, id ->
            SimilarPhotoItem(id, "content://media/$id", "photo \"$id\".jpg", 1700000000L, id * 100,
                1920, 1080, i == 0, "sample · $id")
        }
        return SimilarityGroup(tier.name, tier, items, items.drop(1).sumOf { it.fileSize })
    }

    private val entry = CachedReport(SimilarityReport.from(listOf(
        group(SimilarityTier.EXACT, 1, 2, 3),
        group(SimilarityTier.COMPRESSED, 4, 5),
        group(SimilarityTier.BURST_SIMILAR, 6, 7),
    ), 7, 1234), 1797200000123L, 7, 6)

    @Test fun roundTripAndAtomicReplacementLeaveOnlyFinalFile() {
        val cache = SimilarityReportCache(directory.root)
        cache.save(entry)
        assertEquals(entry, cache.load())
        val second = entry.visibleOnly(setOf(1, 2, 4, 6, 7)).copy(savedAtEpochMs = 1797200000555L)
        cache.save(second)
        assertEquals(second, cache.load())
        assertEquals(listOf("similarity_report_cache.json"), directory.root.list()!!.toList())
        assertEquals(900L, second.report.totalReclaimableBytes)
        assertEquals(200L, second.report.exactGroups.single().reclaimableBytes)
        assertTrue(second.report.compressedGroups.isEmpty())
    }

    @Test fun missingAndInvalidReportsAreCacheMisses() {
        val cache = SimilarityReportCache(directory.root)
        assertNull(cache.load())
        val file = File(directory.root, "similarity_report_cache.json")
        for (bad in listOf("{", "{}", "[]", """{"version":1,"groups":[{}]}""")) {
            file.writeText(bad)
            assertNull(cache.load())
        }
    }

    @Test fun lostKeeperIsReplacedAndSingletonGroupsDisappear() {
        val pruned = entry.visibleOnly(setOf(2L, 3L, 4L, 6L))
        assertEquals(1, pruned.report.groups.size)
        val keeper = pruned.report.exactGroups.single().items.single { it.isRecommendedKeep }
        assertEquals(2L, keeper.mediaId)
        assertEquals(300L, pruned.report.totalReclaimableBytes)
        assertEquals(7, pruned.galleryCount)
    }

    @Test fun restoringScopesSelectionsAndTrashToActiveCategory() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        try {
            val cache = SimilarityReportCache(app)
            cache.save(entry)
            val photos = entry.report.photos.mapValues { (_, p) ->
                GalleryMediaItem(p.mediaId, Uri.parse(p.contentUri), p.dateModified, p.fileSize, p.displayName)
            }
            val saved = SavedStateHandle()
            val refreshed = CompletableDeferred<Unit>()
            val tab = SimilarTabState(app, db.photoEmbeddingDao(), this, saved) { refreshed.complete(Unit) }
            tab.galleryChanged(photos - 3L)
            withTimeout(10000) { while (tab.report == null) delay(10) }
            assertTrue(tab.libraryChanged)
            assertEquals(setOf(2L), tab.selectedIds)
            tab.tier = SimilarityTier.COMPRESSED
            assertTrue(tab.selectedIds.isEmpty())
            tab.toggle(2L)
            assertTrue(tab.selectedIds.isEmpty())
            tab.selectSuggested(true)
            assertEquals(setOf(5L), tab.selectedIds)
            tab.tier = SimilarityTier.BURST_SIMILAR
            assertTrue(tab.selectedIds.isEmpty())
            tab.selectSuggested(true)
            assertEquals(setOf(7L), tab.selectedIds)
            tab.selectSuggested(false)
            tab.tier = SimilarityTier.COMPRESSED
            assertEquals(setOf(5L), tab.selectedIds)
            saved["pendingTrash"] = tab.selectedIds.toLongArray()
            saved["pendingTier"] = tab.tier.name
            tab.finishTrash(true)
            withTimeout(10000) { refreshed.await() }
            assertTrue(tab.report!!.compressedGroups.isEmpty())
            tab.tier = SimilarityTier.EXACT
            assertEquals(setOf(2L), tab.selectedIds)
            withTimeout(10000) { while (cache.load()?.report != tab.report) delay(10) }
            val persisted = cache.load()!!
            assertEquals(setOf(1L, 2L, 6L, 7L), persisted.report.photos.keys)
            assertEquals(entry.galleryCount - 1, persisted.galleryCount)
            // The selected file never had a Room row in this fixture.
            assertEquals(entry.indexedCount, persisted.indexedCount)
            assertEquals(entry.savedAtEpochMs, persisted.savedAtEpochMs)
        } finally {
            db.close()
        }
    }
}
