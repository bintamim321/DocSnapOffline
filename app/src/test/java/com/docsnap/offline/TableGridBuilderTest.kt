package com.docsnap.offline

import com.docsnap.offline.pipeline.TableCell
import com.docsnap.offline.pipeline.TableGridBuilder
import org.junit.Assert.assertEquals
import org.junit.Test

class TableGridBuilderTest {

    @Test
    fun cellGrid_buildsValidGfmTableAndEscapesPipes() {
        val cells = listOf(
            TableCell(0, 0, "Subject"),
            TableCell(0, 1, "Score"),
            TableCell(1, 0, "Physics | Optics"),
            TableCell(1, 1, "98"),
            TableCell(2, 0, "বাংলা সাহিত্য"),
            TableCell(2, 1, "95")
        )
        val expected = """
            | Subject | Score |
            | --- | --- |
            | Physics \| Optics | 98 |
            | বাংলা সাহিত্য | 95 |
        """.trimIndent()

        assertEquals(expected, TableGridBuilder.toMarkdownTable(cells))
    }

    @Test
    fun alignedTextFallback_producesValidGfmTable() {
        val raw = "Name\tRole\tCity\nAyesha\tEngineer\tKhulna"
        val expected = """
            | Name | Role | City |
            | --- | --- | --- |
            | Ayesha | Engineer | Khulna |
        """.trimIndent()
        assertEquals(expected, TableGridBuilder.fromAlignedText(raw))
    }
}
