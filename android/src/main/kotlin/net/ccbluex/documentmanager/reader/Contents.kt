package net.ccbluex.documentmanager.reader

import android.graphics.RectF
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.IOException
import java.text.Normalizer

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

/** @agent claude-opus-5-6 */
internal class Letters(document: PDDocument, private val page: Int) : PDFTextStripper() {
    private val written = StringBuilder()
    private val places = mutableListOf<RectF?>()

    init {
        startPage = page + 1
        endPage = page + 1
        getText(document)
    }

    override fun writeString(text: String, textPositions: List<TextPosition>) {
        textPositions.forEach { letter ->
            val place = RectF(letter.x, letter.y - letter.height, letter.x + letter.width, letter.y)
            Normalizer.normalize(letter.unicode, Normalizer.Form.NFKC).forEach { add(it, place) }
        }
    }

    override fun writeWordSeparator() = add(' ', null)

    override fun writeLineSeparator() = add(' ', null)

    fun find(text: String): List<Area> =
        generateSequence(written.indexOf(text, 0, ignoreCase = true)) { last ->
                written.indexOf(text, last + text.length, ignoreCase = true)
            }
            .takeWhile { it >= 0 }
            .map { start -> Area(page, lines(places.subList(start, start + text.length).filterNotNull())) }
            .toList()

    private fun add(letter: Char, place: RectF?) {
        val isSpace = letter.isWhitespace()
        if (isSpace && written.lastOrNull() == ' ') return
        written.append(if (isSpace) ' ' else letter)
        places += place
    }

    private fun lines(letters: List<RectF>): List<RectF> =
        letters
            .groupBy { it.bottom }
            .map { (bottom, line) ->
                val height = bottom - line.minOf { it.top }
                RectF(line.minOf { it.left }, bottom - height * 1.4f, line.maxOf { it.right }, bottom + height * 0.4f)
            }
}
