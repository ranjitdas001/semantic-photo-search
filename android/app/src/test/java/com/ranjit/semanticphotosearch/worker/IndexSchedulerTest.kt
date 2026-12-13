package com.ranjit.semanticphotosearch.worker

import androidx.work.BackoffPolicy
import androidx.work.WorkRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class IndexSchedulerTest {
    @Test
    fun freshRequestsUseMinimumLinearBackoffWithoutInitialDelay() {
        val request = IndexScheduler.newRequest()
        val spec = request.workSpec
        assertEquals(GalleryIndexWorker::class.java.name, spec.workerClassName)
        assertEquals(BackoffPolicy.LINEAR, spec.backoffPolicy)
        assertEquals(WorkRequest.MIN_BACKOFF_MILLIS, spec.backoffDelayDuration)
        assertEquals(0L, spec.initialDelay)
        assertNotEquals(request.id, IndexScheduler.newRequest().id)
    }
}
