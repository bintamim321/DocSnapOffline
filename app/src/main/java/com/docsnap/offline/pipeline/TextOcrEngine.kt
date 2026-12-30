package com.docsnap.offline.pipeline

import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI

/**
 * Tesseract 5.5.1 (via Tesseract4Android 4.9.0, Apache-2.0) wrapper configured for
 * simultaneous English + Bengali (`eng+ben`) recognition, preserving Bengali conjuncts
 * (*juktakkhor*) accurately.
 *
 * Always explicitly calls `tess.recycle()` when finished with a page batch so native
 * heap memory is freed before heavier models (like Pix2Text-MFR) load.
 */
class TextOcrEngine(private val modelManager: ModelManager) : AutoCloseable {

    private var tess: TessBaseAPI? = null

    private fun ensureInitialized(): TessBaseAPI? {
        tess?.let { return it }
        val inv = modelManager.getInventory()
        val lang = when {
            inv.tesseractEngAvailable && inv.tesseractBenAvailable -> "eng+ben"
            inv.tesseractBenAvailable -> "ben"
            inv.tesseractEngAvailable -> "eng"
            else -> return null
        }
        return runCatching {
            TessBaseAPI().apply {
                val ok = init(modelManager.tessDataRootDir().absolutePath, lang, TessBaseAPI.OEM_LSTM_ONLY)
                if (!ok) {
                    recycle()
                    return null
                }
                pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
            }.also { tess = it }
        }.getOrNull()
    }

    fun recognizeRegion(sourceBitmap: Bitmap, box: BoundingBox, paddingPx: Int = 4): String {
        val api = ensureInitialized() ?: return ""
        val clamped = BoundingBox(
            left = box.left - paddingPx,
            top = box.top - paddingPx,
            right = box.right + paddingPx,
            bottom = box.bottom + paddingPx
        ).clamped(sourceBitmap.width, sourceBitmap.height)
        if (clamped.width < 4 || clamped.height < 4) return ""

        var crop: Bitmap? = null
        return try {
            crop = if (clamped.left == 0 && clamped.top == 0 &&
                clamped.width == sourceBitmap.width && clamped.height == sourceBitmap.height
            ) {
                sourceBitmap
            } else {
                Bitmap.createBitmap(sourceBitmap, clamped.left, clamped.top, clamped.width, clamped.height)
            }
            api.setImage(crop)
            api.utF8Text?.trim().orEmpty()
        } catch (_: Throwable) {
            ""
        } finally {
            api.clear()
            if (crop != null && crop !== sourceBitmap && !crop.isRecycled) {
                crop.recycle()
            }
        }
    }

    override fun close() {
        runCatching { tess?.recycle() }
        tess = null
    }
}
