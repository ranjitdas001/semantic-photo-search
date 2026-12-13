package com.ranjit.semanticphotosearch.data.db

import com.ranjit.semanticphotosearch.media.GalleryMediaItem

data class GalleryDiff(
    val toIndex: List<GalleryMediaItem>,
    val toDeleteIds: List<Long>,
) {
    companion object {
        fun compute(
            gallery: List<GalleryMediaItem>,
            snapshot: List<MediaMetadataRow>,
            modelVersion: String = MODEL_VERSION,
        ): GalleryDiff {
            val remaining = snapshot.associateByTo(linkedMapOf()) { it.mediaId }
            val pending = gallery.filter { photo ->
                val row = remaining.remove(photo.mediaId)
                row == null || row.dateModified != photo.dateModified ||
                    row.fileSize != photo.fileSize || row.modelVersion != modelVersion
            }
            return GalleryDiff(pending, remaining.keys.toList())
        }
    }
}
