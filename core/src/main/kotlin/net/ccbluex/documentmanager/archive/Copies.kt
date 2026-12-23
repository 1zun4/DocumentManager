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
internal data class Copy(
    val library: String,
    val document: String,
    val stamp: String,
    val size: Long,
    val time: Long,
    val isRecent: Boolean,
) {
    val place: String
        get() = "$library/$document"
}

/** @agent claude-opus-5-6 */
public class Copies(
    private val folder: File,
    private val limit: Long = 1000 * MEGABYTE,
    private val recentLimit: Long = 200 * MEGABYTE,
    private val free: () -> Long = folder::getUsableSpace,
) {
    private val lock = Mutex()
    private var known: MutableMap<String, Copy>? = null

    public suspend fun copy(library: String, document: Document, to: File): Boolean = access { known ->
        known.latest(library, document)?.let { file(it).copyTo(to, overwrite = true) } != null
    }

    public suspend fun open(library: String, document: Document, to: File): Boolean = access { known ->
        known.latest(library, document)?.let { known.open(it, to) } != null
    }

    public suspend fun openOlder(library: String, document: Document, to: File): Boolean = access { known ->
        known.any(library, document)?.let { known.open(it, to) } != null
    }

    public suspend fun put(library: String, document: Document, from: File, isOpened: Boolean = true): Boolean =
        access { known ->
            val earlier = known.any(library, document)
            val isRecent = (isOpened || earlier?.isRecent == true) && from.length() <= recentLimit
            val time = if (isOpened) System.currentTimeMillis() else maxOf(document.time, earlier?.time ?: 0)
            val next = Copy(library, key(document.id), key(document.stamp), from.length(), time, isRecent)
            store(from, next)
            if (earlier != null && file(earlier) != file(next)) file(earlier).delete()
            known[next.place] = next
            known.trim(next)
        }

    private fun store(from: File, copy: Copy) {
        val part = File(folder, "kept/${UUID.randomUUID()}")
        listOf(part, file(copy)).forEach { it.parentFile.mkdirs() }
        try {
            from.copyTo(part)
            RandomAccessFile(part, "rw").use { it.fd.sync() }
            part.setLastModified(copy.time)
            if (!part.renameTo(file(copy))) throw IOException("Can't keep $from")
        } finally {
            part.delete()
        }
    }

    public suspend fun has(library: String, document: Document): Boolean = access { known ->
        known.latest(library, document) != null
    }

    public suspend fun size(library: String): Long = access { known ->
        known.values.sumOf { if (it.library == library) it.size else 0 }
    }

    public suspend fun fitting(documents: List<Document>): List<Document> = access { known ->
        val isFree = known.values.sumOf { it.size } < limit && free() > 1500 * MEGABYTE
        val oldest = known.values.filterNot { it.isRecent }.minOfOrNull { it.time } ?: Long.MAX_VALUE
        documents.filter { it.size <= recentLimit && (isFree || it.time > oldest) }
    }

    public suspend fun sort(
        library: String,
        contents: Contents,
        isKept: Boolean,
        isLoaded: Boolean,
    ): Map<String, String> = access { known ->
        val copies = known.values.filter { it.library == library }
        val listed = if (copies.isEmpty()) emptyMap() else contents.documents.associateBy { key(it.id) }
        copies.forEach { copy ->
            val document = listed[copy.document]
            when {
                !isKept && !copy.isRecent || isLoaded && document == null -> known.delete(copy)
                isLoaded && document != null && stamp(copy, document) !in setOf("", document.stamp) ->
                    known.move(copy, copy.copy(stamp = key(document.stamp)))
            }
        }
        known.trim()
        known.values
            .filter { it.library == library }
            .mapNotNull { copy -> listed[copy.document]?.let { it.id to stamp(copy, it) } }
            .toMap()
    }

    private fun stamp(copy: Copy, document: Document): String =
        listOf(document, document.undated()).map { it.stamp }.firstOrNull { key(it) == copy.stamp }.orEmpty()

    public suspend fun keepOnly(libraries: Set<String>): Unit = access { known ->
        known.values.filter { it.library !in libraries }.forEach { known.delete(it) }
        listOf("recent", "kept")
            .flatMap { File(folder, it).listFiles().orEmpty().toList() }
            .filter { it.name !in libraries }
            .forEach { it.deleteRecursively() }
    }

    private suspend fun <T> access(block: (MutableMap<String, Copy>) -> T): T = lock.withLock {
        withContext(Dispatchers.IO) { block(known ?: load().also { known = it }) }
    }

    private fun load(): MutableMap<String, Copy> {
        val copies = mutableMapOf<String, Copy>()
        listOf("kept", "recent").forEach { group ->
            File(folder, group).listFiles().orEmpty().forEach { library ->
                library.listFiles().orEmpty().forEach { file ->
                    val (document, stamp) = file.name.run { substringBefore('.') to substringAfter('.') }
                    val copy =
                        Copy(library.name, document, stamp, file.length(), file.lastModified(), group == "recent")
                    copies.put(copy.place, copy)?.let { file(it).delete() }
                }
            }
        }
        return copies
    }

    private fun MutableMap<String, Copy>.any(library: String, document: Document): Copy? {
        val copy = get("$library/${key(document.id)}") ?: return null
        return if (file(copy).exists()) copy else null.also { remove(copy.place) }
    }

    private fun MutableMap<String, Copy>.latest(library: String, document: Document): Copy? =
        any(library, document)?.takeIf { stamp(it, document).isNotEmpty() }

    private fun MutableMap<String, Copy>.open(copy: Copy, to: File) {
        file(copy).copyTo(to, overwrite = true)
        move(copy, copy.copy(time = System.currentTimeMillis(), isRecent = copy.size <= recentLimit))
    }

    private fun MutableMap<String, Copy>.move(copy: Copy, next: Copy) {
        val file = file(next)
        file.parentFile.mkdirs()
        file(copy).renameTo(file)
        file.setLastModified(next.time)
        this[next.place] = next
    }

    private fun MutableMap<String, Copy>.delete(copy: Copy) {
        file(copy).delete()
        remove(copy.place)
    }

    private fun MutableMap<String, Copy>.trim(newest: Copy? = null): Boolean {
        val hasRemoved = evict()
        val recent = values.filter { it.isRecent }
        val older = recent.beyond(recent.sumOf { it.size }, recentLimit, 500 * MEGABYTE) - setOfNotNull(newest)
        older.forEach { move(it, it.copy(isRecent = false)) }
        return older.isNotEmpty() && evict() || hasRemoved
    }

    private fun MutableMap<String, Copy>.evict(): Boolean {
        val older = values.filterNot { it.isRecent }.beyond(values.sumOf { it.size }, limit, 1000 * MEGABYTE)
        return older.onEach { delete(it) }.isNotEmpty()
    }

    private fun List<Copy>.beyond(used: Long, limit: Long, reserve: Long): List<Copy> {
        var excess = used - minOf(limit, used + free() - reserve)
        if (excess <= 0) return emptyList()
        return sortedBy { it.time }.takeWhile { copy -> (excess >= copy.size).also { excess -= copy.size } }
    }

    private fun file(copy: Copy) =
        File(folder, "${if (copy.isRecent) "recent" else "kept"}/${copy.place}.${copy.stamp}")

    private val Document.time: Long
        get() = (rank + 2_000_000) * 1000

    private fun key(text: String) = UUID.nameUUIDFromBytes(text.encodeToByteArray()).toString()

    private companion object {
        const val MEGABYTE = 1_000_000L
    }
}

/** @agent claude-opus-5-6 */
public data class Elsewhere(
    val documents: Set<String> = emptySet(),
    val projects: Set<List<String>> = emptySet(),
)

/** @agent claude-opus-5-6 */
public fun Contents.elsewhere(here: Map<String, String>): Elsewhere {
    val missing = documents.filter { it.id !in here }
    val projects = missing.flatMap { document -> document.project.indices.map { document.project.take(it + 1) } }
    return Elsewhere(missing.map { it.id }.toSet(), projects.toSet())
}

/** @agent claude-opus-5-6 */
public fun Contents.due(here: Map<String, String>): List<Document> =
    documents
        .filterNot { here[it.id] == it.stamp || here[it.id] == it.undated().stamp }
        .sortedWith(compareBy({ it.id !in here }, { -it.rank }))

/** @agent claude-opus-5-6 */
private val Document.rank: Long
    get() = date.toEpochDay() - if (isPaid == true) 1_000_000 else 0

/** @agent claude-opus-5-6 */
public fun Document.undated(): Document = if (size > 0) copy(modified = 0) else this
