package com.ranjit.semanticphotosearch.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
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

    @Upsert
    suspend fun upsertBatch(items: List<PhotoEmbeddingEntity>)

    @Query("DELETE FROM photo_embeddings WHERE mediaId IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)
}
