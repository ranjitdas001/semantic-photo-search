package com.ranjit.semanticphotosearch.ui

import android.content.Intent
import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhotoSelectionTest {
    @Test fun longPressTogglePruneAndClear() {
        val photos = PhotoSelection()
        photos.enter(4)
        photos.toggle(8)
        photos.toggle(4)
        assertEquals(setOf(8L), photos.ids)
        photos.enter(9)
        photos.retain(setOf(9L, 10L))
        assertEquals(setOf(9L), photos.ids)
        photos.toggle(9)
        assertTrue(photos.ids.isEmpty())
        photos.enter(11)
        photos.clear()
        assertTrue(photos.ids.isEmpty())
    }

    @Test fun completionIncludesAllSkippedFilesFromSuccessfulWork() {
        assertTrue(indexComplete(99, 1, 100))
        assertTrue(indexComplete(99, 4, 100))
        assertTrue(indexComplete(100, 0, 100))
        assertFalse(indexComplete(98, 1, 100))
        assertFalse(indexComplete(99, 0, 100))
    }

    @Test fun shareGrantsReadAccessToExactlyTheRequestedUris() {
        val uris = listOf(Uri.parse("content://photos/3"), Uri.parse("content://photos/9"))
        val one = photoShareIntent(uris.take(1))
        assertEquals(Intent.ACTION_SEND, one.action)
        assertEquals(uris.first(), one.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        val many = photoShareIntent(uris)
        assertEquals(Intent.ACTION_SEND_MULTIPLE, many.action)
        assertEquals(uris, many.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, many.flags)
        assertEquals(uris, List(many.clipData!!.itemCount) { many.clipData!!.getItemAt(it).uri })
    }
}
