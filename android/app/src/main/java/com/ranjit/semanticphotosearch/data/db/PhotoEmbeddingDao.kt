package com.ranjit.semanticphotosearch.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface PhotoEmbeddingDao {
    @Query("SELECT * FROM photo_embeddings")
    fun observeAll(): Flow<List<PhotoEmbeddingEntity>>

    @Query("SELECT COUNT(*) FROM photo_embeddings")
    fun observeCount(): Flow<Int>

    @Query("SELECT mediaId FROM photo_embeddings")
    fun observeIds(): Flow<List<Long>>

    @Query("SELECT mediaId, dateModified, fileSize, modelVersion FROM photo_embeddings")
    suspend fun getMetadataSnapshot(): List<MediaMetadataRow>

    @Query("SELECT * FROM photo_embeddings WHERE mediaId IN (:ids)")
    suspend fun getForScan(ids: List<Long>): List<PhotoEmbeddingEntity>

    @Query("UPDATE photo_embeddings SET dHash = :dHash WHERE mediaId = :mediaId")
    suspend fun updateDHash(mediaId: Long, dHash: Long)

    @Query("UPDATE photo_embeddings SET sha256 = :sha256 WHERE mediaId = :mediaId")
    suspend fun updateSha256(mediaId: Long, sha256: String)

    // A concurrent index update may have replaced a photo since the scan began.
    @Transaction
    suspend fun saveHashes(rows: List<PhotoEmbeddingEntity>) {
        val current = getForScan(rows.map { it.mediaId }).associateBy { it.mediaId }
        for (row in rows) {
            val stored = current[row.mediaId] ?: continue
            if (row.dateModified != stored.dateModified || row.fileSize != stored.fileSize ||
                row.contentUri != stored.contentUri || row.modelVersion != stored.modelVersion) continue
            if (stored.dHash == null) row.dHash?.let { updateDHash(row.mediaId, it) }
            if (stored.sha256 == null) row.sha256?.let { updateSha256(row.mediaId, it) }
        }
    }

    @Upsert
    suspend fun upsertBatch(items: List<PhotoEmbeddingEntity>)

    @Query("DELETE FROM photo_embeddings WHERE mediaId IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)
}
