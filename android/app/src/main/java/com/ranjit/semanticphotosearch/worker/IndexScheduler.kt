package com.ranjit.semanticphotosearch.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.concurrent.TimeUnit

object IndexScheduler {
    private const val NAME = "gallery_incremental_index"

    internal fun newRequest() = OneTimeWorkRequestBuilder<GalleryIndexWorker>()
        .setBackoffCriteria(BackoffPolicy.LINEAR, WorkRequest.MIN_BACKOFF_MILLIS, TimeUnit.MILLISECONDS)
        .build()

    fun enqueueIncrementalIndex(context: Context) =
        WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, newRequest())

    fun restartIncrementalIndex(context: Context) =
        WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, newRequest())

    fun cancelIndexing(context: Context) = WorkManager.getInstance(context).cancelUniqueWork(NAME)

    fun observeWorkInfo(context: Context): Flow<WorkInfo?> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(NAME).map { jobs ->
            jobs.firstOrNull { !it.state.isFinished } ?: jobs.firstOrNull()
        }
}
