package com.docsnap.offline.pipeline

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.docsnap.offline.data.storage.ProjectStorageManager
import java.io.File

/**
 * End-to-end sequential document parsing pipeline.
 *
 * Strictly enforces memory budgeting (< 1.2 GB RSS on 6–8 GB RAM ARM64 devices):
 *   Phase A: OpenCV dewarp & shadow removal -> disk -> recycle
 *   Phase B: PP-DocLayout-M/S ONNX layout detection -> close()
 *   Phase C: Diagram/chart cropping -> assets/ PNG
 *   Phase D: Tesseract 5 (eng+ben) OCR for text/title/list regions -> recycle()
 *   Phase E: SLANet_plus ONNX for detected table regions -> close()
 *   Phase F: Pix2Text-MFR ONNX for detected formula regions -> close()
 *   Phase G: ReadingOrderSorter -> MarkdownFormatter
 */
class DocumentPipeline(
    private val storage: ProjectStorageManager,
    private val modelManager: ModelManager
) {
    private val preprocessor = ImagePreprocessor()
    private val layoutDetector = LayoutDetector(modelManager)
    private val diagramCropper = DiagramCropper(storage)

    suspend fun processPage(
        slug: String,
        sequenceIndex: Int,
        rawImageFile: File
    ): OcrPageResult {
        modelManager.syncBundledAssetsIfPresent()

        val dewarpedFile = storage.dewarpedPageFile(slug, sequenceIndex)
        val thumbFile = storage.thumbnailFile(slug, sequenceIndex)
        preprocessor.preprocessToDisk(rawImageFile, dewarpedFile, thumbFile)

        val imageFileToParse = if (dewarpedFile.exists()) dewarpedFile else rawImageFile
        val bitmap = BitmapFactory.decodeFile(imageFileToParse.absolutePath)
            ?: return OcrPageResult(
                sequenceIndex = sequenceIndex,
                markdownBody = "_[Failed to decode page image]_",
                dewarpedPath = null,
                figurePaths = emptyList(),
                regionCount = 0,
                usedFallbackOcr = true
            )

        try {
            // Phase B: Layout detection (OrtSession closes immediately after detect())
            val rawRegions = layoutDetector.detect(bitmap)
            val usedFallback = rawRegions.size == 1 && rawRegions[0].rawLabel == "fallback_full_page"
            val sortedRegions = ReadingOrderSorter.sort(rawRegions, bitmap.width)

            val parsedBlocks = mutableListOf<ParsedBlock>()
            val figurePaths = mutableListOf<String>()
            var figureCounter = 1

            // Phase C: Crop all diagrams/figures first while full-res bitmap is loaded
            for (region in sortedRegions) {
                if (region.type == RegionType.FIGURE) {
                    val relPath = diagramCropper.cropAndSave(
                        sourceBitmap = bitmap,
                        slug = slug,
                        sequenceIndex = sequenceIndex,
                        figureIndex = figureCounter,
                        box = region.box
                    )
                    figurePaths.add(relPath)
                    parsedBlocks.add(
                        ParsedBlock.Figure(
                            box = region.box,
                            relativeAssetPath = relPath,
                            figureNumber = figureCounter
                        )
                    )
                    figureCounter++
                }
            }

            // Phase D & E: Text OCR (eng+ben) and Table Extraction
            TextOcrEngine(modelManager).use { ocrEngine ->
                val tableExtractor = TableExtractor(modelManager, ocrEngine)
                for (region in sortedRegions) {
                    when (region.type) {
                        RegionType.DOC_TITLE -> {
                            val txt = ocrEngine.recognizeRegion(bitmap, region.box)
                            if (txt.isNotEmpty()) parsedBlocks.add(ParsedBlock.Heading(region.box, 1, txt))
                        }
                        RegionType.SECTION_TITLE -> {
                            val txt = ocrEngine.recognizeRegion(bitmap, region.box)
                            if (txt.isNotEmpty()) parsedBlocks.add(ParsedBlock.Heading(region.box, 2, txt))
                        }
                        RegionType.TEXT, RegionType.LIST_OR_REF, RegionType.FOOTNOTE -> {
                            val txt = ocrEngine.recognizeRegion(bitmap, region.box)
                            if (txt.isNotEmpty()) parsedBlocks.add(ParsedBlock.Paragraph(region.box, txt))
                        }
                        RegionType.TABLE -> {
                            val mdTable = tableExtractor.extractMarkdownTable(bitmap, region.box)
                            if (mdTable.isNotEmpty()) parsedBlocks.add(ParsedBlock.Table(region.box, mdTable))
                        }
                        RegionType.HEADER, RegionType.FOOTER, RegionType.FIGURE,
                        RegionType.FORMULA_BLOCK, RegionType.FORMULA_INLINE -> Unit
                    }
                }

                // Phase F: Load formula model only if page contains equation regions
                val formulaRegions = sortedRegions.filter {
                    it.type == RegionType.FORMULA_BLOCK || it.type == RegionType.FORMULA_INLINE
                }
                if (formulaRegions.isNotEmpty()) {
                    val mathExtractor = MathExtractor(modelManager, ocrEngine)
                    for (region in formulaRegions) {
                        val latex = mathExtractor.extractLatex(bitmap, region.box)
                        parsedBlocks.add(
                            ParsedBlock.Equation(
                                box = region.box,
                                latex = latex,
                                isBlock = region.type == RegionType.FORMULA_BLOCK
                            )
                        )
                    }
                }
            }

            // Re-sort final parsed blocks by reading order so figures/formulas stay in exact flow
            val finalBlocks = parsedBlocks.sortedWith(compareBy({ it.box.top }, { it.box.left }))
            val markdown = MarkdownFormatter.formatBlocks(finalBlocks)

            return OcrPageResult(
                sequenceIndex = sequenceIndex,
                markdownBody = markdown,
                dewarpedPath = dewarpedFile.absolutePath.takeIf { dewarpedFile.exists() },
                figurePaths = figurePaths,
                regionCount = sortedRegions.size,
                usedFallbackOcr = usedFallback
            )
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }
}
