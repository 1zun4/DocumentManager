package net.ccbluex.documentmanager.archive

/** @agent claude-opus-5-5 */
public interface Files {
    public val name: String

    public suspend fun list(path: String): List<Entry>

    public suspend fun read(path: String): ByteArray

    public suspend fun write(path: String, bytes: ByteArray)

    public suspend fun createFolder(path: String)

    public suspend fun move(from: String, to: String)

    public suspend fun delete(path: String)
}

/** @agent claude-opus-5-5 */
public data class Entry(val path: String, val size: Long = 0, val modified: Long = 0, val isFolder: Boolean = false) {
    public val name: String
        get() = path.substringAfterLast('/')
}
