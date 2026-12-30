package com.docsnap.offline.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/**
 * Enqueues captured pages into a unique serial WorkManager chain per project so
 * memory stays strictly bounded to 1 active OCR pipeline at a time.
 */
object OcrQueueScheduler {

    fun enqueuePage(context: Context, projectId: Long, pageId: Long) {
        val request = OneTimeWorkRequestBuilder<PageOcrWorker>()
            .setInputData(workDataOf(PageOcrWorker.KEY_PAGE_ID to pageId))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag("project_$projectId")
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "ocr_queue_project_$projectId",
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request
        )
    }
}
