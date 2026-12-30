package com.docsnap.offline.data.storage

import com.docsnap.offline.data.db.PageEntity
import com.docsnap.offline.data.db.PageStatus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

/**
 * Abstraction over Room DAOs so MarkdownCommitter can be unit-tested deterministically
 * for out-of-order completion and crash-safe serial commits.
 */
interface PageCommitStore {
    suspend fun getProjectSlug(projectId: Long): String?
    suspend fun getPagesOrdered(projectId: Long): List<PageEntity>
    suspend fun markCommitted(pageId: Long, offset: Long, length: Int)
    suspend fun updateLastCommittedSeq(projectId: Long, seq: Int)
    suspend fun updatePageStatus(pageId: Long, status: PageStatus, error: String? = null)
    suspend fun stagePageMarkdown(pageId: Long, stagedPath: String)
}

/**
 * Mutex-locked strict serial commit engine.
 *
 * Guarantees that even when workers finish out of order (e.g., Page 3 before Page 1),
 * `document.md` is appended strictly in ascending capture order (1 -> 2 -> 3) using
 * UTF-8 buffered writes followed by `fsync()`, with explicit `<!-- Page N -->` markers
 * so any page can later be rebuilt, replaced, or removed cleanly.
 */
class MarkdownCommitter(
    private val storage: ProjectStorageManager,
    private val store: PageCommitStore
) {
    private val mutex = Mutex()

    /**
     * Stages a page's generated Markdown fragment to disk and immediately drains
     * all contiguous READY_TO_COMMIT pages in strict sequence order.
     */
    suspend fun stageAndDrain(projectId: Long, pageId: Long, sequenceIndex: Int, markdownBody: String): Int {
        return mutex.withLock {
            val slug = store.getProjectSlug(projectId) ?: return@withLock 0
            val stagedFile = storage.stagedMarkdownFile(slug, sequenceIndex)
            writeAtomically(stagedFile, markdownBody)
            store.stagePageMarkdown(pageId, stagedFile.absolutePath)
            drainContiguousLocked(projectId, slug)
        }
    }

    /**
     * Marks a failed page as SKIPPED_BY_USER and unblocks subsequent queued pages.
     */
    suspend fun skipPageAndDrain(projectId: Long, pageId: Long): Int {
        return mutex.withLock {
            val slug = store.getProjectSlug(projectId) ?: return@withLock 0
            store.updatePageStatus(pageId, PageStatus.SKIPPED_BY_USER, error = null)
            drainContiguousLocked(projectId, slug)
        }
    }

    /**
     * Rebuilds `document.md` atomically from all COMPLETED pages in strict order.
     * Used after deleting a page or re-running OCR on an earlier page.
     */
    suspend fun rebuildDocument(projectId: Long) {
        mutex.withLock {
            val slug = store.getProjectSlug(projectId) ?: return@withLock
            val docFile = storage.documentFile(slug)
            val tmpFile = File(docFile.parentFile, "document.md.tmp")
            val header = "# ${slug.replace('_', ' ')}\n"
            val builder = StringBuilder(header)

            val pages = store.getPagesOrdered(projectId)
            var lastCommitted = 0
            FileOutputStream(tmpFile).use { fos ->
                val headerBytes = header.toByteArray(StandardCharsets.UTF_8)
                fos.write(headerBytes)
                var currentOffset = headerBytes.size.toLong()

                for (page in pages) {
                    if (page.status == PageStatus.COMPLETED) {
                        val staged = page.stagedMarkdownPath?.let { File(it) }
                        if (staged != null && staged.exists()) {
                            val body = staged.readText(Charsets.UTF_8)
                            val chunk = formatPageChunk(page.sequenceIndex, body)
                            val bytes = chunk.toByteArray(StandardCharsets.UTF_8)
                            fos.write(bytes)
                            store.markCommitted(page.id, currentOffset, bytes.size)
                            currentOffset += bytes.size
                            lastCommitted = page.sequenceIndex
                            builder.append(chunk)
                        }
                    } else if (page.status == PageStatus.SKIPPED_BY_USER) {
                        lastCommitted = page.sequenceIndex
                    } else {
                        break
                    }
                }
                fos.flush()
                fos.fd.sync()
            }

            if (!tmpFile.renameTo(docFile)) {
                tmpFile.copyTo(docFile, overwrite = true)
                tmpFile.delete()
            }
            store.updateLastCommittedSeq(projectId, lastCommitted)
        }
    }

    private suspend fun drainContiguousLocked(projectId: Long, slug: String): Int {
        val pages = store.getPagesOrdered(projectId)
        val docFile = storage.documentFile(slug)
        var committedCount = 0
        var lastSeq = 0

        for (page in pages) {
            when (page.status) {
                PageStatus.COMPLETED, PageStatus.SKIPPED_BY_USER -> {
                    lastSeq = page.sequenceIndex
                }
                PageStatus.READY_TO_COMMIT -> {
                    val staged = page.stagedMarkdownPath?.let { File(it) }
                    val body = if (staged != null && staged.exists()) {
                        staged.readText(Charsets.UTF_8)
                    } else {
                        ""
                    }
                    val chunk = formatPageChunk(page.sequenceIndex, body)
                    val bytes = chunk.toByteArray(StandardCharsets.UTF_8)
                    val offset = docFile.length()

                    FileOutputStream(docFile, true).use { fos ->
                        fos.write(bytes)
                        fos.flush()
                        fos.fd.sync()
                    }

                    store.markCommitted(page.id, offset, bytes.size)
                    lastSeq = page.sequenceIndex
                    store.updateLastCommittedSeq(projectId, lastSeq)
                    committedCount++
                }
                PageStatus.PENDING, PageStatus.PROCESSING, PageStatus.FAILED -> {
                    // Strict serial barrier: do not commit Page N+1 until Page N resolves.
                    break
                }
            }
        }
        return committedCount
    }

    private fun formatPageChunk(sequenceIndex: Int, body: String): String {
        val trimmed = body.trim()
        return "\n\n<!-- Page $sequenceIndex -->\n\n$trimmed\n"
    }

    private fun writeAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(content.toByteArray(StandardCharsets.UTF_8))
            fos.flush()
            fos.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }
}
