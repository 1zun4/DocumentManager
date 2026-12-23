package net.ccbluex.documentmanager.paperless

import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import net.ccbluex.documentmanager.Refusal
import net.ccbluex.documentmanager.json

/** @agent claude-opus-5-6 */
@Serializable
internal data class Sent(
    val task: String? = null,
    val document: Int? = null,
    val since: Long = 0,
    val refusal: Refusal? = null,
)

/** @agent claude-opus-5-6 */
@Serializable
internal data class Change(
    val task: String,
    val since: Long,
    val isCopy: Boolean = false,
    val archiveNumber: Long? = null,
    val key: String = "",
    val isUndo: Boolean = false,
)

/** @agent claude-opus-5-6 */
@Serializable
internal data class Entries(
    @SerialName("known") val documents: List<Document> = emptyList(),
    val sent: Map<String, Sent> = emptyMap(),
    val changes: Map<Int, Change> = emptyMap(),
    val moved: Map<Int, Int> = emptyMap(),
)

/** @agent claude-opus-5-6 */
internal class Journal(private val file: File?) {
    private val lock = Mutex()
    private var entries: Entries? = null

    suspend fun read(): Entries = lock.withLock { stored() }

    suspend fun write(change: (Entries) -> Entries): Unit = lock.withLock {
        val old = stored()
        val new = change(old)
        entries = new
        if (new != old) store(new)
    }

    private suspend fun stored(): Entries = entries ?: load().also { entries = it }

    private suspend fun load(): Entries =
        withContext(Dispatchers.IO) {
            try {
                file?.takeIf { it.exists() }?.let { json.decodeFromString(Entries.serializer(), it.readText()) }
            } catch (_: IOException) {
                null
            } catch (_: SerializationException) {
                null
            } ?: Entries()
        }

    private suspend fun store(entries: Entries) {
        if (file == null) return
        withContext(Dispatchers.IO) {
            try {
                file.parentFile?.mkdirs()
                val part = File(file.path + ".part")
                part.writeText(json.encodeToString(Entries.serializer(), entries))
                part.renameTo(file)
            } catch (_: IOException) {}
        }
    }
}
