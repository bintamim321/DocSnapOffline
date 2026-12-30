package com.docsnap.offline.pipeline

/**
 * Pure-Kotlin deterministic converter from detected table cells or HTML structure rows
 * to valid GitHub-Flavored Markdown tables (`| col1 | col2 |`).
 */
object TableGridBuilder {

    fun toMarkdownTable(cells: List<TableCell>): String {
        if (cells.isEmpty()) return ""
        val maxRow = cells.maxOf { it.row + (it.rowSpan.coerceAtLeast(1) - 1) }
        val maxCol = cells.maxOf { it.col + (it.colSpan.coerceAtLeast(1) - 1) }
        val rowCount = maxRow + 1
        val colCount = maxCol + 1

        val grid = Array(rowCount) { Array(colCount) { "" } }
        for (cell in cells) {
            val sanitized = escapeCell(cell.text)
            if (cell.row in 0 until rowCount && cell.col in 0 until colCount) {
                grid[cell.row][cell.col] = sanitized
            }
        }
        return formatGrid(grid)
    }

    /**
     * Parses a plain whitespace/tab-aligned OCR fallback table into a valid GFM table.
     */
    fun fromAlignedText(rawOcrText: String): String {
        val lines = rawOcrText.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (lines.isEmpty()) return ""

        val splitRows = lines.map { line ->
            when {
                line.contains('|') -> line.split('|').map { it.trim() }.filter { it.isNotEmpty() }
                line.contains('\t') -> line.split('\t').map { it.trim() }
                else -> line.split(Regex("\\s{2,}")).map { it.trim() }
            }
        }.filter { it.isNotEmpty() }

        if (splitRows.isEmpty()) return ""
        val colCount = splitRows.maxOf { it.size }.coerceAtLeast(1)
        val grid = Array(splitRows.size) { r ->
            Array(colCount) { c ->
                escapeCell(splitRows[r].getOrElse(c) { "" })
            }
        }
        return formatGrid(grid)
    }

    private fun formatGrid(grid: Array<Array<String>>): String {
        if (grid.isEmpty() || grid[0].isEmpty()) return ""
        val colCount = grid[0].size
        val sb = StringBuilder()

        // Header row
        sb.append("| ")
        sb.append(grid[0].joinToString(" | "))
        sb.append(" |\n")

        // Separator row
        sb.append("| ")
        sb.append((0 until colCount).joinToString(" | ") { "---" })
        sb.append(" |")

        // Body rows
        for (r in 1 until grid.size) {
            sb.append("\n| ")
            sb.append(grid[r].joinToString(" | "))
            sb.append(" |")
        }
        return sb.toString()
    }

    fun escapeCell(raw: String): String =
        raw.replace("\r\n", " ")
            .replace("\n", " ")
            .replace("|", "\\|")
            .replace(Regex("\\s+"), " ")
            .trim()
}
