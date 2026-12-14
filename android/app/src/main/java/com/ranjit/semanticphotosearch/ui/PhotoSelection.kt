package com.ranjit.semanticphotosearch.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal class PhotoSelection {
    var ids by mutableStateOf<Set<Long>>(emptySet())
        private set

    fun enter(id: Long) { ids = ids + id }
    fun toggle(id: Long) { ids = if (id in ids) ids - id else ids + id }
    fun retain(visible: Set<Long>) { ids = ids.intersect(visible) }
    fun clear() { ids = emptySet() }
}

internal fun indexComplete(indexed: Int, skipped: Int, galleryCount: Int): Boolean =
    indexed.toLong() + skipped.coerceAtLeast(0) >= galleryCount

internal fun photoShareIntent(uris: List<Uri>): Intent {
    require(uris.isNotEmpty())
    val multiple = uris.size > 1
    return Intent(if (multiple) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).apply {
        type = "image/*"
        if (multiple) putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        else putExtra(Intent.EXTRA_STREAM, uris.first())
        clipData = ClipData.newRawUri("Photo", uris.first()).apply {
            for (i in 1 until uris.size) addItem(ClipData.Item(uris[i]))
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
