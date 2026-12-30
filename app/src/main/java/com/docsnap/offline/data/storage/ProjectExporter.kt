package com.docsnap.offline.data.storage

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Exports a project's `document.md` + `assets/` folder as a portable `.zip` archive
 * or copies them directly to a user-selected folder via Android SAF.
 */
class ProjectExporter(private val storage: ProjectStorageManager) {

    fun exportAsZip(slug: String): File {
        val docFile = storage.documentFile(slug)
        val assetsDir = storage.assetsDir(slug)
        val outZip = File(storage.exportsRoot, "${slug}.zip")

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outZip))).use { zos ->
            addFileToZip(zos, docFile, "document.md")
            if (assetsDir.exists()) {
                assetsDir.walkTopDown()
                    .filter { it.isFile && !it.name.startsWith("thumb_") }
                    .forEach { file ->
                        val entryName = "assets/${file.relativeTo(assetsDir).invariantSeparatorsPath}"
                        addFileToZip(zos, file, entryName)
                    }
            }
        }
        return outZip
    }

    fun exportToSafFolder(context: Context, slug: String, treeUri: Uri): Int {
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IllegalStateException("Cannot access selected folder")
        val targetDir = rootDoc.findFile(slug)?.takeIf { it.isDirectory }
            ?: rootDoc.createDirectory(slug)
            ?: throw IllegalStateException("Failed to create folder $slug")

        var copied = 0
        val docFile = storage.documentFile(slug)
        val mdTarget = targetDir.findFile("document.md")
            ?: targetDir.createFile("text/markdown", "document.md")
        if (mdTarget != null) {
            context.contentResolver.openOutputStream(mdTarget.uri, "wt")?.use { out ->
                docFile.inputStream().use { it.copyTo(out) }
            }
            copied++
        }

        val assetsDir = storage.assetsDir(slug)
        val assetFiles = assetsDir.listFiles()?.filter { it.isFile && !it.name.startsWith("thumb_") }.orEmpty()
        if (assetFiles.isNotEmpty()) {
            val targetAssets = targetDir.findFile("assets")?.takeIf { it.isDirectory }
                ?: targetDir.createDirectory("assets")
            if (targetAssets != null) {
                for (asset in assetFiles) {
                    val mime = when (asset.extension.lowercase()) {
                        "png" -> "image/png"
                        "webp" -> "image/webp"
                        else -> "application/octet-stream"
                    }
                    val dest = targetAssets.findFile(asset.name)
                        ?: targetAssets.createFile(mime, asset.name)
                    if (dest != null) {
                        context.contentResolver.openOutputStream(dest.uri, "w")?.use { out ->
                            asset.inputStream().use { it.copyTo(out) }
                        }
                        copied++
                    }
                }
            }
        }
        return copied
    }

    private fun addFileToZip(zos: ZipOutputStream, file: File, entryName: String) {
        if (!file.exists()) return
        val entry = ZipEntry(entryName)
        zos.putNextEntry(entry)
        FileInputStream(file).use { input ->
            input.copyTo(zos, bufferSize = 8192)
        }
        zos.closeEntry()
    }
}
