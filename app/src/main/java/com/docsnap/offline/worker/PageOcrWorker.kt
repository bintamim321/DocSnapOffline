package com.docsnap.offline.worker

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.docsnap.offline.DocSnapApp
import com.docsnap.offline.R
import com.docsnap.offline.data.db.PageStatus
import com.docsnap.offline.pipeline.DocumentPipeline
import java.io.File

/**
 * Persistent foreground WorkManager worker that processes one queued page at a time.
 * Uses `FOREGROUND_SERVICE_TYPE_DATA_SYNC` so Android does not kill active OCR jobs
 * when the screen locks or the user switches apps.
 */
class PageOcrWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val pageId = inputData.getLong(KEY_PAGE_ID, -1L)
        if (pageId <= 0L) return Result.failure()

        val app = applicationContext as DocSnapApp
        val pageDao = app.database.pageDao()
        val projectDao = app.database.projectDao()

        val page = pageDao.getById(pageId) ?: return Result.failure()
        val project = projectDao.getById(page.projectId) ?: return Result.failure()

        setForegroundSafe(
            projectName = project.name,
            sequenceIndex = page.sequenceIndex
        )

        pageDao.updateStatus(pageId, PageStatus.PROCESSING)

        return try {
            val rawFile = File(page.rawImagePath)
            if (!rawFile.exists()) {
                pageDao.updateStatus(pageId, PageStatus.FAILED, "Source image missing on disk")
                return Result.failure()
            }

            val pipeline = DocumentPipeline(
                storage = app.storage,
                modelManager = app.modelManager
            )
            val result = pipeline.processPage(
                slug = project.slug,
                sequenceIndex = page.sequenceIndex,
                rawImageFile = rawFile
            )

            app.committer.stageAndDrain(
                projectId = project.id,
                pageId = page.id,
                sequenceIndex = page.sequenceIndex,
                markdownBody = result.markdownBody
            )

            Result.success()
        } catch (t: Throwable) {
            val nextRetry = page.retryCount + 1
            pageDao.update(
                page.copy(
                    status = PageStatus.FAILED,
                    retryCount = nextRetry,
                    errorMessage = t.message ?: "Unexpected on-device OCR error"
                )
            )
            if (nextRetry < MAX_RETRIES) Result.retry() else Result.failure()
        }
    }

    private suspend fun setForegroundSafe(projectName: String, sequenceIndex: Int) {
        val notification = NotificationCompat.Builder(applicationContext, DocSnapApp.OCR_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle(applicationContext.getString(R.string.ocr_notification_title))
            .setContentText("$projectName • Page $sequenceIndex")
            .setOngoing(true)
            .setSilent(true)
            .build()

        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
        runCatching { setForeground(info) }
    }

    companion object {
        const val KEY_PAGE_ID = "page_id"
        private const val NOTIFICATION_ID = 4201
        private const val MAX_RETRIES = 3
    }
}
