package net.ccbluex.documentmanager.pdf

import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.PointF
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDNameTreeNode
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationFileAttachment
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.time.TimeMark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.payment.Invoice
import net.ccbluex.documentmanager.scan.Page
import net.ccbluex.documentmanager.scan.PlacedLine
import net.ccbluex.documentmanager.scan.rows
import net.ccbluex.documentmanager.sorting.Letter

/** @agent claude-opus-5-5 */
data class OutlineItem(val title: String, val page: Int?, val depth: Int)

/** @agent claude-opus-5-5 */
data class Change(val page: Int, val removed: List<String>, val added: List<String>)

/** @agent claude-opus-5-5 */
suspend fun Pdf.text(pdf: ByteArray, recognize: Boolean = false, onProgress: (Float) -> Unit = {}): List<String> {
    val embedded = read(pdf) { pageTexts() }
    if (!recognize) return embedded
    val recognized = recognize(pdf, embedded.indices.filter { embedded[it].isScanned }, onProgress)
    return embedded.mapIndexed { index, text ->
        recognized[index]?.lines?.joinToString("\n") { it.text }?.takeIf { it.length > text.trim().length } ?: text
    }
}

/** @agent claude-opus-5-6 */
class Typed(val pages: List<Page>, val invoice: Invoice?)

/** @agent claude-opus-5-6 */
suspend fun Pdf.typed(pdf: File): Typed =
    withContext(Dispatchers.IO) {
        damaged {
            load(pdf).use { document ->
                Typed(document.typedPages(), document.embedded(".xml").values.firstNotNullOfOrNull(Invoice::parse))
            }
        }
    }

/** @agent claude-opus-5-6 */
suspend fun <T> Pdf.recognize(
    pdf: File,
    pages: List<Int>,
    until: TimeMark,
    read: suspend (Bitmap) -> T,
): List<T?> =
    withContext(Dispatchers.IO) {
        renderer(pdf).use { renderer ->
            buildList {
                for (index in pages) {
                    ensureActive()
                    val picture =
                        try {
                            renderer.bitmap(index) { it * 3 }
                        } catch (_: RuntimeException) {
                            null
                        }
                    add(picture?.let { read(it) })
                    picture?.recycle()
                    if (until.hasPassedNow()) break
                }
            }
        }
    }

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
suspend fun Pdf.searchable(pdf: ByteArray, onProgress: (Float) -> Unit = {}): ByteArray? {
    val scanned = read(pdf) { pageTexts() }.withIndex().filter { it.value.isScanned }.map { it.index }
    if (scanned.isEmpty()) return null
    return withText(pdf, recognize(pdf, scanned, onProgress))
}

/** @agent claude-opus-5-6 */
suspend fun Pdf.withText(pdf: ByteArray, recognized: Map<Int, Recognition>): ByteArray =
    read(pdf) {
        if (signatureDictionaries.isNotEmpty()) return@read pdf
        if (isEncrypted) isAllSecurityToBeRemoved = true
        val font = font()
        recognized.forEach { (index, recognition) ->
            val page = getPage(index)
            page.writeText(this, font, recognition.lines, page.shown.width / recognition.width)
        }
        bytes()
    }

/** @agent claude-opus-5-5 */
suspend fun Pdf.outline(pdf: ByteArray): List<OutlineItem> =
    read(pdf) { buildList { documentCatalog.documentOutline?.let { addOutline(this@read, it, 0) } } }

/** @agent claude-opus-5-5 */
suspend fun Pdf.attachments(pdf: ByteArray): Map<String, ByteArray> = read(pdf) { embedded() }

/** @agent claude-opus-5-6 */
private fun PDDocument.embedded(suffix: String = ""): Map<String, ByteArray> =
    buildMap<String, PDEmbeddedFile> {
            documentCatalog.names?.embeddedFiles?.let { collect(it) }
            pages.forEach { page ->
                page.annotations.filterIsInstance<PDAnnotationFileAttachment>().forEach { annotation ->
                    (annotation.file as? PDComplexFileSpecification)?.let { put(it) }
                }
            }
        }
        .filterKeys { it.endsWith(suffix, ignoreCase = true) }
        .mapValues { it.value.toByteArray() }

/** @agent claude-opus-5-5 */
suspend fun Pdf.compare(
    before: ByteArray,
    after: ByteArray,
    recognize: Boolean = true,
    onProgress: (Float) -> Unit = {},
): List<Change> {
    val old = lines(text(before, recognize) { onProgress(it / 2) })
    val new = lines(text(after, recognize) { onProgress(0.5f + it / 2) })
    return withContext(Dispatchers.Default) {
        if (old.size.toLong() * new.size <= 4_000_000) {
            diff(old, new)
        } else {
            (0..max(old.lastOrNull()?.page ?: 0, new.lastOrNull()?.page ?: 0)).flatMap { page ->
                diff(old.filter { it.page == page }, new.filter { it.page == page }, page)
            }
        }
    }
}

/** @agent claude-opus-5-5 */
internal class Line(val text: String, val page: Int)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class Recognition(val width: Int, val lines: List<TextLine>)

/** @agent claude-opus-5-5 */
internal fun PDDocument.pageTexts(): List<String> {
    val stripper = PDFTextStripper()
    return (1..numberOfPages).map { number ->
        stripper.startPage = number
        stripper.endPage = number
        stripper.getText(this)
    }
}

/** @agent claude-opus-5-6 */
private fun PDDocument.typedPages(): List<Page> {
    val stripper = PlacedText()
    var length = 0
    return (1..numberOfPages).map { number ->
        stripper.startPage = number
        stripper.endPage = number
        val text = stripper.getText(this)
        val layout = if (length < Letter.LONGEST) stripper.layout() else null
        length += text.length
        Page(text, layout = layout ?: text)
    }
}

/** @agent claude-opus-5-6 */
private class PlacedText : PDFTextStripper() {
    private val parts = mutableListOf<Pair<Float, PlacedLine>>()

    override fun startPage(page: PDPage) {
        parts.clear()
        super.startPage(page)
    }

    override fun writeString(text: String, positions: List<TextPosition>) {
        super.writeString(text, positions)
        val runs = mutableListOf<MutableList<TextPosition>>()
        positions.forEach { position ->
            val last = runs.lastOrNull()?.last()
            val gap = last?.let { position.xDirAdj - it.xDirAdj - it.widthDirAdj } ?: 0f
            val goesOn = last != null && gap in -last.fontSizeInPt / 2..last.fontSizeInPt.coerceAtLeast(1f)
            if (goesOn) runs.last() += position else runs += mutableListOf(position)
        }
        runs.forEach { run ->
            val part = if (runs.size == 1) text else run.joinToString("") { it.unicode.orEmpty() }
            if (part.isNotBlank()) place(part, run)
        }
    }

    private fun place(text: String, positions: List<TextPosition>) {
        val first = positions.first()
        val end = positions.last().run { xDirAdj + widthDirAdj }
        val height = first.fontSizeInPt.coerceAtLeast(1f)
        val last = parts.lastOrNull()?.takeIf { it.first == first.dir }?.second
        val gap = last?.let { first.xDirAdj - it.right } ?: 0f
        val goesOn = last != null && abs(last.leftY - first.yDirAdj) < height * 0.3f && gap in -height / 2..height
        val left = if (goesOn) last.left else first.xDirAdj
        val line = if (goesOn) "${parts.removeAt(parts.lastIndex).second.text} $text" else text
        parts += first.dir to PlacedLine(line, left, first.yDirAdj, end, first.yDirAdj, height)
    }

    fun layout(): String? {
        val upright = parts.groupBy({ it.first }, { it.second }).values.maxByOrNull { it.size }.orEmpty()
        return if (upright.size > 1500) null else rows(upright)
    }
}

/** @agent claude-opus-5-5 */
internal val String.isScanned: Boolean
    get() = count { it.isLetterOrDigit() } < 40

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal suspend fun Pdf.recognize(
    pdf: ByteArray,
    pages: List<Int>,
    onProgress: (Float) -> Unit,
): Map<Int, Recognition> = buildMap {
    recognized(pdf, pages).collect { (page, recognition) ->
        put(page, recognition)
        onProgress(size.toFloat() / pages.size)
    }
}

/** @agent claude-opus-5-6 */
internal fun Pdf.recognized(pdf: ByteArray, pages: List<Int>): Flow<Pair<Int, Recognition>> = flow {
    if (pages.isEmpty()) return@flow
    recognizer().use { recognizer ->
        renderer(pdf) { renderer ->
            pages.forEach { index ->
                val bitmap = renderer.bitmap(index) { it * 3 }
                emit(index to recognizer.read(bitmap))
                bitmap.recycle()
            }
        }
    }
}
    .flowOn(Dispatchers.IO)

/** @agent claude-opus-5-6 */
internal fun recognizer(): TextRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

/** @agent claude-opus-5-6 */
internal suspend fun TextRecognizer.read(bitmap: Bitmap): Recognition =
    try {
        Recognition(bitmap.width, process(InputImage.fromBitmap(bitmap, 0)).await().lines)
    } catch (e: MlKitException) {
        throw RecognitionUnavailableException(e)
    }

/** @agent claude-opus-5-6 */
val Text.lines: List<TextLine>
    get() = textBlocks.flatMap { it.lines }.mapNotNull { it.placed() }

/** @agent claude-opus-5-6 */
private fun Text.Line.placed(): TextLine? {
    val (topLeft, _, end, start) = cornerPoints ?: return null
    val across = (end.x - start.x).toFloat()
    val down = (end.y - start.y).toFloat()
    val length = hypot(across, down)
    if (length == 0f) return null
    fun onLine(point: Point): PointF {
        val distance = ((point.x - start.x) * across + (point.y - start.y) * down) / length
        return PointF(start.x + across * distance / length, start.y + down * distance / length)
    }
    val height = hypot((start.x - topLeft.x).toFloat(), (start.y - topLeft.y).toFloat())
    val words = elements.mapNotNull { element ->
        val (_, _, right, left) = element.cornerPoints ?: return@mapNotNull null
        Word(element.text, onLine(left), onLine(right), height)
    }
    return TextLine(text, words)
}

/** @agent claude-opus-5-5 */
internal fun lines(pages: List<String>): List<Line> = pages.flatMapIndexed { page, text ->
    text.lines().map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }.map { Line(it, page) }
}

/** @agent claude-opus-5-5 */
internal fun diff(old: List<Line>, new: List<Line>, fallbackPage: Int = 0): List<Change> {
    val width = new.size + 1
    val common = common(old, new)
    val changes = mutableListOf<Change>()
    val removed = mutableListOf<String>()
    val added = mutableListOf<Line>()
    var i = 0
    var j = 0
    fun flush() {
        if (removed.isEmpty() && added.isEmpty()) return
        val page = added.firstOrNull()?.page ?: new.getOrNull(j)?.page ?: new.lastOrNull()?.page ?: fallbackPage
        changes += Change(page, removed.toList(), added.map { it.text })
        removed.clear()
        added.clear()
    }
    while (i < old.size || j < new.size) {
        when {
            i < old.size && j < new.size && old[i].text == new[j].text -> {
                flush()
                i++
                j++
            }
            j >= new.size || (i < old.size && common[(i + 1) * width + j] >= common[i * width + j + 1]) ->
                removed += old[i++].text
            else -> added += new[j++]
        }
    }
    flush()
    return changes
}

/** @agent claude-opus-5-5 */
private fun common(old: List<Line>, new: List<Line>): IntArray {
    val width = new.size + 1
    val common = IntArray((old.size + 1) * width)
    for (i in old.indices.reversed()) {
        for (j in new.indices.reversed()) {
            common[i * width + j] =
                if (old[i].text == new[j].text) {
                    common[(i + 1) * width + j + 1] + 1
                } else {
                    max(common[(i + 1) * width + j], common[i * width + j + 1])
                }
        }
    }
    return common
}

/** @agent claude-opus-5-5 */
private fun MutableList<OutlineItem>.addOutline(document: PDDocument, node: PDOutlineNode, depth: Int) {
    if (depth > 16) return
    node.children().forEach { item ->
        if (size >= 10_000) return
        val page =
            try {
                item.findDestinationPage(document)?.let { document.pages.indexOf(it) }?.takeIf { it >= 0 }
            } catch (_: IOException) {
                null
            }
        add(OutlineItem(item.title.orEmpty(), page, depth))
        addOutline(document, item, depth + 1)
    }
}

/** @agent claude-opus-5-5 */
private fun MutableMap<String, PDEmbeddedFile>.collect(node: PDNameTreeNode<PDComplexFileSpecification>) {
    node.names?.values?.forEach { put(it) }
    node.kids?.forEach { collect(it) }
}

/** @agent claude-opus-5-5 */
private fun MutableMap<String, PDEmbeddedFile>.put(file: PDComplexFileSpecification) {
    val embedded =
        file.embeddedFileUnicode
            ?: file.embeddedFile
            ?: file.embeddedFileUnix
            ?: file.embeddedFileDos
            ?: file.embeddedFileMac
    val name = file.filename
    if (embedded != null && name != null && name !in this) this[name] = embedded
}
