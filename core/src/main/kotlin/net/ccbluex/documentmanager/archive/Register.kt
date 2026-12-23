package net.ccbluex.documentmanager.archive

import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import net.ccbluex.documentmanager.json

/** @agent claude-opus-5-6 */
@Serializable
internal data class Filed(
    val path: String,
    val size: Long = 0,
    val details: Details = Details(),
    val deleted: Long? = null,
    val from: String? = null,
    @Transient val length: Int = 0,
    @Transient val revision: String? = null,
) {
    val isInTrash: Boolean
        get() = path.startsWith("$TRASH/")

    companion object {
        const val TRASH: String = ".trash"

        fun of(document: Document): Filed =
            Filed(document.path, document.size, document.details, document.deleted, revision = document.revision)
    }
}

/** @agent claude-opus-5-6 */
internal class Damaged(path: String, cause: Exception) : IOException("$path can't be read", cause)

/** @agent claude-opus-5-6 */
internal class Register(private val files: Files) {
    @Volatile private var isReady = false

    suspend fun load(isThere: Boolean, known: Contents?): Map<String, Filed> {
        isReady = isThere
        if (!isThere) return emptyMap()
        val before = known?.let { it.documents + it.absent }.orEmpty().associateBy { it.id }
        val all = files.list(FOLDER)
        files.sweep(all)
        val listed = all.filter { it.name.endsWith(".json") && isKey(it.name.removeSuffix(".json")) }
        var isUnsure = false
        val filed = listed.mapAtOnce { entry ->
            val key = entry.name.removeSuffix(".json")
            val old = before[key]
            val revision = "${entry.size} ${entry.modified}".takeIf { entry.modified > 0 }
            if (revision != null && old?.revision == revision) return@mapAtOnce key to Filed.of(old)
            val read =
                try {
                    read(key)
                } catch (_: Damaged) {
                    null
                } catch (_: IOException) {
                    isUnsure = true
                    null
                }
            key to (read?.copy(revision = revision) ?: old?.let { Filed.of(it).copy(revision = null) })
        }
        if (isUnsure) files.list(FOLDER)
        return buildMap { filed.forEach { (key, value) -> value?.let { put(key, it) } } }
    }

    suspend fun read(key: String): Filed? =
        file(name(key))?.let { bytes -> parse(name(key), bytes, Filed.serializer()).copy(length = bytes.size) }

    suspend fun write(key: String, filed: Filed): Filed {
        prepare()
        val bytes = bytes(filed)
        files.write(name(key), bytes)
        return filed.copy(length = bytes.size)
    }

    suspend fun create(key: String, filed: Filed): Filed {
        prepare()
        val bytes = bytes(filed)
        val part = "$FOLDER/.${UUID.randomUUID()}.part"
        files.write(part, bytes)
        return try {
            files.move(part, name(key))
            filed.copy(length = bytes.size)
        } catch (e: IOException) {
            val stored = read(key)
            try {
                files.delete(part)
            } catch (_: IOException) {}
            stored ?: throw e
        }
    }

    suspend fun setAside(key: String) {
        file(name(key))?.let { files.write("$FOLDER/broken-$key.json", it) }
    }

    suspend fun delete(key: String): Unit = files.delete(name(key))

    suspend fun headings(): Map<String, String> =
        file(HEADINGS)?.let { parse(HEADINGS, it, headingsSerializer) }.orEmpty()

    suspend fun write(headings: Map<String, String>) {
        prepare()
        files.write(HEADINGS, format.encodeToString(headingsSerializer, headings).encodeToByteArray())
    }

    suspend fun prepare() {
        if (isReady) return
        files.createFolder(FOLDER)
        isReady = true
    }

    private fun name(key: String): String = "$FOLDER/$key.json"

    private suspend fun file(path: String): ByteArray? =
        try {
            files.read(path)
        } catch (_: FileNotFoundException) {
            null
        }

    private fun bytes(filed: Filed): ByteArray {
        val bytes = format.encodeToString(Filed.serializer(), filed).encodeToByteArray()
        return if (bytes.size == filed.length) bytes + '\n'.code.toByte() else bytes
    }

    private fun <T> parse(path: String, bytes: ByteArray, serializer: KSerializer<T>): T =
        try {
            format.decodeFromString(serializer, bytes.decodeToString())
        } catch (e: IllegalArgumentException) {
            throw Damaged(path, e)
        }

    companion object {
        const val FOLDER: String = ".document-manager"
        private const val HEADINGS = "$FOLDER/headings.json"

        private val format = Json(json) { prettyPrint = true }
        private val headingsSerializer = MapSerializer(String.serializer(), String.serializer())
    }
}

/** @agent claude-opus-5-6 */
internal fun isKey(text: String): Boolean = Regex("[0-9a-f-]+").matches(text)

/** @agent claude-opus-5-6 */
internal fun derivedKey(path: String, taken: Set<String> = emptySet()): String =
    generateSequence(1) { it + 1 }
        .map { UUID.nameUUIDFromBytes((if (it == 1) path else "$path\n$it").encodeToByteArray()).toString() }
        .first { it !in taken }

/** @agent claude-opus-5-6 */
internal fun linked(filed: Map<String, Filed>, files: Map<String, Entry>): Map<String, Entry> {
    val found = mutableMapOf<String, Entry>()
    val claimed = mutableSetOf<String>()
    fun link(key: String, file: Entry?) {
        if (file != null && claimed.add(file.path)) found[key] = file
    }
    fun lost() = filed.filterKeys { it !in found }

    filed.entries
        .sortedWith(compareBy({ files[it.value.path]?.size != it.value.size }, { it.key == derivedKey(it.value.path) }))
        .forEach { (key, value) -> link(key, files[value.path]) }
    lost().forEach { (key, value) ->
        link(key, value.from?.let(files::get)?.takeIf { it.size == value.size })
    }

    fun free() = files.values.filter { it.path !in claimed && !it.path.startsWith("${Filed.TRASH}/") }
    listOf(Filed::path, Filed::from).forEach { place ->
        val sameName = free().groupBy { it.name to it.size }
        lost()
            .filterValues { it.size > 0 }
            .entries
            .groupBy { (_, value) -> place(value)?.substringAfterLast('/') to value.size }
            .forEach { (trait, lost) -> lost.singleOrNull()?.let { link(it.key, sameName[trait]?.singleOrNull()) } }
    }

    val usedSizes = files.values.groupingBy { it.size }.eachCount()
    val filedSizes = filed.values.groupingBy { it.size }.eachCount()
    val sameSize = free().associateBy { it.size }
    lost()
        .filterValues { it.size > 0 && !it.isInTrash && usedSizes[it.size] == 1 && filedSizes[it.size] == 1 }
        .forEach { (key, value) -> link(key, sameSize[value.size]) }
    return found
}
