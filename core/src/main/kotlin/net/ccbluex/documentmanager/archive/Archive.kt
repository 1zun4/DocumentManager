package net.ccbluex.documentmanager.archive

import java.io.FileNotFoundException
import java.util.UUID

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public interface Archive {
    public val name: String

    public val canGroup: Boolean
        get() = true

    public suspend fun load(known: Contents? = null): Contents

    public suspend fun read(document: Document): ByteArray

    public suspend fun original(document: Document): Original? = null

    public suspend fun save(
        project: List<String>,
        details: Details,
        pdf: ByteArray,
        key: String = UUID.randomUUID().toString(),
    ): Document

    public suspend fun update(
        document: Document,
        pdf: ByteArray? = null,
        change: (Details) -> Details = { it },
    ): Document

    public suspend fun move(document: Document, project: List<String>): Document

    public suspend fun delete(document: Document): Document

    public suspend fun trash(): List<Document>

    public suspend fun restore(document: Document): Document

    public suspend fun group(project: List<String>, heading: String?)

    public suspend fun search(query: String, contents: Contents): List<Document> = contents.search(query)
}

/** @agent claude-opus-5-6 */
public class DocumentGoneException(path: String) : FileNotFoundException(path)

/** @agent claude-opus-5-6 */
public class Original(public val name: String, public val bytes: ByteArray)
