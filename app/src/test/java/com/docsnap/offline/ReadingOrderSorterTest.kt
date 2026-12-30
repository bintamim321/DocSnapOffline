package com.docsnap.offline

import com.docsnap.offline.pipeline.BoundingBox
import com.docsnap.offline.pipeline.LayoutRegion
import com.docsnap.offline.pipeline.ReadingOrderSorter
import com.docsnap.offline.pipeline.RegionType
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingOrderSorterTest {

    @Test
    fun twoColumnLayout_ordersHeader_title_leftCol_rightCol_footer() {
        val regions = listOf(
            LayoutRegion(RegionType.FOOTER, BoundingBox(0, 950, 1000, 990), 0.9f, "footer"),
            LayoutRegion(RegionType.TEXT, BoundingBox(520, 220, 960, 400), 0.9f, "R1"),
            LayoutRegion(RegionType.TEXT, BoundingBox(40, 420, 480, 600), 0.9f, "L2"),
            LayoutRegion(RegionType.TEXT, BoundingBox(520, 420, 960, 600), 0.9f, "R2"),
            LayoutRegion(RegionType.DOC_TITLE, BoundingBox(50, 80, 950, 180), 0.95f, "TITLE"),
            LayoutRegion(RegionType.TEXT, BoundingBox(40, 220, 480, 400), 0.9f, "L1"),
            LayoutRegion(RegionType.HEADER, BoundingBox(0, 10, 1000, 50), 0.9f, "header")
        )

        val ordered = ReadingOrderSorter.sort(regions, pageWidth = 1000).map { it.rawLabel }
        assertEquals(listOf("header", "TITLE", "L1", "L2", "R1", "R2", "footer"), ordered)
    }
}
