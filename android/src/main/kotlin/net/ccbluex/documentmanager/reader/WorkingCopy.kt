package net.ccbluex.documentmanager.reader

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** @agent claude-opus-5-6 */
internal class Marked(val file: File, val notes: List<StickyNote>, val underlines: List<Area>)

/** @agent claude-opus-5-6 */
internal class WorkingCopy(private val context: Context) {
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

    suspend fun <T> read(block: (PDDocument) -> T): T? {
        val file = file ?: return null
        return withContext(Dispatchers.IO) {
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
}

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
