package com.docsnap.offline.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAtMs DESC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :projectId LIMIT 1")
    suspend fun getById(projectId: Long): ProjectEntity?

    @Query("SELECT * FROM projects WHERE slug = :slug LIMIT 1")
    suspend fun getBySlug(slug: String): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(project: ProjectEntity): Long

    @Update
    suspend fun update(project: ProjectEntity)

    @Query("UPDATE projects SET lastCommittedSeq = :seq, updatedAtMs = :now WHERE id = :projectId")
    suspend fun updateLastCommittedSeq(projectId: Long, seq: Int, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM projects WHERE id = :projectId")
    suspend fun deleteById(projectId: Long)
}

@Dao
interface PageDao {
    @Query("SELECT * FROM pages WHERE projectId = :projectId ORDER BY sequenceIndex ASC")
    fun observeByProject(projectId: Long): Flow<List<PageEntity>>

    @Query("SELECT * FROM pages WHERE projectId = :projectId ORDER BY sequenceIndex ASC")
    suspend fun getByProject(projectId: Long): List<PageEntity>

    @Query("SELECT * FROM pages WHERE id = :pageId LIMIT 1")
    suspend fun getById(pageId: Long): PageEntity?

    @Query("SELECT COALESCE(MAX(sequenceIndex), 0) FROM pages WHERE projectId = :projectId")
    suspend fun getMaxSequenceIndex(projectId: Long): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(page: PageEntity): Long

    @Update
    suspend fun update(page: PageEntity)

    @Query("UPDATE pages SET status = :status, errorMessage = :error WHERE id = :pageId")
    suspend fun updateStatus(pageId: Long, status: PageStatus, error: String? = null)

    @Query(
        """
        UPDATE pages
        SET status = :status,
            stagedMarkdownPath = :stagedPath,
            dewarpedImagePath = :dewarpedPath,
            errorMessage = NULL
        WHERE id = :pageId
        """
    )
    suspend fun markStaged(
        pageId: Long,
        status: PageStatus = PageStatus.READY_TO_COMMIT,
        stagedPath: String,
        dewarpedPath: String?
    )

    @Query(
        """
        UPDATE pages
        SET status = :status,
            markdownOffsetBytes = :offset,
            markdownLengthBytes = :length,
            completedAtMs = :completedAt,
            errorMessage = NULL
        WHERE id = :pageId
        """
    )
    suspend fun markCommitted(
        pageId: Long,
        status: PageStatus = PageStatus.COMPLETED,
        offset: Long,
        length: Int,
        completedAt: Long = System.currentTimeMillis()
    )

    @Query("DELETE FROM pages WHERE id = :pageId")
    suspend fun deleteById(pageId: Long)
}
