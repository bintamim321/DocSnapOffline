package com.docsnap.offline.pipeline

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import java.io.File
import java.nio.FloatBuffer

/**
 * ONNX Runtime wrapper for Apache-2.0 `PP-DocLayout-M` / `PP-DocLayout-S` (PicoDet 23-class).
 *
 * Strictly sequential memory lifecycle: creates `OrtSession`, runs inference on one page,
 * releases tensors and `OrtSession` inside `finally {}`. Falls back cleanly to a single
 * full-page TEXT region if the model is missing or inference fails on a blank/corrupt image.
 */
class LayoutDetector(private val modelManager: ModelManager) {

    fun detect(bitmap: Bitmap, scoreThreshold: Float = 0.35f): List<LayoutRegion> {
        val modelFile = modelManager.layoutModelFile() ?: return fullPageFallback(bitmap)
        val inputSize = if (modelFile.name == ModelManager.FILE_LAYOUT_M) 640 else 480

        var env: OrtEnvironment? = null
        var session: OrtSession? = null
        var scaled: Bitmap? = null
        try {
            env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(4)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            session = env.createSession(modelFile.absolutePath, opts)
            scaled = Bitmap.createScaledBitmap(bitmap, inputSize, inputSize, true)

            val chw = preprocessToImageNetChw(scaled, inputSize)
            val imageTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(chw),
                longArrayOf(1, 3, inputSize.toLong(), inputSize.toLong())
            )
            val scaleFactor = floatArrayOf(
                inputSize.toFloat() / bitmap.height.coerceAtLeast(1),
                inputSize.toFloat() / bitmap.width.coerceAtLeast(1)
            )
            val scaleTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(scaleFactor),
                longArrayOf(1, 2)
            )

            try {
                val inputs = buildMap {
                    put("image", imageTensor)
                    if (session.inputNames.contains("scale_factor")) {
                        put("scale_factor", scaleTensor)
                    }
                }
                val result = session.run(inputs)
                result.use { out ->
                    val rawDets = extractDetections(out[0].value)
                    val regions = rawDets.mapNotNull { row ->
                        if (row.size < 6) return@mapNotNull null
                        val classId = row[0].toInt()
                        val score = row[1]
                        if (score < scoreThreshold) return@mapNotNull null
                        val label = PP_DOCLAYOUT_LABELS.getOrElse(classId) { "text" }
                        val box = BoundingBox(
                            left = row[2].toInt(),
                            top = row[3].toInt(),
                            right = row[4].toInt(),
                            bottom = row[5].toInt()
                        ).clamped(bitmap.width, bitmap.height)
                        if (box.area < 400) return@mapNotNull null
                        LayoutRegion(
                            type = mapLabelToRegionType(label),
                            box = box,
                            confidence = score,
                            rawLabel = label
                        )
                    }
                    return if (regions.isNotEmpty()) regions else fullPageFallback(bitmap)
                }
            } finally {
                imageTensor.close()
                scaleTensor.close()
            }
        } catch (_: Throwable) {
            return fullPageFallback(bitmap)
        } finally {
            if (scaled != null && scaled !== bitmap && !scaled.isRecycled) {
                scaled.recycle()
            }
            session?.close()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractDetections(value: Any?): List<FloatArray> {
        return when (value) {
            is Array<*> -> value.mapNotNull { it as? FloatArray }
            else -> emptyList()
        }
    }

    private fun preprocessToImageNetChw(bitmap: Bitmap, size: Int): FloatArray {
        val pixels = IntArray(size * size)
        bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
        val planeSize = size * size
        val output = FloatArray(3 * planeSize)
        val meanR = 0.485f; val meanG = 0.456f; val meanB = 0.406f
        val stdR = 0.229f; val stdG = 0.224f; val stdB = 0.225f
        for (i in 0 until planeSize) {
            val px = pixels[i]
            val r = ((px shr 16) and 0xFF) / 255f
            val g = ((px shr 8) and 0xFF) / 255f
            val b = (px and 0xFF) / 255f
            output[i] = (r - meanR) / stdR
            output[planeSize + i] = (g - meanG) / stdG
            output[2 * planeSize + i] = (b - meanB) / stdB
        }
        return output
    }

    private fun fullPageFallback(bitmap: Bitmap): List<LayoutRegion> = listOf(
        LayoutRegion(
            type = RegionType.TEXT,
            box = BoundingBox(0, 0, bitmap.width, bitmap.height),
            confidence = 1.0f,
            rawLabel = "fallback_full_page"
        )
    )

    companion object {
        val PP_DOCLAYOUT_LABELS = listOf(
            "paragraph_title", "image", "text", "number", "abstract",
            "content", "figure_title", "formula", "table", "table_title",
            "reference", "doc_title", "footnote", "header", "algorithm",
            "footer", "seal", "chart_title", "chart", "formula_number",
            "header_image", "footer_image", "aside_text"
        )

        fun mapLabelToRegionType(label: String): RegionType = when (label) {
            "doc_title" -> RegionType.DOC_TITLE
            "paragraph_title", "table_title", "figure_title", "chart_title" -> RegionType.SECTION_TITLE
            "table" -> RegionType.TABLE
            "image", "chart", "seal", "header_image", "footer_image" -> RegionType.FIGURE
            "formula" -> RegionType.FORMULA_BLOCK
            "header" -> RegionType.HEADER
            "footer" -> RegionType.FOOTER
            "footnote" -> RegionType.FOOTNOTE
            "reference", "content" -> RegionType.LIST_OR_REF
            else -> RegionType.TEXT
        }
    }
}
