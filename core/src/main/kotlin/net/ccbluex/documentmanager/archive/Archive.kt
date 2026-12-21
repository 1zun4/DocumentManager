package net.ccbluex.documentmanager.archive

/** @agent claude-opus-5-5 */
public interface Archive {
    public val name: String

    public val canGroup: Boolean
        get() = true

    public suspend fun load(): Contents

    public suspend fun read(document: Document): ByteArray

    public suspend fun save(project: List<String>, details: Details, pdf: ByteArray): Document

    public suspend fun update(document: Document, details: Details, pdf: ByteArray? = null): Document

    public suspend fun move(document: Document, project: List<String>): Document

    public suspend fun delete(document: Document): Document

    public suspend fun restore(document: Document): Document

    public suspend fun group(project: List<String>, heading: String?)

    public suspend fun search(query: String, contents: Contents): List<Document> = contents.search(query)
}
