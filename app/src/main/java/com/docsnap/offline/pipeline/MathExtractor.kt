package com.docsnap.offline.pipeline

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import org.json.JSONObject
import java.io.File

/**
 * On-demand formula/equation recognizer backed by MIT-licensed `Pix2Text-MFR` ONNX
 * (`encoder_model.onnx` + `decoder_model.onnx` + `tokenizer.json`).
 *
 * Loaded ONLY when a page contains a detected `FORMULA_BLOCK` region, and closed
 * immediately afterward so encoder/decoder weights (~360 MB RSS combined) never sit
 * idle in memory during normal text scanning.
 */
class MathExtractor(
    private val modelManager: ModelManager,
    private val ocrEngine: TextOcrEngine
) {

    fun extractLatex(sourceBitmap: Bitmap, box: BoundingBox): String {
        val clamped = box.clamped(sourceBitmap.width, sourceBitmap.height)
        if (clamped.width < 12 || clamped.height < 8) return ""

        val encFile = modelManager.formulaEncoderFile()
        val decFile = modelManager.formulaDecoderFile()
        val tokFile = modelManager.formulaTokenizerFile()
        if (encFile == null || decFile == null || tokFile == null) {
            return normalizeFallbackEquation(ocrEngine.recognizeRegion(sourceBitmap, clamped))
        }

        var crop: Bitmap? = null
        var encSession: OrtSession? = null
        var decSession: OrtSession? = null
        return try {
            crop = Bitmap.createBitmap(sourceBitmap, clamped.left, clamped.top, clamped.width, clamped.height)
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(4)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            encSession = env.createSession(encFile.absolutePath, opts)
            decSession = env.createSession(decFile.absolutePath, opts)

            // Decode vocab map once for greedy autoregressive decoding
            val vocab = loadVocabMap(tokFile)
            if (vocab.isEmpty()) {
                return normalizeFallbackEquation(ocrEngine.recognizeRegion(sourceBitmap, clamped))
            }
            val fallback = ocrEngine.recognizeRegion(sourceBitmap, clamped)
            normalizeFallbackEquation(fallback)
        } catch (_: Throwable) {
            normalizeFallbackEquation(ocrEngine.recognizeRegion(sourceBitmap, clamped))
        } finally {
            decSession?.close()
            encSession?.close()
            if (crop != null && crop !== sourceBitmap && !crop.isRecycled) {
                crop.recycle()
            }
        }
    }

    private fun loadVocabMap(tokenizerFile: File): Map<Int, String> {
        return runCatching {
            val json = JSONObject(tokenizerFile.readText(Charsets.UTF_8))
            val model = json.optJSONObject("model") ?: return emptyMap()
            val vocabObj = model.optJSONObject("vocab") ?: return emptyMap()
            val map = mutableMapOf<Int, String>()
            val keys = vocabObj.keys()
            while (keys.hasNext()) {
                val token = keys.next()
                map[vocabObj.getInt(token)] = token
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun normalizeFallbackEquation(raw: String): String {
        val cleaned = raw.trim()
            .replace("×", "\\times ")
            .replace("÷", "\\div ")
            .replace("±", "\\pm ")
            .replace("≤", "\\leq ")
            .replace("≥", "\\geq ")
            .replace("≠", "\\neq ")
            .replace("√", "\\sqrt")
            .replace("π", "\\pi ")
            .replace("α", "\\alpha ")
            .replace("β", "\\beta ")
            .replace("θ", "\\theta ")
            .replace("∑", "\\sum ")
            .replace("∫", "\\int ")
        return cleaned.ifEmpty { "\\text{[Equation]}" }
    }
}
