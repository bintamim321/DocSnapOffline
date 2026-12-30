package com.docsnap.offline

import com.docsnap.offline.data.db.PageEntity
import com.docsnap.offline.data.db.PageStatus
import com.docsnap.offline.data.storage.MarkdownCommitter
import com.docsnap.offline.data.storage.PageCommitStore
import com.docsnap.offline.data.storage.ProjectStorageManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MarkdownCommitterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemoryCommitStore(private val slug: String) : PageCommitStore {
        val pages = mutableMapOf<Long, PageEntity>()
        var lastSeq = 0

        override suspend fun getProjectSlug(projectId: Long): String = slug

        override suspend fun getPagesOrdered(projectId: Long): List<PageEntity> =
            pages.values.sortedBy { it.sequenceIndex }

        override suspend fun markCommitted(pageId: Long, offset: Long, length: Int) {
            val p = pages[pageId] ?: return
            pages[pageId] = p.copy(
                status = PageStatus.COMPLETED,
                markdownOffsetBytes = offset,
                markdownLengthBytes = length
            )
        }

        override suspend fun updateLastCommittedSeq(projectId: Long, seq: Int) {
            lastSeq = seq
        }

        override suspend fun updatePageStatus(pageId: Long, status: PageStatus, error: String?) {
            val p = pages[pageId] ?: return
            pages[pageId] = p.copy(status = status, errorMessage = error)
        }

        override suspend fun stagePageMarkdown(pageId: Long, stagedPath: String) {
            val p = pages[pageId] ?: return
            pages[pageId] = p.copy(
                status = PageStatus.READY_TO_COMMIT,
                stagedMarkdownPath = stagedPath
            )
        }
    }

    @Test
    fun outOfOrderCompletion_commitsStrictlyInSequenceOrder() = runTest {
        val storage = ProjectStorageManager(tempFolder.root)
        val store = InMemoryCommitStore("Physics_Notes")
        store.pages[1L] = PageEntity(id = 1L, projectId = 1L, sequenceIndex = 1, rawImagePath = "p1.jpg")
        store.pages[2L] = PageEntity(id = 2L, projectId = 1L, sequenceIndex = 2, rawImagePath = "p2.jpg")
        store.pages[3L] = PageEntity(id = 3L, projectId = 1L, sequenceIndex = 3, rawImagePath = "p3.jpg")

        val committer = MarkdownCommitter(storage, store)

        // Page 3 finishes FIRST — must NOT be appended yet
        val c3 = committer.stageAndDrain(1L, 3L, 3, "Third page content.")
        assertEquals(0, c3)
        assertEquals(PageStatus.READY_TO_COMMIT, store.pages[3L]?.status)

        // Page 2 finishes SECOND — still blocked by Page 1
        val c2 = committer.stageAndDrain(1L, 2L, 2, "Second page content.")
        assertEquals(0, c2)

        // Page 1 finishes LAST — must drain 1 -> 2 -> 3 strictly in order!
        val c1 = committer.stageAndDrain(1L, 1L, 1, "First page content.")
        assertEquals(3, c1)
        assertEquals(3, store.lastSeq)

        val content = storage.documentFile("Physics_Notes").readText(Charsets.UTF_8)
        val idx1 = content.indexOf("<!-- Page 1 -->")
        val idx2 = content.indexOf("<!-- Page 2 -->")
        val idx3 = content.indexOf("<!-- Page 3 -->")
        assertTrue("Expected Page 1 < Page 2 < Page 3", idx1 in 0 until idx2 && idx2 < idx3)
    }

    @Test
    fun skipFailedPage_unblocksSubsequentPage() = runTest {
        val storage = ProjectStorageManager(tempFolder.root)
        val store = InMemoryCommitStore("Bangla_History")
        store.pages[1L] = PageEntity(id = 1L, projectId = 1L, sequenceIndex = 1, status = PageStatus.FAILED, rawImagePath = "p1.jpg")
        store.pages[2L] = PageEntity(id = 2L, projectId = 1L, sequenceIndex = 2, rawImagePath = "p2.jpg")

        val committer = MarkdownCommitter(storage, store)
        committer.stageAndDrain(1L, 2L, 2, "বাংলাদেশের ইতিহাস ও সংস্কৃতি")
        assertEquals(PageStatus.READY_TO_COMMIT, store.pages[2L]?.status)

        val drained = committer.skipPageAndDrain(1L, 1L)
        assertEquals(1, drained)
        assertEquals(PageStatus.SKIPPED_BY_USER, store.pages[1L]?.status)
        assertEquals(PageStatus.COMPLETED, store.pages[2L]?.status)
        assertTrue(storage.documentFile("Bangla_History").readText(Charsets.UTF_8).contains("বাংলাদেশের ইতিহাস ও সংস্কৃতি"))
    }
}
