package com.docsnap.offline.data.storage

import java.io.File
import java.util.Locale

/**
 * Manages the per-project on-disk directory layout:
 *   <root>/projects/<slug>/
 *     ├── document.md
 *     ├── assets/          (cropped diagrams: page_001_fig_01.png & thumbnails)
 *     ├── raw_pages/       (original captured photos)
 *     └── staged/          (per-page OCR markdown fragments awaiting serial commit)
 */
class ProjectStorageManager(private val baseDir: File) {

    val projectsRoot: File
        get() = File(baseDir, "projects").apply { mkdirs() }

    val exportsRoot: File
        get() = File(baseDir, "exports").apply { mkdirs() }

    fun projectDir(slug: String): File = File(projectsRoot, slug).apply { mkdirs() }

    fun assetsDir(slug: String): File = File(projectDir(slug), "assets").apply { mkdirs() }

    fun rawPagesDir(slug: String): File = File(projectDir(slug), "raw_pages").apply { mkdirs() }

    fun stagedDir(slug: String): File = File(projectDir(slug), "staged").apply { mkdirs() }

    fun documentFile(slug: String): File {
        val dir = projectDir(slug)
        val file = File(dir, "document.md")
        if (!file.exists()) {
            file.writeText("# ${slug.replace('_', ' ')}\n", Charsets.UTF_8)
        }
        return file
    }

    fun rawPageFile(slug: String, sequenceIndex: Int): File =
        File(rawPagesDir(slug), String.format(Locale.US, "page_%04d.jpg", sequenceIndex))

    fun dewarpedPageFile(slug: String, sequenceIndex: Int): File =
        File(stagedDir(slug), String.format(Locale.US, "page_%04d_dewarped.png", sequenceIndex))

    fun thumbnailFile(slug: String, sequenceIndex: Int): File =
        File(assetsDir(slug), String.format(Locale.US, "thumb_page_%04d.png", sequenceIndex))

    fun stagedMarkdownFile(slug: String, sequenceIndex: Int): File =
        File(stagedDir(slug), String.format(Locale.US, "page_%04d.md", sequenceIndex))

    fun figureRelativePath(sequenceIndex: Int, figureIndex: Int): String =
        String.format(Locale.US, "assets/page_%03d_fig_%02d.png", sequenceIndex, figureIndex)

    fun figureFile(slug: String, sequenceIndex: Int, figureIndex: Int): File =
        File(projectDir(slug), figureRelativePath(sequenceIndex, figureIndex)).apply {
            parentFile?.mkdirs()
        }

    fun deleteProjectDir(slug: String) {
        projectDir(slug).deleteRecursively()
    }

    companion object {
        fun toSlug(rawName: String): String {
            val cleaned = rawName.trim()
                .replace(Regex("[^\\p{L}\\p{N}_\\-\\s]"), "")
                .replace(Regex("[\\s\\-]+"), "_")
                .trim('_')
            return if (cleaned.isNotEmpty()) cleaned.take(64) else "Project_${System.currentTimeMillis()}"
        }
    }
}
