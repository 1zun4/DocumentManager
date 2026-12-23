package net.ccbluex.documentmanager.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Collections
import java.util.IdentityHashMap
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlinx.coroutines.runBlocking

/** @agent claude-opus-5-6 */
fun leaks(pdf: ByteArray, secrets: Collection<String>): Set<String> {
    val pages = runBlocking { engine.text(pdf) }.map { it.toByteArray() }
    val places = (listOf(pdf) + inflated(pdf) + open(pdf, block = ::contents) + pages).map(::latin)
    return secrets.filter { secret -> forms(secret).any { form -> places.any { form in it } } }.toSet()
}

/** @agent claude-opus-5-6 */
fun keys(pdf: ByteArray): Set<String> =
    open(pdf) { document ->
        document.objects().filterIsInstance<COSDictionary>().flatMap { it.keySet() }.map { it.name }.toSortedSet()
    }

/** @agent claude-opus-5-6 */
private fun latin(bytes: ByteArray) = String(bytes, Charsets.ISO_8859_1)

/** @agent claude-opus-5-6 */
private fun forms(secret: String): List<String> {
    val encoded =
        listOf(secret, secret.replace(" ", "")).distinct().flatMap { text ->
            listOf(Charsets.ISO_8859_1, Charsets.UTF_8, Charsets.UTF_16BE, Charsets.UTF_16LE).map(text::toByteArray)
        }
    val hex = encoded.map { bytes -> bytes.joinToString("") { "%02x".format(it) } }
    return encoded.map(::latin) + hex + hex.map { it.uppercase() }
}

/** @agent claude-opus-5-6 */
private fun inflated(pdf: ByteArray): List<ByteArray> =
    Regex("""stream\r?\n""").findAll(latin(pdf)).map { inflate(pdf, it.range.last + 1) }.toList()

/** @agent claude-opus-5-6 */
private fun inflate(bytes: ByteArray, from: Int): ByteArray {
    val inflater = Inflater().apply { setInput(bytes, from, bytes.size - from) }
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(1 shl 16)
    try {
        generateSequence { inflater.inflate(buffer).takeIf { it > 0 } }.forEach { out.write(buffer, 0, it) }
    } catch (_: DataFormatException) {} finally {
        inflater.end()
    }
    return out.toByteArray()
}

/** @agent claude-opus-5-6 */
private fun contents(document: PDDocument): List<ByteArray> =
    document.objects().flatMap { item ->
        when (item) {
            is COSString -> listOf(item.bytes)
            is COSName -> listOf(item.name.toByteArray())
            is COSStream -> {
                val isPicture = item.filters == COSName.DCT_DECODE
                val decoded = if (isPicture) null else item.createInputStream().use(InputStream::readBytes)
                listOfNotNull(item.createRawInputStream().use(InputStream::readBytes), decoded)
            }
            else -> emptyList()
        }
    }

/** @agent claude-opus-5-6 */
private fun PDDocument.objects(): Set<COSBase> {
    val seen = Collections.newSetFromMap(IdentityHashMap<COSBase, Boolean>())
    val open = ArrayDeque<COSBase>(document.objects + document.trailer)
    while (open.isNotEmpty()) {
        val next = open.removeLast()
        if (!seen.add(next)) continue
        when (next) {
            is COSObject -> open += listOfNotNull(next.`object`)
            is COSArray -> open += next.filterNotNull()
            is COSDictionary -> open += next.keySet() + next.values.filterNotNull()
        }
    }
    return seen
}
