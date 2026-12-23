package net.ccbluex.documentmanager.archive

import java.io.DataInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public interface Archive : AutoCloseable {
    public val name: String

    public val canGroup: Boolean
        get() = true

    public suspend fun load(known: Contents? = null): Contents

    public suspend fun check(known: Contents) {}

    public suspend fun read(document: Document): ByteArray

    public suspend fun original(document: Document): Original? = null

    public suspend fun copy(document: Document, to: File) {
        val bytes = read(document)
        withContext(Dispatchers.IO) { to.writeBytes(bytes) }
    }

    public suspend fun current(document: Document): Document = document

    public suspend fun save(
        project: List<String>,
        details: Details,
        pdf: ByteArray,
        key: String = UUID.randomUUID().toString(),
    ): Document

    public suspend fun save(project: List<String>, details: Details, pdf: File, key: String): Document =
        save(project, details, pdf.whole(), key)

    public suspend fun update(
        document: Document,
        pdf: ByteArray? = null,
        change: (Details) -> Details = { it },
    ): Document

    public suspend fun replace(document: Document, pdf: File, key: String): Document = update(document, pdf.whole())

    public suspend fun revert(document: Document, pdf: File, key: String): Document = replace(document, pdf, key)

    public suspend fun earlier(document: Document): List<Document> = emptyList()

    public suspend fun move(document: Document, project: List<String>): Document

    public suspend fun delete(document: Document): Document

    public suspend fun trash(): List<Document>

    public suspend fun restore(document: Document): Document

    public suspend fun group(project: List<String>, heading: String?)

    public suspend fun search(query: String): Set<String> = emptySet()

    override fun close() {}
}

/** @agent claude-opus-5-6 */
public class DocumentGoneException(path: String) : FileNotFoundException(path)

/** @agent claude-opus-5-6 */
public class DocumentElsewhereException(path: String, cause: IOException) : IOException("$path isn't here", cause)

/** @agent claude-opus-5-6 */
public class DocumentsMissingException(public val count: Int) : IOException("None of $count documents are there")

/** @agent claude-opus-5-6 */
public class Original(public val name: String, public val bytes: ByteArray)

/** @agent claude-opus-5-6 */
public class TooLargeException(name: String) : IOException("$name doesn't fit into memory")

/** @agent claude-opus-5-6 */
public suspend fun File.whole(): ByteArray =
    withContext(Dispatchers.IO) {
        if (length() > Runtime.getRuntime().maxMemory() / 3) throw TooLargeException(name)
        readBytes()
    }

/** @agent claude-opus-5-6 */
public fun File.isSame(other: File): Boolean {
    if (length() != other.length()) return false
    val ours = ByteArray(1 shl 16)
    val theirs = ByteArray(1 shl 16)
    return inputStream().use { left ->
        DataInputStream(other.inputStream()).use { right ->
            generateSequence { left.read(ours).takeIf { it > 0 } }
                .all { count ->
                    right.readFully(theirs, 0, count)
                    ours.contentEquals(theirs)
                }
        }
    }
}

/** @agent claude-opus-5-6 */
public class DocumentChangedException(path: String) : IOException("$path was changed somewhere else")
