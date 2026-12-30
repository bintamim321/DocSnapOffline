package com.docsnap.offline.pipeline

/**
 * Normalized 23-class PP-DocLayout categories mapped into DocSnap processing routes.
 */
enum class RegionType {
    DOC_TITLE,
    SECTION_TITLE,
    TEXT,
    LIST_OR_REF,
    FOOTNOTE,
    TABLE,
    FIGURE,
    FORMULA_BLOCK,
    FORMULA_INLINE,
    HEADER,
    FOOTER
}

data class BoundingBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val area: Int get() = width * height

    fun clamped(maxWidth: Int, maxHeight: Int): BoundingBox {
        val l = left.coerceIn(0, maxWidth.coerceAtLeast(0))
        val t = top.coerceIn(0, maxHeight.coerceAtLeast(0))
        val r = right.coerceIn(l, maxWidth.coerceAtLeast(0))
        val b = bottom.coerceIn(t, maxHeight.coerceAtLeast(0))
        return BoundingBox(l, t, r, b)
    }
}

data class LayoutRegion(
    val type: RegionType,
    val box: BoundingBox,
    val confidence: Float,
    val rawLabel: String = type.name.lowercase()
)

data class TableCell(
    val row: Int,
    val col: Int,
    val text: String,
    val rowSpan: Int = 1,
    val colSpan: Int = 1
)

sealed class ParsedBlock {
    abstract val box: BoundingBox

    data class Heading(
        override val box: BoundingBox,
        val level: Int,
        val text: String
    ) : ParsedBlock()

    data class Paragraph(
        override val box: BoundingBox,
        val text: String
    ) : ParsedBlock()

    data class Table(
        override val box: BoundingBox,
        val markdownTable: String,
        val caption: String? = null
    ) : ParsedBlock()

    data class Figure(
        override val box: BoundingBox,
        val relativeAssetPath: String,
        val figureNumber: Int,
        val caption: String? = null
    ) : ParsedBlock()

    data class Equation(
        override val box: BoundingBox,
        val latex: String,
        val isBlock: Boolean
    ) : ParsedBlock()
}

data class OcrPageResult(
    val sequenceIndex: Int,
    val markdownBody: String,
    val dewarpedPath: String?,
    val figurePaths: List<String>,
    val regionCount: Int,
    val usedFallbackOcr: Boolean
)

data class ModelInventory(
    val layoutModelAvailable: Boolean,
    val layoutModelName: String?,
    val tableModelAvailable: Boolean,
    val formulaModelAvailable: Boolean,
    val tesseractEngAvailable: Boolean,
    val tesseractBenAvailable: Boolean
) {
    val coreReady: Boolean get() = tesseractEngAvailable || tesseractBenAvailable
}
