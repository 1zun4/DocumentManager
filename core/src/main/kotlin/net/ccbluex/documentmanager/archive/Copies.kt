package net.ccbluex.documentmanager.archive

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** @agent claude-opus-5-6 */
public class Copies(
    private val folder: File,
    private val limit: Long = 200L * 1024 * 1024,
    private val free: () -> Long = folder::getUsableSpace,
) {
    private val lock = Mutex()

    public suspend fun open(library: String, document: Document, to: File): Boolean = access {
        current(library, document)?.let { hand(it, to) } != null
    }

    public suspend fun openOlder(library: String, document: Document, to: File): Boolean = access {
        all(library, document).maxByOrNull { it.lastModified() }?.let { hand(it, to) } != null
    }

    public suspend fun put(library: String, document: Document, from: File): Unit = access {
        if (from.length() > limit) return@access
        val next = file(library, document)
        next.parentFile?.mkdirs()
        val part = File(folder, "${UUID.randomUUID()}")
        try {
            from.copyTo(part)
            RandomAccessFile(part, "rw").use { it.fd.sync() }
            if (!part.renameTo(next)) throw IOException("Can't keep ${document.name}")
        } finally {
            part.delete()
        }
        (all(library, document) - next).forEach { it.delete() }
        trim(next)
    }

    public suspend fun has(library: String, document: Document): Boolean = access { current(library, document) != null }

    public suspend fun follow(library: String, contents: Contents): Unit = access {
        val copies = File(folder, library).listFiles().orEmpty()
        if (copies.isEmpty()) return@access
        val listed = contents.documents.associateBy { key(it.id) }
        copies.forEach { copy ->
            val document = listed[copy.name.substringBefore('.')]
            when {
                document == null -> copy.delete()
                copy == file(library, document.undated()) -> copy.renameTo(file(library, document))
            }
        }
    }

    public suspend fun keepOnly(libraries: Set<String>): Unit = access {
        folder.listFiles().orEmpty().filter { it.name !in libraries }.forEach { it.deleteRecursively() }
    }

    private suspend fun <T> access(block: () -> T): T = lock.withLock { withContext(Dispatchers.IO) { block() } }

    private fun current(library: String, document: Document): File? =
        listOf(document, document.undated()).map { file(library, it) }.firstOrNull { it.exists() }

    private fun all(library: String, document: Document): List<File> =
        File(folder, library).listFiles { file -> file.name.startsWith("${key(document.id)}.") }.orEmpty().toList()

    private fun hand(copy: File, to: File) {
        copy.copyTo(to, overwrite = true)
        copy.setLastModified(System.currentTimeMillis())
    }

    private fun trim(newest: File) {
        val copies = folder.walk().filter { it.isFile }.sortedBy { it.lastModified() }.toList()
        var used = copies.sumOf { it.length() }
        val allowed = minOf(limit, used + free() - RESERVE)
        for (copy in copies - newest) {
            if (used <= allowed) return
            used -= copy.length()
            copy.delete()
        }
    }

    private fun file(library: String, document: Document) =
        File(folder, "$library/${key(document.id)}.${key(document.stamp)}")

    private fun key(text: String) = UUID.nameUUIDFromBytes(text.encodeToByteArray()).toString()

    private companion object {
        const val RESERVE = 500L * 1024 * 1024
    }
}

/** @agent claude-opus-5-6 */
public fun Document.undated(): Document = if (size > 0) copy(modified = 0) else this
