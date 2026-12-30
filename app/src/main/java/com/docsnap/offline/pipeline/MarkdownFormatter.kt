package com.docsnap.offline.pipeline

/**
 * Formats sorted `ParsedBlock` elements into clean, valid GitHub-Flavored Markdown
 * supporting headings, Bengali + English paragraphs, GFM tables, relative diagram
 * links (`![Figure N](assets/...)`), and LaTeX math (`$...$` and `$$...$$`).
 */
object MarkdownFormatter {

    fun formatBlocks(blocks: List<ParsedBlock>): String {
        val sections = mutableListOf<String>()
        for (block in blocks) {
            val rendered = when (block) {
                is ParsedBlock.Heading -> {
                    val text = block.text.trim()
                    if (text.isEmpty()) "" else "${"#".repeat(block.level.coerceIn(1, 4))} $text"
                }
                is ParsedBlock.Paragraph -> block.text.trim()
                is ParsedBlock.Table -> {
                    val cap = block.caption?.trim()?.takeIf { it.isNotEmpty() }
                    val tbl = block.markdownTable.trim()
                    when {
                        tbl.isEmpty() -> ""
                        cap != null -> "**$cap**\n\n$tbl"
                        else -> tbl
                    }
                }
                is ParsedBlock.Figure -> {
                    val alt = block.caption?.trim()?.takeIf { it.isNotEmpty() }
                        ?: "Figure ${block.figureNumber}"
                    "![$alt](${block.relativeAssetPath})"
                }
                is ParsedBlock.Equation -> {
                    val latex = block.latex.trim()
                        .removePrefix("$$").removeSuffix("$$")
                        .removePrefix("$").removeSuffix("$")
                        .trim()
                    if (latex.isEmpty()) {
                        ""
                    } else if (block.isBlock) {
                        "$$\n$latex\n$$"
                    } else {
                        "$$latex$"
                    }
                }
            }
            if (rendered.isNotEmpty()) {
                sections.add(rendered)
            }
        }
        return sections.joinToString("\n\n")
    }
}
