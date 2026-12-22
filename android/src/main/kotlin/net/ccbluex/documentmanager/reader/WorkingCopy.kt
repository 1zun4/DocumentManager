package net.ccbluex.documentmanager.reader

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import androidx.pdf.EditablePdfDocument
import androidx.pdf.PdfDocument
import androidx.pdf.RenderParams
import androidx.pdf.SandboxedPdfLoader
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.pdf.burnMarks

/** @agent claude-opus-5-6 */
internal class Marked(val file: File, val notes: List<StickyNote>, val underlines: List<Area>)

/** @agent claude-opus-5-6 */
internal class WorkingCopy(private val context: Context) {
    private val loader = SandboxedPdfLoader(context)

    var file: File? = null
        private set

    val size: Long
        get() = file?.length() ?: 0

    suspend fun next(): File = withContext(Dispatchers.IO) { File.createTempFile("reader", ".pdf", context.cacheDir) }

    fun keep(next: File) {
        if (next != file) file?.delete()
        file = next
    }

    fun delete() {
        file?.delete()
    }

    suspend fun isSame(other: File): Boolean = withContext(Dispatchers.IO) { file?.let { isSame(it, other) } == true }

    suspend fun mark(change: (PDDocument) -> Unit): Marked? {
        val next = next()
        val marked = read { document ->
            if (document.isEncrypted) document.isAllSecurityToBeRemoved = true
            change(document)
            document.save(next)
            Marked(next, document.stickyNotes(), document.underlines())
        }
        if (marked == null) next.delete()
        return marked
    }

    suspend fun open(copy: File): PdfDocument {
        val shown = shown(copy)
        try {
            val descriptor =
                withContext(Dispatchers.IO) { ParcelFileDescriptor.open(shown, ParcelFileDescriptor.MODE_READ_ONLY) }
            val opened =
                loader.openDocument(
                    uri = Uri.fromFile(shown),
                    fileDescriptor = descriptor,
                    password = null,
                    renderParams =
                        RenderParams(
                            RenderParams.RENDER_MODE_FOR_DISPLAY,
                            RenderParams.FLAG_RENDER_TEXT_ANNOTATIONS or
                                RenderParams.FLAG_RENDER_HIGHLIGHT_ANNOTATIONS or
                                RenderParams.FLAG_RENDER_STAMP_ANNOTATIONS or
                                RenderParams.FLAG_RENDER_FREETEXT,
                            RenderParams.RENDER_FORM_CONTENT_ENABLED,
                        ),
                )
            return (opened as? EditablePdfDocument)?.let(::SequentialDocument) ?: opened
        } finally {
            if (shown != copy) shown.delete()
        }
    }

    private suspend fun shown(copy: File): File {
        if (drawsMarks) return copy
        val flat = next()
        val isFlat =
            read(copy) { document ->
                if (document.isEncrypted) document.isAllSecurityToBeRemoved = true
                document.burnMarks().also { if (it) document.save(flat) }
            }
        if (isFlat == true) return flat
        flat.delete()
        return copy
    }

    suspend fun <T> read(block: (PDDocument) -> T): T? = file?.let { read(it, block) }

    private suspend fun <T> read(file: File, block: (PDDocument) -> T): T? =
        withContext(Dispatchers.IO) {
            PDFBoxResourceLoader.init(context)
            try {
                PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly().setTempDir(context.cacheDir)).use(block)
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                null
            } catch (_: OutOfMemoryError) {
                null
            }
        }
}

internal val drawsMarks: Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13

/** @agent claude-opus-5-6 */
private fun isSame(first: File, second: File): Boolean {
    if (first.length() != second.length()) return false
    val ours = ByteArray(1 shl 16)
    val theirs = ByteArray(1 shl 16)
    return first.inputStream().use { left ->
        DataInputStream(second.inputStream()).use { right ->
            generateSequence { left.read(ours).takeIf { it > 0 } }
                .all { count ->
                    right.readFully(theirs, 0, count)
                    ours.contentEquals(theirs)
                }
        }
    }
}
