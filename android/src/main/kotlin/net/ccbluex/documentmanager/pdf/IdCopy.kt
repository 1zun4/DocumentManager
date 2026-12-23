package net.ccbluex.documentmanager.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.SizeF
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withRotation
import androidx.core.graphics.withTranslation
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** @agent claude-opus-5-6 */
suspend fun Pdf.idCopy(pdfs: List<ByteArray>, size: IdSize, mark: String, note: String): ByteArray {
    val sheet = idSheet(pdfs, size, mark, note, dpi = 300)
    return withContext(Dispatchers.IO) {
        PDDocument().use { document ->
            val paper = SizeF(Paper.A4.width, Paper.A4.height)
            recognizer().use { document.addReadable(sheet, paper, it, document.font()) }
            sheet.recycle()
            document.bytes()
        }
    }
}

/** @agent claude-opus-5-6 */
suspend fun Pdf.idSheet(pdfs: List<ByteArray>, size: IdSize, mark: String, note: String, dpi: Int): Bitmap =
    withContext(Dispatchers.IO) {
        val unit = dpi / 25.4f
        val sides = pdfs.flatMap { sides(it, (size.millimeters * unit).roundToInt()) }.take(2)
        val sheet = createBitmap((210 * unit).roundToInt(), (297 * unit).roundToInt())
        sheet.eraseColor(Color.WHITE)
        val gap = 15 * unit
        val room = (sheet.height - gap * (sides.size + 1)) / sides.size
        val scales = sides.map { min(1f, room / it.height) }
        val heights = sides.zip(scales) { side, scale -> side.height * scale }
        var top = (sheet.height - heights.sum() - gap * (sides.size - 1)) / 2
        val canvas = Canvas(sheet)
        sides.forEachIndexed { index, side ->
            val width = side.width * scales[index]
            val left = (sheet.width - width) / 2
            val place = RectF(left, top, left + width, top + heights[index])
            canvas.drawBitmap(side, null, place, Paint(Paint.FILTER_BITMAP_FLAG))
            canvas.stamp(place, mark, note, unit)
            side.recycle()
            top = place.bottom + gap
        }
        sheet
    }

/** @agent claude-opus-5-6 */
private fun Pdf.sides(pdf: ByteArray, width: Int): List<Bitmap> =
    renderer(pdf) { renderer -> List(min(renderer.pageCount, 2)) { renderer.bitmap(it) { width } } }

/** @agent claude-opus-5-6 */
private fun Canvas.stamp(side: RectF, mark: String, note: String, unit: Float) {
    val edge =
        Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.2f * unit
            color = Color.GRAY
        }
    drawRect(side, edge)
    val large = ink(size = 100f)
    large.textSize = min(100 * side.width() * 0.7f / large.measureText(mark), side.height() * 0.5f)
    val small = ink(size = min(side.width() * 0.05f, 6 * unit))
    val width = (side.width() * 0.85f).roundToInt()
    val lines =
        StaticLayout.Builder.obtain(note, 0, note.length, small, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED)
            .build()
    val height = large.textSize * 0.75f
    withRotation(-15f, side.centerX(), side.centerY()) {
        val top = side.centerY() - (height + lines.height) / 2
        drawText(mark, side.centerX() - large.measureText(mark) / 2, top + height, large)
        withTranslation(side.centerX() - width / 2f, top + height + large.textSize * 0.1f) { lines.draw(this) }
    }
}

/** @agent claude-opus-5-6 */
private fun ink(size: Float) =
    TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(100, 176, 0, 32)
        typeface = Typeface.DEFAULT_BOLD
        textSize = size
    }
