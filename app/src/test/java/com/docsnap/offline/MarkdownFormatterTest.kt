package com.docsnap.offline

import com.docsnap.offline.pipeline.BoundingBox
import com.docsnap.offline.pipeline.MarkdownFormatter
import com.docsnap.offline.pipeline.ParsedBlock
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownFormatterTest {

    @Test
    fun formatsBanglaConjuncts_figures_tables_and_latex() {
        val blocks = listOf(
            ParsedBlock.Heading(BoundingBox(0, 0, 500, 60), 1, "অধ্যায় ৩: কোয়ান্টাম পদার্থবিজ্ঞান"),
            ParsedBlock.Paragraph(
                BoundingBox(0, 70, 500, 140),
                "বিজ্ঞান ও প্রযুক্তি (Science & Technology) ক্ষেত্রে নিউটনের সূত্র অত্যন্ত গুরুত্বপূর্ণ।"
            ),
            ParsedBlock.Figure(
                BoundingBox(0, 150, 500, 350),
                relativeAssetPath = "assets/page_001_fig_01.png",
                figureNumber = 1
            ),
            ParsedBlock.Equation(
                BoundingBox(0, 360, 500, 420),
                latex = "E = mc^2",
                isBlock = true
            )
        )

        val md = MarkdownFormatter.formatBlocks(blocks)
        assertTrue(md.contains("# অধ্যায় ৩: কোয়ান্টাম পদার্থবিজ্ঞান"))
        assertTrue(md.contains("বিজ্ঞান ও প্রযুক্তি (Science & Technology) ক্ষেত্রে নিউটনের সূত্র অত্যন্ত গুরুত্বপূর্ণ।"))
        assertTrue(md.contains("![Figure 1](assets/page_001_fig_01.png)"))
        assertTrue(md.contains("$$\nE = mc^2\n$$"))
    }
}
