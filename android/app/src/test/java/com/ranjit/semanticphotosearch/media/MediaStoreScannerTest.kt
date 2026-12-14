package com.ranjit.semanticphotosearch.media

import android.database.MatrixCursor
import android.provider.MediaStore.Images.Media
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaStoreScannerTest {
    @Test
    fun sampleSizeKeepsShortEdgeAndBoundsPanoramas() {
        assertEquals(1, MediaStoreScanner.sampleSize(120, 200))
        assertEquals(1, MediaStoreScanner.sampleSize(511, 900))
        assertEquals(2, MediaStoreScanner.sampleSize(900, 512))
        assertEquals(8, MediaStoreScanner.sampleSize(3024, 4032))
        assertEquals(4, MediaStoreScanner.sampleSize(4032, 3024, 512))
        assertEquals(8, MediaStoreScanner.sampleSize(30000, 300))
    }

    @Test
    fun nullAndEmptyCursorsYieldNoItems() {
        assertEquals(0, MediaStoreScanner.consume(null))
        val empty = MatrixCursor(arrayOf(Media._ID))
        assertEquals(0, MediaStoreScanner.consume(empty) { error("Unexpected item") })
        assertTrue(empty.isClosed)
    }

    @Test
    fun rowsUseContentUrisAndCloseAfterScanning() {
        val cursor = MatrixCursor(arrayOf(Media.DISPLAY_NAME, Media.SIZE, Media._ID, Media.DATE_MODIFIED))
        cursor.addRow(arrayOf("photo.jpg", 2048L, 42L, 123L))
        val photos = mutableListOf<GalleryMediaItem>()
        assertEquals(1, MediaStoreScanner.consume(cursor) { photos.add(it) })
        val photo = photos.single()
        assertEquals(42L, photo.mediaId)
        assertEquals("content://media/external/images/media/42", photo.contentUri.toString())
        assertEquals(123L, photo.dateModified)
        assertEquals(2048L, photo.fileSize)
        assertEquals("photo.jpg", photo.displayName)
        assertEquals(0, photo.width)
        assertEquals(0, photo.height)
        assertTrue(cursor.isClosed)
    }

    @Test fun readsDimensionsWhenPresent() {
        val cursor = MatrixCursor(arrayOf(Media._ID, Media.DISPLAY_NAME, Media.SIZE, Media.DATE_MODIFIED,
            Media.WIDTH, Media.HEIGHT))
        cursor.addRow(arrayOf(1L, "sample.jpg", 100L, 12L, 1080, 1920))
        assertEquals(1, MediaStoreScanner.consume(cursor) {
            assertEquals(1080, it.width)
            assertEquals(1920, it.height)
        })
    }
}
