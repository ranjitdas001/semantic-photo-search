package com.ranjit.semanticphotosearch.data.db

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomMigrationTest {
    @Test fun upgradeAndBackfillPreserveOriginalBytes() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-test.db"
        val uri = "content://media/external/images/media/42"
        val fp32Version = "clip-vit-base-patch32-v1"
        val bytes = ByteArray(2048) { (it % 113).toByte() }
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { v1 ->
            v1.execSQL("""CREATE TABLE photo_embeddings (
                mediaId INTEGER NOT NULL PRIMARY KEY, contentUri TEXT NOT NULL,
                dateModified INTEGER NOT NULL, fileSize INTEGER NOT NULL,
                embedding BLOB NOT NULL, modelVersion TEXT NOT NULL)""")
            v1.execSQL("INSERT INTO photo_embeddings VALUES (42, ?, 100, 123, ?, ?)",
                arrayOf(uri, bytes, fp32Version))
            v1.version = 1
        }
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_1_2).build()
        try {
            val dao = db.photoEmbeddingDao()
            val original = PhotoEmbeddingEntity(42, uri, 100, 123, bytes, modelVersion = fp32Version)
            assertNotEquals(MODEL_VERSION, original.modelVersion)
            assertEquals(original, dao.getForScan(listOf(42L)).single())
            val updated = original.copy(dHash = Long.MIN_VALUE, sha256 = "a".repeat(64))
            dao.saveHashes(listOf(updated))
            val saved = dao.getForScan(listOf(42L)).single()
            assertEquals(updated, saved)
            assertArrayEquals(bytes, saved.embedding)
            assertEquals(2, db.openHelper.readableDatabase.version)
            dao.upsertBatch(listOf(original.copy(dateModified = 101)))
            dao.saveHashes(listOf(updated))
            assertNull(dao.getForScan(listOf(42L)).single().dHash)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
