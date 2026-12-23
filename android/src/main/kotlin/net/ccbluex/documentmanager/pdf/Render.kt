package net.ccbluex.documentmanager.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.SizeF
import androidx.core.graphics.createBitmap
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/** @agent claude-opus-5-5 */
suspend fun Pdf.render(pdf: ByteArray, page: Int, width: Int): Bitmap =
    withContext(Dispatchers.IO) { renderer(pdf) { it.bitmap(page) { width } } }

/** @agent claude-opus-5-5 */
fun Pdf.pages(pdf: ByteArray, width: Int): Flow<Bitmap> = flow {
    renderer(pdf) { renderer -> repeat(renderer.pageCount) { emit(renderer.bitmap(it) { width }) } }
}
    .flowOn(Dispatchers.IO)

/** @agent claude-opus-5-5 */
suspend fun Pdf.toImages(
    pdf: ByteArray,
    dpi: Int,
    format: ImageFormat,
    onProgress: (Float) -> Unit = {},
): List<ByteArray> =
    withContext(Dispatchers.IO) {
        renderer(pdf) { renderer ->
            List(renderer.pageCount) { index ->
                ensureActive()
                val bitmap = renderer.bitmap(index) { it * dpi / 72 }
                bitmap.encode(format).also {
                    bitmap.recycle()
                    onProgress((index + 1f) / renderer.pageCount)
                }
            }
        }
    }

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
suspend fun Pdf.darkCopy(pdf: ByteArray, onProgress: (Float) -> Unit = {}): ByteArray =
    redrawn(pdf, dpi = 144, onProgress) { _, page ->
        val dark = page.bitmap.inverted()
        page.bitmap.recycle()
        addPicture(dark, page.size)
        dark.recycle()
    }

/** @agent claude-opus-5-6 */
internal class Redrawn(val bitmap: Bitmap, val size: SizeF)

/** @agent claude-opus-5-6 */
internal suspend fun Pdf.redrawn(
    pdf: ByteArray,
    dpi: Int,
    onProgress: (Float) -> Unit,
    add: suspend PDDocument.(index: Int, page: Redrawn) -> Unit,
): ByteArray {
    val sizes = pageSizes(pdf)
    return withContext(Dispatchers.IO) {
        PDDocument(storage).use { document ->
            renderer(pdf) { renderer ->
                sizes.forEachIndexed { index, size ->
                    ensureActive()
                    document.add(index, Redrawn(renderer.bitmap(index) { it * dpi / 72 }, size))
                    onProgress((index + 1f) / sizes.size)
                }
            }
            val file = File.createTempFile("copy", ".pdf", context.cacheDir)
            try {
                document.save(file)
                file.readBytes()
            } finally {
                file.delete()
            }
        }
    }
}

/** @agent claude-opus-5-6 */
internal fun PDDocument.addPicture(picture: Bitmap, size: SizeF): PDPage {
    val image = JPEGFactory.createFromByteArray(this, picture.encode(ImageFormat.JPEG, 85))
    return addImagePage(image, size.width, size.height)
}

/** @agent claude-opus-5-5 */
internal inline fun <T> Pdf.renderer(pdf: ByteArray, block: (PdfRenderer) -> T): T {
    val file = File.createTempFile("render", ".pdf", context.cacheDir)
    try {
        file.writeBytes(withAnnotationsDrawn(pdf))
        return renderer(file).use(block)
    } finally {
        file.delete()
    }
}

/** @agent claude-opus-5-5 */
internal fun renderer(pdf: File): PdfRenderer {
    val descriptor = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
    return try {
        PdfRenderer(descriptor)
    } catch (e: SecurityException) {
        descriptor.close()
        throw LockedPdfException(e)
    } catch (e: IOException) {
        descriptor.close()
        throw DamagedPdfException(e)
    }
}

/** @agent claude-opus-5-5 */
internal fun withAnnotationsDrawn(pdf: ByteArray): ByteArray =
    try {
        load(pdf).use { document ->
            val marked =
                document.pages.filter { page ->
                    page.annotations.any { it !is PDAnnotationLink && it.normalAppearanceStream != null }
                }
            if (marked.isEmpty()) return pdf
            if (document.isEncrypted) document.isAllSecurityToBeRemoved = true
            marked.forEach { it.drawAnnotations(document) }
            document.bytes()
        }
    } catch (_: IOException) {
        pdf
    }

/** @agent claude-opus-5-5 */
private fun PDPage.drawAnnotations(document: PDDocument) {
    PDPageContentStream(document, this, PDPageContentStream.AppendMode.APPEND, true, true).use { content ->
        annotations.forEach { content.burn(it) }
    }
    annotations = emptyList()
}

/** @agent claude-opus-5-5 */
internal fun PdfRenderer.bitmap(index: Int, width: (points: Int) -> Int): Bitmap =
    openPage(index).use { page ->
        var pixels = width(page.width).coerceAtLeast(1)
        var height = (pixels.toLong() * page.height / page.width).toInt().coerceAtLeast(1)
        val shrink = sqrt(24_000_000.0 / (pixels.toDouble() * height))
        if (shrink < 1) {
            pixels = (pixels * shrink).toInt().coerceAtLeast(1)
            height = (height * shrink).toInt().coerceAtLeast(1)
        }
        createBitmap(pixels, height).apply {
            eraseColor(Color.WHITE)
            page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
        }
    }

/** @agent claude-opus-5-5 */
internal fun Bitmap.encode(format: ImageFormat, quality: Int = 90): ByteArray =
    ByteArrayOutputStream().also { compress(format.compression, quality, it) }.toByteArray()

/** @agent claude-opus-5-5 */
internal fun Bitmap.filtered(matrix: ColorMatrix): Bitmap =
    createBitmap(width, height).also {
        Canvas(it).drawBitmap(this, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) })
    }

/** @agent claude-opus-5-5 */
internal fun Bitmap.inverted(): Bitmap {
    val (red, green, blue) = luma.map { -2 * it }
    return filtered(
        ColorMatrix(
            floatArrayOf(
                1 + red,
                green,
                blue,
                0f,
                255f,
                red,
                1 + green,
                blue,
                0f,
                255f,
                red,
                green,
                1 + blue,
                0f,
                255f,
                0f,
                0f,
                0f,
                1f,
                0f,
            )
        )
    )
}

/** @agent claude-opus-5-5 */
internal val luma = listOf(0.2126f, 0.7152f, 0.0722f)
