package com.docsnap.offline.data.storage

import com.docsnap.offline.data.db.PageDao
import com.docsnap.offline.data.db.PageEntity
import com.docsnap.offline.data.db.PageStatus
import com.docsnap.offline.data.db.ProjectDao

class RoomPageCommitStore(
    private val projectDao: ProjectDao,
    private val pageDao: PageDao
) : PageCommitStore {
    override suspend fun getProjectSlug(projectId: Long): String? =
        projectDao.getById(projectId)?.slug

    override suspend fun getPagesOrdered(projectId: Long): List<PageEntity> =
        pageDao.getByProject(projectId)

    override suspend fun markCommitted(pageId: Long, offset: Long, length: Int) {
        pageDao.markCommitted(pageId, PageStatus.COMPLETED, offset, length)
    }

    override suspend fun updateLastCommittedSeq(projectId: Long, seq: Int) {
        projectDao.updateLastCommittedSeq(projectId, seq)
    }

    override suspend fun updatePageStatus(pageId: Long, status: PageStatus, error: String?) {
        pageDao.updateStatus(pageId, status, error)
    }

    override suspend fun stagePageMarkdown(pageId: Long, stagedPath: String) {
        val current = pageDao.getById(pageId)
        pageDao.markStaged(
            pageId = pageId,
            status = PageStatus.READY_TO_COMMIT,
            stagedPath = stagedPath,
            dewarpedPath = current?.dewarpedImagePath
        )
    }
}
