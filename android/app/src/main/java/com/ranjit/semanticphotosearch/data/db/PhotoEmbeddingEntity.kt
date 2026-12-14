package com.ranjit.semanticphotosearch.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

const val MODEL_VERSION = "clip-vit-base-patch32-8da8w-v1"

@Entity(tableName = "photo_embeddings")
data class PhotoEmbeddingEntity(
    @PrimaryKey val mediaId: Long,
    val contentUri: String,
    val dateModified: Long,
    val fileSize: Long,
    val embedding: ByteArray,
    val modelVersion: String = MODEL_VERSION,
    val dHash: Long? = null,
    val sha256: String? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is PhotoEmbeddingEntity &&
            mediaId == other.mediaId && contentUri == other.contentUri &&
            dateModified == other.dateModified && fileSize == other.fileSize &&
            modelVersion == other.modelVersion && dHash == other.dHash &&
            sha256 == other.sha256 && embedding.contentEquals(other.embedding))

    override fun hashCode(): Int {
        var result = mediaId.hashCode()
        result = 31 * result + contentUri.hashCode()
        result = 31 * result + dateModified.hashCode()
        result = 31 * result + fileSize.hashCode()
        result = 31 * result + embedding.contentHashCode()
        result = 31 * result + modelVersion.hashCode()
        result = 31 * result + dHash.hashCode()
        return 31 * result + sha256.hashCode()
    }
}
