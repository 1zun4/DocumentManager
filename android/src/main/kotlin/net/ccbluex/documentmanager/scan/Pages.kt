package net.ccbluex.documentmanager.scan

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.fill
import net.ccbluex.documentmanager.pdf.LockedPdfException

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
suspend fun pages(file: File, folder: File): List<File> =
    withContext(Dispatchers.IO) {
        folder.mkdirs()
        if (isPdf(file)) {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                renderer(descriptor).use { renderer ->
                    (0 until renderer.pageCount).map { index ->
                        ensureActive()
                        renderer.openPage(index).use { page ->
                            val width = 1654
                            val height = (width.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
                            val bitmap = createBitmap(width, height)
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            jpeg(bitmap, folder)
                        }
                    }
                }
            }
        } else {
            val bitmap =
                try {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, _, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                } catch (e: ImageDecoder.DecodeException) {
                    throw IOException("Not an image: ${file.name}", e)
                }
            listOf(jpeg(bitmap, folder))
        }
    }

/** @agent claude-opus-5-6 */
private fun renderer(descriptor: ParcelFileDescriptor): PdfRenderer =
    try {
        PdfRenderer(descriptor)
    } catch (e: SecurityException) {
        throw LockedPdfException(e)
    }

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
suspend fun split(picture: File, isStraight: Boolean): List<File> =
    withContext(Dispatchers.Default) {
        val small = upright(picture, 1000)
        val sheets = photo(small).sheets(isStraight)
        val width = small.width
        small.recycle()
        if (sheets.isEmpty()) return@withContext listOf(picture)
        try {
            val full = BitmapFactory.decodeFile(picture.path) ?: return@withContext listOf(picture)
            sheets
                .map { sheet -> jpeg(cut(full, sheet, full.width.toFloat() / width), picture.parentFile) }
                .also { full.recycle() }
        } catch (_: OutOfMemoryError) {
            listOf(picture)
        }
    }

/** @agent claude-opus-5-6 */
private fun cut(picture: Bitmap, sheet: Sheet, scale: Float): Bitmap {
    val width = (sheet.width * scale).roundToInt()
    val height = (sheet.height * scale).roundToInt()
    val corners = sheet.corners.flatMap { listOf(it.x.toFloat() * scale, it.y.toFloat() * scale) }.toFloatArray()
    val (right, bottom) = width.toFloat() to height.toFloat()
    val straight = Matrix()
    straight.setPolyToPoly(corners, 0, floatArrayOf(0f, 0f, right, 0f, right, bottom, 0f, bottom), 0, 4)
    return createBitmap(width, height).applyCanvas {
        drawBitmap(picture, straight, Paint(Paint.FILTER_BITMAP_FLAG))
    }
}

/** @agent claude-opus-5-5 */
fun fingerprint(path: String): Long? =
    sample(path, 1000)?.let { bitmap -> raster(bitmap).fingerprint().also { bitmap.recycle() } }

/** @agent claude-opus-5-5 */
fun sample(path: String, longest: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    val size = maxOf(bounds.outWidth, bounds.outHeight)
    if (size <= 0) return null
    val options =
        BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((size / longest).coerceAtLeast(1)) }
    return BitmapFactory.decodeFile(path, options)
}

/** @agent claude-opus-5-6 */
fun upright(picture: File, longest: Int): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(picture)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = longest.toFloat() / maxOf(info.size.width, info.size.height)
        if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
    }

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
fun raster(bitmap: Bitmap): Raster = photo(bitmap).gray

/** @agent claude-opus-5-6 */
private fun photo(bitmap: Bitmap): Photo {
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    return Photo(bitmap.width, bitmap.height, pixels)
}

/** @agent claude-opus-5-5 */
fun isPdf(file: File): Boolean = file.inputStream().use(::isPdf)

/** @agent claude-opus-5-6 */
fun isPdf(input: InputStream): Boolean = ByteArray(5).also { input.read(it) }.decodeToString() == "%PDF-"

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private fun jpeg(bitmap: Bitmap, folder: File?): File {
    val target = File(folder, "${UUID.randomUUID()}.jpg")
    target.fill { part ->
        val isWhole = part.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        if (!isWhole) throw IOException("Can't write $target")
    }
    bitmap.recycle()
    return target
}
