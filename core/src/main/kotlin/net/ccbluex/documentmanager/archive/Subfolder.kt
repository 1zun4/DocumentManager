package net.ccbluex.documentmanager.archive

import java.io.File

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public class Subfolder(private val files: Files, private val folder: String) : Files, AutoCloseable {
    override val name: String = folder.substringAfterLast('/')

    override suspend fun list(path: String): List<Entry> =
        files.list(inside(path)).map { it.copy(path = it.path.removePrefix("$folder/")) }

    override suspend fun read(path: String): ByteArray = files.read(inside(path))

    override suspend fun copy(path: String, to: File): Unit = files.copy(inside(path), to)

    override suspend fun write(path: String, bytes: ByteArray): Unit = files.write(inside(path), bytes)

    override suspend fun write(path: String, from: File): Unit = files.write(inside(path), from)

    override suspend fun createFolder(path: String): Unit = files.createFolder(inside(path))

    override suspend fun move(from: String, to: String): Unit = files.move(inside(from), inside(to))

    override suspend fun delete(path: String): Unit = files.delete(inside(path))

    override fun close() {
        (files as? AutoCloseable)?.close()
    }

    private fun inside(path: String): String = if (path.isEmpty()) folder else "$folder/$path"
}
