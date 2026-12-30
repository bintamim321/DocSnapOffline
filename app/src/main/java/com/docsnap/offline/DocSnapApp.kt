package com.docsnap.offline

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.docsnap.offline.data.db.DocSnapDatabase
import com.docsnap.offline.data.storage.MarkdownCommitter
import com.docsnap.offline.data.storage.ProjectExporter
import com.docsnap.offline.data.storage.ProjectStorageManager
import com.docsnap.offline.data.storage.RoomPageCommitStore
import com.docsnap.offline.pipeline.ModelManager

class DocSnapApp : Application() {
    lateinit var database: DocSnapDatabase
        private set
    lateinit var storage: ProjectStorageManager
        private set
    lateinit var committer: MarkdownCommitter
        private set
    lateinit var exporter: ProjectExporter
        private set
    lateinit var modelManager: ModelManager
        private set

    override fun onCreate() {
        super.onCreate()
        database = DocSnapDatabase.getInstance(this)
        storage = ProjectStorageManager(filesDir)
        committer = MarkdownCommitter(
            storage = storage,
            store = RoomPageCommitStore(database.projectDao(), database.pageDao())
        )
        exporter = ProjectExporter(storage)
        modelManager = ModelManager(this)
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                OCR_CHANNEL_ID,
                getString(R.string.ocr_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Background on-device OCR queue status"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val OCR_CHANNEL_ID = "docsnap_ocr_channel"
    }
}
