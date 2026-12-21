package net.ccbluex.documentmanager.reader

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.IOException

/** @agent claude-opus-5-5 */
internal data class Heading(val title: String, val page: Int, val level: Int)

/** @agent claude-opus-5-5 */
internal data class PageText(val page: Int, val paragraphs: List<String>)

/** @agent claude-opus-5-5 */
internal fun PDDocument.headings(): List<Heading> {
    val outline = documentCatalog.documentOutline ?: return emptyList()
    return buildList { collect(outline, 0, this) }
}

/** @agent claude-opus-5-5 */
private fun PDDocument.collect(node: PDOutlineNode, level: Int, headings: MutableList<Heading>) {
    if (level > 8) return
    node.children().forEach { item ->
        val page =
            try {
                item.findDestinationPage(this)?.let(pages::indexOf)
            } catch (_: IOException) {
                null
            }
        if (page != null && page >= 0) headings += Heading(item.title.orEmpty().trim(), page, level)
        collect(item, level + 1, headings)
    }
}

/** @agent claude-opus-5-5 */
internal fun PDDocument.pageTexts(): List<PageText> {
    val stripper =
        PDFTextStripper().apply {
            paragraphEnd = "\n\n"
            lineSeparator = "\n"
        }
    return (0 until numberOfPages).map { page ->
        stripper.startPage = page + 1
        stripper.endPage = page + 1
        PageText(page, paragraphs(stripper.getText(this)))
    }
}

/** @agent claude-opus-5-5 */
private fun paragraphs(text: String): List<String> =
    text
        .split(Regex("""\n\s*\n"""))
        .map { it.replace(Regex("""(?<=\p{L})-\n(?=\p{Ll})"""), "").replace(Regex("""\s*\n\s*"""), " ").trim() }
        .filter { it.isNotEmpty() }
