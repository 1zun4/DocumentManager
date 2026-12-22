package net.ccbluex.documentmanager.archive

import java.io.FileNotFoundException
import java.io.IOException

/** @agent claude-opus-5-6 */
class PhoneFiles : Files {
    private val disk = MemoryFiles()
    private val ids = mutableMapOf("" to "")

    override val name: String = "Phone"

    fun restart() {
        ids.keys.retainAll(setOf(""))
    }

    override suspend fun list(path: String): List<Entry> =
        disk.list(id(path)).map { entry ->
            val shown = join(path, entry.name)
            ids[shown] = entry.path
            entry.copy(path = shown)
        }

    override suspend fun read(path: String): ByteArray = disk.read(id(path))

    override suspend fun write(path: String, bytes: ByteArray) {
        val parent = id(parent(path))
        find(parent, path.substringAfterLast('/'))?.let { disk.delete(it) }
        ids[path] = free(parent, path.substringAfterLast('/')).also { disk.write(it, bytes) }
    }

    override suspend fun createFolder(path: String) {
        var parent = ""
        var current = ""
        path.split('/').forEach { segment ->
            current = join(current, segment)
            val known = ids[current] ?: find(parent, segment)
            parent = known ?: free(parent, segment).also { disk.createFolder(it) }
            ids[current] = parent
        }
    }

    override suspend fun move(from: String, to: String) {
        val source = id(from)
        val parent = id(parent(to))
        if (find(parent, to.substringAfterLast('/')) != null) throw IOException("$to exists")
        val target = free(parent, to.substringAfterLast('/'))
        disk.move(source, target)
        ids.remove(from)
        ids[to] = target
    }

    override suspend fun delete(path: String) {
        disk.delete(id(path))
        ids.remove(path)
    }

    private suspend fun id(path: String): String =
        ids[path]
            ?: find(id(parent(path)), path.substringAfterLast('/'))?.also { ids[path] = it }
            ?: throw FileNotFoundException(path)

    private suspend fun find(parent: String, name: String): String? =
        disk.list(parent).firstOrNull { it.name == name }?.path

    private suspend fun free(parent: String, name: String): String {
        val valid = name.replace(Regex("""["*/:<>?\\|\x00-\x1F\x7F]"""), "_")
        val taken = disk.list(parent).map { it.name.lowercase() }
        val base = valid.substringBeforeLast('.')
        val extension = valid.removePrefix(base)
        val names = sequenceOf(valid) + generateSequence(1) { it + 1 }.map { "$base ($it)$extension" }
        return join(parent, names.first { it.lowercase() !in taken })
    }

    private fun parent(path: String): String = path.substringBeforeLast('/', "")

    private fun join(folder: String, name: String): String = if (folder.isEmpty()) name else "$folder/$name"
}
