package net.ccbluex.documentmanager.pdf

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import androidx.core.graphics.createBitmap
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.multipdf.Splitter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** @agent claude-opus-5-5 */
data class Page(val index: Int, val rotation: Int = 0)

/** @agent claude-opus-5-5 */
enum class Paper(val width: Float, val height: Float) {
    A4(595.28f, 841.89f),
    A5(419.53f, 595.28f),
    LETTER(612f, 792f),
    LEGAL(612f, 1008f),
}

/** @agent claude-opus-5-6 */
enum class IdSize(internal val millimeters: Float) {
    CARD(85.6f),
    PASSPORT(125f),
    PAGE(180f),
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
data class TextLine(val text: String, val words: List<Word>) {
    constructor(
        text: String,
        box: Rect,
    ) : this(
        text,
        listOf(
            Word(
                text,
                start = PointF(box.left.toFloat(), box.bottom.toFloat()),
                end = PointF(box.right.toFloat(), box.bottom.toFloat()),
                height = box.height().toFloat(),
            )
        ),
    )
}

/** @agent claude-opus-5-6 */
data class Word(val text: String, val start: PointF, val end: PointF, val height: Float)

/** @agent claude-opus-5-5 */
class ScannedPage(val jpeg: ByteArray, val lines: List<TextLine> = emptyList())

/** @agent claude-opus-5-5 */
suspend fun Pdf.arrange(pdf: ByteArray, pages: List<Page>): ByteArray {
    require(pages.isNotEmpty() && pages.distinctBy { it.index }.size == pages.size) { "Each page once, at least one" }
    return edit(pdf) {
        val tree = this.pages
        val all = tree.toList()
        all.forEach(tree::remove)
        pages.forEach { (index, rotation) ->
            val page = all[index]
            page.rotation = Math.floorMod(page.rotation + rotation, 360)
            tree.add(page)
        }
    }
}

/** @agent claude-opus-5-5 */
suspend fun Pdf.split(pdf: ByteArray, ranges: List<IntRange>): List<ByteArray> =
    read(pdf) {
        if (isEncrypted) isAllSecurityToBeRemoved = true
        ranges.map { range ->
            require(!range.isEmpty() && range.first >= 0 && range.last < numberOfPages) { "No such pages: $range" }
            Splitter()
                .apply {
                    setStartPage(range.first + 1)
                    setEndPage(range.last + 1)
                    setSplitAtPage(range.last - range.first + 1)
                }
                .split(this)
                .single()
                .use { it.bytes() }
        }
    }

/** @agent claude-opus-5-5 */
suspend fun Pdf.merge(pdfs: List<ByteArray>): ByteArray {
    require(pdfs.isNotEmpty()) { "Nothing to merge" }
    return withContext(Dispatchers.IO) {
        val sources = mutableListOf<PDDocument>()
        try {
            PDDocument().use { target ->
                val merger = PDFMergerUtility()
                pdfs.forEach { bytes ->
                    val source = load(bytes).also(sources::add)
                    if (source.isEncrypted) source.isAllSecurityToBeRemoved = true
                    damaged { merger.appendDocument(target, source) }
                }
                damaged { target.bytes() }
            }
        } finally {
            sources.forEach(PDDocument::close)
        }
    }
}

/** @agent claude-opus-5-5 */
suspend fun Pdf.crop(pdf: ByteArray, fraction: RectF, pages: Set<Int>? = null): ByteArray {
    val area = RectF(0f, 0f, 1f, 1f).apply { require(intersect(fraction) && width() > 0 && height() > 0) }
    return edit(pdf) {
        this.pages.forEachIndexed { index, page ->
            if (pages != null && index !in pages) return@forEachIndexed
            val size = page.shown
            val start = page.userPoint(area.left * size.width, area.top * size.height)
            val end = page.userPoint(area.right * size.width, area.bottom * size.height)
            page.cropBox =
                PDRectangle(min(start.x, end.x), min(start.y, end.y), abs(start.x - end.x), abs(start.y - end.y))
        }
    }
}

/** @agent claude-opus-5-5 */
suspend fun Pdf.resize(pdf: ByteArray, paper: Paper): ByteArray = edit(pdf) { pages.forEach { it.resize(this, paper) } }

/** @agent claude-opus-5-5 */
suspend fun Pdf.contactSheet(
    pdfs: List<ByteArray>,
    columns: Int,
    label: (document: Int, page: Int) -> String,
): ByteArray {
    require(pdfs.isNotEmpty() && columns > 0) { "Nothing to show" }
    return withContext(Dispatchers.IO) {
        val sources = mutableListOf<PDDocument>()
        try {
            pdfs.forEach { sources += load(it) }
            PDDocument().use { sheet ->
                damaged {
                    val tiles = sources.flatMapIndexed { document, source ->
                        source.pages.mapIndexed { index, page -> Triple(document, index, page) }
                    }
                    sheet.layOut(tiles, columns, label)
                    sheet.bytes()
                }
            }
        } finally {
            sources.forEach(PDDocument::close)
        }
    }
}

/** @agent claude-opus-5-5 */
suspend fun Pdf.append(pdf: ByteArray?, pages: List<ScannedPage>): ByteArray {
    require(pages.isNotEmpty()) { "Nothing to add" }
    return withContext(Dispatchers.IO) {
        (pdf?.let(::load) ?: PDDocument()).use { document ->
            damaged {
                if (document.isEncrypted) document.isAllSecurityToBeRemoved = true
                val font = lazy { document.font() }
                pages.forEach { scanned ->
                    val image = JPEGFactory.createFromByteArray(document, scanned.jpeg)
                    val scale = 842f / max(image.width, image.height)
                    val page = document.addImagePage(image, image.width * scale, image.height * scale)
                    page.rotation = exifRotation(scanned.jpeg)
                    if (scanned.lines.isNotEmpty()) page.writeText(document, font.value, scanned.lines, scale)
                }
                document.bytes()
            }
        }
    }
}

/** @agent claude-opus-5-5 */
suspend fun Pdf.fromImages(images: List<ByteArray>, paper: Paper? = null): ByteArray {
    require(images.isNotEmpty()) { "No pictures" }
    return withContext(Dispatchers.IO) {
        PDDocument().use { document ->
            images.forEach { bytes ->
                val image = document.picture(bytes)
                val isLandscape = image.width > image.height
                val scale = 842f / max(image.width, image.height)
                when {
                    paper == null -> document.addImagePage(image, image.width * scale, image.height * scale)
                    isLandscape -> document.addImagePage(image, paper.height, paper.width)
                    else -> document.addImagePage(image, paper.width, paper.height)
                }
            }
            document.bytes()
        }
    }
}

/** @agent claude-opus-5-5 */
internal fun PDDocument.addImagePage(image: PDImageXObject, width: Float, height: Float): PDPage =
    PDPage(PDRectangle(width, height)).also { page ->
        addPage(page)
        val scale = min(width / image.width, height / image.height)
        val shownWidth = image.width * scale
        val shownHeight = image.height * scale
        PDPageContentStream(this, page).use {
            it.drawImage(image, (width - shownWidth) / 2, (height - shownHeight) / 2, shownWidth, shownHeight)
        }
    }

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal fun PDPage.writeText(document: PDDocument, font: PDFont, lines: List<TextLine>, scale: Float) {
    stamp(document) { size ->
        beginText()
        setRenderingMode(RenderingMode.NEITHER)
        lines
            .flatMap { it.words }
            .forEach { word ->
                val text = font.printable(word.text).trim()
                val across = word.end.x - word.start.x
                val up = word.start.y - word.end.y
                val fontSize = word.height * scale
                val width = font.getStringWidth(text) / 1000 * fontSize
                if (text.isEmpty() || width <= 0f || hypot(across, up) <= 0f) return@forEach
                val angle = atan2(up, across).takeIf { abs(it) > 0.1f } ?: 0f
                setFont(font, fontSize)
                setHorizontalScaling(hypot(across, up) * scale / width * 100)
                setTextMatrix(
                    Matrix.getRotateInstance(
                        angle.toDouble(),
                        word.start.x * scale - sin(angle) * fontSize / 5,
                        size.height - word.start.y * scale + cos(angle) * fontSize / 5,
                    )
                )
                showText("$text ")
            }
        endText()
    }
}

/** @agent claude-opus-5-5 */
internal fun PDDocument.form(page: PDPage): PDFormXObject =
    PDFormXObject(PDStream(this, page.contents, COSName.FLATE_DECODE)).apply {
        resources = page.resources
        bBox = page.cropBox
    }

/** @agent claude-opus-5-5 */
private fun PDPage.resize(document: PDDocument, paper: Paper) {
    val size = shown
    val isLandscape = size.width > size.height
    val width = if (isLandscape) paper.height else paper.width
    val height = if (isLandscape) paper.width else paper.height
    val scale = min(width / size.width, height / size.height)
    val place = Matrix(scale, 0f, 0f, scale, (width - size.width * scale) / 2, (height - size.height * scale) / 2)
    val toShown = userToShown()
    val form = document.form(this)
    annotations.forEach { annotation ->
        val rect = annotation.rectangle ?: return@forEach
        val corners =
            listOf(rect.lowerLeftX to rect.lowerLeftY, rect.upperRightX to rect.upperRightY).map { (x, y) ->
                toShown.transformPoint(x, y).let { place.transformPoint(it.x, it.y) }
            }
        annotation.rectangle =
            PDRectangle(
                min(corners[0].x, corners[1].x),
                min(corners[0].y, corners[1].y),
                abs(corners[0].x - corners[1].x),
                abs(corners[0].y - corners[1].y),
            )
        if (annotation is PDAnnotationTextMarkup) {
            annotation.quadPoints =
                annotation.quadPoints
                    ?.toList()
                    ?.chunked(2)
                    ?.flatMap { (x, y) ->
                        toShown.transformPoint(x, y).let { place.transformPoint(it.x, it.y) }.let { listOf(it.x, it.y) }
                    }
                    ?.toFloatArray()
        }
    }
    listOf(COSName.CROP_BOX, COSName.BLEED_BOX, COSName.TRIM_BOX, COSName.ART_BOX).forEach(cosObject::removeItem)
    mediaBox = PDRectangle(width, height)
    rotation = 0
    resources = PDResources()
    PDPageContentStream(document, this, PDPageContentStream.AppendMode.OVERWRITE, true).use {
        it.transform(place)
        it.transform(toShown)
        it.drawForm(form)
    }
}

/** @agent claude-opus-5-5 */
private fun PDDocument.layOut(
    tiles: List<Triple<Int, Int, PDPage>>,
    columns: Int,
    label: (document: Int, page: Int) -> String,
) {
    val font = font()
    val margin = 36f
    val gap = 12f
    val caption = 16f
    val paper = Paper.A4
    val cellWidth = (paper.width - 2 * margin - (columns - 1) * gap) / columns
    val cellHeight = cellWidth * paper.height / paper.width + caption
    val rows = max(1, ((paper.height - 2 * margin + gap) / (cellHeight + gap)).toInt())
    tiles.chunked(columns * rows).forEach { chunk ->
        val sheet = PDPage(PDRectangle(paper.width, paper.height)).also(::addPage)
        PDPageContentStream(this, sheet).use { content ->
            chunk.forEachIndexed { at, (document, number, page) ->
                val left = margin + at % columns * (cellWidth + gap)
                val bottom = paper.height - margin - (at / columns + 1) * cellHeight - at / columns * gap
                val size = page.shown
                val scale = min(cellWidth / size.width, (cellHeight - caption) / size.height)
                val x = left + (cellWidth - size.width * scale) / 2
                val y = bottom + caption + (cellHeight - caption - size.height * scale) / 2
                content.saveGraphicsState()
                content.transform(Matrix(scale, 0f, 0f, scale, x, y))
                content.transform(page.userToShown())
                page.cropBox.let { content.addRect(it.lowerLeftX, it.lowerLeftY, it.width, it.height) }
                content.clip()
                content.drawForm(form(page))
                page.annotations.forEach { content.burn(it) }
                content.restoreGraphicsState()
                content.setStrokingColor(0.75f)
                content.setLineWidth(0.5f)
                content.addRect(x, y, size.width * scale, size.height * scale)
                content.stroke()
                val text = font.fitting(font.printable(label(document, number)), 8f, cellWidth)
                content.beginText()
                content.setFont(font, 8f)
                content.setNonStrokingColor(0.3f)
                content.newLineAtOffset(left + (cellWidth - font.getStringWidth(text) / 1000 * 8f) / 2, bottom + 4f)
                content.showText(text)
                content.endText()
            }
        }
    }
}

/** @agent claude-opus-5-5 */
private fun PDFont.fitting(text: String, size: Float, width: Float): String {
    var fitted = text
    while (fitted.isNotEmpty() && getStringWidth(fitted) / 1000 * size > width) fitted = fitted.dropLast(1)
    return if (fitted.length < text.length && fitted.length > 1) fitted.dropLast(1).trimEnd() + "…" else fitted
}

/** @agent claude-opus-5-5 */
private fun PDDocument.picture(bytes: ByteArray): PDImageXObject {
    val isJpeg = bytes.size > 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
    if (isJpeg && exifRotation(bytes) == 0) {
        val image = JPEGFactory.createFromByteArray(this, bytes)
        if (max(image.width, image.height) <= 4000) return image
    }
    val bitmap =
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = max(info.size.width, info.size.height)
                if (longest > 3508) {
                    val scale = 3508f / longest
                    decoder.setTargetSize(
                        (info.size.width * scale).roundToInt().coerceAtLeast(1),
                        (info.size.height * scale).roundToInt().coerceAtLeast(1),
                    )
                }
            }
        } catch (e: IOException) {
            throw UnreadableImageException(e)
        }
    val opaque =
        createBitmap(bitmap.width, bitmap.height).also {
            Canvas(it).apply {
                drawColor(Color.WHITE)
                drawBitmap(bitmap, 0f, 0f, null)
            }
        }
    bitmap.recycle()
    return JPEGFactory.createFromImage(this, opaque, 0.9f).also { opaque.recycle() }
}

/** @agent claude-opus-5-5 */
internal fun exifRotation(jpeg: ByteArray): Int =
    try {
        when (
            ExifInterface(ByteArrayInputStream(jpeg))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        ) {
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_TRANSPOSE -> 90
            ExifInterface.ORIENTATION_ROTATE_180,
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifInterface.ORIENTATION_TRANSVERSE -> 270
            else -> 0
        }
    } catch (_: IOException) {
        0
    }
