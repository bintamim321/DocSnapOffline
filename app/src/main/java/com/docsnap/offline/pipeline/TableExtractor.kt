package com.docsnap.offline.pipeline

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import java.nio.FloatBuffer
import kotlin.math.min

/**
 * ONNX Runtime wrapper for Apache-2.0 `SLANet_plus` table structure recognition (488×488).
 *
 * Detects cell bounding boxes inside a cropped table region, OCRs each cell via
 * `TextOcrEngine` (English + Bengali), and reconstructs a valid GFM Markdown table.
 * Falls back cleanly to aligned-text OCR table reconstruction when the ONNX model
 * is unavailable or returns empty structure tokens.
 */
class TableExtractor(
    private val modelManager: ModelManager,
    private val ocrEngine: TextOcrEngine
) {

    fun extractMarkdownTable(sourceBitmap: Bitmap, tableBox: BoundingBox): String {
        val clamped = tableBox.clamped(sourceBitmap.width, sourceBitmap.height)
        if (clamped.width < 16 || clamped.height < 16) return ""

        val modelFile = modelManager.tableModelFile()
        if (modelFile == null) {
            return fallbackExtract(sourceBitmap, clamped)
        }

        var crop: Bitmap? = null
        var padded: Bitmap? = null
        var session: OrtSession? = null
        return try {
            crop = Bitmap.createBitmap(sourceBitmap, clamped.left, clamped.top, clamped.width, clamped.height)
            padded = letterboxToSquare(crop, INPUT_SIZE)

            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(4)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            session = env.createSession(modelFile.absolutePath, opts)
            val inputName = session.inputNames.firstOrNull() ?: "x"
            val tensorData = preprocessImageNet(padded, INPUT_SIZE)
            val inputTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(tensorData),
                longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
            )
            try {
                val result = session.run(mapOf(inputName to inputTensor))
                result.use { out ->
                    val boxes = extractCellBoxes(out, clamped.width, clamped.height)
                    if (boxes.isEmpty()) {
                        fallbackExtract(sourceBitmap, clamped)
                    } else {
                        val cells = groupBoxesIntoGrid(boxes).map { (row, col, box) ->
                            val absBox = BoundingBox(
                                left = clamped.left + box.left,
                                top = clamped.top + box.top,
                                right = clamped.left + box.right,
                                bottom = clamped.top + box.bottom
                            )
                            val text = ocrEngine.recognizeRegion(sourceBitmap, absBox, paddingPx = 2)
                            TableCell(row = row, col = col, text = text)
                        }
                        TableGridBuilder.toMarkdownTable(cells)
                    }
                }
            } finally {
                inputTensor.close()
            }
        } catch (_: Throwable) {
            fallbackExtract(sourceBitmap, clamped)
        } finally {
            session?.close()
            if (padded != null && padded !== crop && !padded.isRecycled) padded.recycle()
            if (crop != null && crop !== sourceBitmap && !crop.isRecycled) crop.recycle()
        }
    }

    private fun fallbackExtract(sourceBitmap: Bitmap, box: BoundingBox): String {
        val raw = ocrEngine.recognizeRegion(sourceBitmap, box)
        return TableGridBuilder.fromAlignedText(raw)
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractCellBoxes(out: OrtSession.Result, origW: Int, origH: Int): List<BoundingBox> {
        if (out.size() == 0) return emptyList()
        val raw = out[0].value as? Array<*> ?: return emptyList()
        val batch0 = raw.firstOrNull() as? Array<*> ?: return emptyList()
        val scale = INPUT_SIZE.toFloat() / maxOf(origW, origH).coerceAtLeast(1)

        return batch0.mapNotNull { entry ->
            val coords = entry as? FloatArray ?: return@mapNotNull null
            if (coords.size < 4) return@mapNotNull null
            val (x1, y1, x2, y2) = if (coords.size >= 8) {
                val xs = listOf(coords[0], coords[2], coords[4], coords[6])
                val ys = listOf(coords[1], coords[3], coords[5], coords[7])
                floatArrayOf(xs.min(), ys.min(), xs.max(), ys.max())
            } else {
                floatArrayOf(coords[0], coords[1], coords[2], coords[3])
            }
            val box = BoundingBox(
                left = (x1 * INPUT_SIZE / scale).toInt(),
                top = (y1 * INPUT_SIZE / scale).toInt(),
                right = (x2 * INPUT_SIZE / scale).toInt(),
                bottom = (y2 * INPUT_SIZE / scale).toInt()
            ).clamped(origW, origH)
            if (box.width >= 6 && box.height >= 6) box else null
        }
    }

    private fun groupBoxesIntoGrid(boxes: List<BoundingBox>): List<Triple<Int, Int, BoundingBox>> {
        val sortedByY = boxes.sortedBy { it.centerY }
        val rows = mutableListOf<MutableList<BoundingBox>>()
        val avgH = boxes.map { it.height }.average().coerceAtLeast(12.0)

        for (box in sortedByY) {
            val matchingRow = rows.firstOrNull { row ->
                kotlin.math.abs(row.first().centerY - box.centerY) < avgH * 0.55
            }
            if (matchingRow != null) {
                matchingRow.add(box)
            } else {
                rows.add(mutableListOf(box))
            }
        }
        return rows.flatMapIndexed { rIdx, rowBoxes ->
            rowBoxes.sortedBy { it.left }.mapIndexed { cIdx, box ->
                Triple(rIdx, cIdx, box)
            }
        }
    }

    private fun letterboxToSquare(src: Bitmap, size: Int): Bitmap {
        val ratio = min(size.toFloat() / src.width, size.toFloat() / src.height)
        val newW = (src.width * ratio).toInt().coerceIn(1, size)
        val newH = (src.height * ratio).toInt().coerceIn(1, size)
        val resized = Bitmap.createScaledBitmap(src, newW, newH, true)
        val canvasBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(canvasBitmap)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.drawBitmap(resized, 0f, 0f, null)
        if (resized !== src && !resized.isRecycled) resized.recycle()
        return canvasBitmap
    }

    private fun preprocessImageNet(bitmap: Bitmap, size: Int): FloatArray {
        val pixels = IntArray(size * size)
        bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
        val plane = size * size
        val out = FloatArray(3 * plane)
        val meanR = 0.485f; val meanG = 0.456f; val meanB = 0.406f
        val stdR = 0.229f; val stdG = 0.224f; val stdB = 0.225f
        for (i in 0 until plane) {
            val px = pixels[i]
            out[i] = (((px shr 16) and 0xFF) / 255f - meanR) / stdR
            out[plane + i] = (((px shr 8) and 0xFF) / 255f - meanG) / stdG
            out[2 * plane + i] = ((px and 0xFF) / 255f - meanB) / stdB
        }
        return out
    }

    companion object {
        const val INPUT_SIZE = 488
    }
}
