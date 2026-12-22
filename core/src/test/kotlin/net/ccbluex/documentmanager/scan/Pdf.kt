package net.ccbluex.documentmanager.scan

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Locale
import kotlin.math.max

/** @agent claude-opus-5-5 */
public fun writePdf(jpegs: List<ByteArray>, out: OutputStream) {
    require(jpegs.isNotEmpty()) { "A PDF needs at least one page" }
    val images = jpegs.map(::frame)
    val pdf = ByteArrayOutputStream()
    val offsets = mutableListOf<Int>()
    fun write(text: String) = pdf.write(text.toByteArray(Charsets.ISO_8859_1))
    fun add(dictionary: String, stream: ByteArray? = null) {
        offsets += pdf.size()
        write("${offsets.size} 0 obj\n$dictionary\n")
        if (stream != null) {
            write("stream\n")
            pdf.write(stream)
            write("\nendstream\n")
        }
        write("endobj\n")
    }

    write("%PDF-1.4\n")
    pdf.write(byteArrayOf(0x25, 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), 0x0A))
    add("<< /Type /Catalog /Pages 2 0 R >>")
    add("<< /Type /Pages /Kids [${images.indices.joinToString(" ") { "${3 + it * 3} 0 R" }}] /Count ${images.size} >>")
    images.forEachIndexed { index, image ->
        val first = 3 + index * 3
        val scale = 842.0 / max(image.width, image.height)
        val width = "%.2f".format(Locale.ROOT, image.width * scale)
        val height = "%.2f".format(Locale.ROOT, image.height * scale)
        add(
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $width $height] " +
                "/Resources << /XObject << /Im0 ${first + 1} 0 R >> >> /Contents ${first + 2} 0 R >>"
        )
        add(
            "<< /Type /XObject /Subtype /Image /Width ${image.width} /Height ${image.height} " +
                "/ColorSpace /${image.colorSpace} /BitsPerComponent 8 /Filter /DCTDecode " +
                "/Length ${image.bytes.size} >>",
            image.bytes,
        )
        val content = "q $width 0 0 $height 0 0 cm /Im0 Do Q".toByteArray(Charsets.ISO_8859_1)
        add("<< /Length ${content.size} >>", content)
    }
    val xref = pdf.size()
    write(
        buildString {
            appendLine("xref")
            appendLine("0 ${offsets.size + 1}")
            appendLine("0000000000 65535 f ")
            offsets.forEach { appendLine("%010d 00000 n ".format(Locale.ROOT, it)) }
            appendLine("trailer")
            appendLine("<< /Size ${offsets.size + 1} /Root 1 0 R >>")
            appendLine("startxref")
            appendLine(xref)
            appendLine("%%EOF")
        }
    )
    pdf.writeTo(out)
}

/** @agent claude-opus-5-5 */
private class Frame(val bytes: ByteArray, val width: Int, val height: Int, val colorSpace: String)

/** @agent claude-opus-5-5 */
private fun frame(bytes: ByteArray): Frame {
    fun byte(at: Int) = bytes[at].toInt() and 0xFF
    fun short(at: Int) = (byte(at) shl 8) or byte(at + 1)
    require(bytes.size > 4 && byte(0) == 0xFF && byte(1) == 0xD8) { "Page is not a JPEG image" }
    var at = 2
    while (at + 9 < bytes.size) {
        val marker = byte(at + 1)
        when {
            byte(at) != 0xFF || marker == 0xFF -> at++
            marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC -> {
                val colorSpace =
                    when (byte(at + 9)) {
                        1 -> "DeviceGray"
                        4 -> "DeviceCMYK"
                        else -> "DeviceRGB"
                    }
                return Frame(bytes, width = short(at + 7), height = short(at + 5), colorSpace = colorSpace)
            }
            else -> at += 2 + short(at + 2)
        }
    }
    throw IllegalArgumentException("JPEG image has no frame header")
}
