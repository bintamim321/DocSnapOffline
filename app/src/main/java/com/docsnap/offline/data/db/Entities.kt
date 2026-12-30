package com.docsnap.offline.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class PageStatus {
    /** Waiting to be picked up by background worker. */
    PENDING,
    /** Currently running preprocessing / layout / OCR. */
    PROCESSING,
    /** OCR finished and staged Markdown is ready, waiting for Page N-1 to commit. */
    READY_TO_COMMIT,
    /** Strictly committed and fsync'd into document.md. */
    COMPLETED,
    /** Processing failed; eligible for retry or skip. */
    FAILED,
    /** User skipped this page so subsequent pages are never blocked. */
    SKIPPED_BY_USER
}

@Entity(
    tableName = "projects",
    indices = [Index(value = ["slug"], unique = true)]
)
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val slug: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val lastCommittedSeq: Int = 0
)

@Entity(
    tableName = "pages",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["projectId", "sequenceIndex"], unique = true),
        Index(value = ["status"])
    ]
)
data class PageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long,
    val sequenceIndex: Int,
    val status: PageStatus = PageStatus.PENDING,
    val rawImagePath: String,
    val dewarpedImagePath: String? = null,
    val thumbnailPath: String? = null,
    val stagedMarkdownPath: String? = null,
    val markdownOffsetBytes: Long = -1L,
    val markdownLengthBytes: Int = 0,
    val retryCount: Int = 0,
    val errorMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val completedAtMs: Long? = null
)
