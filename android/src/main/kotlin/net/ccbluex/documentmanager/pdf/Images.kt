package net.ccbluex.documentmanager.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ColorMatrix
import androidx.core.graphics.scale
import com.tom_roush.pdfbox.contentstream.PDContentStream
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** @agent claude-opus-5-5 */
enum class ImageFormat(val extension: String, internal val compression: Bitmap.CompressFormat) {
    JPEG("jpg", Bitmap.CompressFormat.JPEG),
    PNG("png", Bitmap.CompressFormat.PNG),
}

/** @agent claude-opus-5-5 */
enum class Compression(internal val dpi: Int, internal val quality: Int) {
    SMALLER(150, 75),
    SMALLEST(96, 50),
}

/** @agent claude-opus-5-5 */
suspend fun Pdf.compress(pdf: ByteArray, compression: Compression): ByteArray =
    edit(pdf) {
        val longest = pages.maxOfOrNull { max(it.shown.width, it.shown.height) } ?: return@edit
        val limit = (longest / 72 * compression.dpi).roundToInt()
        images().forEach { it.shrink(limit, compression.quality) }
    }

/** @agent claude-opus-5-5 */
suspend fun Pdf.grayscale(pdf: ByteArray): ByteArray =
    edit(pdf) {
        images().forEach { it.toGray() }
        val seen = identities<COSBase>()
        pages.forEach { page ->
            page.setContents(PDStream(this, ByteArrayInputStream(gray(page, page.resources)), COSName.FLATE_DECODE))
            val appearances = page.annotations.mapNotNull { it.normalAppearanceStream }
            val forms =
                page.resources?.forms(seen).orEmpty() +
                    appearances +
                    appearances.flatMap { it.resources?.forms(seen).orEmpty() }
            forms.forEach { form ->
                val content = gray(form, form.resources)
                form.contentStream.createOutputStream(COSName.FLATE_DECODE).use { it.write(content) }
            }
            page.annotations.forEach { annotation ->
                annotation.color
                    ?.components
                    ?.takeIf { it.size >= 3 }
                    ?.let {
                        val level = level(it)
                        annotation.color = PDColor(floatArrayOf(level, level, level), PDDeviceRGB.INSTANCE)
                    }
            }
        }
    }

/** @agent claude-opus-5-5 */
suspend fun Pdf.extractImages(pdf: ByteArray): Map<String, ByteArray> =
    read(pdf) {
        images()
            .mapNotNull { it.exported() }
            .mapIndexed { index, (format, bytes) -> "${index + 1}.${format.extension}" to bytes }
            .toMap()
    }

/** @agent claude-opus-5-5 */
internal fun PDDocument.images(): List<PDImageXObject> {
    val seen = identities<COSBase>()
    val found = mutableListOf<PDImageXObject>()
    pages.forEach { page -> page.resources?.let { collectImages(it, seen, found) } }
    return found
}

/** @agent claude-opus-5-5 */
private fun collectImages(resources: PDResources, seen: MutableSet<COSBase>, found: MutableList<PDImageXObject>) {
    resources.xObjectNames.forEach { name ->
        when (val xObject = xObject(resources, name)) {
            is PDImageXObject -> if (seen.add(xObject.cosObject)) found += xObject
            is PDFormXObject ->
                if (seen.add(xObject.cosObject)) xObject.resources?.let { collectImages(it, seen, found) }
        }
    }
}

/** @agent claude-opus-5-5 */
private fun PDResources.forms(seen: MutableSet<COSBase>): List<PDFormXObject> = xObjectNames.flatMap { name ->
    val form = xObject(this, name) as? PDFormXObject
    if (form == null || !seen.add(form.cosObject)) {
        emptyList()
    } else {
        listOf(form) + form.resources?.forms(seen).orEmpty()
    }
}

/** @agent claude-opus-5-5 */
private fun xObject(resources: PDResources, name: COSName) =
    try {
        resources.getXObject(name)
    } catch (_: IOException) {
        null
    }

/** @agent claude-opus-5-5 */
private fun <T> identities(): MutableSet<T> = Collections.newSetFromMap(IdentityHashMap())

/** @agent claude-opus-5-5 */
private fun channels(space: COSBase?, resources: PDResources? = null): Int =
    when (space) {
        COSName.DEVICEGRAY -> 1
        COSName.DEVICERGB -> 3
        COSName.DEVICECMYK -> 4
        is COSName -> channels(resources?.colorSpaces()?.getDictionaryObject(space))
        is COSArray ->
            when (space.getName(0)) {
                COSName.ICCBASED.name -> (space.getObject(1) as? COSStream)?.getInt(COSName.N) ?: 0
                COSName.CALRGB.name -> 3
                else -> 0
            }
        else -> 0
    }

/** @agent claude-opus-5-5 */
private fun PDResources.colorSpaces() = cosObject.getCOSDictionary(COSName.COLORSPACE)

/** @agent claude-opus-5-5 */
private val PDImageXObject.isJpeg: Boolean
    get() = cosObject.filters == COSName.DCT_DECODE && decode == null

/** @agent claude-opus-5-5 */
private val PDImageXObject.space: COSBase?
    get() = cosObject.getDictionaryObject(COSName.COLORSPACE)

/** @agent claude-opus-5-5 */
private val PDImageXObject.isEditable: Boolean
    get() =
        !isStencil &&
            bitsPerComponent > 1 &&
            cosObject.getDictionaryObject(COSName.MASK) !is COSArray &&
            (isJpeg || space == COSName.DEVICEGRAY || channels(space) == 3)

/** @agent claude-opus-5-5 */
private fun PDImageXObject.picture(): Bitmap? =
    try {
        when {
            isJpeg -> cosObject.createRawInputStream().use { BitmapFactory.decodeStream(it) }
            softMask != null || mask != null -> opaqueImage
            else -> image
        }
    } catch (_: IOException) {
        null
    }

/** @agent claude-opus-5-5 */
private fun PDImageXObject.shrink(limit: Int, quality: Int) {
    if (!isEditable) return
    val bitmap = picture() ?: return
    val scale = min(1f, limit.toFloat() / max(bitmap.width, bitmap.height))
    val small =
        if (scale < 1f) {
            bitmap.scale(
                (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            )
        } else {
            bitmap
        }
    val jpeg = small.encode(ImageFormat.JPEG, quality)
    if (jpeg.size < cosObject.length) {
        cosObject.replace(jpeg, COSName.DCT_DECODE, small.width, small.height, COSName.DEVICERGB)
    }
}

/** @agent claude-opus-5-5 */
private fun PDImageXObject.toGray() {
    if (!isEditable || space == COSName.DEVICEGRAY || channels(space) == 1) return
    val bitmap = picture() ?: return
    if (isJpeg) {
        val gray = bitmap.filtered(ColorMatrix().apply { setSaturation(0f) })
        cosObject.replace(
            gray.encode(ImageFormat.JPEG, 85),
            COSName.DCT_DECODE,
            gray.width,
            gray.height,
            COSName.DEVICERGB,
        )
        return
    }
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val levels =
        ByteArray(pixels.size) { at ->
            val color = pixels[at]
            (luma[0] * Color.red(color) + luma[1] * Color.green(color) + luma[2] * Color.blue(color))
                .roundToInt()
                .toByte()
        }
    cosObject.replace(levels, null, bitmap.width, bitmap.height, COSName.DEVICEGRAY)
}

/** @agent claude-opus-5-5 */
private fun COSStream.replace(data: ByteArray, encoded: COSName?, width: Int, height: Int, colorSpace: COSName) {
    listOf(COSName.DECODE_PARMS, COSName.DECODE, COSName.FILTER, COSName.LENGTH).forEach(::removeItem)
    if (encoded != null) {
        createRawOutputStream().use { it.write(data) }
        setItem(COSName.FILTER, encoded)
    } else {
        createOutputStream(COSName.FLATE_DECODE).use { it.write(data) }
    }
    setInt(COSName.WIDTH, width)
    setInt(COSName.HEIGHT, height)
    setInt(COSName.BITS_PER_COMPONENT, 8)
    setItem(COSName.COLORSPACE, colorSpace)
}

/** @agent claude-opus-5-5 */
private fun PDImageXObject.exported(): Pair<ImageFormat, ByteArray>? {
    if (isJpeg && channels(space) != 4) {
        return ImageFormat.JPEG to cosObject.createRawInputStream().use { it.readBytes() }
    }
    if (!isEditable) return null
    return picture()?.let { ImageFormat.PNG to it.encode(ImageFormat.PNG) }
}

/** @agent claude-opus-5-5 */
private fun gray(content: PDContentStream, resources: PDResources?): ByteArray {
    val parser = PDFStreamParser(content)
    val conversion = GrayConversion(resources)
    val out = mutableListOf<Any>()
    val operands = mutableListOf<Any>()
    generateSequence { parser.parseNextToken() }
        .forEach { token ->
            if (token is Operator) {
                val operator = conversion.rewrite(token, operands)
                out.addAll(operands)
                out.add(operator)
                operands.clear()
            } else {
                operands.add(token)
            }
        }
    out.addAll(operands)
    return ByteArrayOutputStream().also { ContentStreamWriter(it).writeTokens(out) }.toByteArray()
}

/** @agent claude-opus-5-5 */
private class GrayConversion(private val resources: PDResources?) {
    private val saved = ArrayDeque<Pair<Int, Int>>()
    private var fill = 0
    private var stroke = 0

    fun rewrite(operator: Operator, operands: MutableList<Any>): Operator {
        val isStroke = operator.name.first().isUpperCase()
        return when (operator.name) {
            "q" -> operator.also { saved.addLast(fill to stroke) }
            "Q" -> operator.also { saved.removeLastOrNull()?.let { (f, s) -> select(f, s) } }
            "g",
            "G" -> operator.also { select(isStroke, 0) }
            "rg",
            "RG",
            "k",
            "K" -> direct(operator, operands, isStroke)
            "cs",
            "CS" -> operator.also { space(operands, isStroke) }
            "sc",
            "scn",
            "SC",
            "SCN" -> operator.also { replace(operands, if (isStroke) stroke else fill) }
            else -> operator
        }
    }

    private fun direct(operator: Operator, operands: MutableList<Any>, isStroke: Boolean): Operator {
        select(isStroke, 0)
        val replaced = replace(operands, if (operator.name.length == 2) 3 else 4)
        return if (replaced) Operator.getOperator(if (isStroke) "G" else "g") else operator
    }

    private fun space(operands: MutableList<Any>, isStroke: Boolean) {
        val channels = (operands.singleOrNull() as? COSName)?.let { channels(it, resources) }
        val selected = if (channels == 3 || channels == 4) channels else 0
        if (selected != 0) {
            operands.clear()
            operands.add(COSName.DEVICEGRAY)
        }
        select(isStroke, selected)
    }

    private fun replace(operands: MutableList<Any>, channels: Int): Boolean {
        val values = numbers(operands)
        if (channels == 0 || values == null || values.size != channels) return false
        operands.clear()
        operands.add(COSFloat(level(values)))
        return true
    }

    private fun select(isStroke: Boolean, channels: Int) {
        if (isStroke) stroke = channels else fill = channels
    }

    private fun select(fill: Int, stroke: Int) {
        this.fill = fill
        this.stroke = stroke
    }
}

/** @agent claude-opus-5-5 */
private fun numbers(operands: List<Any>): FloatArray? =
    operands
        .takeIf { list -> list.isNotEmpty() && list.all { it is COSNumber } }
        ?.map { (it as COSNumber).floatValue() }
        ?.toFloatArray()

/** @agent claude-opus-5-5 */
private fun level(color: FloatArray): Float {
    val rgb =
        if (color.size == 4) {
            FloatArray(3) { (1 - color[it]) * (1 - color[3]) }
        } else {
            color
        }
    return (luma[0] * rgb[0] + luma[1] * rgb[1] + luma[2] * rgb[2]).coerceIn(0f, 1f)
}
