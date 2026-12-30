package com.docsnap.offline.pipeline

import android.graphics.Bitmap
import com.docsnap.offline.data.storage.ProjectStorageManager
import java.io.FileOutputStream

/**
 * Crops diagram, chart, and illustration regions directly from the high-resolution
 * dewarped page image into `assets/page_00X_fig_0Y.png` and immediately recycles
 * the temporary cropped Bitmap.
 */
class DiagramCropper(private val storage: ProjectStorageManager) {

    fun cropAndSave(
        sourceBitmap: Bitmap,
        slug: String,
        sequenceIndex: Int,
        figureIndex: Int,
        box: BoundingBox,
        paddingPx: Int = 8
    ): String {
        val padded = BoundingBox(
            left = box.left - paddingPx,
            top = box.top - paddingPx,
            right = box.right + paddingPx,
            bottom = box.bottom + paddingPx
        ).clamped(sourceBitmap.width, sourceBitmap.height)

        val relPath = storage.figureRelativePath(sequenceIndex, figureIndex)
        val outFile = storage.figureFile(slug, sequenceIndex, figureIndex)
        if (padded.width <= 0 || padded.height <= 0) return relPath

        val cropped = Bitmap.createBitmap(
            sourceBitmap,
            padded.left,
            padded.top,
            padded.width,
            padded.height
        )
        try {
            FileOutputStream(outFile).use { fos ->
                cropped.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
        } finally {
            if (cropped !== sourceBitmap && !cropped.isRecycled) {
                cropped.recycle()
            }
        }
        return relPath
    }
}
