package com.docsnap.offline.pipeline

/**
 * Multi-column reading-order sorter for document layout regions.
 *
 * Order:
 *  1. Headers (top to bottom)
 *  2. Body regions partitioned into left/right columns when two-column layout is detected,
 *     with full-width spans (titles, wide tables, figures) preserving vertical band order
 *  3. Footnotes & Footers (top to bottom)
 */
object ReadingOrderSorter {

    fun sort(regions: List<LayoutRegion>, pageWidth: Int): List<LayoutRegion> {
        if (regions.size <= 1) return regions

        val headers = regions.filter { it.type == RegionType.HEADER }
            .sortedWith(compareBy({ it.box.top }, { it.box.left }))
        val footers = regions.filter { it.type == RegionType.FOOTER || it.type == RegionType.FOOTNOTE }
            .sortedWith(compareBy({ it.box.top }, { it.box.left }))
        val body = regions.filter {
            it.type != RegionType.HEADER &&
                it.type != RegionType.FOOTER &&
                it.type != RegionType.FOOTNOTE
        }

        val midX = pageWidth / 2f
        val isTwoColumn = detectTwoColumnLayout(body, pageWidth, midX)
        val sortedBody = if (!isTwoColumn) {
            body.sortedWith(compareBy({ it.box.top }, { it.box.left }))
        } else {
            val fullWidth = body.filter { it.box.width >= pageWidth * 0.58f }
                .sortedBy { it.box.top }
            val narrow = body.filter { it.box.width < pageWidth * 0.58f }

            val ordered = mutableListOf<LayoutRegion>()
            var prevTop = Int.MIN_VALUE
            for (span in fullWidth) {
                val band = narrow.filter { it.box.centerY >= prevTop && it.box.centerY < span.box.top }
                ordered.addAll(sortTwoColumnBand(band, midX))
                ordered.add(span)
                prevTop = span.box.top
            }
            val tailBand = narrow.filter { it.box.centerY >= prevTop }
            ordered.addAll(sortTwoColumnBand(tailBand, midX))
            ordered
        }

        return headers + sortedBody + footers
    }

    private fun detectTwoColumnLayout(body: List<LayoutRegion>, pageWidth: Int, midX: Float): Boolean {
        if (pageWidth <= 0) return false
        val narrow = body.filter { it.box.width < pageWidth * 0.5f }
        val leftCount = narrow.count { it.box.right <= midX + pageWidth * 0.05f }
        val rightCount = narrow.count { it.box.left >= midX - pageWidth * 0.05f }
        return leftCount >= 2 && rightCount >= 2
    }

    private fun sortTwoColumnBand(band: List<LayoutRegion>, midX: Float): List<LayoutRegion> {
        val left = band.filter { it.box.centerX < midX }
            .sortedWith(compareBy({ it.box.top }, { it.box.left }))
        val right = band.filter { it.box.centerX >= midX }
            .sortedWith(compareBy({ it.box.top }, { it.box.left }))
        return left + right
    }
}
