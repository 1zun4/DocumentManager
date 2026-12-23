package net.ccbluex.documentmanager.pdf

import android.content.Context
import android.graphics.PointF
import android.util.SizeF
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** @agent claude-opus-5-5 */
class Pdf(context: Context) {
    internal val context: Context = context.applicationContext

    init {
        PDFBoxResourceLoader.init(this.context)
    }

    suspend fun needsPassword(pdf: ByteArray): Boolean =
        withContext(Dispatchers.IO) {
            try {
                load(pdf).close()
                false
            } catch (_: LockedPdfException) {
                true
            }
        }

    suspend fun pageCount(pdf: ByteArray): Int = read(pdf) { numberOfPages }

    suspend fun pageSizes(pdf: ByteArray): List<SizeF> = read(pdf) { pages.map { it.shown } }
}

/** @agent claude-opus-5-5 */
sealed class PdfException(cause: Throwable?) : IOException(cause)

/** @agent claude-opus-5-5 */
class LockedPdfException(cause: Throwable? = null) : PdfException(cause)

/** @agent claude-opus-5-5 */
class WrongPasswordException(cause: Throwable? = null) : PdfException(cause)

/** @agent claude-opus-5-5 */
class DamagedPdfException(cause: Throwable? = null) : PdfException(cause)

/** @agent claude-opus-5-5 */
class UnreadableImageException(cause: Throwable? = null) : PdfException(cause)

/** @agent claude-opus-5-5 */
class RecognitionUnavailableException(cause: Throwable? = null) : PdfException(cause)

internal val storage: MemoryUsageSetting = MemoryUsageSetting.setupMixed(16_000_000)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal fun load(pdf: ByteArray, password: String = ""): PDDocument =
    opened(password) { PDDocument.load(pdf, password, null, null, storage) }

/** @agent claude-opus-5-6 */
internal fun load(pdf: File): PDDocument = opened("") { PDDocument.load(pdf, "", storage) }

/** @agent claude-opus-5-5 */
private inline fun opened(password: String, open: () -> PDDocument): PDDocument =
    try {
        open()
    } catch (e: InvalidPasswordException) {
        throw if (password.isEmpty()) LockedPdfException(e) else WrongPasswordException(e)
    } catch (e: IOException) {
        throw DamagedPdfException(e)
    }

/** @agent claude-opus-5-5 */
internal inline fun <T> damaged(block: () -> T): T =
    try {
        block()
    } catch (e: PdfException) {
        throw e
    } catch (e: IOException) {
        throw DamagedPdfException(e)
    }

/** @agent claude-opus-5-5 */
internal suspend fun <T> read(pdf: ByteArray, password: String = "", block: suspend PDDocument.() -> T): T =
    withContext(Dispatchers.IO) { damaged { load(pdf, password).use { it.block() } } }

/** @agent claude-opus-5-5 */
internal suspend fun edit(pdf: ByteArray, block: suspend PDDocument.() -> Unit): ByteArray =
    read(pdf) {
        if (isEncrypted) isAllSecurityToBeRemoved = true
        block()
        bytes()
    }

/** @agent claude-opus-5-5 */
internal fun PDDocument.bytes(): ByteArray = ByteArrayOutputStream().also { save(it) }.toByteArray()

/** @agent claude-opus-5-5 */
internal fun PDDocument.font(): PDType0Font = PDFBoxResourceLoader.getStream(FONT).use { PDType0Font.load(this, it) }

internal const val FONT = "com/tom_roush/pdfbox/resources/ttf/LiberationSans-Regular.ttf"

/** @agent claude-opus-5-5 */
internal fun PDFont.printable(text: String): String = buildString {
    var at = 0
    while (at < text.length) {
        val next = at + Character.charCount(text.codePointAt(at))
        val glyph = text.substring(at, next)
        val isPrintable =
            try {
                encode(glyph).isNotEmpty()
            } catch (_: IllegalArgumentException) {
                false
            }
        if (isPrintable) append(glyph) else if (glyph.isBlank()) append(' ')
        at = next
    }
}

/** @agent claude-opus-5-5 */
internal val PDPage.turn: Int
    get() = Math.floorMod(rotation, 360) / 90 * 90

/** @agent claude-opus-5-5 */
internal val PDPage.shown: SizeF
    get() = cropBox.let { if (turn % 180 == 0) SizeF(it.width, it.height) else SizeF(it.height, it.width) }

/** @agent claude-opus-5-5 */
internal fun PDPage.shownToUser(): Matrix {
    val box = cropBox
    val left = box.lowerLeftX
    val bottom = box.lowerLeftY
    return when (turn) {
        90 -> Matrix(0f, 1f, -1f, 0f, left + box.width, bottom)
        180 -> Matrix(-1f, 0f, 0f, -1f, left + box.width, bottom + box.height)
        270 -> Matrix(0f, -1f, 1f, 0f, left, bottom + box.height)
        else -> Matrix(1f, 0f, 0f, 1f, left, bottom)
    }
}

/** @agent claude-opus-5-5 */
internal fun PDPage.userToShown(): Matrix = Matrix(shownToUser().createAffineTransform().createInverse())

/** @agent claude-opus-5-5 */
internal fun PDPage.userPoint(x: Float, y: Float): PointF = shownToUser().transformPoint(x, shown.height - y)

/** @agent claude-opus-5-5 */
internal inline fun PDPage.stamp(document: PDDocument, draw: PDPageContentStream.(SizeF) -> Unit) {
    PDPageContentStream(document, this, PDPageContentStream.AppendMode.APPEND, true, true).use { content ->
        content.transform(shownToUser())
        content.draw(shown)
    }
}
