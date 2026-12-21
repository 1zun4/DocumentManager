package net.ccbluex.documentmanager.archive

import java.io.FileNotFoundException
import java.io.IOException

/** @agent claude-opus-5-5 */
class MemoryFiles(override val name: String = "Memory") : Files {
    val files = sortedMapOf<String, ByteArray>()
    private val folders = sortedSetOf("")
    private var tick = 1_000L

    override suspend fun list(path: String): List<Entry> {
        if (path !in folders) throw FileNotFoundException(path)
        val prefix = if (path.isEmpty()) "" else "$path/"
        val children = folders.filter { it.startsWith(prefix) && it != path && '/' !in it.removePrefix(prefix) }
        return children.map { Entry(it, isFolder = true) } +
            files
                .filterKeys { it.startsWith(prefix) && '/' !in it.removePrefix(prefix) }
                .map { (file, bytes) ->
                    Entry(file, bytes.size.toLong(), tick)
                }
    }

    override suspend fun read(path: String): ByteArray = files[path] ?: throw FileNotFoundException(path)

    override suspend fun write(path: String, bytes: ByteArray) {
        if (path.substringBeforeLast('/', "") !in folders) throw IOException("No folder for $path")
        files[path] = bytes
        tick++
    }

    override suspend fun createFolder(path: String) {
        path.split('/').indices.forEach { folders += path.split('/').take(it + 1).joinToString("/") }
    }

    override suspend fun move(from: String, to: String) {
        if (to in files || to in folders) fail("$to exists")
        if (to.substringBeforeLast('/', "") !in folders) fail("No folder for $to")
        files[to] = files.remove(from) ?: throw FileNotFoundException(from)
    }

    private fun fail(message: String): Nothing = throw IOException(message)

    override suspend fun delete(path: String) {
        files.remove(path) ?: throw FileNotFoundException(path)
    }
}
