package com.ranjit.semanticphotosearch.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.ranjit.semanticphotosearch.MainActivity
import com.ranjit.semanticphotosearch.data.db.AppDatabase
import com.ranjit.semanticphotosearch.data.db.EmbeddingCodec
import com.ranjit.semanticphotosearch.data.db.GalleryDiff
import com.ranjit.semanticphotosearch.data.db.PhotoEmbeddingEntity
import com.ranjit.semanticphotosearch.media.GalleryMediaItem
import com.ranjit.semanticphotosearch.media.MediaStoreScanner
import com.ranjit.semanticphotosearch.media.PhotoAccess
import com.ranjit.semanticphotosearch.media.photoAccess
import com.ranjit.semanticphotosearch.ml.ClipEncoderManager
import com.ranjit.semanticphotosearch.similarity.PerceptualHash
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

class GalleryIndexWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val dao by lazy { AppDatabase.getInstance(applicationContext).photoEmbeddingDao() }

    override suspend fun getForegroundInfo(): ForegroundInfo = createForegroundInfo(0, 0)

    private fun createForegroundInfo(processed: Int, total: Int): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Gallery indexing", NotificationManager.IMPORTANCE_LOW).apply {
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                },
            )
        }
        val openApp = PendingIntent.getActivity(
            applicationContext, 0,
            Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_gallery)
            .setContentTitle("Indexing photos")
            .setContentText(if (total == 0) "Checking for changes…" else "$processed of $total processed")
            .setContentIntent(openApp)
            .setProgress(total, processed, total == 0)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private suspend fun updateForeground(processed: Int, total: Int) {
        try {
            setForeground(createForegroundInfo(processed, total))
        } catch (cancelled: CancellationException) {
            // CancellationException also extends IllegalStateException.
            throw cancelled
        } catch (error: IllegalStateException) {
            // Android 12+ can deny foreground promotion when JobScheduler retries in background.
            Log.w("GalleryIndex", "Foreground promotion unavailable, continuing with checkpoints", error)
        }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            // A replacement run must wait for the stopped worker's final checkpoint.
            indexLock.withLock { reconcile() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            Result.failure(workDataOf("error" to "Photo access changed. Check permissions and try again."))
        } catch (error: IOException) {
            Log.w("GalleryIndex", "Gallery or model unavailable", error)
            if (runAttemptCount < 2) Result.retry()
            else Result.failure(workDataOf("error" to "Unable to read photos or model files."))
        } catch (error: Exception) {
            Log.e("GalleryIndex", "Indexing failed", error)
            Result.failure(workDataOf("error" to "Indexing failed. Check storage and try again."))
        }
    }

    private suspend fun checkActive() {
        currentCoroutineContext().ensureActive()
        if (isStopped) throw CancellationException("Indexing stopped")
    }

    private suspend fun reconcile(): Result {
        val access = applicationContext.photoAccess()
        if (access == PhotoAccess.DENIED) throw SecurityException()
        updateForeground(0, 0)
        val gallery = MediaStoreScanner.scanAll(applicationContext)
        val diff = GalleryDiff.compute(gallery, dao.getMetadataSnapshot())
        checkActive()
        if (applicationContext.photoAccess() != access) throw SecurityException()

        // A limited MediaStore query cannot distinguish hidden photos from deleted photos.
        if (access == PhotoAccess.FULL) {
            for (ids in diff.toDeleteIds.chunked(500)) {
                checkActive()
                dao.deleteByIds(ids)
            }
        }

        val total = diff.toIndex.size
        var processed = 0
        var skipped = 0
        fun progress() = workDataOf(
            "processed" to processed, "total" to total, "skipped" to skipped,
        )
        setProgress(progress())
        if (total == 0) return Result.success(progress())
        updateForeground(0, total)

        val manager = ClipEncoderManager(applicationContext)
        try {
            for (batch in diff.toIndex.asSequence().chunked(16)) {
                val completed = ArrayList<PhotoEmbeddingEntity>(batch.size)
                try {
                    for (photo in batch) {
                        checkActive()
                        val row = encode(manager, photo)
                        if (row == null) skipped++ else completed.add(row)
                        processed++
                        if (processed % 16 != 0 && processed < total) setProgress(progress())
                    }
                } finally {
                    // Cancellation can arrive during inference or a progress update.
                    if (completed.isNotEmpty()) {
                        withContext(NonCancellable) { dao.upsertBatch(completed) }
                    }
                }
                checkActive()
                setProgress(progress())
                updateForeground(processed, total)
            }
            return Result.success(progress())
        } finally {
            manager.releaseImageEncoder()
        }
    }

    private fun encode(manager: ClipEncoderManager, photo: GalleryMediaItem): PhotoEmbeddingEntity? {
        val bitmap = MediaStoreScanner.decodeSampledBitmap(applicationContext.contentResolver, photo.contentUri)
            ?: return null
        return try {
            PhotoEmbeddingEntity(
                mediaId = photo.mediaId,
                contentUri = photo.contentUri.toString(),
                dateModified = photo.dateModified,
                fileSize = photo.fileSize,
                embedding = EmbeddingCodec.encode(manager.encodeImage(bitmap)),
                dHash = PerceptualHash.computeDHash(bitmap),
            )
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val CHANNEL = "gallery_indexing"
        const val NOTIFICATION_ID = 1001
        val indexLock = Mutex()
    }
}
