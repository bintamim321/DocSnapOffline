package com.docsnap.offline.pipeline

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Manages offline model weights stored under `filesDir/models/`.
 * Supports either build-time bundled assets (`assets/models/`) or user-imported
 * offline `.zip` model packs via Android SAF. Zero network access is ever used.
 */
class ModelManager(private val context: Context) {

    val modelsDir: File
        get() = File(context.filesDir, "models").apply { mkdirs() }

    val tessDataDir: File
        get() = File(modelsDir, "tessdata").apply { mkdirs() }

    fun layoutModelFile(): File? {
        val medium = File(modelsDir, FILE_LAYOUT_M)
        if (medium.exists() && medium.length() > 0L) return medium
        val small = File(modelsDir, FILE_LAYOUT_S)
        if (small.exists() && small.length() > 0L) return small
        return null
    }

    fun tableModelFile(): File? =
        File(modelsDir, FILE_TABLE_SLANET).takeIf { it.exists() && it.length() > 0L }

    fun formulaEncoderFile(): File? =
        File(modelsDir, FILE_FORMULA_ENC).takeIf { it.exists() && it.length() > 0L }

    fun formulaDecoderFile(): File? =
        File(modelsDir, FILE_FORMULA_DEC).takeIf { it.exists() && it.length() > 0L }

    fun formulaTokenizerFile(): File? =
        File(modelsDir, FILE_FORMULA_TOKENIZER).takeIf { it.exists() && it.length() > 0L }

    fun tessDataRootDir(): File = modelsDir

    fun getInventory(): ModelInventory {
        val layout = layoutModelFile()
        val eng = File(tessDataDir, "eng.traineddata").let { it.exists() && it.length() > 0L }
        val ben = File(tessDataDir, "ben.traineddata").let { it.exists() && it.length() > 0L }
        return ModelInventory(
            layoutModelAvailable = layout != null,
            layoutModelName = layout?.name,
            tableModelAvailable = tableModelFile() != null,
            formulaModelAvailable = formulaEncoderFile() != null && formulaDecoderFile() != null,
            tesseractEngAvailable = eng,
            tesseractBenAvailable = ben
        )
    }

    /**
     * Copies any models bundled in `assets/models/` into `filesDir/models/` once.
     */
    suspend fun syncBundledAssetsIfPresent() = withContext(Dispatchers.IO) {
        val assetRoot = runCatching { context.assets.list("models") }.getOrNull().orEmpty()
        for (name in assetRoot) {
            if (name == "tessdata") {
                val tessAssets = runCatching { context.assets.list("models/tessdata") }.getOrNull().orEmpty()
                for (tName in tessAssets) {
                    copyAssetIfMissing("models/tessdata/$tName", File(tessDataDir, tName))
                }
            } else {
                copyAssetIfMissing("models/$name", File(modelsDir, name))
            }
        }
    }

    /**
     * Imports a user-selected offline `.zip` model pack via SAF into `filesDir/models/`.
     * Protects against Zip Slip path traversal.
     */
    suspend fun importModelPackZip(zipUri: Uri): Int = withContext(Dispatchers.IO) {
        val canonicalBase = modelsDir.canonicalPath + File.separator
        var imported = 0
        context.contentResolver.openInputStream(zipUri)?.use { raw ->
            ZipInputStream(raw).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val fileName = entry.name.substringAfterLast('/')
                        val dest = when {
                            fileName.endsWith(".traineddata") -> File(tessDataDir, fileName)
                            fileName.endsWith(".onnx") || fileName.endsWith(".json") -> File(modelsDir, fileName)
                            else -> null
                        }
                        if (dest != null && dest.canonicalPath.startsWith(canonicalBase)) {
                            FileOutputStream(dest).use { out ->
                                zis.copyTo(out, bufferSize = 8192)
                            }
                            imported++
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        imported
    }

    private fun copyAssetIfMissing(assetPath: String, dest: File) {
        if (dest.exists() && dest.length() > 0L) return
        dest.parentFile?.mkdirs()
        runCatching {
            context.assets.open(assetPath).use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output, bufferSize = 8192)
                }
            }
        }
    }

    companion object {
        const val FILE_LAYOUT_M = "pp_doclayout_m.onnx"
        const val FILE_LAYOUT_S = "pp_doclayout_s.onnx"
        const val FILE_TABLE_SLANET = "slanet_plus.onnx"
        const val FILE_FORMULA_ENC = "pix2text_mfr_encoder.onnx"
        const val FILE_FORMULA_DEC = "pix2text_mfr_decoder.onnx"
        const val FILE_FORMULA_TOKENIZER = "pix2text_mfr_tokenizer.json"
    }
}
