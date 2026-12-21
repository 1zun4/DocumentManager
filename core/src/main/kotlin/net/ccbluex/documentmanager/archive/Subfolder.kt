package net.ccbluex.documentmanager.archive

/** @agent claude-opus-5-5 */
public class Subfolder(private val files: Files, private val folder: String) : Files {
    override val name: String = folder.substringAfterLast('/')

    override suspend fun list(path: String): List<Entry> =
        files.list(inside(path)).map { it.copy(path = it.path.removePrefix("$folder/")) }

    override suspend fun read(path: String): ByteArray = files.read(inside(path))

    override suspend fun write(path: String, bytes: ByteArray): Unit = files.write(inside(path), bytes)

    override suspend fun createFolder(path: String): Unit = files.createFolder(inside(path))

    override suspend fun move(from: String, to: String): Unit = files.move(inside(from), inside(to))

    override suspend fun delete(path: String): Unit = files.delete(inside(path))

    private fun inside(path: String): String = if (path.isEmpty()) folder else "$folder/$path"
}
