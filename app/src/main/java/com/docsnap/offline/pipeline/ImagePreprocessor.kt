package com.docsnap.offline.pipeline

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.FileOutputStream
import kotlin.math.hypot
import kotlin.math.max

data class NormalizedCorner(val x: Float, val y: Float)

/**
 * OpenCV-based document edge detection, perspective transform (dewarp),
 * shadow removal, and contrast enhancement.
 *
 * Always releases native OpenCV `Mat` objects in `try/finally` blocks and recycles
 * intermediate Android `Bitmap`s to keep RSS well below 1.2 GB.
 */
class ImagePreprocessor {

    private val openCvReady: Boolean by lazy {
        runCatching { OpenCVLoader.initLocal() }.getOrDefault(false)
    }

    /**
     * Fast quad detection for live CameraX `ImageAnalysis` overlay frames.
     * Returns 4 normalized corners `[TL, TR, BR, BL]` in `[0f, 1f]`, or null if none found.
     */
    fun detectDocumentCorners(bitmap: Bitmap): List<NormalizedCorner>? {
        if (!openCvReady) return null
        val src = Mat()
        val gray = Mat()
        val blurred = Mat()
        val edges = Mat()
        val hierarchy = Mat()
        try {
            Utils.bitmapToMat(bitmap, src)
            Imgproc.cvtColor(src, gray, Imgproc.COLOR_RGBA2GRAY)
            Imgproc.GaussianBlur(gray, blurred, Size(5.0, 5.0), 0.0)
            Imgproc.Canny(blurred, edges, 60.0, 180.0)

            val contours = mutableListOf<MatOfPoint>()
            Imgproc.findContours(edges, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
            val minArea = (src.width() * src.height()) * 0.15

            var bestQuad: Array<Point>? = null
            var bestArea = minArea

            for (contour in contours) {
                val c2f = MatOfPoint2f(*contour.toArray())
                val approx = MatOfPoint2f()
                try {
                    val peri = Imgproc.arcLength(c2f, true)
                    Imgproc.approxPolyDP(c2f, approx, 0.02 * peri, true)
                    if (approx.total() == 4L) {
                        val area = Imgproc.contourArea(approx)
                        if (area > bestArea) {
                            bestArea = area
                            bestQuad = approx.toArray()
                        }
                    }
                } finally {
                    c2f.release()
                    approx.release()
                    contour.release()
                }
            }

            return bestQuad?.let { pts ->
                val ordered = orderCorners(pts)
                ordered.map {
                    NormalizedCorner(
                        x = (it.x / src.width()).toFloat().coerceIn(0f, 1f),
                        y = (it.y / src.height()).toFloat().coerceIn(0f, 1f)
                    )
                }
            }
        } catch (_: Throwable) {
            return null
        } finally {
            src.release()
            gray.release()
            blurred.release()
            edges.release()
            hierarchy.release()
        }
    }

    /**
     * Loads a raw captured photo (downsampled safely if > 2400px longest side),
     * optionally applies perspective dewarp using detected or user-adjusted corners,
     * removes uneven lighting shadows, and saves the clean PNG + compact thumbnail.
     */
    fun preprocessToDisk(
        rawImageFile: File,
        dewarpedOutputFile: File,
        thumbnailOutputFile: File,
        manualCorners: List<NormalizedCorner>? = null
    ): Boolean {
        val decoded = decodeBounded(rawImageFile, maxDimension = 2200) ?: return false
        var processed: Bitmap? = null
        try {
            processed = if (openCvReady) {
                applyDewarpAndEnhance(decoded, manualCorners)
            } else {
                decoded
            }
            savePng(processed, dewarpedOutputFile)
            saveThumbnail(processed, thumbnailOutputFile, maxWidth = 240)
            return true
        } catch (_: Throwable) {
            savePng(decoded, dewarpedOutputFile)
            saveThumbnail(decoded, thumbnailOutputFile, maxWidth = 240)
            return false
        } finally {
            if (processed != null && processed !== decoded && !processed.isRecycled) {
                processed.recycle()
            }
            if (!decoded.isRecycled) {
                decoded.recycle()
            }
        }
    }

    private fun applyDewarpAndEnhance(
        input: Bitmap,
        manualCorners: List<NormalizedCorner>?
    ): Bitmap {
        val src = Mat()
        var warped = Mat()
        val gray = Mat()
        val bg = Mat()
        val norm = Mat()
        val rgbOut = Mat()
        try {
            Utils.bitmapToMat(input, src)
            val corners = manualCorners?.takeIf { it.size == 4 }
                ?: detectDocumentCorners(input)

            warped = if (corners != null) {
                warpPerspective(src, corners)
            } else {
                src.clone()
            }

            // Shadow removal via morphological background division (preserves diagrams & crisp Bangla glyphs)
            Imgproc.cvtColor(warped, gray, Imgproc.COLOR_RGBA2GRAY)
            val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(21.0, 21.0))
            Imgproc.dilate(gray, bg, kernel)
            Imgproc.medianBlur(bg, bg, 21)
            kernel.release()

            Core.absdiff(gray, bg, norm)
            Core.bitwise_not(norm, norm)
            Core.normalize(norm, norm, 0.0, 255.0, Core.NORM_MINMAX, CvType.CV_8UC1)
            Imgproc.cvtColor(norm, rgbOut, Imgproc.COLOR_GRAY2RGBA)

            val outBitmap = Bitmap.createBitmap(rgbOut.cols(), rgbOut.rows(), Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(rgbOut, outBitmap)
            return outBitmap
        } finally {
            src.release()
            warped.release()
            gray.release()
            bg.release()
            norm.release()
            rgbOut.release()
        }
    }

    private fun warpPerspective(src: Mat, corners: List<NormalizedCorner>): Mat {
        val pts = corners.map { Point((it.x * src.cols()).toDouble(), (it.y * src.rows()).toDouble()) }
            .toTypedArray()
        val ordered = orderCorners(pts)
        val (tl, tr, br, bl) = ordered

        val widthTop = hypot(tr.x - tl.x, tr.y - tl.y)
        val widthBottom = hypot(br.x - bl.x, br.y - bl.y)
        val maxWidth = max(widthTop, widthBottom).toInt().coerceAtLeast(320)

        val heightRight = hypot(tr.x - br.x, tr.y - br.y)
        val heightLeft = hypot(tl.x - bl.x, tl.y - bl.y)
        val maxHeight = max(heightRight, heightLeft).toInt().coerceAtLeast(320)

        val srcMat = MatOfPoint2f(tl, tr, br, bl)
        val dstMat = MatOfPoint2f(
            Point(0.0, 0.0),
            Point((maxWidth - 1).toDouble(), 0.0),
            Point((maxWidth - 1).toDouble(), (maxHeight - 1).toDouble()),
            Point(0.0, (maxHeight - 1).toDouble())
        )
        val transform = Imgproc.getPerspectiveTransform(srcMat, dstMat)
        val dst = Mat()
        try {
            Imgproc.warpPerspective(src, dst, transform, Size(maxWidth.toDouble(), maxHeight.toDouble()))
            return dst
        } finally {
            srcMat.release()
            dstMat.release()
            transform.release()
        }
    }

    private fun orderCorners(pts: Array<Point>): Array<Point> {
        val sortedBySum = pts.sortedBy { it.x + it.y }
        val tl = sortedBySum.first()
        val br = sortedBySum.last()
        val sortedByDiff = pts.sortedBy { it.y - it.x }
        val tr = sortedByDiff.first()
        val bl = sortedByDiff.last()
        return arrayOf(tl, tr, br, bl)
    }

    private fun decodeBounded(file: File, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun savePng(bitmap: Bitmap, dest: File) {
        dest.parentFile?.mkdirs()
        FileOutputStream(dest).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    private fun saveThumbnail(bitmap: Bitmap, dest: File, maxWidth: Int) {
        dest.parentFile?.mkdirs()
        val ratio = maxWidth.toFloat() / bitmap.width.coerceAtLeast(1)
        val targetH = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        val thumb = Bitmap.createScaledBitmap(bitmap, maxWidth, targetH, true)
        try {
            FileOutputStream(dest).use { out ->
                thumb.compress(Bitmap.CompressFormat.PNG, 90, out)
            }
        } finally {
            if (thumb !== bitmap && !thumb.isRecycled) thumb.recycle()
        }
    }
}
